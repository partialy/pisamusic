package cn.partialy.pm.network.comment

import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.CommentWriteAction
import cn.partialy.pm.network.nativeapi.NativeCommentResult
import kotlinx.coroutines.CancellationException
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.qq.isValidQqSongMid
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
    val ownedByMe: Boolean? = null,
)

internal fun SongComment.isByThreadOwner(parent: SongComment): Boolean = authorId != null && authorId == parent.authorId

internal fun SongComment.isReplyToThreadOwner(parent: SongComment): Boolean =
    replyToCommentId == parent.id || (replyToAuthorId != null && replyToAuthorId == parent.authorId)

data class CommentPage(
    val items: List<SongComment>,
    val total: Long,
    val hasMore: Boolean,
    val cursor: String? = null,
    val resourceId: String? = null,
    val accountRevision: String? = null,
    val canSend: Boolean = false,
)

class CommentIdentityUnavailable : IllegalStateException()

class SongCommentRepository @Inject internal constructor(
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
    private val accounts: CommentAccountResolver,
    private val evidence: CommentEvidence,
    private val writes: CommentWriteCoordinator,
) {
    suspend fun resolveId(song: CommentSong): String {
        if (song.source == SongType.WY) return song.id.takeIf(::isValidId) ?: throw CommentIdentityUnavailable()
        if (song.source == SongType.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAY)) { "QQ 音乐暂不可用" }
            song.qqSongId?.takeIf(::isValidId)?.let { return it }
            song.id.takeIf(::isValidId)?.let { return it }
            val mid = sequenceOf(song.qqSongMid, song.id).filterNotNull().firstOrNull(::isValidQqSongMid)
                ?: throw CommentIdentityUnavailable()
            val detail = qqNative.querySongDetail(mid) ?: throw CommentIdentityUnavailable()
            return detail.id?.takeIf { it > 0 }?.toString()?.takeIf(::isValidId)
                ?: throw CommentIdentityUnavailable()
        }
        song.mixSongId?.takeIf(::isValidId)?.let { return it }
        val hash = song.id.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) } ?: throw CommentIdentityUnavailable()
        val keywords = listOf(song.artist, song.title).filter(String::isNotBlank).joinToString(" ").take(240)
        if (keywords.isNotBlank()) {
            val lists = native.searchKg(keywords, 1, 20, "fixed").lists
            val matches = lists.filter { row ->
                listOf(row.fileHash, row.hqFileHash, row.sqFileHash, row.resFileHash, row.superFileHash)
                    .any { it.equals(hash, ignoreCase = true) }
            }.mapNotNull { it.mixSongId?.takeIf(::isValidId) }.distinct()
            matches.singleOrNull()?.let { return it }
        }
        return native.exactKgHash(song.source, hash, "comments", fresh = false, guard = {})
            .kgMixSongId?.takeIf(::isValidId) ?: throw CommentIdentityUnavailable()
    }

    suspend fun read(
        source: SongType,
        id: String,
        sort: CommentSort,
        page: Int,
        cursor: String?,
        parent: SongComment? = null,
    ): CommentPage {
        // Authenticated WY responses must never enter the public cache.
        require(source in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ))
        if (source == SongType.QQ) check(MusicSourceRuntime.can(source, MusicCapability.PLAY)) { "QQ 音乐暂不可用" }
        val ticket = configManager.musicApiRouteTicket()
        val canonicalSource = source.toCanonicalSource()
        val decision = MusicApiRoutePolicy.decide(ticket, canonicalSource, MusicApiOperation.COMMENTS, directOnly = true)
        logMusicApiRoute(ticket, canonicalSource, MusicApiOperation.COMMENTS, decision.route, protocolSource = decision.protocolSource)
        val session = accounts.capture(source)
        val epoch = evidence.epoch(source, id)
        val cookie = session?.cookie.orEmpty()
        val loader: suspend () -> CommentPage = loader@{
            val ownerId = if (session != null && source == SongType.WY) {
                try { native.wyCommentAccountId(cookie) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            } else session?.userId?.takeIf(::isValidId)
            val result = readLive(source, id, sort, page, cursor, parent, cookie, ownerId)
            configManager.requireMusicApiRouteCurrent(ticket)
            check(evidence.epoch(source, id) == epoch) { "评论已更新，请刷新" }
            if (session != null) {
                check(accounts.isCurrent(session)) { "评论账号已变化，请刷新" }
                if (source == SongType.WY && ownerId == null) return@loader result
                check(evidence.record(session, id, parent, result, epoch)) { "评论已更新，请刷新" }
                result.copy(accountRevision = session.revision, canSend = evidence.rootResource(session, id) != null)
            } else result
        }
        if (session != null || !MusicSourceRuntime.can(source, MusicCapability.PLAY) ||
            (source == SongType.WY && sort == CommentSort.RECOMMEND)) return loader().also { configManager.requireMusicApiRouteCurrent(ticket) }
        val namespace = "${configManager.isLocalMode()}|${decision.cacheNamespace}"
        val cacheVersion = when {
            source == SongType.QQ -> 7
            source == SongType.WY && parent == null -> 6
            else -> 5
        }
        val cached = requestCache.load<CommentPage>(
            if (parent == null) PublicCacheOperation.COMMENTS else PublicCacheOperation.COMMENT_REPLIES,
            namespace, listOf(id, sort.name, page, cursor, parent?.id, parent?.specialId, cacheVersion, epoch),
            { result -> result.items.isNotEmpty() && result.items.all { item ->
                item.audioUrl.isNullOrBlank() && item.images.isNullOrEmpty() && !item.avatar.contains('?')
            } },
        ) { loader() }
        check(evidence.epoch(source, id) == epoch) { "评论已更新，请刷新" }
        check(accounts.capture(source) == null) { "评论账号已变化，请刷新" }
        configManager.requireMusicApiRouteCurrent(ticket)
        return cached
    }

    internal fun hasCommentAccount(source: SongType): Boolean = accounts.capture(source) != null

    internal suspend fun write(source: SongType, songId: String, revision: String, action: CommentWriteAction,
        rootId: String?, commentId: String?, content: String?): NativeCommentResult {
        val session = accounts.capture(source) ?: return NativeCommentResult("AUTH_REQUIRED")
        if (revision != session.revision) return NativeCommentResult("ACCOUNT_CHANGED")
        return writes.write(session, songId, action, rootId, commentId, content)
    }

    private suspend fun readLive(
        source: SongType, id: String, sort: CommentSort, page: Int, cursor: String?, parent: SongComment?, cookie: String, ownerId: String?,
    ): CommentPage {
        if (source == SongType.QQ) {
            require(sort == CommentSort.HOT || sort == CommentSort.LATEST)
            val data = qqNative.listComments(id, sort == CommentSort.HOT, page, PAGE_SIZE, cursor, parent?.id, cookie)
            return mapQqNativeCommentPage(data, cursor, isReply = parent != null, authenticated = cookie.isNotBlank())
        }
        if (source == SongType.KG || source == SongType.KGL) {
            val response = native.kgComments(id, page, PAGE_SIZE, parent?.specialId, parent?.id, cookie, source == SongType.KGL)
            check(response.string("status") == "1" && response.string("err_code") == "0")
            val total = response.number(if (parent == null) "count" else "comments_num")
            val items = response.objects("list").mapNotNull { mapKgWyComment(it, true, parent == null, ownerId, cookie.isNotBlank()) }
            val maxPage = response.number("maxPage")
            val hasMore = if (maxPage > 0) page < maxPage else page.toLong() * PAGE_SIZE < total
            val resourceIds = (listOf(response.string("childrenid")) + items.map { it.specialId }).filter(::isValidId).distinct()
            return CommentPage(items, total, items.isNotEmpty() && hasMore, resourceId = resourceIds.singleOrNull())
        }
        val response = native.wyComments(id, sort.upstream, page, PAGE_SIZE, cursor, cookie, parent?.id)
        check(response.string("code") == "200")
        val data = checkNotNull(response.obj("data"))
        return mapWyCommentPage(data, sort, cursor, isReply = parent != null, ownerId = ownerId, authenticated = cookie.isNotBlank())
    }

    private companion object { const val PAGE_SIZE = 20 }
}

