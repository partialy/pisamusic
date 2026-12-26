package cn.partialy.pm.network.fm

import androidx.annotation.Keep
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.KgKrmAudioItem
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.qq.QqSongDto
import cn.partialy.pm.network.qq.QqTrackMapper
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

@Keep
data class QqGuessRecommendData(
    val songs: List<QqSongDto>? = null,
)

@Keep
data class QqSimilarTagDto(
    val id: Long? = null,
    val tag: String? = null,
    val tagid: Int? = null,
)

@Keep
data class QqSimilarGroupDto(
    @SerializedName("title_template") val titleTemplate: String? = null,
    @SerializedName("title_content") val titleContent: String? = null,
    val song: List<QqSongDto>? = null,
)

@Keep
data class QqSimilarSongsData(
    val tag: List<QqSimilarTagDto>? = null,
    val song: List<QqSimilarGroupDto>? = null,
)

internal data class RawKgFmStationSong(
    val hash: String,
    val rawName: String,
    val albumAudioId: String,
    val albumId: String?,
    val durationMs: Long?,
    val fallbackCover: String,
)

internal data class RawKgFmStationBatch(
    val songs: List<RawKgFmStationSong>,
    val nextOffset: Int?,
)

private val thirdPartyPlatformPrefixRegex = Regex("(QQ音乐|酷狗音乐|网易云音乐|酷狗|网易云|QQ)", RegexOption.IGNORE_CASE)

internal fun sanitizeFmLabel(raw: String?): String =
    raw?.trim().orEmpty()
        .replace(thirdPartyPlatformPrefixRegex, "")
        .trim()

private fun normalizeRemoteCover(raw: String?): String {
    val trimmed = raw?.trim().orEmpty()
    return when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
        else -> trimmed
    }
}

private fun JsonObject.str(vararg keys: String): String? {
    for (key in keys) {
        val el = get(key) ?: continue
        if (el.isJsonNull) continue
        val v = runCatching { el.asString }.getOrNull()?.trim()
        if (!v.isNullOrEmpty()) return v
    }
    return null
}

private fun JsonObject.lng(vararg keys: String): Long? {
    for (key in keys) {
        val el = get(key) ?: continue
        if (el.isJsonNull) continue
        val v = runCatching {
            if (el.isJsonPrimitive) {
                val p = el.asJsonPrimitive
                when {
                    p.isNumber -> p.asLong
                    p.isString -> p.asString.trim().toLongOrNull()
                    else -> null
                }
            } else {
                null
            }
        }.getOrNull()
        if (v != null) return v
    }
    return null
}

private fun JsonObject.int(vararg keys: String): Int? = lng(*keys)?.toInt()

private fun JsonObject.obj(key: String): JsonObject? =
    get(key)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.arr(key: String): JsonArray? =
    get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

internal fun parseKgConceptScenes(json: JsonObject): List<KgConceptScene> {
    val rawScenes = json.obj("data")?.arr("scenes") ?: return KgConceptScene.FALLBACK_SCENES
    val parsed = rawScenes.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val tagId = obj.int("tagid") ?: return@mapNotNull null
        val rawName = obj.str("scene_name") ?: return@mapNotNull null
        val cleanName = rawName.replace(Regex("\\s*Radio\\s*$", RegexOption.IGNORE_CASE), "").trim()
            .ifBlank { rawName }
        val sceneId = obj.str("scene_id") ?: "scene_$tagId"
        KgConceptScene(
            sceneId = sceneId,
            name = cleanName,
            tagId = tagId,
            freqMHz = 0f,
            iconUrl = obj.str("icon_url"),
            homeIconUrl = obj.str("home_icon_url"),
            homeIconDarkUrl = obj.str("home_icon_dark_url"),
        )
    }
    if (parsed.isEmpty()) return KgConceptScene.FALLBACK_SCENES
    val step = if (parsed.size > 1) (107.6f - 88.8f) / (parsed.size - 1) else 0f
    return parsed.mapIndexed { index, scene ->
        val freq = ((88.8f + step * index) * 10f).toInt() / 10f
        scene.copy(freqMHz = freq)
    }
}

