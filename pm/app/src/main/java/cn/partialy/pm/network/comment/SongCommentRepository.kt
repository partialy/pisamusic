package cn.partialy.pm.network.comment

import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.CookieSessionHttp
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.isValidQqSongMid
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
    val qqSongId: String? = null,
    val qqSongMid: String? = null,
    val qqSongType: Int? = null,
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
    val authorId: String? = null,
    val replyToAuthorId: String? = null,
    val replyToCommentId: String? = null,
)

internal fun SongComment.isByThreadOwner(parent: SongComment): Boolean = authorId != null && authorId == parent.authorId

internal fun SongComment.isReplyToThreadOwner(parent: SongComment): Boolean =
    replyToCommentId == parent.id || (replyToAuthorId != null && replyToAuthorId == parent.authorId)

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
    private val qq: QqApiService,
    private val configManager: ConfigManager,
    private val cookieManager: MusicCookieManager,
    private val requestCache: RequestCacheManager,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
) {
    private val wyHttp = CookieSessionHttp(MusicCookieManager.SOURCE_WY, cookieManager)
    suspend fun resolveId(song: CommentSong): String {
        if (song.source == SongType.WY) return song.id.takeIf(::isValidId) ?: throw CommentIdentityUnavailable()
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, song.source.toCanonicalSource(), MusicApiOperation.COMMENTS)
        if (song.source == SongType.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAY)) { "QQ 音乐暂不可用" }
            song.qqSongId?.takeIf(::isValidId)?.let { return it }
            song.id.takeIf(::isValidId)?.let { return it }
            val mid = sequenceOf(song.qqSongMid, song.id).filterNotNull().firstOrNull(::isValidQqSongMid)
                ?: throw CommentIdentityUnavailable()
            if (decision.route == MusicApiRoute.DIRECT) {
                val detail = qqNative.querySongDetail(mid) ?: throw CommentIdentityUnavailable()
                return detail.id?.takeIf { it > 0 }?.toString()?.takeIf(::isValidId)
                    ?: throw CommentIdentityUnavailable()
            }
            val tracks = qq.querySong(configManager.getRuntimeBootstrapState(), mid, song.qqSongType)
                .checkedData("QQ 单曲查询响应无效").tracks.orEmpty()
            return tracks.filter { it.mid == mid }.mapNotNull { it.id?.takeIf { id -> id > 0 }?.toString() }
                .distinct().singleOrNull() ?: throw CommentIdentityUnavailable()
        }
        song.mixSongId?.takeIf(::isValidId)?.let { return it }
        val hash = song.id.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) } ?: throw CommentIdentityUnavailable()
        val keywords = listOf(song.artist, song.title).filter(String::isNotBlank).joinToString(" ").take(240)
        if (keywords.isBlank()) throw CommentIdentityUnavailable()
        if (decision.route == MusicApiRoute.DIRECT) {
            val lists = native.searchKg(keywords, 1, 20, "fixed").lists
            val matches = lists.filter { row ->
                listOf(row.fileHash, row.hqFileHash, row.sqFileHash, row.superFileHash)
                    .any { it.equals(hash, ignoreCase = true) }
            }.mapNotNull { it.mixSongId?.takeIf(::isValidId) }.distinct()
            return matches.singleOrNull() ?: throw CommentIdentityUnavailable()
        }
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
        if (source == SongType.QQ) check(MusicSourceRuntime.can(source, MusicCapability.PLAY)) { "QQ 音乐暂不可用" }
        val ticket = configManager.musicApiRouteTicket()
        val canonicalSource = source.toCanonicalSource()
        val decision = MusicApiRoutePolicy.decide(ticket, canonicalSource, MusicApiOperation.COMMENTS)
        logMusicApiRoute(ticket, canonicalSource, MusicApiOperation.COMMENTS, decision.route, protocolSource = decision.protocolSource)
        if (source !in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ) ||
            !MusicSourceRuntime.can(source, MusicCapability.PLAY) ||
            (source == SongType.WY && parent == null && sort == CommentSort.RECOMMEND)) {
            return readLive(source, decision.route, id, sort, page, cursor, parent).also {
                configManager.requireMusicApiRouteCurrent(ticket)
            }
        }
        val namespace = "${configManager.isLocalMode()}|${decision.cacheNamespace}"
        return requestCache.load<CommentPage>(
            if (parent == null) PublicCacheOperation.COMMENTS else PublicCacheOperation.COMMENT_REPLIES,
            namespace, listOf(id, sort.name, page, cursor, parent?.id, parent?.specialId, if (source == SongType.QQ) 4 else 3),
            { result -> result.items.isNotEmpty() && result.items.all { item ->
                item.audioUrl.isNullOrBlank() && item.images.isNullOrEmpty() && !item.avatar.contains('?')
            } },
        ) {
            readLive(source, decision.route, id, sort, page, cursor, parent).also {
                configManager.requireMusicApiRouteCurrent(ticket)
            }
        }.also { configManager.requireMusicApiRouteCurrent(ticket) }
    }

    private suspend fun readLive(
        source: SongType, route: MusicApiRoute, id: String, sort: CommentSort, page: Int, cursor: String?, parent: SongComment?,
    ): CommentPage {
        if (source == SongType.QQ) {
            require(sort == CommentSort.HOT || sort == CommentSort.LATEST)
            if (route == MusicApiRoute.DIRECT) {
                val data = qqNative.listComments(id, sort == CommentSort.HOT, page, PAGE_SIZE, cursor, parent?.id)
                return mapQqNativeCommentPage(data, cursor, isReply = parent != null)
            }
            val runtime = configManager.getRuntimeBootstrapState()
            val result = if (parent == null) {
                qq.songComments(runtime, id, if (sort == CommentSort.HOT) "hot" else "new", page, PAGE_SIZE, cursor)
            } else {
                qq.songCommentReplies(runtime, id, parent.id, page, PAGE_SIZE, cursor)
            }
            return mapQqCommentPage(result.checkedData("QQ 评论获取失败"), cursor, isReply = parent != null)
        }
        if (source == SongType.KG || source == SongType.KGL) {
            val response = if (route == MusicApiRoute.DIRECT) {
                native.kgComments(id, page, PAGE_SIZE, parent?.specialId, parent?.id)
            } else if (parent == null) {
                kg.songComments(id, page, PAGE_SIZE)
            } else {
                kg.songCommentReplies(id, parent.specialId, parent.id, page, PAGE_SIZE)
            }
            check(response.string("status") == "1" && response.string("err_code") == "0")
            val total = response.number(if (parent == null) "count" else "comments_num")
            val items = response.objects("list").mapNotNull { mapKgWyComment(it, true, parent == null) }
            val maxPage = response.number("maxPage")
            val hasMore = if (maxPage > 0) page < maxPage else page.toLong() * PAGE_SIZE < total
            return CommentPage(items, total, items.isNotEmpty() && hasMore)
        }
        val response = if (route == MusicApiRoute.DIRECT) {
            val cookieState = cookieManager.getCookie(MusicCookieManager.SOURCE_WY)
            val cookie = if (cookieState.exist) cookieState.cookie else ""
            native.wyComments(id, sort.upstream, page, PAGE_SIZE, cursor, cookie, parent?.id)
        } else if (parent == null) withContext(Dispatchers.IO) {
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
        val items = data.objects("comments").mapNotNull { mapKgWyComment(it, false, parent == null) }
        val nextCursor = data.string(if (parent == null) "cursor" else "time").takeIf(::isValidId)
        val needsCursor = parent != null || sort == CommentSort.LATEST
        return CommentPage(
            items, data.number("totalCount"),
            items.isNotEmpty() && data.string("hasMore") == "true" && (!needsCursor || nextCursor != null && nextCursor != cursor),
            nextCursor.takeIf { needsCursor },
        )
    }

    private companion object { const val PAGE_SIZE = 20 }
}

