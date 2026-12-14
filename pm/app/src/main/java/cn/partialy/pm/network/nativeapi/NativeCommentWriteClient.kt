package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.google.gson.JsonObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal enum class CommentWriteAction { SEND, REPLY, DELETE }
internal data class NativeCommentTarget(
    val songId: String,
    val specialId: String? = null,
    val resourceName: String? = null,
    val rootId: String? = null,
    val commentId: String? = null,
    val replyUser: String? = null,
    val replyContent: String? = null,
)
internal data class NativeCommentResult(val status: String, val commentId: String? = null, val code: String? = null)

private val numericId = Regex("[1-9][0-9]{0,29}")
private val qqId = Regex("[^\\s\\p{Cc}]{1,256}")
private const val SONG_POOL = "fc4be23b4e972707f36b8a828a93ba8a"
private val gson = GsonBuilder().disableHtmlEscaping().create()

/** Request builders take a captured personal credential only. Never serialize or log Request. */
internal object NativeCommentRequests {
    private fun cookie(raw: String): Map<String, String> {
        require(raw.none { it == '\r' || it == '\n' }) { "账号凭据无效" }
        return raw.split(';').mapNotNull {
        val i = it.indexOf('=')
        if (i <= 0) null else it.substring(0, i).trim() to it.substring(i + 1).trim()
        }.toMap()
    }
    private fun text(content: String?): String = requireNotNull(content?.trim()).also {
        require(it.isNotBlank() && it.codePointCount(0, it.length) <= 500) { "评论内容无效" }
    }
    private fun id(value: String?): String = requireNotNull(value).also {
        require(numericId.matches(it)) { "评论标识无效" }
    }
    private fun qqCommentId(value: String?): String = requireNotNull(value).also {
        require(qqId.matches(it)) { "评论标识无效" }
    }
    private fun deviceField(cookie: Map<String,String>, vararg keys: String): String {
        val values = keys.mapNotNull { cookie[it]?.trim()?.takeIf { v -> v.isNotBlank() && v !in setOf("-", "null", "undefined") } }.distinct()
        require(values.size == 1) { "账号设备凭据缺失或冲突" }
        return values.single()
    }
    private fun jsonBody(value: String) = value.toRequestBody("application/json; charset=UTF-8".toMediaType())

