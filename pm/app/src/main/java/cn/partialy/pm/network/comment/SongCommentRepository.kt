package cn.partialy.pm.network.comment

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.CookieSessionHttp
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.MusicCookieManager
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.wy.WyApiService
import com.google.gson.JsonObject
import javax.inject.Inject

data class CommentSong(
    val source: SongType,
    val id: String,
    val mixSongId: String?,
    val title: String,
    val artist: String,
    val cover: String,
)

enum class CommentSort(val upstream: Int) { RECOMMEND(1), HOT(2), LATEST(3) }

data class CommentImage(val url: String, val width: Int? = null, val height: Int? = null)

data class SongComment(
    val id: String,
    val author: String,
    val avatar: String,
    val content: String,
    val time: String,
    val likes: Long,
    val replyCount: Long,
    val specialId: String,
    val replyTo: String? = null,
    val images: List<CommentImage>? = null,
    val audioUrl: String? = null,
    val durationMs: Long? = null,
    val transcript: String? = null,
)

data class CommentPage(
    val items: List<SongComment>,
    val total: Long,
    val hasMore: Boolean,
    val cursor: String? = null,
)

class CommentIdentityUnavailable : IllegalStateException()

class SongCommentRepository @Inject constructor(
    private val kg: KgApiService,
    private val wy: WyApiService,
    private val configManager: ConfigManager,
    cookieManager: MusicCookieManager,
    private val requestCache: RequestCacheManager,
) {
    private val wyHttp = CookieSessionHttp(MusicCookieManager.SOURCE_WY, cookieManager)
    suspend fun resolveId(song: CommentSong): String {
        if (song.source == SongType.WY) return song.id.takeIf(::isValidId) ?: throw CommentIdentityUnavailable()
        song.mixSongId?.takeIf(::isValidId)?.let { return it }
        val hash = song.id.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) } ?: throw CommentIdentityUnavailable()
        val keywords = listOf(song.artist, song.title).filter(String::isNotBlank).joinToString(" ").take(240)
        if (keywords.isBlank()) throw CommentIdentityUnavailable()
        val result = kg.searchForCommentId(keywords, 20)
        check(result.string("status") == "1")
        val matches = result.obj("data")?.objects("lists").orEmpty()
            .filter { row -> listOf("FileHash", "HQFileHash", "SQFileHash", "SuperFileHash")
                .any { row.string(it).equals(hash, ignoreCase = true) } }
            .map { it.string("MixSongID") }.filter(::isValidId).distinct()
        return matches.singleOrNull() ?: throw CommentIdentityUnavailable()
    }

    suspend fun read(
        source: SongType,
        id: String,
        sort: CommentSort,
        page: Int,
        cursor: String?,
        parent: SongComment? = null,
    ): CommentPage {
        // Personalized WY main recommendations retain their original live request path.
        if (source !in setOf(SongType.KG, SongType.WY) ||
            !MusicSourceRuntime.can(source, MusicCapability.PLAY) ||
            (source == SongType.WY && parent == null && sort == CommentSort.RECOMMEND)) {
            return readLive(source, id, sort, page, cursor, parent)
        }
        val endpoints = configManager.getRuntimeBootstrapState().endpoints
        val namespace = configManager.isLocalMode().toString() + "|" +
            (if (source == SongType.KG) "kg|" + endpoints.kgBaseUrl else "wy|" + endpoints.wyBaseUrl)
        return requestCache.load<CommentPage>(
            if (parent == null) PublicCacheOperation.COMMENTS else PublicCacheOperation.COMMENT_REPLIES,
            namespace, listOf(id, sort.name, page, cursor, parent?.id, parent?.specialId),
            { result -> result.items.isNotEmpty() && result.items.all { it.audioUrl.isNullOrBlank() && it.images.isNullOrEmpty() && !it.avatar.contains('?') } },
        ) { readLive(source, id, sort, page, cursor, parent) }
    }

    private suspend fun readLive(
        source: SongType, id: String, sort: CommentSort, page: Int, cursor: String?, parent: SongComment?,
    ): CommentPage {
        if (source == SongType.KG) {
            val response = if (parent == null) kg.songComments(id, page, PAGE_SIZE)
                else kg.songCommentReplies(id, parent.specialId, parent.id, page, PAGE_SIZE)
            check(response.string("status") == "1" && response.string("err_code") == "0")
            val total = response.number(if (parent == null) "count" else "comments_num")
            val items = response.objects("list").mapNotNull { mapComment(it, true, parent == null) }
            val maxPage = response.number("maxPage")
            val hasMore = if (maxPage > 0) page < maxPage else page.toLong() * PAGE_SIZE < total
            return CommentPage(items, total, items.isNotEmpty() && hasMore)
        }
        val response = if (parent == null) withContext(Dispatchers.IO) {
            val result = wyHttp.getBlocking(
                configManager.wyApiTarget("comment/new"),
                mapOf("id" to id, "type" to "0", "sortType" to sort.upstream.toString(),
                    "pageNo" to page.toString(), "pageSize" to PAGE_SIZE.toString(), "cursor" to cursor),
                extraCookies = mapOf("os" to "android", "appver" to "9.6.22"),
            )
            check(result.isSuccessful) { "网易评论获取失败" }
            Gson().fromJson(result.body, JsonObject::class.java) ?: error("网易评论响应为空")
        }
            else wy.songCommentReplies(id, parent.id, PAGE_SIZE, cursor)
        check(response.string("code") == "200")
        val data = checkNotNull(response.obj("data"))
        val items = data.objects("comments").mapNotNull { mapComment(it, false, parent == null) }
        val nextCursor = data.string(if (parent == null) "cursor" else "time").takeIf(::isValidId)
        val needsCursor = parent != null || sort == CommentSort.LATEST
        return CommentPage(
            items, data.number("totalCount"),
            items.isNotEmpty() && data.string("hasMore") == "true" && (!needsCursor || nextCursor != null && nextCursor != cursor),
            nextCursor.takeIf { needsCursor },
        )
    }

    private fun mapComment(row: JsonObject, isKg: Boolean, main: Boolean): SongComment? {
        val id = row.string(if (isKg) "id" else "commentId").takeIf(::isValidId) ?: return null
        val user = row.obj("user")
        val seconds = row.number("addtimestamp")
        val images = if (main && isKg) row.objects("images").mapNotNull { image ->
            CommentMedia.normalize(image.string("url"), voice = false)?.let { url ->
                CommentImage(url, image.string("width").toIntOrNull()?.takeIf { it > 0 },
                    image.string("height").toIntOrNull()?.takeIf { it > 0 })
            }
        }.takeIf { it.isNotEmpty() } else null
        val resource = row.obj("contentResource")?.takeIf { main && !isKg && it.string("resourceType") == "1014" }
        val audioUrl = resource?.let { CommentMedia.normalize(it.string("url"), voice = true) }
        val voiceExt = row.obj("voiceExt").takeIf { resource != null }
        val duration = if (resource == null) null else row.string("voiceDurationMillSecond").toLongOrNull()?.takeIf { it > 0 }
            ?: resource.string("duration").toDoubleOrNull()?.let { it * 1000 }?.takeIf { it.isFinite() && it > 0 && it < Long.MAX_VALUE.toDouble() }?.toLong()
        val replyTo = if (!isKg && !main) {
            row.objects("beReplied").firstOrNull()?.obj("user")?.string("nickname")?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return SongComment(
            id = id,
            author = if (isKg) row.string("user_name") else user?.string("nickname").orEmpty(),
            avatar = if (isKg) row.string("user_pic") else user?.string("avatarUrl").orEmpty(),
            content = row.string("content"),
            time = if (isKg) row.string("addtime").ifBlank { (seconds * 1000).toString() } else row.string("time"),
            likes = if (isKg) row.obj("like")?.number("count") ?: 0 else row.number("likedCount"),
            replyCount = if (isKg) row.number("reply_num") else row.obj("showFloorComment")?.number("replyCount") ?: 0,
            specialId = row.string("special_child_id"),
            replyTo = replyTo,
            images = images, audioUrl = audioUrl, durationMs = duration,
            transcript = voiceExt?.takeIf { it.string("asrFinished") == "true" }?.string("asrText")?.takeIf { it.isNotBlank() },
        )
    }

    private fun JsonObject.string(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    private fun JsonObject.number(key: String): Long = string(key).toLongOrNull()?.coerceAtLeast(0) ?: 0

    private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
            element.takeIf { it.isJsonObject }?.asJsonObject
        }.orEmpty()

    private fun isValidId(value: String): Boolean = value.matches(Regex("[1-9][0-9]{0,18}"))

    private companion object { const val PAGE_SIZE = 20 }
}
