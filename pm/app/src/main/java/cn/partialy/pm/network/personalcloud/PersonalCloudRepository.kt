package cn.partialy.pm.network.personalcloud

import android.content.Context
import android.net.Uri
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.CookieSessionHttp
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.MusicSessionSnapshot
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.kg.DfidHolder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PersonalCloudRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieManager: MusicCookieManager,
    private val configManager: ConfigManager,
    dfidHolder: DfidHolder,
) {
    private val kgHttp = CookieSessionHttp(MusicCookieManager.SOURCE_KG, cookieManager, dfidHolder)
    private val wyHttp = CookieSessionHttp(MusicCookieManager.SOURCE_WY, cookieManager)

    fun isLoggedIn(platform: PersonalCloudPlatform): Boolean {
        val raw = cookieManager.getCookie(platform.sourceKey).cookie
        return ThirdPartyCookiePolicy.hasValidSessionCredentials(platform.sourceKey, raw)
    }

    fun sessionSnapshot(platform: PersonalCloudPlatform): MusicSessionSnapshot =
        cookieManager.snapshot(platform.sourceKey)

    suspend fun fetchPage(
        platform: PersonalCloudPlatform,
        page: Int,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        session: MusicSessionSnapshot? = null,
    ): Result<PersonalCloudPageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val activeSession = requireValidSession(platform, session)
            when (platform) {
                PersonalCloudPlatform.KG -> fetchKgPage(page, pageSize, activeSession)
                PersonalCloudPlatform.WY -> fetchWyPage(page, pageSize, activeSession)
            }
        }
    }

    suspend fun resolvePlayUrl(songInfo: SongInfo): Result<PersonalCloudPlayUrlResult> = withContext(Dispatchers.IO) {
        runCatching {
            val platform = songInfo.personalCloudPlatform
                ?: error("非个人云盘歌曲")
            val session = requireValidSession(platform, null)
            when (platform) {
                PersonalCloudPlatform.KG -> resolveKgPlayUrl(songInfo, session)
                PersonalCloudPlatform.WY -> resolveWyPlayUrl(songInfo, session)
            }
        }
    }

    suspend fun deleteTracks(
        platform: PersonalCloudPlatform,
        tracks: List<PersonalCloudTrack>,
        session: MusicSessionSnapshot? = null,
    ): Result<PersonalCloudDeleteResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (tracks.isEmpty()) return@runCatching PersonalCloudDeleteResult(emptySet(), 0)
            val activeSession = requireValidSession(platform, session)
            when (platform) {
                PersonalCloudPlatform.KG -> deleteKgTracks(tracks, activeSession)
                PersonalCloudPlatform.WY -> deleteWyTracks(tracks, activeSession)
            }
        }
    }

    suspend fun uploadFile(
        platform: PersonalCloudPlatform,
        uriString: String,
        fileName: String,
        ext: String,
        title: String,
        artist: String,
        durationSec: Int,
        sizeBytes: Long,
        listVer: Long?,
        session: MusicSessionSnapshot? = null,
        onProgress: (Int) -> Unit = {},
        onCancelHook: ((() -> Unit) -> Unit)? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val activeSession = requireValidSession(platform, session)
            when (platform) {
                PersonalCloudPlatform.KG -> uploadKgFile(
                    uriString = uriString,
                    fileName = fileName,
                    ext = ext,
                    title = title,
                    artist = artist,
                    durationSec = durationSec,
                    sizeBytes = sizeBytes,
                    listVer = listVer,
                    session = activeSession,
                    onProgress = onProgress,
                    onCancelHook = onCancelHook,
                )
                PersonalCloudPlatform.WY -> uploadWyFile(
                    uriString = uriString,
                    fileName = fileName,
                    ext = ext,
                    sizeBytes = sizeBytes,
                    session = activeSession,
                    onProgress = onProgress,
                    onCancelHook = onCancelHook,
                )
            }
        }
    }

    private fun requireValidSession(
        platform: PersonalCloudPlatform,
        session: MusicSessionSnapshot?,
    ): MusicSessionSnapshot {
        val snap = session ?: cookieManager.snapshot(platform.sourceKey)
        if (!ThirdPartyCookiePolicy.hasValidSessionCredentials(platform.sourceKey, snap.cookie)) {
            val name = if (platform == PersonalCloudPlatform.KG) "酷狗" else "网易云"
            throw PersonalCloudAuthExpiredException("${name}账号未登录或凭证无效")
        }
        return snap
    }

    private fun fetchKgPage(
        page: Int,
        pageSize: Int,
        session: MusicSessionSnapshot,
    ): PersonalCloudPageResult {
        val result = kgHttp.getBlocking(
            target = configManager.kgApiTarget("user/cloud"),
            params = ThirdPartyCookiePolicy.withTimestamp(
                mapOf(
                    "page" to page.toString(),
                    "pagesize" to pageSize.toString(),
                ),
            ),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        if (!result.isSuccessful) {
            if (result.code == 401 || result.code == 403) {
                throw PersonalCloudAuthExpiredException("酷狗登录状态已失效，请重新登录")
            }
            error("酷狗云盘请求失败 (${result.code})")
        }
        val root = JSONObject(result.body)
        val status = root.optInt("status", 0)
        val errorCode = root.optInt("error_code", -1)
        if (status != 1 || errorCode != 0) {
            if (errorCode == 20010 || errorCode == 20001 || errorCode == 30002 || status == 301) {
                throw PersonalCloudAuthExpiredException("酷狗登录状态已失效，请重新登录")
            }
            error(root.optString("error").ifBlank { "酷狗云盘加载失败 (code=$errorCode)" })
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val listCount = data.optInt("list_count", 0).coerceAtLeast(0)
        val usedBytes = data.optLong("used_size", 0L).coerceAtLeast(0L)
        val maxBytes = data.optLong("max_size", 0L).coerceAtLeast(0L)
        val listVer = data.optLong("list_ver", 0L).takeIf { it > 0L }

        // 兼容 data.list 为空字符串 "" 或 JSONArray
        val rawList = data.opt("list")
        val listArray = rawList as? JSONArray ?: JSONArray()
        val tracks = buildList(listArray.length()) {
            for (i in 0 until listArray.length()) {
                val item = listArray.optJSONObject(i) ?: continue
                parseKgTrack(item)?.let(::add)
            }
        }
        val loadedSoFar = (page - 1) * pageSize + tracks.size
        val hasMore = tracks.isNotEmpty() && loadedSoFar < listCount
        return PersonalCloudPageResult(
            tracks = tracks,
            capacity = PersonalCloudCapacity(
                totalSongs = listCount,
                usedBytes = usedBytes,
                maxBytes = maxBytes,
            ),
            hasMore = hasMore,
            listVer = listVer,
        )
    }

    private fun parseKgTrack(item: JSONObject): PersonalCloudTrack? {
        val hash = item.optString("hash").trim()
        val kvId = item.optString("kv_id").trim().takeIf { it.isNotEmpty() && it != "0" }
        val rawName = item.optString("name").trim()
        if (hash.isEmpty() && kvId == null) return null

        val artist = item.optString("author_name").trim().ifBlank { "未知歌手" }
        val displayTitle = PersonalCloudFormatters.cleanKgDisplayTitle(rawName, artist)
        val ext = item.optString("ext").trim().lowercase(Locale.ROOT)
        val audioId = item.optLong("audio_id", 0L).toString()
        val albumAudioId = item.optLong("album_audio_id", 0L).toString()
        val sizeBytes = item.optLong("size", 0L).coerceAtLeast(0L)
        val durationMs = PersonalCloudFormatters.normalizeKgDurationMs(item.optLong("timelen", 0L))
        val addTimeSec = item.optLong("add_time", 0L).coerceAtLeast(0L)
        val stableKey = kvId?.let { "kg:kv:$it" } ?: "kg:hash:${hash.lowercase(Locale.ROOT)}"
        val songId = hash.ifEmpty { kvId.orEmpty() }
        val albumInfo = item.optJSONObject("album_info")
        val authors = item.optJSONArray("authors")
        val coverUrl = PersonalCloudFormatters.resolveKgCover(
            albumInfo?.optString("sizable_cover"),
            (0 until (authors?.length() ?: 0)).asSequence().map { index ->
                authors?.optJSONObject(index)?.optString("sizable_avatar")
            },
        )
        val album = albumInfo?.optString("album_name")?.trim().orEmpty()
            .takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()

        val extra = buildMap {
            put(PersonalCloudMetadata.KEY_IS_PERSONAL_CLOUD, "1")
            put(PersonalCloudMetadata.KEY_PLATFORM, PersonalCloudPlatform.KG.sourceKey)
            if (hash.isNotEmpty()) put(PersonalCloudMetadata.KEY_KG_HASH, hash.lowercase(Locale.ROOT))
            if (rawName.isNotEmpty()) put(PersonalCloudMetadata.KEY_KG_NAME, rawName)
            put(PersonalCloudMetadata.KEY_KG_AUDIO_ID, audioId)
            put(PersonalCloudMetadata.KEY_KG_ALBUM_AUDIO_ID, albumAudioId)
            if (kvId != null) put(PersonalCloudMetadata.KEY_KG_KV_ID, kvId)
            if (ext.isNotEmpty()) put(PersonalCloudMetadata.KEY_KG_EXT, ext)
        }

        val song = SongInfo(
            id = songId,
            type = SongType.KG,
            name = displayTitle,
            artist = artist,
            coverUrl = coverUrl,
            album = album,
            duration = durationMs?.let { (it / 1000L).toInt() },
            playable = hash.isNotEmpty(),
            durationMs = durationMs,
            musicServiceExtra = extra,
        )
        return PersonalCloudTrack(
            platform = PersonalCloudPlatform.KG,
            stableKey = stableKey,
            song = song,
            audioGrade = PersonalCloudFormatters.inferGradeFromExtension(ext.ifEmpty { rawName }),
            fileSizeBytes = sizeBytes,
            addTimeMs = addTimeSec * 1000L,
            kgKvId = kvId,
            kgHash = hash.lowercase(Locale.ROOT).takeIf { it.isNotEmpty() },
            kgRawName = rawName,
            kgAudioId = audioId,
            kgAlbumAudioId = albumAudioId,
            kgExt = ext.takeIf { it.isNotEmpty() },
        )
    }

    private fun fetchWyPage(
        page: Int,
        pageSize: Int,
        session: MusicSessionSnapshot,
    ): PersonalCloudPageResult {
        val offset = ((page - 1).coerceAtLeast(0)) * pageSize
        val result = wyHttp.getBlocking(
            target = configManager.wyApiTarget("user/cloud"),
            params = ThirdPartyCookiePolicy.withTimestamp(
                mapOf(
                    "limit" to pageSize.toString(),
                    "offset" to offset.toString(),
                ),
            ),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        if (result.code == 301 || result.code == 401 || result.code == 403) {
            throw PersonalCloudAuthExpiredException("网易云登录状态已失效，请重新登录")
        }
        if (!result.isSuccessful) {
            error("网易云盘请求失败 (${result.code})")
        }
        val root = JSONObject(result.body)
        val code = root.optInt("code", -1)
        if (code == 301 || code == 401) {
            throw PersonalCloudAuthExpiredException("网易云登录状态已失效，请重新登录")
        }
        if (code != 200) {
            error(root.optString("msg").ifBlank { "网易云盘加载失败 (code=$code)" })
        }

        val count = root.optInt("count", 0).coerceAtLeast(0)
        val usedBytes = root.optLong("size", 0L).coerceAtLeast(0L)
        val maxBytes = root.optLong("maxSize", 0L).coerceAtLeast(0L)
        val hasMore = root.optBoolean("hasMore", false)
        val dataArray = root.optJSONArray("data") ?: JSONArray()
        val tracks = buildList(dataArray.length()) {
            for (i in 0 until dataArray.length()) {
                val item = dataArray.optJSONObject(i) ?: continue
                parseWyTrack(item)?.let(::add)
            }
        }
        return PersonalCloudPageResult(
            tracks = tracks,
            capacity = PersonalCloudCapacity(
                totalSongs = count,
                usedBytes = usedBytes,
                maxBytes = maxBytes,
            ),
            hasMore = hasMore && tracks.isNotEmpty(),
        )
    }

    private fun parseWyTrack(item: JSONObject): PersonalCloudTrack? {
        val privateCloud = item.optJSONObject("privateCloud")
        val simpleSong = item.optJSONObject("simpleSong")
        val songId = (privateCloud?.optLong("songId", 0L)?.takeIf { it > 0L }
            ?: item.optLong("songId", 0L).takeIf { it > 0L }
            ?: simpleSong?.optLong("id", 0L)?.takeIf { it > 0L })
            ?.toString()
            ?: return null
        val pcId = (privateCloud?.optLong("id", 0L)?.takeIf { it > 0L }
            ?: item.optLong("pcId", 0L).takeIf { it > 0L })
            ?.toString()

        // 优先使用 privateCloud 或顶层云盘自有名称/歌手/专辑
        val fileName = (privateCloud?.optString("fileName").orEmpty().ifBlank { item.optString("fileName") }).trim()
        val title = listOf(
            privateCloud?.optString("song"),
            item.optString("songName"),
            simpleSong?.optString("name"),
        ).firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?: PersonalCloudFormatters.cleanKgDisplayTitle(fileName, "")

        val simpleArtist = simpleSong?.optJSONArray("ar")?.let { ar ->
            (0 until ar.length())
                .mapNotNull { ar.optJSONObject(it)?.optString("name")?.trim()?.takeIf { n -> n.isNotEmpty() } }
                .joinToString(" / ")
                .takeIf { it.isNotEmpty() }
        }
        val artist = listOf(
            privateCloud?.optString("artist"),
            item.optString("artist"),
            simpleArtist,
        ).firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() && !s.equals("未知歌手", true) } }
            ?: "未知歌手"

        val album = listOf(
            privateCloud?.optString("album"),
            item.optString("album"),
            simpleSong?.optJSONObject("al")?.optString("name"),
        ).firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() && !s.equals("未知专辑", true) } }

        val coverUrl = simpleSong?.optJSONObject("al")?.optString("picUrl")
            ?.trim()
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            .orEmpty()

        val durationMs = simpleSong?.optLong("dt", 0L)?.takeIf { it > 0L }
        val fileSize = (privateCloud?.optLong("fileSize", 0L)?.takeIf { it > 0L }
            ?: item.optLong("fileSize", 0L)).coerceAtLeast(0L)
        val addTimeMs = (privateCloud?.optLong("addTime", 0L)?.takeIf { it > 0L }
            ?: item.optLong("addTime", 0L)).coerceAtLeast(0L)
        val matchType = item.optString("matchType").trim().takeIf { it.isNotEmpty() }
        val stableKey = pcId?.let { "wy:pc:$it" } ?: "wy:song:$songId"

        val extra = buildMap {
            put(PersonalCloudMetadata.KEY_IS_PERSONAL_CLOUD, "1")
            put(PersonalCloudMetadata.KEY_PLATFORM, PersonalCloudPlatform.WY.sourceKey)
            put(PersonalCloudMetadata.KEY_WY_SONG_ID, songId)
            if (pcId != null) put(PersonalCloudMetadata.KEY_WY_PC_ID, pcId)
            if (matchType != null) put(PersonalCloudMetadata.KEY_WY_MATCH_TYPE, matchType)
        }

        val song = SongInfo(
            id = songId,
            type = SongType.WY,
            name = title,
            artist = artist,
            coverUrl = coverUrl,
            album = album,
            duration = durationMs?.let { (it / 1000L).toInt() },
            playable = true,
            durationMs = durationMs,
            musicServiceExtra = extra,
        )
        return PersonalCloudTrack(
            platform = PersonalCloudPlatform.WY,
            stableKey = stableKey,
            song = song,
            audioGrade = PersonalCloudFormatters.inferGradeFromExtension(fileName),
            fileSizeBytes = fileSize,
            addTimeMs = addTimeMs,
            wySongId = songId,
            wyPcId = pcId,
            wyMatchType = matchType,
            wyFileName = fileName.takeIf { it.isNotEmpty() },
        )
    }

    private fun resolveKgPlayUrl(
        songInfo: SongInfo,
        session: MusicSessionSnapshot,
    ): PersonalCloudPlayUrlResult {
        val extra = songInfo.musicServiceExtra.orEmpty()
        val hash = (extra[PersonalCloudMetadata.KEY_KG_HASH] ?: songInfo.id).trim().lowercase(Locale.ROOT)
        require(hash.isNotEmpty()) { "缺少酷狗云盘文件 hash" }
        val params = ThirdPartyCookiePolicy.withTimestamp(
            buildMap {
                put("hash", hash)
                extra[PersonalCloudMetadata.KEY_KG_NAME]?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                put("audio_id", extra[PersonalCloudMetadata.KEY_KG_AUDIO_ID]?.ifBlank { "0" } ?: "0")
                put("album_audio_id", extra[PersonalCloudMetadata.KEY_KG_ALBUM_AUDIO_ID]?.ifBlank { "0" } ?: "0")
            },
        )
        val result = kgHttp.getBlocking(
            target = configManager.kgApiTarget("user/cloud/url"),
            params = params,
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        check(result.isSuccessful) { "酷狗云盘取链失败 (${result.code})" }
        val root = JSONObject(result.body)
        if (root.optInt("status", 0) != 1 || root.optInt("error_code", -1) != 0) {
            error("酷狗云盘取链失败 (error_code=${root.optInt("error_code", -1)})")
        }
        val data = root.optJSONObject("data") ?: root
        val url = extractFirstHttpUrl(data.opt("url"))
            ?: extractFirstHttpUrl(data.opt("backup_url"))
            ?: error("酷狗云盘未返回有效播放地址")
        val backup = extractFirstHttpUrl(data.opt("backup_url"))
        val ext = data.optString("extName").trim().takeIf { it.isNotEmpty() }
        val fileSize = data.optString("fileSize").toLongOrNull() ?: data.optLong("fileSize", 0L).takeIf { it > 0L }
        return PersonalCloudPlayUrlResult(url = url, backupUrl = backup, ext = ext, size = fileSize)
    }

    private fun resolveWyPlayUrl(
        songInfo: SongInfo,
        session: MusicSessionSnapshot,
    ): PersonalCloudPlayUrlResult {
        val extra = songInfo.musicServiceExtra.orEmpty()
        val songId = (extra[PersonalCloudMetadata.KEY_WY_SONG_ID] ?: songInfo.id).trim()
        require(songId.isNotEmpty()) { "缺少网易云盘歌曲 ID" }
        val unmatched = extra[PersonalCloudMetadata.KEY_WY_MATCH_TYPE].equals("unmatched", ignoreCase = true)
        val bitrates = if (unmatched) listOf(320000, 128000, 999000) else listOf(999000, 320000, 128000)

        var lastError: String? = null
        for (br in bitrates) {
            val result = wyHttp.getBlocking(
                target = configManager.wyApiTarget("song/url"),
                params = ThirdPartyCookiePolicy.withTimestamp(
                    mapOf("id" to songId, "br" to br.toString()),
                ),
                session = session,
                extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            )
            if (!result.isSuccessful) {
                lastError = "HTTP ${result.code}"
                continue
            }
            val root = runCatching { JSONObject(result.body) }.getOrNull() ?: continue
            if (root.optInt("code", -1) != 200) {
                lastError = "code=${root.optInt("code", -1)}"
                continue
            }
            val item = root.optJSONArray("data")?.optJSONObject(0) ?: continue
            val innerCode = item.optInt("code", 0)
            val url = item.optString("url").trim()
            if (innerCode == 200 && (url.startsWith("http://") || url.startsWith("https://"))) {
                return PersonalCloudPlayUrlResult(
                    url = url,
                    ext = item.optString("type").trim().takeIf { it.isNotEmpty() },
                    bitrate = item.optInt("br", 0).takeIf { it > 0 },
                    size = item.optLong("size", 0L).takeIf { it > 0L },
                )
            }
            lastError = "itemCode=$innerCode"
        }
        error("网易云盘取链失败 (${lastError ?: "无可用链接"})")
    }

    private fun deleteKgTracks(
        tracks: List<PersonalCloudTrack>,
        session: MusicSessionSnapshot,
    ): PersonalCloudDeleteResult {
        val valid = tracks.filter { !it.kgKvId.isNullOrBlank() }
        if (valid.isEmpty()) error("所选歌曲缺少云盘文件 ID")
        val fileIds = valid.joinToString(",") { it.kgKvId.orEmpty() }
        val albumAudioIds = valid.joinToString(",") { it.kgAlbumAudioId?.ifBlank { "0" } ?: "0" }
        val result = kgHttp.postBlocking(
            target = configManager.kgApiTarget("user/cloud/del"),
            params = ThirdPartyCookiePolicy.withTimestamp(
                mapOf(
                    "fileid" to fileIds,
                    "album_audio_id" to albumAudioIds,
                ),
            ),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        check(result.isSuccessful) { "酷狗云盘删除失败 (${result.code})" }
        val root = JSONObject(result.body)
        if (root.optInt("status", 0) != 1 || root.optInt("error_code", -1) != 0) {
            error("酷狗云盘删除失败 (error_code=${root.optInt("error_code", -1)})")
        }
        return PersonalCloudDeleteResult(
            succeededKeys = valid.mapTo(linkedSetOf()) { it.stableKey },
            failedCount = tracks.size - valid.size,
        )
    }

    private fun deleteWyTracks(
        tracks: List<PersonalCloudTrack>,
        session: MusicSessionSnapshot,
    ): PersonalCloudDeleteResult {
        val succeeded = linkedSetOf<String>()
        var failed = 0
        for (track in tracks) {
            val id = track.wySongId?.takeIf { it.isNotBlank() }
            if (id == null) {
                failed++
                continue
            }
            val ok = runCatching {
                val result = wyHttp.postBlocking(
                    target = configManager.wyApiTarget("user/cloud/del"),
                    params = ThirdPartyCookiePolicy.withTimestamp(mapOf("id" to id)),
                    session = session,
                    extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
                )
                if (!result.isSuccessful) return@runCatching false
                val root = JSONObject(result.body)
                if (root.optInt("code", -1) != 200) return@runCatching false
                val failIds = root.optJSONArray("failIds")
                val hasFail = failIds != null && (0 until failIds.length()).any {
                    failIds.optString(it) == id
                }
                !hasFail
            }.getOrDefault(false)
            if (ok) succeeded.add(track.stableKey) else failed++
        }
        if (succeeded.isEmpty() && failed > 0) {
            error("网易云盘删除失败")
        }
        return PersonalCloudDeleteResult(succeededKeys = succeeded, failedCount = failed)
    }

    private fun uploadKgFile(
        uriString: String,
        fileName: String,
        ext: String,
        title: String,
        artist: String,
        durationSec: Int,
        sizeBytes: Long,
        listVer: Long?,
        session: MusicSessionSnapshot,
        onProgress: (Int) -> Unit,
        onCancelHook: ((() -> Unit) -> Unit)?,
    ) {
        if (sizeBytes <= 0L) error("无法读取文件大小")
        if (sizeBytes > KG_MAX_UPLOAD_BYTES) error("酷狗云盘单文件不能超过 100MB")

        val activeBody = AtomicReference<StreamingUriRequestBody?>()
        val activeCall = AtomicReference<Call?>()
        val cancelled = AtomicBoolean(false)
        onCancelHook?.invoke {
            cancelled.set(true)
            activeBody.get()?.cancel()
            activeCall.get()?.cancel()
        }

        val params = ThirdPartyCookiePolicy.withTimestamp(
            buildMap {
                put("extendname", ext.ifBlank { "mp3" })
                put("name", fileName)
                put("track_name", title.ifBlank { PersonalCloudFormatters.cleanKgDisplayTitle(fileName, artist) })
                put("author_name", artist.ifBlank { "未知歌手" })
                put("auto_match", "true")
                put("bitrate", "4")
                put("timelen", durationSec.coerceAtLeast(0).toString())
                if (listVer != null && listVer > 0L) put("list_ver", listVer.toString())
            },
        )
        val result = kgHttp.postBodyBlocking(
            target = configManager.kgApiTarget("user/cloud/upload"),
            params = params,
            bodyFactory = { emitProgress ->
                StreamingUriRequestBody(
                    context = context,
                    uriString = uriString,
                    size = sizeBytes,
                    mediaType = "application/octet-stream".toMediaTypeOrNull(),
                    isCanceled = { cancelled.get() || activeCall.get()?.isCanceled() == true },
                    onProgress = { pct -> if (emitProgress) onProgress(pct) },
                ).also { if (emitProgress) activeBody.set(it) }
            },
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            onCallCreated = { call ->
                activeCall.set(call)
                if (cancelled.get()) call.cancel()
            },
        )
        if (cancelled.get()) throw CancellationException("上传已取消")
        check(result.isSuccessful) { "酷狗云盘上传失败 (${result.code})" }
        val root = JSONObject(result.body)
        if (root.optInt("status", 0) != 1 || root.optInt("error_code", -1) != 0) {
            error(root.optString("error").ifBlank { "酷狗云盘上传失败 (error_code=${root.optInt("error_code", -1)})" })
        }
    }

    private fun uploadWyFile(
        uriString: String,
        fileName: String,
        ext: String,
        sizeBytes: Long,
        session: MusicSessionSnapshot,
        onProgress: (Int) -> Unit,
        onCancelHook: ((() -> Unit) -> Unit)?,
    ) {
        if (sizeBytes <= 0L) error("无法读取文件大小")

        val activeBody = AtomicReference<StreamingUriRequestBody?>()
        val activeCall = AtomicReference<Call?>()
        val cancelled = AtomicBoolean(false)
        onCancelHook?.invoke {
            cancelled.set(true)
            activeBody.get()?.cancel()
            activeCall.get()?.cancel()
        }

        val mime = when (ext.lowercase(Locale.ROOT)) {
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            else -> "audio/mpeg"
        }.toMediaTypeOrNull()

        val result = wyHttp.postBodyBlocking(
            target = configManager.wyApiTarget("cloud"),
            params = ThirdPartyCookiePolicy.withTimestamp(),
            bodyFactory = { emitProgress ->
                val partBody = StreamingUriRequestBody(
                    context = context,
                    uriString = uriString,
                    size = sizeBytes,
                    mediaType = mime,
                    isCanceled = { cancelled.get() || activeCall.get()?.isCanceled() == true },
                    onProgress = { pct -> if (emitProgress) onProgress(pct) },
                ).also { if (emitProgress) activeBody.set(it) }

                MultipartBody.Builder(WY_MULTIPART_BOUNDARY)
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("songFile", fileName, partBody)
                    .build()
            },
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            onCallCreated = { call ->
                activeCall.set(call)
                if (cancelled.get()) call.cancel()
            },
        )
        if (cancelled.get()) throw CancellationException("上传已取消")
        check(result.isSuccessful) { "网易云盘上传失败 (${result.code})" }
        val root = JSONObject(result.body)
        val code = root.optInt("code", -1)
        if (code != 200) {
            error(root.optString("msg").ifBlank { "网易云盘上传失败 (code=$code)" })
        }
    }

    private fun extractFirstHttpUrl(raw: Any?): String? {
        return when (raw) {
            is String -> raw.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
            is JSONArray -> (0 until raw.length())
                .asSequence()
                .mapNotNull { raw.optString(it).trim().takeIf { s -> s.startsWith("http://") || s.startsWith("https://") } }
                .firstOrNull()
            else -> null
        }
    }

    private class StreamingUriRequestBody(
        private val context: Context,
        private val uriString: String,
        private val size: Long,
        private val mediaType: MediaType?,
        private val isCanceled: () -> Boolean,
        private val onProgress: (Int) -> Unit,
    ) : RequestBody() {
        private val cancelFlag = AtomicBoolean(false)
        private val activeStream = AtomicReference<InputStream?>()

        override fun contentType(): MediaType? = mediaType
        override fun contentLength(): Long = size

        override fun writeTo(sink: BufferedSink) {
            ensureActive()
            onProgress(0)
            val stream = openStream()
            if (!activeStream.compareAndSet(null, stream)) {
                stream.close()
                throw IOException("文件正在上传")
            }
            try {
                val buffer = ByteArray(32 * 1024)
                var written = 0L
                var lastProgress = 0
                while (written < size) {
                    ensureActive()
                    val toRead = minOf(buffer.size.toLong(), size - written).toInt()
                    val read = stream.read(buffer, 0, toRead)
                    if (read < 0) break
                    if (read == 0) continue
                    ensureActive()
                    sink.write(buffer, 0, read)
                    written += read
                    val pct = ((written.toDouble() / size.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    if (pct != lastProgress) {
                        lastProgress = pct
                        onProgress(pct)
                    }
                }
                ensureActive()
                if (written != size) {
                    throw IOException("文件大小已变化，请重试")
                }
                if (lastProgress < 100) onProgress(100)
            } finally {
                activeStream.compareAndSet(stream, null)
                stream.close()
            }
        }

        private fun openStream(): InputStream {
            val trimmed = uriString.trim()
            if (trimmed.startsWith("/")) {
                return FileInputStream(File(trimmed))
            }
            val uri = Uri.parse(trimmed)
            if ("file".equals(uri.scheme, ignoreCase = true)) {
                val path = uri.path ?: throw IOException("无效文件路径")
                return FileInputStream(File(path))
            }
            return context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开所选音频文件")
        }

        fun cancel() {
            cancelFlag.set(true)
            runCatching { activeStream.getAndSet(null)?.close() }
        }

        private fun ensureActive() {
            if (cancelFlag.get() || isCanceled()) {
                throw IOException("上传已取消")
            }
        }
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 30
        private const val KG_MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
        private const val WY_MULTIPART_BOUNDARY = "----PmPersonalCloudUploadBoundary7e9c2a4b"
    }
}