internal fun parseKgConceptSceneSongs(json: JsonObject): List<SongInfo> {
    val list = json.obj("data")?.arr("list") ?: return emptyList()
    return list.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val audioInfo = obj.obj("audio_info")
        val albumInfo = obj.obj("album_info")
        val hash = obj.str("hash")
            ?: audioInfo?.str("hash", "hash_128", "hash_320", "hash_flac")
            ?: return@mapNotNull null
        val title = obj.str("songname", "song_name", "name") ?: return@mapNotNull null
        val authorsArr = obj.arr("authors")
        val artistRefs = authorsArr?.mapNotNull { authorEl ->
            val aObj = authorEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            ArtistRef.create(SongType.KG, aObj.str("author_id"), aObj.str("author_name").orEmpty())
        }?.distinctBy { it.key }?.takeIf { it.isNotEmpty() }
        val artist = obj.str("author_name")
            ?: artistRefs?.joinToString(" / ") { it.name }.orEmpty()
        // KG 保留 {size} 模板，显示层由 SongCoverUrl 展开尺寸
        val cover = albumInfo?.str("sizable_cover", "cover")
            ?: obj.str("sizable_cover", "cover").orEmpty()
        val mixSongId = obj.str("mixsongid", "mix_song_id", "album_audio_id")
        val durationMs = obj.lng("timelength")?.takeIf { it > 0L }
            ?: audioInfo?.lng("timelength")?.takeIf { it > 0L }
        SongInfo(
            id = hash,
            type = SongType.KG,
            name = title,
            artist = artist,
            coverUrl = cover,
            album = albumInfo?.str("album_name") ?: obj.str("album_name"),
            duration = durationMs?.let { (it / 1000L).toInt().takeIf { sec -> sec > 0 } },
            durationMs = durationMs,
            kgMixSongId = mixSongId,
            artists = artistRefs,
        )
    }
}

internal fun parseKgPersonalFmSongs(json: JsonObject): List<SongInfo> {
    val list = json.obj("data")?.arr("song_list") ?: return emptyList()
    return list.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val hash = obj.str("hash", "hash_128", "hash_320", "hash_flac") ?: return@mapNotNull null
        val title = obj.str("songname", "official_songname", "name") ?: return@mapNotNull null
        val artist = obj.str("author_name").orEmpty()
        val cover = obj.str("sizable_cover", "cover").orEmpty()
        val mixSongId = obj.str("mixsongid", "mix_song_id", "album_audio_id")
        val durationSec = obj.int("time_length", "timelength")?.let { raw ->
            if (raw > 3600) raw / 1000 else raw
        }?.takeIf { it > 0 }
        val durationMs = durationSec?.let { it * 1000L }
        SongInfo(
            id = hash,
            type = SongType.KG,
            name = title,
            artist = artist,
            coverUrl = cover,
            album = obj.str("album_name"),
            duration = durationSec,
            durationMs = durationMs,
            kgMixSongId = mixSongId,
        )
    }
}

internal fun parseKgFmClasses(json: JsonObject): List<KgFmCategory> {
    val classList = json.obj("data")?.arr("class_list") ?: return emptyList()
    return classList.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val classId = obj.str("classid") ?: return@mapNotNull null
        val className = obj.str("classname") ?: return@mapNotNull null
        val fmList = obj.arr("fmlist") ?: return@mapNotNull null
        val stations = fmList.mapNotNull { fmEl ->
            val fm = fmEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            parseKgFmStation(fm, className)
        }
        if (stations.isEmpty()) null else KgFmCategory(classId, className, stations)
    }
}

internal fun parseKgFmRecommend(json: JsonObject): List<KgFmStation> {
    val list = json.arr("data") ?: return emptyList()
    return list.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        parseKgFmStation(obj, obj.str("classname") ?: "精选")
    }
}

private fun parseKgFmStation(obj: JsonObject, className: String): KgFmStation? {
    val fmId = obj.str("fmid") ?: return null
    val name = obj.str("fmname", "name")
        ?: obj.arr("rcmdlist")?.firstOrNull()?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.str("fmname", "name")
        ?: return null
    val fmType = obj.int("fmtype") ?: 2
    val coverUrl = obj.str("imgurl", "banner")
    val previewSong = obj.arr("songlist")?.firstOrNull()?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.let { s ->
        s.str("name")?.substringAfter(" - ")?.trim()?.takeIf(String::isNotBlank)
    } ?: obj.str("description")
    return KgFmStation(
        fmId = fmId,
        fmType = fmType,
        name = name,
        className = className,
        coverUrl = coverUrl,
        previewSongName = previewSong,
    )
}