private val commentNumericId = Regex("[1-9][0-9]{0,18}")
internal fun isValidId(value: String): Boolean = commentNumericId.matches(value)

internal fun JsonObject.string(key: String): String = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
internal fun JsonObject.number(key: String): Long = string(key).toLongOrNull()?.coerceAtLeast(0) ?: 0
internal fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.objects(key: String): List<JsonObject> =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
        element.takeIf { it.isJsonObject }?.asJsonObject
    }.orEmpty()

internal fun mapKgWyComment(row: JsonObject, isKg: Boolean, main: Boolean): SongComment? {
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
    val target = if (!isKg && !main) row.objects("beReplied").firstOrNull() else null
    val targetUser = target?.obj("user")
    val targetCommentId = if (isKg && !main) row.string("pid").let { if (it == "0") row.string("tid") else it }
        else target?.string("beRepliedCommentId").orEmpty()
    return SongComment(
        id = id,
        author = if (isKg) row.string("user_name") else user?.string("nickname").orEmpty(),
        avatar = if (isKg) row.string("user_pic") else user?.string("avatarUrl").orEmpty(),
        content = row.string("content"),
        time = if (isKg) row.string("addtime").ifBlank { (seconds * 1000).toString() } else row.string("time"),
        likes = if (isKg) row.obj("like")?.number("count") ?: 0 else row.number("likedCount"),
        replyCount = if (isKg) row.number("reply_num") else row.obj("showFloorComment")?.number("replyCount") ?: 0,
        specialId = row.string("special_child_id"),
        replyTo = targetUser?.string("nickname")?.takeIf { it.isNotBlank() },
        images = images, audioUrl = audioUrl, durationMs = duration,
        transcript = voiceExt?.takeIf { it.string("asrFinished") == "true" }?.string("asrText")?.takeIf { it.isNotBlank() },
        authorId = (if (isKg) row.string("user_id") else user?.string("userId"))?.takeIf(::isValidId),
        replyToAuthorId = (if (isKg && !main) row.string("puser_id") else targetUser?.string("userId"))?.takeIf(::isValidId),
        replyToCommentId = targetCommentId.takeIf(::isValidId),
    )
}
