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
import cn.partialy.pm.network.qq.QqPlaylistDto
import cn.partialy.pm.network.qq.QqPlaylistDetailData
import cn.partialy.pm.network.qq.QqPlaylistInfoDto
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
import okhttp3.HttpUrl.Companion.toHttpUrl
import cn.partialy.pm.network.musicservice.MusicServicePlaylistCategory
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * QQ 音乐官方 musicu.fcg 直连客户端。
 */
@Singleton
class QqNativeClient @Inject internal constructor(
    @ApplicationContext context: Context,
    private val store: QqDeviceSessionStore,
    private val cache: RequestCacheManager,
    private val accounts: javax.inject.Provider<cn.partialy.pm.network.comment.CommentAccountResolver>,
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

    private fun JSONObject.scalar(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        val value = opt(key)
        if (value is String || value is Number) value.toString().trim().takeIf { it.isNotEmpty() } else null
    }

    private fun playlistRow(row: JSONObject): QqPlaylistDto {
        val id = row.scalar("id", "tid", "dissid", "diss_id")?.toLongOrNull()?.takeIf { it > 0 }
        val name = row.scalar("title", "dissname", "name", "dirName")
        check(id != null && !name.isNullOrBlank()) { "QQ 歌单身份或标题无效" }
        return QqPlaylistDto(id = id, title = name,
            picurl = row.optJSONObject("cover")?.scalar("default_url") ?: row.scalar("picurl", "logo", "cover", "picUrl", "imgurl"),
            desc = row.scalar("desc", "description", "introduction"),
            songnum = row.scalar("songnum", "songNum", "song_cnt", "song_count", "song_num")?.toLongOrNull(),
            listennum = row.scalar("listennum", "playCnt", "play_cnt", "play_count")?.toLongOrNull(),
            creatorNick = row.optJSONObject("creator")?.scalar("nick", "name") ?: row.scalar("nickname", "creator_nick"))
    }

    suspend fun searchPlaylists(keyword: String, page: Int, limit: Int): List<QqPlaylistDto> {
        require(keyword.isNotBlank() && page > 0 && limit in 1..200)
        val data = call("music.search.SearchCgiService", "DoSearchForQQMusicMobile", JSONObject()
            .put("searchid", QqNativeCrypto.getSearchId()).put("query", keyword).put("search_type", 3)
            .put("num_per_page", limit).put("page_num", page).put("highlight", 0).put("grp", 1)
            .put("selectors", JSONObject()).put("vec_selectors", JSONArray()), Platform.ANDROID)
        val rows = data.optJSONObject("body")?.optJSONArray("item_songlist")
        if (rows == null && data.optJSONObject("meta")?.optInt("sum", -1) == 0) return emptyList()
        check(rows != null) { "QQ 歌单搜索响应无效" }
        return (0 until rows.length()).map { playlistRow(rows.getJSONObject(it)) }
    }

    private suspend fun publicPlaylistGet(path: String, params: Map<String, String>): JSONObject = withContext(Dispatchers.IO) {
        val url = ("https://c.y.qq.com/splcloud/fcgi-bin/" + path).toHttpUrl().newBuilder().apply {
            params.forEach { (k,v) -> addQueryParameter(k,v) }
        }.build()
        val session = accounts.get().captureGeneral(cn.partialy.pm.model.SongType.QQ)
        val request = Request.Builder().url(url).header("User-Agent", WEB_UA).header("Referer", "https://y.qq.com/")
            .apply { session?.let { header("Cookie", it.cookie) } }.build()
        (if (session != null) privateReadHttp else http).newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw NativeSourceException("QQ 分类请求失败", response.code)
            val raw = requireNotNull(response.body).string()
            check(raw.length <= 8 * 1024 * 1024)
            val root = JSONObject(raw)
            check(root.optInt("code", -1) == 0) { "QQ 分类接口失败" }
            if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" }
            root.getJSONObject("data")
        }
    }

    suspend fun playlistCategories(): List<MusicServicePlaylistCategory> {
        val groups = publicPlaylistGet("fcg_get_diss_tag_conf.fcg", mapOf("format" to "json","inCharset" to "utf8","outCharset" to "utf-8")).getJSONArray("categories")
        return (0 until groups.length()).flatMap { i ->
            val group = groups.getJSONObject(i)
            val items = group.getJSONArray("items")
            (0 until items.length()).mapNotNull { j ->
                val item = items.getJSONObject(j)
                val id = item.optInt("categoryId")
                val name = item.optString("categoryName").trim()
                if (item.optInt("usable") == 0 || id <= 0 || id == 10000000 || name.isEmpty()) null
                else MusicServicePlaylistCategory(id = id.toString(), name = name, group = group.optString("categoryGroupName"), source = "qq", count = null, hot = null, extra = null)
            }
        }.distinctBy { it.id }
    }

    suspend fun categoryPlaylists(categoryId: String, page: Int, limit: Int): List<QqPlaylistDto> {
        require(categoryId.toIntOrNull()?.let { it > 0 } == true && page in 1..10000 && limit in 1..200)
        val offset = (page - 1) * limit
        val params = mapOf("picmid" to "1", "rnd" to "0.1", "g_tk" to "5381", "loginUin" to "0", "hostUin" to "0",
            "format" to "json", "inCharset" to "utf8", "outCharset" to "utf-8", "notice" to "0",
            "platform" to "yqq.json", "needNewCode" to "0", "categoryId" to categoryId, "sortId" to "5",
            "sin" to offset.toString(), "ein" to (offset+limit-1).toString())
        val rows = publicPlaylistGet("fcg_get_diss_by_tag.fcg", params).getJSONArray("list")
        return (0 until rows.length()).map { playlistRow(rows.getJSONObject(it)) }
    }

    suspend fun recommendedPlaylists(): List<QqPlaylistDto> {
        val data = call("music.playlist.PlaylistSquare", "GetRecommendFeed", JSONObject().put("From", 0).put("Size", 20))
        val rows = data.getJSONArray("List")
        return (0 until rows.length()).map { playlistRow(rows.getJSONObject(it).getJSONObject("Playlist").getJSONObject("basic")) }
    }

    suspend fun playlistDetailPage(id: String, page: Int, size: Int, cookie: String? = null): QqPlaylistDetailData {
        val numeric = id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id }
        require(numeric != null && page in 1..200 && size in 1..100)
        val offset = (page - 1) * size
        val data = call("music.srfDissInfo.DissInfo", "CgiGetDiss", JSONObject()
            .put("disstid", numeric).put("dirid", 0).put("tag", true).put("song_begin", offset)
            .put("song_num", size).put("userinfo", true).put("orderlist", true).put("onlysonglist", false),
            personalCookie = cookie)
        val info = data.getJSONObject("dirinfo")
        val rows = data.getJSONArray("songlist")
        val total = data.getInt("total_song_num")
        val more = data.getInt("hasmore")
        check(info.optLong("id") == numeric && total >= 0 && rows.length() == data.getInt("songlist_size") &&
            rows.length() == (total - offset).coerceIn(0, size) && more in 0..1 &&
            (more == 1) == (offset + rows.length() < total)) { "QQ 歌单分页身份或数量异常" }
        return QqPlaylistDetailData(info = gson.fromJson(info.toString(), QqPlaylistInfoDto::class.java),
            songs = (0 until rows.length()).map { gson.fromJson(rows.getJSONObject(it).toString(), QqSongDto::class.java) },
            total = total, hasmore = more)
    }

    internal suspend fun publicArtistRead(path: String, params: Map<String, String>): com.google.gson.JsonObject {
        if (path == "search/search_by_type") {
            val page = params["page"]?.toIntOrNull() ?: 1
            val size = params["num"]?.toIntOrNull() ?: 30
            val keyword = params["keyword"].orEmpty()
            require(keyword.isNotBlank() && params["search_type"] == "1" && page in 1..100000 && size in 1..100)
            val raw = call("music.search.SearchCgiService", "DoSearchForQQMusicMobile", JSONObject()
                .put("searchid", QqNativeCrypto.getSearchId()).put("query", keyword).put("search_type", 1)
                .put("num_per_page", size).put("page_num", page).put("highlight", 0).put("grp", 1)
                .put("selectors", JSONObject()).put("vec_selectors", org.json.JSONArray()), Platform.ANDROID)
            val meta = raw.getJSONObject("meta")
            val rows = raw.optJSONObject("body")?.optJSONArray("singer") ?: if (meta.optInt("sum", -1) == 0) org.json.JSONArray() else error("QQ歌手搜索响应无效")
            val normalized = org.json.JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                normalized.put(JSONObject().put("mid", row.optString("mid", row.optString("singerMID", row.optString("singerMid"))))
                    .put("name", row.optString("name", row.optString("singerName"))).put("pic", row.optString("singerPic"))
                    .put("song_num", row.optInt("songNum")).put("album_num", row.optInt("albumNum")))
            }
            return gson.fromJson(JSONObject().put("code", 0).put("data", JSONObject().put("singer", normalized)
                .put("total_num", meta.getInt("sum")).put("nextpage", meta.optInt("nextpage", -1))).toString(), com.google.gson.JsonObject::class.java)
        }
        val parts = path.split("/")
        require(parts.size in 3..4)
        val id = parts[1]
        val numericAlbumId = if (parts[0] == "album" && id.matches(Regex("[1-9][0-9]{0,9}"))) id.toLong() else null
        require(numericAlbumId != null || (id.matches(Regex("[a-zA-Z0-9]{5,30}")) && !id.all(Char::isDigit)))
        suspend fun albumInfo(): JSONObject {
            val request = if (numericAlbumId != null) JSONObject().put("albumId", numericAlbumId) else JSONObject().put("albumMId", id)
            val raw = call("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail", request)
            val info = raw.getJSONObject("basicInfo")
            val mid = info.getString("albumMid")
            check(mid.matches(Regex("[a-zA-Z0-9]{5,30}")) && !mid.all(Char::isDigit))
            check(if (numericAlbumId != null) info.optLong("albumID") == numericAlbumId else mid == id) { "QQ专辑身份不一致" }
            return raw
        }
        val data = when {
            parts[0] == "singer" && parts[2] == "info" && parts.size == 3 -> {
                val raw = call("music.UnifiedHomepage.UnifiedHomepageSrv", "GetHomepageHeader", JSONObject().put("SingerMid", id), Platform.ANDROID)
                val info = raw.getJSONObject("Info")
                val singer = info.getJSONObject("Singer")
                check(raw.getInt("Status") == 0 && singer.optString("SingerMid", singer.optString("singerMid", singer.optString("singer_mid"))) == id)
                val base = info.getJSONObject("BaseInfo")
                JSONObject().put("singer", JSONObject().put("mid", id).put("name", singer.optString("Name", singer.optString("name", singer.optString("singerName")))).put("singer_pic", singer.optString("SingerPic")))
                    .put("base_info", JSONObject().put("avatar", base.optString("Avatar")).put("background_image", base.optString("BackgroundImage")))
            }
            parts[0] == "singer" && parts[2] == "desc" && parts.size == 3 -> {
                val raw = call("music.musichallSinger.SingerInfoInter", "GetSingerDetail", JSONObject()
                    .put("singer_mids", org.json.JSONArray().put(id)).put("group_singer", true).put("wiki_singer", true)
                    .put("ex_singer", true).put("pic", true).put("photos", true), Platform.ANDROID)
                val rows = raw.getJSONArray("singer_list")
                val normalized = org.json.JSONArray()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val basic = row.getJSONObject("basic_info")
                    if (basic.optString("singer_mid") == id) {
                        basic.put("mid", id)
                        normalized.put(row)
                    }
                }
                check(normalized.length() == 1) { "QQ歌手简介身份不一致" }
                JSONObject().put("singer_list", normalized)
            }
            parts[0] == "singer" && (parts[2] == "songs" || parts[2] == "tabs") -> {
                val role = if (parts[2] == "songs") "song" else parts.getOrNull(3).orEmpty()
                val tab = mapOf("song" to "song_sing", "composer" to "song_composing", "lyricist" to "song_lyric",
                    "arranger" to "arranger", "producer" to "producer", "musician" to "musician", "album" to "album", "wiki" to "wiki")[role]
                    ?: error("未验证的QQ歌手角色")
                val page = params["page"]?.toIntOrNull() ?: 1
                val size = params["num"]?.toIntOrNull() ?: 30
                require(page in 1..100000 && size in 1..100)
                val order = params["order"]?.toIntOrNull()?.coerceIn(0, 1) ?: if (role == "album" || role == "wiki") 0 else 1
                val raw = call("music.UnifiedHomepage.UnifiedHomepageSrv", "GetHomepageTabDetail", JSONObject().put("SingerMid", id)
                    .put("IsQueryTabDetail", 1).put("TabID", tab).put("PageNum", page - 1).put("PageSize", size).put("Order", order), Platform.ANDROID)
                check(raw.getString("TabID") == tab)
                val more = raw.getInt("HasMore")
                check(more in 0..1)
                when (role) {
                    "album" -> {
                        val rows = raw.getJSONObject("AlbumTab").getJSONArray("AlbumList")
                        check(rows.length() <= size)
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            row.put("mid", row.getString("albumMid")).put("name", row.getString("albumName")).put("total_num", row.optInt("totalNum"))
                        }
                        JSONObject().put("album_tab", JSONObject().put("albums", rows)).put("has_more", more == 1)
                    }
                    "wiki" -> JSONObject().put("introduction_tab", raw.getJSONObject("IntroductionTab").getJSONArray("List"))
                    else -> {
                        val rows = raw.getJSONObject("SongTab").getJSONArray("List")
                        check(rows.length() <= size && (more == 0 || rows.length() > 0))
                        val songs = org.json.JSONArray()
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            songs.put(row.optJSONObject("songInfo") ?: row)
                        }
                        if (role == "song") JSONObject().put("song_list", songs).put("has_more", more == 1)
                        else JSONObject().put("song_tab", JSONObject().put("songs", songs)).put("has_more", more == 1)
                    }
                }
            }
            parts[0] == "singer" && parts[2] == "similar" -> {
                val raw = call("music.SimilarSingerSvr", "GetSimilarSingerList", JSONObject().put("singerMid", id).put("number", 10))
                val rows = raw.getJSONArray("singerlist")
                val normalized = org.json.JSONArray()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    normalized.put(JSONObject().put("mid", row.getString("singerMid")).put("name", row.getString("singerName")).put("singer_pic", row.optString("singerPic")))
                }
                JSONObject().put("singerlist", normalized)
            }
            parts[0] == "album" && parts[2] == "detail" -> {
                val raw = albumInfo()
                val info = raw.getJSONObject("basicInfo")
                val mid = info.getString("albumMid")
                val singers = raw.optJSONObject("singer")?.optJSONArray("singerList") ?: org.json.JSONArray()
                info.put("mid", id).put("name", info.getString("albumName")).put("song_count", info.optInt("recordNum")).put("artists", singers)
                    .put("pic", "https://y.gtimg.cn/music/photo_new/T002R300x300M000$mid.jpg")
                JSONObject().put("album", info)
            }
            parts[0] == "album" && parts[2] == "songs" -> {
                val page = params["page"]?.toIntOrNull() ?: 1
                val size = params["num"]?.toIntOrNull() ?: 30
                require(page in 1..100000 && size in 1..100)
                val offset = (page - 1) * size
                // 数字 ID 的曲目响应只返回 MID，先用详情权威核验映射，再按 MID 请求。
                val mid = if (numericAlbumId != null) albumInfo().getJSONObject("basicInfo").getString("albumMid") else id
                val raw = call("music.musichallAlbum.AlbumSongList", "GetAlbumSongList", JSONObject().put("albumMid", mid).put("begin", offset).put("num", size))
                check(raw.getString("albumMid") == mid)
                val total = raw.getInt("totalNum")
                val rows = raw.getJSONArray("songList")
                check(total >= 0 && rows.length() == minOf(size, (total - offset).coerceAtLeast(0)))
                val songs = org.json.JSONArray()
                for (i in 0 until rows.length()) songs.put(rows.getJSONObject(i).getJSONObject("songInfo"))
                JSONObject().put("song_list", songs).put("total_num", total).put("has_more", offset + rows.length() < total)
            }
            else -> error("未验证的QQ歌手接口")
        }
        return gson.fromJson(JSONObject().put("code", 0).put("data", data).toString(), com.google.gson.JsonObject::class.java)
    }

    internal suspend fun call(
        module: String,
        method: String,
        param: JSONObject,
        platform: Platform = Platform.WEB,
        signed: Boolean = false,
        personalCookie: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val session = if (personalCookie == null) accounts.get().captureGeneral(cn.partialy.pm.model.SongType.QQ) else null
        val effectiveCookie = personalCookie ?: session?.cookie.orEmpty()
        val comm = when (platform) {
            Platform.WEB -> buildWebComm()
            Platform.ANDROID -> buildAndroidComm()
        }
        val authHeaders = mutableMapOf<String, String>()
        if (effectiveCookie.isNotBlank()) {
            val values = effectiveCookie.split(";").mapNotNull { part ->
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
        val root = postJson(url, bodyStr, mapOf("User-Agent" to ua) + authHeaders, effectiveCookie.isNotBlank())
        if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" }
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
                if (!resp.isSuccessful) throw NativeSourceException("QQ 请求失败 (${resp.code})", resp.code, retryableTransport = true)
                val body = resp.body ?: throw NativeSourceException("QQ 响应为空")
                val source = body.source()
                if (source.request(8L * 1024 * 1024 + 1)) throw NativeSourceException("QQ 响应过大")
                return JSONObject(source.readByteArray().toString(Charsets.UTF_8))
            }
        } catch (e: NativeSourceException) {
            throw e
        } catch (_: IOException) {
            throw NativeSourceException("QQ 网络请求失败", 502, retryableTransport = true)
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
