package cn.partialy.pm.network.artist

import cn.partialy.pm.model.*
import cn.partialy.pm.network.qq.QqSongDto
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.search.toSearchTrackRow
import cn.partialy.pm.network.wy.WyAlbumDto
import cn.partialy.pm.network.wy.WyArtistDto
import cn.partialy.pm.network.wy.WySongDto
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 在业务层丢弃上游的账号、权限、跳转和临时链接等字段。 */
internal object ArtistMappers {
    private val gson = Gson()
    private val highlight = Regex("</?em[^>]*>", RegexOption.IGNORE_CASE)

    fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    fun JsonObject.arr(key: String): List<JsonObject> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }.orEmpty()
    fun JsonObject.str(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }
        ?.asString?.trim()?.takeIf { it.isNotBlank() && it != "null" }
    fun JsonObject.count(key: String): Long? = str(key)?.toLongOrNull()?.takeIf { it >= 0L }
    fun JsonObject.flag(key: String): Boolean? = when (str(key)?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
    fun JsonObject.strings(key: String): List<String> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()?.takeIf(String::isNotBlank) }.orEmpty()

    fun checked(source: SongType, raw: JsonObject): JsonObject {
        val body = if (raw.has("success")) {
            check(raw.flag("success") == true && raw.count("code") == 0L) { "音源接口请求失败" }
            raw.obj("data") ?: error("音源响应为空")
        } else raw
        check(when (source) {
            SongType.KG -> body.count("status") == 1L && (body.count("error_code") ?: 0L) == 0L
            SongType.WY -> body.count("code") == 200L
            SongType.QQ -> body.count("code") == 0L
            else -> false
        }) { "歌手接口请求失败" }
        return body
    }

    fun cover(url: String?): String? = url?.trim()?.takeIf(String::isNotBlank)?.let {
        when {
            it.startsWith("//") -> "https:$it"
            it.startsWith("http://") -> "https://" + it.removePrefix("http://")
            it.startsWith("https://") -> it
            else -> null
        }
    }
    fun qqAvatar(mid: String): String = "https://y.gtimg.cn/music/photo_new/T001R300x300M000${mid}.jpg"
    fun qqAlbum(mid: String): String = "https://y.gtimg.cn/music/photo_new/T002R300x300M000${mid}.jpg"
    fun title(raw: String?): String? = raw?.let { highlight.replace(it, "").trim().takeIf(String::isNotBlank) }

    fun summary(source: SongType, row: JsonObject): ArtistSummary? {
        val ref = when (source) {
            SongType.KG -> ArtistRef.create(source, row.str("AuthorId") ?: row.str("author_id"),
                title(row.str("AuthorName") ?: row.str("author_name")), cover(row.str("Avatar") ?: row.str("sizable_avatar")))
            SongType.WY -> ArtistRef.create(source, row.str("id"), title(row.str("name")),
                cover(row.str("avatar") ?: row.str("img1v1Url") ?: row.str("picUrl") ?: row.str("cover")))
            SongType.QQ -> {
                val mid = row.str("mid") ?: return null
                ArtistRef.create(source, mid, title(row.str("name") ?: row.str("title")),
                    cover(row.str("pic") ?: row.str("singer_pic")) ?: qqAvatar(mid))
            }
            else -> null
        } ?: return null
        val stats = when (source) {
            SongType.KG -> ArtistStats(row.count("AudioCount") ?: row.count("song_count"),
                row.count("AlbumCount") ?: row.count("album_count"), row.count("FansNum") ?: row.count("fansnums"))
            SongType.WY -> ArtistStats(row.count("musicSize"), row.count("albumSize"), row.count("fansSize") ?: row.count("fansCount"))
            SongType.QQ -> ArtistStats(row.count("song_num"), row.count("album_num"), null)
            else -> ArtistStats()
        }
        return ArtistSummary(ref, row.strings("alias") + row.strings("aliases"), stats, row.count("Heat"))
    }

    fun detail(source: SongType, key: ArtistKey, body: JsonObject): ArtistDetail {
        return when (source) {
            SongType.KG -> {
                val data = body.obj("data") ?: error("歌手信息不完整")
                val summary = summary(source, data) ?: error("歌手信息不完整")
                check(summary.ref.key == key)
                ArtistDetail(summary, birthday = data.str("birthday"), intro = data.str("intro"),
                    sections = data.arr("long_intro").mapNotNull { row ->
                        row.str("content")?.let { ArtistBiographySection(row.str("title"), it) }
                    }, capabilities = ArtistCapabilities(honours = true))
            }
            SongType.WY -> {
                val data = body.obj("data")?.obj("artist") ?: error("歌手信息不完整")
                val summary = summary(source, data) ?: error("歌手信息不完整")
                check(summary.ref.key == key)
                ArtistDetail(summary, cover(data.str("cover")), intro = data.str("briefDesc"),
                    capabilities = ArtistCapabilities(similar = true))
            }
            SongType.QQ -> {
                val data = body.obj("data") ?: error("歌手信息不完整")
                val singer = data.obj("singer") ?: error("歌手信息不完整")
                val base = data.obj("base_info")
                val summary = summary(source, singer) ?: error("歌手信息不完整")
                check(summary.ref.key == key)
                ArtistDetail(summary.copy(ref = summary.ref.copy(avatarUrl = cover(base?.str("avatar")) ?: summary.ref.avatarUrl)),
                    cover(base?.str("background_image")), capabilities = ArtistCapabilities(honours = true, similar = true))
            }
            else -> error("不支持该音源")
        }
    }

    fun song(source: SongType, row: JsonObject): SongInfo? = when (source) {
        SongType.WY -> wySong(row)
        SongType.QQ -> gson.fromJson(row.obj("song_info") ?: row.obj("song") ?: row, QqSongDto::class.java)
            ?.let(QqTrackMapper::toSearchTrackRow)?.toSongInfo()
        SongType.KG -> kgSong(row)
        else -> null
    }

    private fun wySong(row: JsonObject): SongInfo? {
        val id = row.count("id")?.takeIf { it > 0 } ?: return null
        val name = row.str("name") ?: return null
        val artists = row.arr("ar").ifEmpty { row.arr("artists") }.mapNotNull { artist ->
            val artistName = artist.str("name") ?: return@mapNotNull null
            WyArtistDto(id = artist.count("id") ?: 0, name = artistName)
        }
        val album = row.obj("al")
        val legacyAlbum = row.obj("album")
        val albumInfo = (album ?: legacyAlbum)?.let {
            WyAlbumDto(
                id = it.count("id") ?: 0,
                name = album?.str("name") ?: legacyAlbum?.str("name").orEmpty(),
                picUrl = cover(album?.str("picUrl")) ?: cover(legacyAlbum?.str("picUrl")),
            )
        }
        return WySongDto(
            id = id, name = name, ar = artists, al = albumInfo,
            dt = row.count("dt"), duration = row.count("duration"),
        ).toSearchTrackRow()?.toSongInfo()
    }

    private fun kgSong(row: JsonObject): SongInfo? {
        val info = row.obj("audio_info") ?: row
        val base = row.obj("base") ?: row
        val id = (info.str("hash") ?: row.str("hash") ?: row.str("FileHash"))
            ?.takeIf { it.matches(Regex("[A-Fa-f0-9]{32}")) } ?: return null
        val album = row.obj("album_info")
        val refs = row.arr("authors").mapNotNull {
            val author = it.obj("base") ?: it
            ArtistRef.create(SongType.KG, author.str("author_id"), author.str("author_name"), cover(author.str("avatar")))
        }.ifEmpty {
            listOfNotNull(ArtistRef.create(SongType.KG, base.str("author_id"), base.str("author_name")))
        }.distinctBy { it.key }
        val artist = base.str("author_name") ?: refs.joinToString(" / ") { it.name }
        val name = base.str("audio_name") ?: base.str("songname") ?: base.str("song_name") ?: base.str("filename") ?: return null
        val durationMs = info.count("timelength")?.takeIf { it > 0 } ?: info.count("duration")?.takeIf { it > 0 } ?: row.count("timelength")?.takeIf { it > 0 }
        return SongInfo(id, SongType.KG, name.removePrefix("$artist - "), artist,
            cover(album?.str("cover") ?: row.str("sizable_cover") ?: row.str("cover")).orEmpty(),
            album = album?.str("album_name") ?: row.str("album_name"),
            duration = durationMs?.let { ((it + 500L) / 1000L).toInt() },
            durationMs = durationMs, kgMixSongId = base.str("album_audio_id")?.takeIf { it != "0" },
            artists = refs.takeIf { it.isNotEmpty() })
    }

    fun album(source: SongType, row: JsonObject): ArtistAlbum? {
        val id = when (source) {
            SongType.KG -> row.str("album_id")
            SongType.WY -> row.str("id")
            SongType.QQ -> row.str("mid") ?: row.str("albumMid") ?: row.str("id")
            else -> null
        } ?: return null
        val key = runCatching { ArtistAlbumKey(source, id) }.getOrNull() ?: return null
        val name = title(row.str("album_name") ?: row.str("name") ?: row.str("title") ?: row.str("albumName")) ?: return null
        val image = when (source) {
            SongType.KG -> cover(row.str("sizable_cover") ?: row.str("cover"))
            SongType.WY -> cover(row.str("picUrl"))
            SongType.QQ -> cover(row.str("pic") ?: row.str("cover")) ?: qqAlbum(id)
            else -> null
        }
        val date = row.str("publish_date") ?: row.str("time_public") ?: row.str("publishDate") ?:
            row.count("publishTime")?.takeIf { it > 0 }?.let {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date(it))
            }
        val count = row.count("total_num") ?: row.count("song_count") ?: row.count("audio_count") ?: row.count("size")
        val artists = (row.arr("authors") + row.arr("artists")).mapNotNull { summary(source, it)?.ref }.distinctBy { it.key }
        return ArtistAlbum(key, name, image, date, count, artists)
    }

    fun <T> page(items: List<T>, rawCount: Int, total: Long?, next: Int, consumed: Long, explicitMore: Boolean?): ArtistPage<T> {
        val more = rawCount > 0 && (explicitMore ?: (total?.let { consumed < it } ?: true))
        return ArtistPage(items, total, more, next.toString().takeIf { more })
    }

    fun <T> mapped(raw: List<JsonObject>, transform: (JsonObject) -> T?): List<T> {
        val items = raw.mapNotNull(transform)
        check(raw.isEmpty() || items.isNotEmpty()) { "接口数据格式无效" }
        return items
    }

    /** QQ 百科仅解析有界 CDATA/文本；不执行 XML 外部实体。 */
    fun wikiIntro(wiki: String?): String? {
        if (wiki.isNullOrBlank() || wiki.length > 2_000_000) return null
        return Regex("<desc>\\s*<!\\[CDATA\\[(.*?)]]>\\s*</desc>", RegexOption.DOT_MATCHES_ALL)
            .find(wiki)?.groupValues?.getOrNull(1)?.trim()?.takeIf(String::isNotBlank)
    }
}