    fun kg(profile: KgProtocolProfile, rawCookie: String, target: NativeCommentTarget,
           action: CommentWriteAction, content: String?, now: Long): Request {
        val c = cookie(rawCookie)
        val userid = id(c["userid"])
        val token = requireNotNull(c["token"]).also { require(it.isNotBlank()) }
        val mid = deviceField(c, "mid", "KUGOU_API_MID", "kg_mid")
        val dfid = deviceField(c, "dfid", "kg_dfid")
        require((c["KUGOU_API_PLATFORM"] == "lite") == profile.isLite) { "账号协议不匹配" }
        val special = id(target.specialId)
        id(target.songId)
        val q = linkedMapOf("code" to SONG_POOL, "childrenid" to special,
            "kugouid" to userid, "clienttoken" to token, "ver" to "6", "appid" to profile.appid,
            "clientver" to profile.clientver, "mid" to mid, "clienttime" to now.toString(),
            "uuid" to (c["uuid"] ?: c["KUGOU_API_GUID"] ?: "-"), "dfid" to dfid)
        target.resourceName?.takeIf { it.isNotBlank() }?.let { q["childrenname"] = it }
        var body: String? = null
        when (action) {
            CommentWriteAction.SEND -> {
                q["r"] = "commentsv3/add"
                body = gson.toJson(mapOf("data" to linkedMapOf("content" to text(content),
                    "album_audio_id" to target.songId, "images" to emptyList<String>())))
            }
            CommentWriteAction.REPLY -> {
                q["r"] = "commentsv2/reply"
                val root = id(target.rootId)
                val direct = id(target.commentId)
                q["tid"] = root
                q["pid"] = if (root == direct) "0" else direct
                q["is_t"] = if (root == direct) "1" else "0"
                val value = text(content)
                q["content"] = if (root != direct && !target.replyUser.isNullOrBlank() &&
                    !target.replyContent.isNullOrBlank() && !value.contains("//@"))
                    value + "//@" + target.replyUser + ":" + target.replyContent else value
            }
            CommentWriteAction.DELETE -> {
                q["r"] = "commentsv2/delcomment"
                q["cid"] = id(target.commentId)
                target.rootId?.takeIf { it != target.commentId }?.let { q["tid"] = id(it) }
            }
        }
        q["key"] = NativeMusicCrypto.md5(profile.appid + profile.androidSalt + profile.clientver + now + mid + body.orEmpty())
        val url = "https://gateway.kugou.com/index.php".toHttpUrl().newBuilder()
            .apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return Request.Builder().url(url).header("x-router", "m.comment.service.kugou.com")
            .header("User-Agent", "PisaMusic").header("Cookie", rawCookie).apply {
                if (profile.isLite) { header("kg-thash", "5d816a0"); header("kg-rec", "1"); header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F") }
            }.method(if (action == CommentWriteAction.DELETE) "GET" else "POST",
                if (action == CommentWriteAction.DELETE) null else if (body == null) ByteArray(0).toRequestBody(null) else jsonBody(body)).build()
    }

    fun wy(rawCookie: String, target: NativeCommentTarget, action: CommentWriteAction, content: String?): Request {
        val c = cookie(rawCookie)
        require(!c["MUSIC_U"].isNullOrBlank()) { "请先登录 WY 账号" }
        val payload = linkedMapOf<String, Any>("threadId" to ("R_SO_4_" + id(target.songId)),
            "csrf_token" to c["__csrf"].orEmpty())
        val path = when (action) {
            CommentWriteAction.SEND -> { payload["content"] = text(content); "resource/comments/add" }
            CommentWriteAction.REPLY -> { payload["content"] = text(content); payload["commentId"] = id(target.commentId); "resource/comments/reply" }
            CommentWriteAction.DELETE -> { payload["commentId"] = id(target.commentId); "resource/comments/delete" }
        }
        val body = FormBody.Builder().apply { NativeMusicCrypto.wyWeapi(gson.toJson(payload)).forEach { (k,v) -> add(k,v) } }.build()
        return Request.Builder().url("https://music.163.com/weapi/$path").header("Cookie", rawCookie)
            .header("Referer", "https://music.163.com/").header("User-Agent", "Mozilla/5.0").post(body).build()
    }

    fun qq(rawCookie: String, target: NativeCommentTarget, action: CommentWriteAction, content: String?): Request {
        val c = cookie(rawCookie)
        val uid = id((c["musicid"] ?: c["str_musicid"] ?: c["uin"] ?: c["wxuin"]).orEmpty().replace(Regex("^[oO]?0*"), ""))
        val key = requireNotNull(c["musickey"] ?: c["qm_keyst"] ?: c["qqmusic_key"] ?: c["music_key"])
        require(key.isNotBlank() && key.none { it == ';' || it.code < 33 })
        var hash = 5381
        key.forEach { hash = hash * 33 + it.code }
        val gtk = (hash and Int.MAX_VALUE).toString()
        val comm = mapOf("ct" to "24", "cv" to "4747474", "platform" to "yqq.json", "chid" to "0",
            "uin" to uid, "g_tk" to gtk, "g_tk_new_20200303" to gtk, "format" to "json",
            "inCharset" to "utf-8", "outCharset" to "utf-8", "notice" to "0", "need_new_code" to "1")
        val param = linkedMapOf<String, Any>()
        val method = when (action) {
            CommentWriteAction.SEND, CommentWriteAction.REPLY -> {
                param["Content"] = text(content); param["BizType"] = 1; param["BizId"] = id(target.songId)
                if (action == CommentWriteAction.REPLY) param["RepliedCmId"] = qqCommentId(target.commentId)
                "AddComment"
            }
            CommentWriteAction.DELETE -> { param["CommentId"] = qqCommentId(target.commentId); "DelComment" }
        }
        val body = gson.toJson(mapOf("comm" to comm, "req_0" to mapOf("module" to "music.globalComment.CommentWriteServer", "method" to method, "param" to param)))
        return Request.Builder().url("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .header("User-Agent", "Mozilla/5.0").header("Cookie", "uin=$uid; qqmusic_uin=$uid; qm_keyst=$key; qqmusic_key=$key")
            .post(jsonBody(body)).build()
    }

    private fun JsonObject.scalar(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    fun parse(source: String, action: CommentWriteAction, root: JsonObject): NativeCommentResult {
        val data = if (source == "qq") {
            if (root.scalar("code").isBlank()) return NativeCommentResult("UNKNOWN_OUTCOME")
            if (root.scalar("code") != "0") return NativeCommentResult("FAILED", code = root.scalar("code"))
            val sub = root.obj("req_0") ?: return NativeCommentResult("UNKNOWN_OUTCOME")
            if (sub.scalar("code").isBlank()) return NativeCommentResult("UNKNOWN_OUTCOME")
            if (sub.scalar("code") != "0") return NativeCommentResult("FAILED", code = sub.scalar("code"))
            sub.obj("data") ?: return NativeCommentResult("UNKNOWN_OUTCOME")
        } else root
        val code = when (source) {
            "qq" -> data.scalar("SubCode")
            "wy" -> data.scalar("code")
            else -> data.scalar("error_code").ifBlank { data.scalar("err_code") }
        }
        if (source == "qq" && data.scalar("VerifyUrl").isNotBlank()) return NativeCommentResult("VERIFICATION_REQUIRED", code = code)
        if (code.isBlank() || ((source == "kg" || source == "kg-lite") && code == "0" && data.scalar("status") !in setOf("0", "1"))) return NativeCommentResult("UNKNOWN_OUTCOME")
        val success = when (source) { "qq" -> code == "0"; "wy" -> code == "200"; else -> code == "0" && data.scalar("status") == "1" }
        if (!success) return NativeCommentResult("FAILED", code = code)
        val nested = data.obj("data") ?: data
        val created = when(source) {
            "qq" -> data.scalar("AddedCmId")
            "wy" -> (data.obj("comment") ?: nested).scalar("commentId")
            else -> listOf("cid","id","cmtid","reply_id").firstNotNullOfOrNull { nested.scalar(it).ifBlank { data.scalar(it) }.takeIf(numericId::matches) }.orEmpty()
        }.takeIf { if (source == "qq") qqId.matches(it) else numericId.matches(it) }
        if ((action == CommentWriteAction.SEND || action == CommentWriteAction.REPLY) && created == null)
            return NativeCommentResult("UNKNOWN_OUTCOME", code = code)
        return NativeCommentResult("SUCCESS", created, code)
    }
}

/** No diagnostics interceptor, redirects, automatic replay or fallback for writes. */
@Singleton
internal class NativeCommentWriteClient @Inject constructor() {
    private class WriteAttempt { val dispatched = java.util.concurrent.atomic.AtomicBoolean() }
    private val http = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            val attempt = requireNotNull(chain.request().tag(WriteAttempt::class.java))
            if (!attempt.dispatched.compareAndSet(false, true)) throw java.io.IOException("禁止重放评论写请求")
            chain.proceed(chain.request())
        }.build()
    suspend fun execute(source: String, action: CommentWriteAction, request: Request): NativeCommentResult =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request.newBuilder().tag(WriteAttempt::class.java, WriteAttempt()).build()).execute().use { response ->
                    if (response.code == 401) return@withContext NativeCommentResult("AUTH_REQUIRED")
                    if (response.code == 429) return@withContext NativeCommentResult("RATE_LIMITED")
                    if (response.header("ssa-code") != null) return@withContext NativeCommentResult("VERIFICATION_REQUIRED")
                    if (!response.isSuccessful) return@withContext NativeCommentResult("UNKNOWN_OUTCOME", code = response.code.toString())
                    val body = response.body?.source() ?: return@withContext NativeCommentResult("UNKNOWN_OUTCOME")
                    if (body.request(1024L * 1024 + 1)) return@withContext NativeCommentResult("UNKNOWN_OUTCOME")
                    NativeCommentRequests.parse(source, action, gson.fromJson(body.readUtf8(), JsonObject::class.java))
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { NativeCommentResult("UNKNOWN_OUTCOME") }
        }
}