internal fun mapWyCommentPage(
    data: JsonObject,
    sort: CommentSort,
    cursor: String?,
    isReply: Boolean,
    ownerId: String? = null,
    authenticated: Boolean = false,
): CommentPage {
    val comments = data.objects("comments")
    val items = comments.mapNotNull { mapKgWyComment(it, false, !isReply, ownerId, authenticated) }
    val nextCursor = when {
        isReply -> data.string("time").takeIf(::isValidId)
        sort == CommentSort.LATEST -> data.string("cursor").takeIf(::isValidId)
            ?: comments.lastOrNull()?.string("time")?.takeIf(::isValidId)
        else -> null
    }
    val needsCursor = isReply || sort == CommentSort.LATEST
    val hasMore = items.isNotEmpty() && data.bool("hasMore") == true &&
        (!needsCursor || nextCursor != null && nextCursor != cursor)
    return CommentPage(items, data.number("totalCount"), hasMore, nextCursor)
}

private val commentNumericId = Regex("[1-9][0-9]{0,18}")
internal fun isValidId(value: String): Boolean = commentNumericId.matches(value)

internal fun JsonObject.string(key: String): String = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
internal fun JsonObject.bool(key: String): Boolean? = when (string(key)) { "1", "true" -> true; "0", "false" -> false; else -> null }
internal fun JsonObject.number(key: String): Long = string(key).toLongOrNull()?.coerceAtLeast(0) ?: 0
internal fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.objects(key: String): List<JsonObject> =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
        element.takeIf { it.isJsonObject }?.asJsonObject
    }.orEmpty()

internal fun mapKgWyComment(row: JsonObject, isKg: Boolean, main: Boolean, ownerId: String? = null, authenticated: Boolean = false): SongComment? {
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
    val authorId = (if (isKg) row.string("user_id") else user?.string("userId"))?.takeIf(::isValidId)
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
        authorId = authorId,
        ownedByMe = if (authenticated && ownerId != null && authorId != null) ownerId == authorId else null,
        replyToAuthorId = (if (isKg && !main) row.string("puser_id") else targetUser?.string("userId"))?.takeIf(::isValidId),
        replyToCommentId = targetCommentId.takeIf(::isValidId),
    )
}