internal fun parseKgFmStationSongsRaw(json: JsonObject): RawKgFmStationBatch {
    val firstBlock = json.arr("data")?.firstOrNull()?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: return RawKgFmStationBatch(emptyList(), null)
    val nextOffset = firstBlock.int("offset")
    val songsArr = firstBlock.arr("songs") ?: return RawKgFmStationBatch(emptyList(), nextOffset)
    val items = songsArr.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val hash = obj.str("hash", "320hash", "hashflac") ?: return@mapNotNull null
        val rawName = obj.str("name").orEmpty()
        val albumAudioId = obj.str("album_audio_id").orEmpty()
        val durationMs = obj.lng("time", "320time")?.takeIf { it > 0L }
        val fallbackCover = obj.obj("trans_param")?.str("union_cover").orEmpty()
        RawKgFmStationSong(
            hash = hash,
            rawName = rawName,
            albumAudioId = albumAudioId,
            albumId = obj.str("album_id"),
            durationMs = durationMs,
            fallbackCover = fallbackCover,
        )
    }
    return RawKgFmStationBatch(items, nextOffset)
}

internal fun mergeKgFmStationSongsWithKrm(
    raw: List<RawKgFmStationSong>,
    krmItems: List<KgKrmAudioItem>,
): List<SongInfo> {
    val krmMap = HashMap<String, KgKrmAudioItem>(krmItems.size * 2)
    for (item in krmItems) {
        val id = item.base?.albumAudioId?.trim().orEmpty()
        if (id.isNotEmpty()) krmMap[id] = item
    }
    return raw.mapNotNull { entry ->
        val krm = entry.albumAudioId.takeIf(String::isNotBlank)?.let(krmMap::get)
        val splitParts = entry.rawName.split(" - ", limit = 2)
        val fallbackArtist = if (splitParts.size == 2) splitParts[0].trim() else ""
        val fallbackTitle = if (splitParts.size == 2) splitParts[1].trim() else entry.rawName.trim()

        val title = krm?.base?.songname?.trim()?.takeIf(String::isNotBlank) ?: fallbackTitle
        if (title.isBlank()) return@mapNotNull null
        val artistRefs = krm?.authors?.mapNotNull { author ->
            val b = author.base ?: return@mapNotNull null
            ArtistRef.create(SongType.KG, b.authorId, b.authorName.orEmpty())
        }?.distinctBy { it.key }?.takeIf { it.isNotEmpty() }
        val artist = krm?.base?.authorName?.trim()?.takeIf(String::isNotBlank)
            ?: artistRefs?.joinToString(" / ") { it.name }
            ?: fallbackArtist
        val album = krm?.base?.albumName?.trim()?.takeIf(String::isNotBlank)
            ?: krm?.albumInfo?.albumName?.trim()?.takeIf(String::isNotBlank)
        // 优先 KRM 封面（保留 {size} 模板），缺失时回退电台原曲 trans_param.union_cover
        val cover = krm?.albumInfo?.sizableCover?.trim()?.takeIf(String::isNotBlank)
            ?: krm?.albumInfo?.cover?.trim()?.takeIf(String::isNotBlank)
            ?: entry.fallbackCover
        val durationMs = krm?.audioInfo?.timelength?.takeIf { it > 0L } ?: entry.durationMs
        val hash = krm?.audioInfo?.hash?.trim()?.takeIf(String::isNotBlank) ?: entry.hash
        SongInfo(
            id = hash,
            type = SongType.KG,
            name = title,
            artist = artist,
            coverUrl = cover,
            album = album,
            duration = durationMs?.let { (it / 1000L).toInt().takeIf { sec -> sec > 0 } },
            durationMs = durationMs,
            kgMixSongId = entry.albumAudioId.takeIf(String::isNotBlank),
            artists = artistRefs,
        )
    }
}

