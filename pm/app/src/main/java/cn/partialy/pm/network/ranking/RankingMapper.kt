package cn.partialy.pm.network.ranking

import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.model.ranking.RankingDetailPage
import cn.partialy.pm.model.ranking.RankingHubData
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingPreviewTrack
import cn.partialy.pm.model.ranking.RankingSection
import cn.partialy.pm.model.ranking.RankingSectionDisplayMode
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingSummaryItem
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.model.ranking.RankingVolOption
import cn.partialy.pm.model.ranking.RankingWyNewAlbumsData
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * KG / WY / QQ 三源榜单响应映射器。
 * 严格遵循跨端契约与字段容错规则，不暴露上游原始路径或调试字段。
 */
object RankingMapper {

    private val brTagRegex = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val qqMediaMidRegex = Regex("""^[A-Za-z0-9_]{5,40}$""")

    /** 格式化播放/收听量：>=1亿 -> x.x亿，>=1万 -> x.x万，其余原值。 */
    fun formatPlayCount(count: Long): String {
        if (count <= 0L) return ""
        return when {
            count >= 100_000_000L -> formatDecimalUnit(count / 100_000_000.0, "亿")
            count >= 10_000L -> formatDecimalUnit(count / 10_000.0, "万")
            else -> count.toString()
        }
    }

    private fun formatDecimalUnit(value: Double, unit: String): String {
        val formatted = String.format(Locale.US, "%.1f", value)
        val trimmed = if (formatted.endsWith(".0")) formatted.dropLast(2) else formatted
        return "$trimmed$unit"
    }

