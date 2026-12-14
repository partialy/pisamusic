package cn.partialy.pm.network.nativeapi.qq

import android.content.Context
import cn.partialy.pm.logging.network.diagnostic
import cn.partialy.pm.logging.trace.withDiagnosticTrace
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.QQLyricParser
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.nativeapi.NativeSourceException
import cn.partialy.pm.network.qq.QqSongDto
import cn.partialy.pm.network.qq.QqSongSearchData
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * QQ 音乐官方 musicu.fcg 直连客户端。
 */
@Singleton
class QqNativeClient @Inject constructor(
    @ApplicationContext context: Context,
    private val store: QqDeviceSessionStore,
    private val cache: RequestCacheManager,
) {
    private val gson = GsonBuilder().disableHtmlEscaping().create()
    private val privateReadHttp = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val http = OkHttpClient.Builder()
        .diagnostic("qq_native", context)
        .callTimeout(12, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    private val qimeiMutex = Mutex()
    private val sessionMutex = Mutex()

    internal enum class Platform { WEB, ANDROID }

    suspend fun queryDownloadQualities(
        idOrMid: String,
        routeCacheSuffix: String = "fixed",
    ): List<JsonObject> {
        val clean = idOrMid.trim()
        if (clean.isEmpty()) return emptyList()
        val rawStr = cache.load<String>(
            PublicCacheOperation.METADATA,
            "qq|native-v1|quality-info|$routeCacheSuffix",
            listOf(clean),
            valid = { it.isNotBlank() },
        ) {
            val dto = querySongDetail(clean) ?: return@load "[]"
            val f = dto.file ?: return@load "[]"
            val sn = f.sizeNew.orEmpty()
            val tiers = listOf(
                "aac_48" to (f.size48Aac ?: 0L),
                "aac_96" to (f.size96Aac ?: 0L),
                "ogg_96" to (f.size96Ogg ?: 0L),
                "standard" to (f.size128Mp3 ?: 0L),
                "aac_192" to (f.size192Aac ?: 0L),
                "ogg_192" to (f.size192Ogg ?: 0L),
                "high" to (f.size320Mp3 ?: 0L),
                "ogg_320" to (sn.getOrNull(3) ?: 0L),
                "ultra" to (sn.getOrNull(5) ?: 0L),
                "lossless" to (f.sizeFlac ?: 0L),
                "master" to (sn.getOrNull(0) ?: 0L),
                "dts_x" to (sn.getOrNull(9) ?: 0L),
                "atmos" to (sn.getOrNull(1) ?: 0L),
                "atmos_51" to (sn.getOrNull(2) ?: 0L),
                "atmos_71" to (sn.getOrNull(6) ?: 0L),
                "dolby" to (f.sizeDolby ?: 0L),
                "nac" to (sn.getOrNull(7) ?: 0L),
            )
            val out = JSONArray()
            for ((quality, size) in tiers) {
                if (size <= 0L) continue
                out.put(
                    JSONObject()
                        .put("quality", quality)
                        .put("exists", true)
                        .put("size", size),
                )
            }
            out.toString()
        }
        val arr = JSONArray(rawStr)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { gson.fromJson(it.toString(), JsonObject::class.java) }
        }
    }

    suspend fun querySongDetail(idOrMid: String): QqSongDto? {
        val clean = idOrMid.trim()
        if (clean.isEmpty()) return null
        val param = if (clean.all(Char::isDigit)) {
            JSONObject().put("song_id", clean.toLong())
        } else {
            JSONObject().put("song_mid", clean)
        }
        val data = call("music.pf_song_detail_svr", "get_song_detail_yqq", param, Platform.WEB)
        val track = data.optJSONObject("track_info") ?: return null
        return gson.fromJson(track.toString(), QqSongDto::class.java)
    }

    suspend fun listComments(
        songId: String,
        isHot: Boolean,
        page: Int,
        pageSize: Int,
        cursor: String?,
        parentId: String? = null,
        cookie: String = "",
    ): JsonObject {
        val method: String
        val param = JSONObject()
            .put("BizType", 1)
            .put("BizId", songId)
            .put("LastCommentSeqNo", cursor.orEmpty())
            .put("PageSize", pageSize)
            .put("PageNum", (page - 1).coerceAtLeast(0))
            .put("PicEnable", 1)
        if (!parentId.isNullOrBlank()) {
            method = "GetReplyCommentList"
            param.put("RootCmId", parentId).put("AudioEnable", 1)
        } else if (isHot) {
            method = "GetHotCommentList"
            param.put("HotType", 1).put("WithAirborne", 0)
        } else {
            method = "GetNewCommentList"
            param.put("HashTagID", "").put("SelfSeeEnable", 1).put("AudioEnable", 1)
        }
        val data = call("music.globalComment.CommentRead", method, param, Platform.WEB, personalCookie = cookie)
        return gson.fromJson(data.toString(), JsonObject::class.java)
    }

    suspend fun lyrics(song: SongInfo, routeCacheSuffix: String = "fixed"): RawLyric? {
        val rawId = song.musicServiceExtra?.get("songmid")?.takeIf { it.isNotBlank() }
            ?: song.musicServiceExtra?.get("song_id")?.takeIf { it.isNotBlank() }
            ?: song.id.trim()
        if (rawId.isBlank()) return null
        return cache.load<RawLyric>(
            PublicCacheOperation.LYRICS,
            "qq|native-v1|lyrics|$routeCacheSuffix",
            listOf(rawId),
            valid = { it.text.isNotBlank() && it.format != LyricFormat.NONE },
        ) {
            val param = JSONObject()
                .put("crypt", 1)
                .put("lrc_t", 0)
                .put("qrc", 1)
                .put("qrc_t", 0)
                .put("roma", 1)
                .put("roma_t", 0)
                .put("trans", 1)
                .put("trans_t", 0)
                .put("needSingingAnnotations", false)
                .put("type", 1)
            if (rawId.all(Char::isDigit)) {
                param.put("songId", rawId.toLong())
            } else {
                param.put("songMid", rawId)
            }
            val data = call("music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param, Platform.WEB)
            fun decodeField(hex: String): String {
                val clean = hex.trim()
                if (clean.isEmpty()) return ""
                val decrypted = runCatching { QqNativeCrypto.decryptQrcHex(clean) }.getOrDefault("")
                if (decrypted.isBlank()) return ""
                val trimmed = decrypted.trimStart()
                return if (trimmed.startsWith("<")) {
                    QQLyricParser.extractXmlContents(decrypted).firstOrNull().orEmpty()
                } else {
                    decrypted
                }
            }
            val orig = decodeField(data.optString("lyric"))
            if (orig.isBlank()) return@load RawLyric("", LyricFormat.NONE, "native_qq")
            val trans = decodeField(data.optString("trans")).takeIf { it.isNotBlank() }
            val roma = decodeField(data.optString("roma")).takeIf { it.isNotBlank() }
            val isQrc = orig.contains(Regex("\\[\\d+,\\d+]"))
            QQLyricParser.structured(if (isQrc) "qrc" else "lrc", orig, roma, trans)
                ?: QQLyricParser.legacy(orig)
                ?: RawLyric("", LyricFormat.NONE, "native_qq")
        }.takeIf { it.text.isNotBlank() && it.format != LyricFormat.NONE }
    }

    suspend fun searchSongs(
        keyword: String,
        page: Int,
        limit: Int,
        routeCacheSuffix: String = "fixed",
    ): QqSongSearchData = cache.load(
        PublicCacheOperation.SONG_SEARCH,
        "qq|native-v1|$routeCacheSuffix",
        listOf(keyword, page, limit),
        valid = { !it.song.isNullOrEmpty() },
        negative = { it.totalNum == 0 && it.song.isNullOrEmpty() },
    ) {
        val param = JSONObject()
            .put("searchid", QqNativeCrypto.getSearchId())
            .put("query", keyword)
            .put("search_type", 0)
            .put("num_per_page", limit)
            .put("page_num", page)
            .put("highlight", 0)
            .put("grp", 1)
            .put("selectors", JSONObject())
            .put("vec_selectors", JSONArray())
        val data = call("music.search.SearchCgiService", "DoSearchForQQMusicMobile", param, Platform.ANDROID)
        val meta = data.optJSONObject("meta")
        val body = data.optJSONObject("body")
        val arr = body?.optJSONArray("item_song") ?: JSONArray()
        val songs = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { gson.fromJson(it.toString(), QqSongDto::class.java) }
        }
        QqSongSearchData(
            perpage = meta?.optInt("perpage", limit) ?: limit,
            nextpage = meta?.optInt("nextpage", -1) ?: -1,
            totalNum = meta?.optInt("sum", songs.size) ?: songs.size,
            song = songs,
        )
    }

    internal suspend fun call(
        module: String,
        method: String,
        param: JSONObject,
        platform: Platform = Platform.WEB,
        signed: Boolean = false,
        personalCookie: String = "",
    ): JSONObject = withContext(Dispatchers.IO) {
        val comm = when (platform) {
            Platform.WEB -> buildWebComm()
            Platform.ANDROID -> buildAndroidComm()
        }
        val authHeaders = mutableMapOf<String, String>()
        if (personalCookie.isNotBlank()) {
            require(platform == Platform.WEB)
            val values = personalCookie.split(";").mapNotNull { part ->
                val i = part.indexOf('='); if (i <= 0) null else part.substring(0, i).trim() to part.substring(i+1).trim()
            }.toMap()
            val uid = (values["musicid"] ?: values["str_musicid"] ?: values["uin"] ?: values["wxuin"]).orEmpty().replace(Regex("^[oO]?0*"), "")
            val key = values["musickey"] ?: values["qm_keyst"] ?: values["qqmusic_key"] ?: values["music_key"]
            require(uid.matches(Regex("[1-9][0-9]{0,29}")) && !key.isNullOrBlank() && key.none { it == ';' || it.code < 33 })
            var hash = 5381
            key.forEach { hash = hash * 33 + it.code }
            val gtk = (hash and Int.MAX_VALUE).toString()
            comm.put("uin", uid).put("g_tk", gtk).put("g_tk_new_20200303", gtk)
            authHeaders["Cookie"] = "uin=$uid; qqmusic_uin=$uid; qm_keyst=$key; qqmusic_key=$key"
        }
        val req0 = JSONObject()
            .put("module", module)
            .put("method", method)
            .put("param", param)
        val envelope = JSONObject()
            .put("comm", comm)
            .put("req_0", req0)
        val bodyStr = envelope.toString()
        val url = if (signed) {
            val sign = QqNativeCrypto.zzcSign(bodyStr)
            "$SIGNED_CGI?_=${System.currentTimeMillis()}&sign=$sign"
        } else {
            UNSIGNED_CGI
        }
        val ua = if (platform == Platform.ANDROID) ANDROID_UA else WEB_UA
        val root = postJson(url, bodyStr, mapOf("User-Agent" to ua) + authHeaders, personalCookie.isNotBlank())
        val topCode = root.optInt("code", -1)
        if (topCode != 0) throw mapCodeError("QQ 请求失败 ($topCode)", topCode)
        val sub = root.optJSONObject("req_0") ?: throw NativeSourceException("QQ 响应缺少 req_0")
        val subCode = sub.optInt("code", -1)
        if (subCode != 0) throw mapCodeError("QQ 接口失败 ($subCode)", subCode)
        sub.optJSONObject("data") ?: JSONObject()
    }

    private fun buildWebComm(): JSONObject = JSONObject()
        .put("ct", "24")
        .put("cv", "4747474")
        .put("platform", "yqq.json")
        .put("chid", "0")
        .put("uin", "0")
        .put("g_tk", "5381")
        .put("g_tk_new_20200303", "5381")
        .put("format", "json")
        .put("inCharset", "utf-8")
        .put("outCharset", "utf-8")
        .put("notice", "0")
        .put("need_new_code", "1")

    private suspend fun buildAndroidComm(): JSONObject {
        val id = store.getOrCreateIdentity()
        val qimei = ensureQimei(id)
        val sess = ensureSession(id, qimei.q36)
        val ts = System.currentTimeMillis() / 1000L
        return JSONObject()
            .put("ct", "11")
            .put("cv", "20090008")
            .put("v", "20090008")
            .put("chid", "10003505")
            .put("tmeAppID", "qqmusic")
            .put("QIMEI36", qimei.q36)
            .put("traceid", "10002_${id.guid}_$ts")
            .put("OpenUDID", id.guid)
            .put("udid", id.guid)
            .put("OpenUDID2", id.guid2)
            .put("aid", id.androidId)
            .put("uid", sess.uid)
            .put("sid", sess.sid)
            .put("os_ver", "15")
            .put("phonetype", "V2408A")
    }

    private suspend fun ensureQimei(id: QqDeviceSessionStore.Identity): QqDeviceSessionStore.Qimei {
        store.getValidQimei()?.let { return it }
        return qimeiMutex.withLock {
            store.getValidQimei()?.let { return@withLock it }
            val ts = System.currentTimeMillis() / 1000L
            val cryptKey = QqNativeCrypto.randomHex(16)
            val nonce = QqNativeCrypto.randomHex(16)
            val digest = QqNativeCrypto.md5Hex(id.androidId)
            val ip = "192.168.${digest.substring(0, 2).toInt(16)}.${digest.substring(2, 4).toInt(16) % 253 + 2}"
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val uptimes = fmt.format(Date(System.currentTimeMillis() - 3600_000L))
            val reserved = JSONObject()
                .put("harmony", "0")
                .put("clone", "0")
                .put("containe", "")
                .put("oz", QqNativeCrypto.calcDeviceToken(id.androidId))
                .put("oo", QqNativeCrypto.calcDeviceToken("V2408A"))
                .put("kelong", "0")
                .put("ip", ip)
                .put("uptimes", uptimes)
                .put("multiUser", "0")
                .put("bod", "sun")
                .put("brd", "vivo")
                .put("dv", "PD2408")
                .put("firstLevel", "35")
                .put("manufact", "vivo")
                .put("name", "PD2408")
                .put("host", "build")
                .put("kernel", "Linux 6.6")
                .put("pre", "0")
                .put("av", "20.9.0.8")
                .put("ch", "")
            val payload = JSONObject()
                .put("androidId", id.androidId)
                .put("platformId", 1)
                .put("appKey", QqNativeCrypto.QIMEI_APP_KEY)
                .put("appVersion", "20.9.0.8")
                .put("beaconIdSrc", "k1:2026-12-01123456.123456789;k3:0000000000000000;k4:${id.androidId};")
                .put("brand", "vivo")
                .put("channelId", "10003505")
                .put("cid", "")
                .put("imei", "419345377157700")
                .put("imsi", "")
                .put("mac", "")
                .put("model", "V2408A")
                .put("networkType", "wifi")
                .put("oaid", "")
                .put("osVersion", "Android 15,level 35")
                .put("qimei", "")
                .put("qimei36", "")
                .put("sdkVersion", "1.2.13.6")
                .put("targetSdkVersion", "30")
                .put("audit", "")
                .put("userId", "{}")
                .put("packageId", "com.tencent.qqmusic")
                .put("deviceType", "Phone")
                .put("sdkName", "")
                .put("reserved", reserved.toString())
            val keyEnc = QqNativeCrypto.rsaEncryptQimei(cryptKey.toByteArray(Charsets.UTF_8))
            val keyBytes = cryptKey.toByteArray(Charsets.UTF_8)
            val paramsEnc = QqNativeCrypto.aesCbcBase64(payload.toString().toByteArray(Charsets.UTF_8), keyBytes, keyBytes)
            val sign = QqNativeCrypto.md5Hex(
                keyEnc + paramsEnc + (ts * 1000L).toString() + nonce + QqNativeCrypto.QIMEI_SECRET + QqNativeCrypto.QIMEI_EXTRA
            )
            val reqBody = JSONObject()
                .put("app", 0)
                .put("os", 1)
                .put(
                    "qimeiParams",
                    JSONObject()
                        .put("key", keyEnc)
                        .put("params", paramsEnc)
                        .put("time", ts.toString())
                        .put("nonce", nonce)
                        .put("sign", sign)
                        .put("extra", QqNativeCrypto.QIMEI_EXTRA),
                )
            val resp = postJson(
                QIMEI_URL,
                reqBody.toString(),
                mapOf(
                    "method" to "GetQimei",
                    "service" to "trpc.tme_datasvr.qimeiproxy.QimeiProxy",
                    "appid" to "qimei_qq_android",
                    "sign" to QqNativeCrypto.md5Hex(QqNativeCrypto.QIMEI_SIGN_KEY + ts.toString()),
                    "User-Agent" to "QQMusic",
                    "timestamp" to ts.toString(),
                ),
            )
            val inner = JSONObject(resp.optString("data", "{}")).optJSONObject("data")
                ?: throw NativeSourceException("QQ QIMEI 获取失败")
            val q16 = inner.optString("q16")
            val q36 = inner.optString("q36")
            if (q36.isBlank()) throw NativeSourceException("QQ QIMEI 缺少 q36")
            store.saveQimei(q16, q36, ts)
            QqDeviceSessionStore.Qimei(q16, q36, ts)
        }
    }

    private suspend fun ensureSession(
        id: QqDeviceSessionStore.Identity,
        q36: String,
    ): QqDeviceSessionStore.AndroidSession {
        store.getValidSession()?.let { return it }
        return sessionMutex.withLock {
            store.getValidSession()?.let { return@withLock it }
            val ts = System.currentTimeMillis() / 1000L
            val comm = JSONObject()
                .put("ct", "11")
                .put("cv", "20090008")
                .put("v", "20090008")
                .put("chid", "10003505")
                .put("tmeAppID", "qqmusic")
                .put("QIMEI36", q36)
                .put("traceid", "10002_${id.guid}_$ts")
                .put("OpenUDID", id.guid)
                .put("udid", id.guid)
                .put("OpenUDID2", id.guid2)
                .put("aid", id.androidId)
                .put("os_ver", "15")
                .put("phonetype", "V2408A")
            val envelope = JSONObject()
                .put("comm", comm)
                .put(
                    "req_0",
                    JSONObject()
                        .put("module", "music.getSession.session")
                        .put("method", "GetSession")
                        .put("param", JSONObject().put("uid", "").put("vkey", 0).put("caller", 2)),
                )
            val root = postJson(UNSIGNED_CGI, envelope.toString(), mapOf("User-Agent" to ANDROID_UA))
            val sess = root.optJSONObject("req_0")?.optJSONObject("data")?.optJSONObject("session")
                ?: throw NativeSourceException("QQ 会话初始化失败")
            val uid = sess.opt("uid")?.toString().orEmpty()
            val sid = sess.optString("sid")
            if (uid.isBlank() || sid.isBlank()) throw NativeSourceException("QQ 会话信息为空")
            store.saveSession(uid, sid, ts)
            QqDeviceSessionStore.AndroidSession(uid, sid, ts)
        }
    }

    private fun postJson(url: String, jsonBody: String, headers: Map<String, String>, privateRead: Boolean = false): JSONObject {
        val req = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA))
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        try {
            (if (privateRead) privateReadHttp else http).newCall(if (privateRead) req else req.withDiagnosticTrace()).execute().use { resp ->
                if (!resp.isSuccessful) throw NativeSourceException("QQ 请求失败 (${resp.code})", resp.code)
                val body = resp.body ?: throw NativeSourceException("QQ 响应为空")
                val source = body.source()
                if (source.request(8L * 1024 * 1024 + 1)) throw NativeSourceException("QQ 响应过大")
                return JSONObject(source.readByteArray().toString(Charsets.UTF_8))
            }
        } catch (e: NativeSourceException) {
            throw e
        } catch (_: IOException) {
            throw NativeSourceException("QQ 网络请求失败", 502)
        } catch (e: Exception) {
            throw NativeSourceException(e.message ?: "QQ 响应无效")
        }
    }

    private fun mapCodeError(message: String, code: Int): NativeSourceException {
        val httpStatus = when (code) {
            2001 -> 429
            1000, 104400, 104401 -> 401
            2000 -> 403
            40000 -> 400
            else -> null
        }
        return NativeSourceException(message, httpStatus)
    }

    private companion object {
        const val UNSIGNED_CGI = "https://u.y.qq.com/cgi-bin/musicu.fcg"
        const val SIGNED_CGI = "https://u.y.qq.com/cgi-bin/musics.fcg"
        const val QIMEI_URL = "https://api.tencentmusic.com/tme/trpc/proxy"
        const val ANDROID_UA = "QQMusic 20090008(android 15)"
        const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