internal fun parseWyFmSongs(json: JsonObject): List<SongInfo> {
    val dataEl = json.get("data") ?: return emptyList()
    val arr: JsonArray = when {
        dataEl.isJsonArray -> dataEl.asJsonArray
        dataEl.isJsonObject -> dataEl.asJsonObject.arr("dailySongs") ?: dataEl.asJsonObject.arr("songs") ?: return emptyList()
        else -> return emptyList()
    }
    return arr.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val id = obj.lng("id")?.takeIf { it > 0L } ?: return@mapNotNull null
        val title = obj.str("name") ?: return@mapNotNull null
        // 同时兼容 v1（artists/album/duration）与 v2（ar/al/dt）
        val artistsArr = obj.arr("ar") ?: obj.arr("artists")
        val artistRefs = artistsArr?.mapNotNull { aEl ->
            val aObj = aEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            ArtistRef.create(SongType.WY, aObj.lng("id")?.takeIf { it > 0L }?.toString(), aObj.str("name").orEmpty())
        }?.distinctBy { it.key }?.takeIf { it.isNotEmpty() }
        val artist = artistRefs?.joinToString(" / ") { it.name }.orEmpty()
        val albumObj = obj.obj("al") ?: obj.obj("album")
        val coverUrl = normalizeRemoteCover(albumObj?.str("picUrl", "blurPicUrl"))
        val durationMs = obj.lng("dt", "duration")?.takeIf { it > 0L }
        SongInfo(
            id = id.toString(),
            type = SongType.WY,
            name = title,
            artist = artist,
            coverUrl = coverUrl,
            album = albumObj?.str("name"),
            duration = durationMs?.let { (it / 1000L).toInt().takeIf { sec -> sec > 0 } },
            durationMs = durationMs,
            artists = artistRefs,
        )
    }
}

internal fun parseWyDailyStyleConfigs(json: JsonObject): List<WyDailyStyleDimension> {
    val categories = json.obj("data")?.arr("categorys") ?: return emptyList()
    return categories.mapNotNull { el ->
        val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val categoryId = obj.int("categoryId") ?: return@mapNotNull null
        val categoryName = obj.str("categoryName") ?: return@mapNotNull null
        val tagArr = obj.arr("tagVOList") ?: return@mapNotNull null
        val tags = tagArr.mapNotNull { tEl ->
            val tObj = tEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val tagId = tObj.int("tagId") ?: return@mapNotNull null
            val tagName = tObj.str("tagName") ?: return@mapNotNull null
            WyDailyStyleTag(
                tagId = tagId,
                tagName = tagName,
                categoryId = tObj.int("categoryId") ?: categoryId,
            )
        }
        if (tags.isEmpty()) null else WyDailyStyleDimension(categoryId, categoryName, tags)
    }
}

internal fun matchesWyDailyStyleTag(json: JsonObject, tag: WyDailyStyleTag): Boolean {
    val returned = json.obj("data")?.obj("tags") ?: return false
    if (returned.int("categoryId") != tag.categoryId) return false
    val tags = returned.arr("tagVOList") ?: return false
    val selected = tags.singleOrNull()?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return false
    return selected.int("tagId") == tag.tagId
}

internal fun parseQqSimilarBundle(seedSong: SongInfo, data: QqSimilarSongsData): QqSimilarBundle {
    val group = data.song?.firstOrNull()
    val template = group?.titleTemplate?.trim().orEmpty()
    val content = group?.titleContent?.trim().orEmpty()
    val reasonTitle = when {
        template.contains("{String}") && content.isNotBlank() ->
            template.replace("{String}", content)
        content.isNotBlank() -> "听「$content」的也在听"
        else -> "与「${seedSong.name}」相似"
    }
    val tags = data.tag.orEmpty()
        .mapNotNull { sanitizeFmLabel(it.tag).takeIf(String::isNotBlank) }
        .distinct()
        .take(5)
    val songs = group?.song.orEmpty()
        .mapNotNull { QqTrackMapper.toSearchTrackRow(it)?.toSongInfo() }
    return QqSimilarBundle(
        seedSong = seedSong,
        reasonTitle = sanitizeFmLabel(reasonTitle).ifBlank { "与「${seedSong.name}」相似" },
        tags = tags,
        songs = songs,
    )
}