    internal fun toHttps(raw: String?): String {
        val url = raw?.trim().orEmpty()
        if (url.isBlank() || url == "null") return ""
        return when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> "https://${url.removePrefix("http://")}"
            else -> url
        }
    }

    internal fun resolveKgCover(raw: String?, size: Int): String {
        val url = toHttps(raw)
        if (url.isBlank()) return ""
        return url.replace("{size}", size.toString())
    }

    internal fun cleanIntro(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace("\r\n", "\n")
            .replace(brTagRegex, "\n")
            .replace(htmlTagRegex, "")
            .trim()
    }

    private fun isMvChart(name: String): Boolean = name.contains("MV", ignoreCase = true)

    private fun formatDateMillis(millis: Long): String {
        if (millis <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }
        return sdf.format(Date(millis))
    }

    // ==================== Json 辅助 ====================

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): List<JsonObject> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .orEmpty()

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.long(key: String): Long? {
        val el = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching {
            val prim = el.asJsonPrimitive
            if (prim.isNumber) prim.asLong else prim.asString.trim().toLong()
        }.getOrNull()
    }

    private fun JsonObject.int(key: String): Int? = long(key)?.toInt()

    // ==================== KG ====================

    fun mapKgHub(raw: JsonObject): RankingHubData {
        val list = raw.obj("data")?.arr("info").orEmpty()
        val byClassify = LinkedHashMap<Int, MutableList<RankingSummaryItem>>()
        for (item in list) {
            val rankId = item.str("rankid") ?: continue
            val name = item.str("rankname") ?: continue
            if (isMvChart(name)) continue
            val classify = item.int("classify") ?: continue
            val rankCid = item.long("rank_cid")
            val newCycle = item.int("new_cycle")
            val updateText = if (newCycle == 1800) {
                "每30分钟更新"
            } else {
                item.str("update_frequency").orEmpty()
            }
            val firstSongCover = item.arr("songinfo").firstOrNull()
                ?.obj("trans_param")
                ?.str("union_cover")
                ?.let { resolveKgCover(it, 240) }
                .orEmpty()
                .ifBlank { resolveKgCover(item.str("album_img_9"), 240) }
            val coverUrl = if (classify == 1) {
                firstSongCover.ifBlank { resolveKgCover(item.str("imgurl") ?: item.str("img_cover") ?: item.str("img_9"), 240) }
            } else {
                resolveKgCover(item.str("imgurl") ?: item.str("img_cover") ?: item.str("img_9"), 240)
            }
            val cardCoverUrl = resolveKgCover(item.str("img_9") ?: item.str("banner_9") ?: item.str("img_cover") ?: item.str("imgurl"), 400)
            val previews = item.arr("songinfo").take(3).mapIndexedNotNull { idx, song ->
                val author = song.str("author").orEmpty()
                val rawTitle = song.str("name") ?: song.str("songname")?.let {
                    if (author.isNotBlank()) it.removePrefix("$author - ").trim() else it
                } ?: return@mapIndexedNotNull null
                RankingPreviewTrack(rank = idx + 1, title = rawTitle, artist = author)
            }
            val supportsVol = item.int("isvol") == 1 || item.int("has_vol") == 1 ||
                item.str("has_vol")?.equals("true", ignoreCase = true) == true
            val summary = RankingSummaryItem(
                source = RankingSource.KG,
                id = rankId,
                secondaryId = rankCid,
                name = name,
                updateText = updateText,
                playCountText = formatPlayCount(item.long("play_times") ?: 0L),
                coverUrl = coverUrl,
                cardCoverUrl = cardCoverUrl,
                coverColor = item.str("album_cover_color"),
                totalCount = item.int("total_song") ?: item.int("song_count") ?: 0,
                intro = cleanIntro(item.str("intro")),
                supportsVol = supportsVol,
                updateCycleSec = newCycle ?: 0,
                previewTracks = previews,
            )
            byClassify.getOrPut(classify) { ArrayList() }.add(summary)
        }

        val sections = ArrayList<RankingSection>(6)
        // classify == 1 的全部主榜依次完整归入，严禁截断
        byClassify[1]?.takeIf { it.isNotEmpty() }?.let {
            sections.add(RankingSection("kg_main", "排行榜", RankingSectionDisplayMode.WIDE_LIST, it))
        }
        val gridOrder = listOf(
            2 to ("kg_region" to "地区榜"),
            5 to ("kg_style" to "曲风榜"),
            3 to ("kg_feature" to "特色榜"),
            4 to ("kg_global" to "全球榜"),
        )
        for ((classify, meta) in gridOrder) {
            byClassify[classify]?.takeIf { it.isNotEmpty() }?.let {
                sections.add(RankingSection(meta.first, meta.second, RankingSectionDisplayMode.GRID_3, it))
            }
        }
        sections.add(RankingSection("kg_new_songs", "新歌速递", RankingSectionDisplayMode.NEW_SONGS))
        return RankingHubData(source = RankingSource.KG, sections = sections)
    }

    fun mapKgDetailPage(raw: JsonObject, page: Int, pageSize: Int): RankingDetailPage {
        val data = raw.obj("data")
        val songList = data?.arr("songlist").orEmpty()
        val total = data?.int("total") ?: raw.int("total") ?: songList.size
        val offset = ((page.coerceAtLeast(1)) - 1) * pageSize.coerceAtLeast(1)

        var issueText: String? = null
        var updateText: String? = null
        val tracks = ArrayList<RankingTrackItem>(songList.size)
        songList.forEachIndexed { idx, row ->
            val business = row.obj("business")
            val transObj = row.obj("trans_obj")
            if (issueText == null) {
                business?.str("issue")?.takeIf { it.isNotBlank() && it != "0" }?.let {
                    issueText = "第${it}期"
                }
            }
            if (updateText == null) {
                business?.str("rank_id_publish_date")?.let { updateText = it }
            }
            val rank = business?.int("sort")?.takeIf { it > 0 }
                ?: transObj?.int("rank_show_sort")?.takeIf { it > 0 }
                ?: (offset + idx + 1)
            val song = mapKgAudioSong(row) ?: return@forEachIndexed
            tracks.add(RankingTrackItem(rank = rank, song = song))
        }
        val hasMore = songList.isNotEmpty() && (offset + songList.size < total)
        return RankingDetailPage(
            total = total,
            hasMore = hasMore,
            tracks = tracks,
            updateText = updateText,
            issueText = issueText,
        )
    }

    private fun mapKgAudioSong(row: JsonObject): SongInfo? {
        val deprecated = row.obj("deprecated")
        val audioInfo = row.obj("audio_info")
        val albumInfo = row.obj("album_info")
        val hash = deprecated?.str("hash")
            ?: audioInfo?.str("hash_128")
            ?: row.str("hash")
            ?: return null
        val title = row.str("songname") ?: row.str("name") ?: return null
        val authors = row.arr("authors").mapNotNull {
            ArtistRef.create(SongType.KG, it.str("author_id"), it.str("author_name"), resolveKgCover(it.str("sizable_avatar"), 240))
        }.distinctBy { it.key }
        val artist = row.str("author_name") ?: authors.joinToString(" / ") { it.name }
        val durationMs = audioInfo?.long("duration_128")?.takeIf { it > 0L }
            ?: deprecated?.long("duration")?.takeIf { it > 0L }
            ?: row.long("timelength")?.takeIf { it > 0L }
        val mixSongId = row.str("album_audio_id")?.takeIf { it != "0" }
        val cover = resolveKgCover(albumInfo?.str("sizable_cover") ?: row.str("album_sizable_cover"), 240)
        return SongInfo(
            id = hash,
            type = SongType.KG,
            name = title,
            artist = artist,
            coverUrl = cover,
            album = albumInfo?.str("album_name") ?: row.str("album_name"),
            duration = durationMs?.let { ((it + 500L) / 1000L).toInt() },
            durationMs = durationMs,
            kgMixSongId = mixSongId,
            artists = authors.takeIf { it.isNotEmpty() },
        )
    }

    fun mapKgVols(raw: JsonObject): List<RankingVolOption> {
        val groups = raw.obj("data")?.arr("info").orEmpty()
        val result = ArrayList<RankingVolOption>()
        for (group in groups) {
            val year = group.int("year") ?: continue
            for (vol in group.arr("vols")) {
                val volId = vol.long("volid") ?: continue
                val label = vol.str("outer_text") ?: vol.str("voltitle") ?: vol.str("volname") ?: continue
                val publishTime = vol.str("voltime").orEmpty()
                result.add(RankingVolOption(year = year, volId = volId, label = label, publishTime = publishTime))
            }
        }
        return result
    }

    fun mapKgNewSongs(raw: JsonObject): List<RankingTrackItem> {
        val dataEl = raw.get("data") ?: return emptyList()
        // 分页越界时上游会返回 {}，必须先检查 isJsonArray
        if (!dataEl.isJsonArray) return emptyList()
        val result = ArrayList<RankingTrackItem>()
        dataEl.asJsonArray.forEachIndexed { idx, el ->
            if (!el.isJsonObject) return@forEachIndexed
            val row = el.asJsonObject
            val hash = row.str("hash") ?: row.str("hash_128") ?: return@forEachIndexed
            val title = row.str("songname") ?: return@forEachIndexed
            val authors = row.arr("authors").mapNotNull {
                ArtistRef.create(SongType.KG, it.str("author_id"), it.str("author_name"), resolveKgCover(it.str("sizable_avatar"), 240))
            }.distinctBy { it.key }
            val artist = row.str("author_name") ?: authors.joinToString(" / ") { it.name }
            val durationMs = row.long("timelength")?.takeIf { it > 0L }
                ?: row.long("timelength_128")?.takeIf { it > 0L }
            val rank = row.int("sort")?.takeIf { it > 0 } ?: (idx + 1)
            val song = SongInfo(
                id = hash,
                type = SongType.KG,
                name = title,
                artist = artist,
                coverUrl = resolveKgCover(row.str("album_sizable_cover"), 240),
                album = row.str("album_name"),
                duration = durationMs?.let { ((it + 500L) / 1000L).toInt() },
                durationMs = durationMs,
                kgMixSongId = row.str("album_audio_id")?.takeIf { it != "0" },
                artists = authors.takeIf { it.isNotEmpty() },
            )
            result.add(RankingTrackItem(rank = rank, song = song))
        }
        return result
    }

    // ==================== WY ====================

    fun mapWyHub(
        detailRaw: JsonObject,
        v2Raw: JsonObject? = null,
        artistRaw: JsonObject? = null,
        albumRaw: JsonObject? = null,
    ): RankingHubData {
        val sections = ArrayList<RankingSection>()
        val detailList = detailRaw.arr("list")
        val seenIds = LinkedHashSet<Long>()
        val v2SongCoverById = LinkedHashMap<Long, String>()
        if (v2Raw != null) {
            for (group in v2Raw.arr("data")) {
                for (item in group.arr("list")) {
                    val idLong = item.long("id") ?: 0L
                    val songCover = toHttps(item.str("songCoverImgUrl"))
                    if (idLong > 0L && songCover.isNotBlank() && !v2SongCoverById.containsKey(idLong)) {
                        v2SongCoverById[idLong] = songCover
                    }
                }
            }
        }
        val officialItems = detailList
            .filter { it.arr("tracks").isNotEmpty() }
            .take(4)
            .mapNotNull { item ->
                val idLong = item.long("id")?.takeIf { it > 0L } ?: return@mapNotNull null
                val name = item.str("name") ?: return@mapNotNull null
                if (isMvChart(name)) return@mapNotNull null
                seenIds.add(idLong)
                val officialCover = toHttps(item.str("coverImgUrl"))
                val cover = v2SongCoverById[idLong].orEmpty().ifBlank { officialCover }
                val previews = item.arr("tracks").take(3).mapIndexedNotNull { idx, tr ->
                    val title = tr.str("first") ?: return@mapIndexedNotNull null
                    val artist = tr.str("second").orEmpty()
                    RankingPreviewTrack(rank = idx + 1, title = title, artist = artist)
                }
                RankingSummaryItem(
                    source = RankingSource.WY,
                    id = idLong.toString(),
                    name = name,
                    updateText = item.str("updateFrequency").orEmpty(),
                    playCountText = formatPlayCount(item.long("playCount") ?: 0L),
                    coverUrl = cover,
                    cardCoverUrl = officialCover,
                    totalCount = item.int("trackCount") ?: 0,
                    intro = cleanIntro(item.str("description")),
                    previewTracks = previews,
                )
            }
        if (officialItems.isNotEmpty()) {
            sections.add(RankingSection("wy_official", "官方榜", RankingSectionDisplayMode.WIDE_LIST, officialItems))
        }

        sections.add(RankingSection("wy_derivative", "衍生榜单", RankingSectionDisplayMode.WY_DERIVATIVE))

        if (v2Raw != null) {
            for (group in v2Raw.arr("data")) {
                val categoryCode = group.str("categoryCode").orEmpty()
                if (categoryCode.equals("OFFICIAL", ignoreCase = true)) continue
                val groupName = group.str("name") ?: continue
                val items = group.arr("list").mapNotNull { item ->
                    val targetType = item.str("targetType").orEmpty()
                    val idLong = item.long("id") ?: 0L
                    if (!targetType.equals("PLAYLIST", ignoreCase = true) || idLong <= 0L) {
                        return@mapNotNull null
                    }
                    val name = item.str("name") ?: return@mapNotNull null
                    if (isMvChart(name)) return@mapNotNull null
                    seenIds.add(idLong)
                    val cover = toHttps(item.str("coverUrl"))
                    RankingSummaryItem(
                        source = RankingSource.WY,
                        id = idLong.toString(),
                        name = name,
                        updateText = item.str("updateFrequency").orEmpty(),
                        coverUrl = cover,
                        cardCoverUrl = cover,
                    )
                }
                if (items.isNotEmpty()) {
                    val key = "wy_${categoryCode.lowercase(Locale.US).ifBlank { groupName.hashCode().toString() }}"
                    sections.add(RankingSection(key, groupName, RankingSectionDisplayMode.GRID_3, items))
                }
            }
        }

        val moreItems = detailList.mapNotNull { item ->
            val idLong = item.long("id")?.takeIf { it > 0L } ?: return@mapNotNull null
            if (seenIds.contains(idLong)) return@mapNotNull null
            val name = item.str("name") ?: return@mapNotNull null
            if (isMvChart(name)) return@mapNotNull null
            seenIds.add(idLong)
            val cover = toHttps(item.str("coverImgUrl"))
            RankingSummaryItem(
                source = RankingSource.WY,
                id = idLong.toString(),
                name = name,
                updateText = item.str("updateFrequency").orEmpty(),
                playCountText = formatPlayCount(item.long("playCount") ?: 0L),
                coverUrl = cover,
                cardCoverUrl = cover,
                totalCount = item.int("trackCount") ?: 0,
                intro = cleanIntro(item.str("description")),
            )
        }
        if (moreItems.isNotEmpty()) {
            sections.add(RankingSection("wy_more_all", "更多榜单", RankingSectionDisplayMode.GRID_3, moreItems))
        }

        val artists = artistRaw?.let(::mapWyArtists).orEmpty()
        val artistUpdateText = detailRaw.obj("artistToplist")?.str("updateFrequency").orEmpty()
            .ifBlank { formatDateMillis(artistRaw?.obj("list")?.long("updateTime") ?: 0L) }
        val albums = albumRaw?.let(::mapWyNewAlbums).orEmpty()

        return RankingHubData(
            source = RankingSource.WY,
            sections = sections,
            wyArtists = artists,
            wyNewAlbums = albums,
            wyArtistUpdateText = artistUpdateText,
        )
    }

    fun mapWyDetailPage(raw: JsonObject): RankingDetailPage {
        val playlist = raw.obj("playlist")
        val rawTracks = playlist?.arr("tracks").orEmpty()
        val tracks = ArrayList<RankingTrackItem>(rawTracks.size)
        rawTracks.forEachIndexed { idx, row ->
            val id = row.long("id")?.takeIf { it > 0L }?.toString() ?: return@forEachIndexed
            val name = row.str("name") ?: return@forEachIndexed
            val artistRefs = row.arr("ar").mapNotNull {
                ArtistRef.create(SongType.WY, it.str("id"), it.str("name"))
            }.distinctBy { it.key }
            val artist = artistRefs.joinToString(" / ") { it.name }
            val albumObj = row.obj("al")
            val durationMs = row.long("dt")?.takeIf { it > 0L }
            val song = SongInfo(
                id = id,
                type = SongType.WY,
                name = name,
                artist = artist,
                coverUrl = toHttps(albumObj?.str("picUrl")),
                album = albumObj?.str("name"),
                duration = durationMs?.let { ((it + 500L) / 1000L).toInt() },
                durationMs = durationMs,
                artists = artistRefs.takeIf { it.isNotEmpty() },
            )
            tracks.add(RankingTrackItem(rank = idx + 1, song = song))
        }
        val updateTime = playlist?.long("updateTime") ?: 0L
        val updateText = playlist?.str("updateFrequency")
            ?: formatDateMillis(updateTime).takeIf { it.isNotBlank() }
        return RankingDetailPage(
            total = playlist?.int("trackCount") ?: tracks.size,
            hasMore = false,
            tracks = tracks,
            titleDetail = playlist?.str("name"),
            updateText = updateText,
            playCountText = formatPlayCount(playlist?.long("playCount") ?: 0L).takeIf { it.isNotBlank() },
            coverUrl = toHttps(playlist?.str("coverImgUrl")).takeIf { it.isNotBlank() },
            intro = cleanIntro(playlist?.str("description")).takeIf { it.isNotBlank() },
        )
    }

    fun mapWyNewSongs(raw: JsonObject): List<RankingTrackItem> {
        val rows = raw.arr("data")
        val result = ArrayList<RankingTrackItem>(rows.size)
        rows.forEachIndexed { idx, row ->
            val id = row.long("id")?.takeIf { it > 0L }?.toString() ?: return@forEachIndexed
            val name = row.str("name") ?: return@forEachIndexed
            val artistRefs = row.arr("artists").mapNotNull {
                ArtistRef.create(SongType.WY, it.str("id"), it.str("name"))
            }.distinctBy { it.key }
            val artist = artistRefs.joinToString(" / ") { it.name }
            val albumObj = row.obj("album")
            val durationMs = row.long("duration")?.takeIf { it > 0L }
            val song = SongInfo(
                id = id,
                type = SongType.WY,
                name = name,
                artist = artist,
                coverUrl = toHttps(albumObj?.str("picUrl") ?: albumObj?.str("blurPicUrl")),
                album = albumObj?.str("name"),
                duration = durationMs?.let { ((it + 500L) / 1000L).toInt() },
                durationMs = durationMs,
                artists = artistRefs.takeIf { it.isNotEmpty() },
            )
            result.add(RankingTrackItem(rank = idx + 1, song = song))
        }
        return result
    }

    fun mapWyArtists(raw: JsonObject): List<RankingArtistItem> {
        val artists = raw.obj("list")?.arr("artists").orEmpty()
        return artists.mapIndexedNotNull { idx, row ->
            val id = row.long("id")?.takeIf { it > 0L }?.toString() ?: return@mapIndexedNotNull null
            val name = row.str("name") ?: return@mapIndexedNotNull null
            val score = row.long("score") ?: 0L
            val scoreText = if (score > 0L) "热度 ${formatPlayCount(score)}" else ""
            RankingArtistItem(
                rank = idx + 1,
                id = id,
                name = name,
                picUrl = toHttps(row.str("picUrl") ?: row.str("img1v1Url")),
                scoreText = scoreText,
            )
        }
    }

    fun mapWyNewAlbumsCatalog(raw: JsonObject): RankingWyNewAlbumsData {
        val rawWeek = raw.arr("weekData")
        val rawMonth = raw.arr("monthData")
        val weekSource = if (rawWeek.isEmpty() && rawMonth.isEmpty()) raw.arr("albums") else rawWeek
        val seenIds = LinkedHashSet<String>()
        val weekAlbums = ArrayList<RankingNewAlbumItem>(weekSource.size)
        for (row in weekSource) {
            val item = parseWyNewAlbumItem(row) ?: continue
            if (seenIds.add(item.id)) {
                weekAlbums.add(item)
            }
        }
        val monthAlbums = ArrayList<RankingNewAlbumItem>(rawMonth.size)
        for (row in rawMonth) {
            val item = parseWyNewAlbumItem(row) ?: continue
            if (seenIds.add(item.id)) {
                monthAlbums.add(item)
            }
        }
        return RankingWyNewAlbumsData(
            weekAlbums = weekAlbums,
            monthAlbums = monthAlbums,
        )
    }

    private fun parseWyNewAlbumItem(row: JsonObject): RankingNewAlbumItem? {
        val id = row.long("id")?.takeIf { it > 0L }?.toString() ?: return null
        val name = row.str("name") ?: return null
        val artist = row.arr("artists")
            .mapNotNull { it.str("name") }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" / ")
            ?: row.obj("artist")?.str("name").orEmpty()
        return RankingNewAlbumItem(
            id = id,
            name = name,
            artist = artist,
            coverUrl = toHttps(row.str("picUrl") ?: row.str("blurPicUrl")),
            areaId = row.int("areaId") ?: 0,
            publishTime = row.long("publishTime") ?: 0L,
            albumType = row.str("type").orEmpty(),
        )
    }

    fun mapWyNewAlbums(raw: JsonObject, limit: Int = 12): List<RankingNewAlbumItem> =
        mapWyNewAlbumsCatalog(raw).preview(limit)

    // ==================== QQ ====================

    fun mapQqHub(raw: JsonObject): RankingHubData {
        val groups = raw.obj("data")?.arr("group").orEmpty()
        val sections = ArrayList<RankingSection>(groups.size)
        for (group in groups) {
            val groupName = group.str("name") ?: continue
            val groupId = group.str("id") ?: groupName.hashCode().toString()
            val displayMode = if (groupName == "巅峰榜") {
                RankingSectionDisplayMode.WIDE_LIST
            } else {
                RankingSectionDisplayMode.GRID_3
            }
            val items = group.arr("toplist").mapNotNull { item ->
                val id = item.long("id")?.takeIf { it > 0L }?.toString() ?: return@mapNotNull null
                val name = item.str("name") ?: return@mapNotNull null
                if (isMvChart(name)) return@mapNotNull null
                val rawSongs = item.arr("songs")
                // 过滤预览歌曲全为 id == 0 的异常榜（如 Global-K Chart）
                if (rawSongs.isNotEmpty() && rawSongs.all { (it.long("id") ?: 0L) == 0L }) {
                    return@mapNotNull null
                }
                val previews = rawSongs.take(3).mapIndexedNotNull { idx, song ->
                    val title = song.str("name") ?: return@mapIndexedNotNull null
                    val artist = song.str("singer_name").orEmpty()
                    val rank = song.int("rank")?.takeIf { it > 0 } ?: (idx + 1)
                    RankingPreviewTrack(rank = rank, title = title, artist = artist)
                }
                val frontCover = toHttps(item.str("front_pic_url") ?: item.str("head_pic_url"))
                val headCover = toHttps(item.str("head_pic_url") ?: item.str("front_pic_url"))
                val firstSongCover = toHttps(rawSongs.firstOrNull()?.str("cover"))
                val coverUrl = if (displayMode == RankingSectionDisplayMode.WIDE_LIST) {
                    firstSongCover.ifBlank { frontCover }
                } else {
                    frontCover
                }
                RankingSummaryItem(
                    source = RankingSource.QQ,
                    id = id,
                    name = name,
                    updateText = item.str("update_time").orEmpty().ifBlank { item.str("period").orEmpty() },
                    playCountText = formatPlayCount(item.long("listen_num") ?: 0L),
                    coverUrl = coverUrl,
                    cardCoverUrl = headCover,
                    totalCount = item.int("total_num") ?: 0,
                    intro = cleanIntro(item.str("intro")),
                    previewTracks = previews,
                )
            }
            if (items.isNotEmpty()) {
                sections.add(RankingSection("qq_$groupId", groupName, displayMode, items))
            }
        }
        return RankingHubData(source = RankingSource.QQ, sections = sections)
    }

    fun mapQqDetailPage(raw: JsonObject, page: Int, pageSize: Int): RankingDetailPage {
        val data = raw.obj("data")
        val info = data?.obj("info")
        val songRows = data?.arr("songs").orEmpty()
        val total = info?.int("total_num") ?: songRows.size
        val offset = ((page.coerceAtLeast(1)) - 1) * pageSize.coerceAtLeast(1)

        val tracks = ArrayList<RankingTrackItem>(songRows.size)
        songRows.forEachIndexed { idx, row ->
            val song = mapQqSong(row) ?: return@forEachIndexed
            tracks.add(RankingTrackItem(rank = offset + idx + 1, song = song))
        }
        val hasMore = songRows.isNotEmpty() && (offset + songRows.size < total)
        return RankingDetailPage(
            total = total,
            hasMore = hasMore,
            tracks = tracks,
            titleDetail = info?.str("title_detail") ?: info?.str("name"),
            updateText = info?.str("update_time"),
            playCountText = formatPlayCount(info?.long("listen_num") ?: 0L).takeIf { it.isNotBlank() },
            coverUrl = toHttps(info?.str("head_pic_url") ?: info?.str("front_pic_url")).takeIf { it.isNotBlank() },
            issueText = info?.str("period")?.takeIf { it.isNotBlank() },
            intro = cleanIntro(info?.str("intro")).takeIf { it.isNotBlank() },
        )
    }

    private fun mapQqSong(row: JsonObject): SongInfo? {
        val mid = row.str("mid") ?: return null
        val name = row.str("name") ?: row.str("title") ?: return null
        val singers = row.arr("singer")
        val artistRefs = singers.mapNotNull {
            ArtistRef.create(SongType.QQ, it.str("mid"), it.str("name"))
        }.distinctBy { it.key }
        val artist = artistRefs.joinToString(" / ") { it.name }
        val albumObj = row.obj("album")
        val albumPmid = albumObj?.str("pmid")?.takeIf { qqMediaMidRegex.matches(it) }
        val albumMid = albumObj?.str("mid")?.takeIf { qqMediaMidRegex.matches(it) }
        val coverMid = albumPmid ?: albumMid
        val coverUrl = if (coverMid != null) {
            "https://y.gtimg.cn/music/photo_new/T002R300x300M000${coverMid}.jpg"
        } else {
            val firstSingerMid = singers.firstOrNull()?.str("mid")?.takeIf { qqMediaMidRegex.matches(it) }
            if (firstSingerMid != null) {
                "https://y.gtimg.cn/music/photo_new/T001R300x300M000${firstSingerMid}.jpg"
            } else {
                ""
            }
        }
        val intervalSec = row.int("interval")?.takeIf { it > 0 }
        val durationMs = intervalSec?.let { it.toLong() * 1000L }
        val mediaMid = row.obj("file")?.str("media_mid")?.takeIf { qqMediaMidRegex.matches(it) }
        val songId = row.long("id")?.takeIf { it > 0L }?.toString()
        val songType = row.int("type")?.takeIf { it in 0..1000 }?.toString()
        val extra = LinkedHashMap<String, String>(5).apply {
            put("songmid", mid)
            if (songId != null) put("song_id", songId)
            if (mediaMid != null) put("media_mid", mediaMid)
            if (songType != null) put("song_type", songType)
            if (albumMid != null) put("album_mid", albumMid)
        }
        return SongInfo(
            id = mid,
            type = SongType.QQ,
            name = name,
            artist = artist,
            coverUrl = coverUrl,
            album = albumObj?.str("name") ?: albumObj?.str("title"),
            duration = intervalSec,
            durationMs = durationMs,
            musicServiceExtra = extra,
            artists = artistRefs.takeIf { it.isNotEmpty() },
        )
    }
}
