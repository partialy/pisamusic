package cn.partialy.pm.model

import android.content.Context
import androidx.annotation.StringRes
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.R

/**
 * 播放或下载使用的音质；可下载档位由 [downloadOptionsForSongType] 定义。
 * 网易分两类：song/url + br、song/url/v1 + level。
 */
sealed class DownloadQualityChoice {
    data class Kugou(val quality: String) : DownloadQualityChoice()

    /** 酷狗概念版独立音质（wire: kg-lite:<quality>）。 */
    data class KugouLite(val quality: String) : DownloadQualityChoice()

    /** 网易 song/url（码率 br） */
    data class NeteaseBr(val br: Int) : DownloadQualityChoice()

    /** 网易 song/url/v1（level） */
    data class NeteaseLevel(val level: String) : DownloadQualityChoice()

    /** 酷我 /url quality */
    data class Kuwo(val quality: String) : DownloadQualityChoice()

    /** music-service 播放接口使用的音质。 */
    data class MusicService(val type: SongType, val quality: String) : DownloadQualityChoice() {
        constructor(type: SongType, quality: MusicServicePlaybackQuality) : this(type, quality.wireValue)
    }

    /** 网盘歌曲由服务端按原始文件签发唯一播放地址。 */
    object CloudDefault : DownloadQualityChoice()
}

data class DownloadQualityOption(
    @StringRes val labelRes: Int,
    val choice: DownloadQualityChoice,
    val enabled: Boolean = true,
    @StringRes val badgeRes: Int? = null,
    val label: String? = null,
    val badgeText: String? = null,
) {
    fun displayLabel(context: Context): String = label ?: context.getString(labelRes)
    fun displayBadge(context: Context): String? = badgeText ?: badgeRes?.let { context.getString(it) }
}

fun DownloadQualityChoice.toPlaybackQualityKey(): String = when (this) {
    is DownloadQualityChoice.Kugou -> "kg:$quality"
    is DownloadQualityChoice.KugouLite -> "kg-lite:$quality"
    is DownloadQualityChoice.NeteaseBr -> "wy-br:$br"
    is DownloadQualityChoice.NeteaseLevel -> "wy-level:$level"
    is DownloadQualityChoice.Kuwo -> "kw:$quality"
    is DownloadQualityChoice.MusicService -> "${type.toCanonicalSource()}:$quality"
    DownloadQualityChoice.CloudDefault -> "cloud:default"
}

fun DownloadQualityChoice.matchesSongType(type: SongType): Boolean = when (this) {
    is DownloadQualityChoice.Kugou -> type == SongType.KG
    is DownloadQualityChoice.KugouLite -> type == SongType.KGL && this in kgLiteQualityChoices
    is DownloadQualityChoice.NeteaseBr,
    is DownloadQualityChoice.NeteaseLevel,
    -> type == SongType.WY
    is DownloadQualityChoice.Kuwo -> type == SongType.KW
    is DownloadQualityChoice.MusicService -> this.type == type && type.isPlaybackTrial && qualityValuePattern.matches(quality)
    DownloadQualityChoice.CloudDefault -> type == SongType.CLOUD
}

private val qualityValuePattern = Regex("[a-z0-9_]{1,32}")

fun playbackQualityChoiceFromKey(key: String?): DownloadQualityChoice? {
    if (key.isNullOrBlank()) return null
    val separator = key.indexOf(':')
    if (separator <= 0 || separator == key.lastIndex) return null
    val prefix = key.substring(0, separator)
    val value = key.substring(separator + 1)
    if (!qualityValuePattern.matches(value)) return null
    return when (prefix) {
        "kg" -> DownloadQualityChoice.Kugou(value)
        "kg-lite" -> DownloadQualityChoice.KugouLite(value).takeIf { it in kgLiteQualityChoices }
        "kw" -> DownloadQualityChoice.Kuwo(value)
        "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox" -> {
            val type = SongType.fromCanonicalSource(prefix)
            DownloadQualityChoice.MusicService(type, value).takeUnless {
                value == "preview" && type != SongType.SODA && type != SongType.APPLE
            }
        }
        "wy-br" -> value.toIntOrNull()?.let { DownloadQualityChoice.NeteaseBr(it) }
        "wy-level" -> DownloadQualityChoice.NeteaseLevel(value)
        "cloud" -> DownloadQualityChoice.CloudDefault.takeIf { value == "default" }
        else -> null
    }
}

fun playbackOptionsForSongType(type: SongType): List<DownloadQualityOption> =
    qualityOptionsForSongType(type, forDownload = false)

fun downloadOptionsForSongType(type: SongType): List<DownloadQualityOption> =
    qualityOptionsForSongType(type, forDownload = true)

internal fun downloadCatalogForDynamicQuery(type: SongType): List<DownloadQualityOption> {
    val base = downloadOptionsForSongType(type)
    val extra = when (type) {
        SongType.QQ -> qqBuiltInDownloadOptions
        SongType.WY -> wyDownloadOptions + DownloadQualityOption(0, DownloadQualityChoice.NeteaseLevel("vivid"), label = "臻音全景声")
        else -> legacyQualityOptions(type)
    }
    return (base + extra).distinctBy { it.choice }
}

private val qqBuiltInDownloadOptions: List<DownloadQualityOption> = listOf(
    "aac_48" to "AAC 48K",
    "aac_96" to "AAC 96K",
    "ogg_96" to "OGG 96K",
    "standard" to "标准",
    "aac_192" to "AAC 192K",
    "ogg_192" to "OGG 192K",
    "high" to "MP3 320K",
    "ogg_320" to "OGG 320K",
    "ultra" to "OGG 640K",
    "lossless" to "SQ 无损",
    "master" to "臻品母带",
    "dts_x" to "DTS:X",
    "atmos" to "臻品音质 2.0",
    "atmos_51" to "臻品全景声 5.1",
    "atmos_71" to "臻品全景声 7.1",
    "dolby" to "杜比全景声",
    "nac" to "AI Codec",
).map { (value, label) ->
    DownloadQualityOption(
        labelRes = 0,
        choice = DownloadQualityChoice.MusicService(SongType.QQ, value),
        label = label,
    )
}

internal fun qualityOptionsForSongType(
    type: SongType,
    forDownload: Boolean,
    configured: List<BootstrapMusicQuality>? = MusicSourceRuntime.qualityTiers(type),
): List<DownloadQualityOption> {
    if (configured != null) {
        return configured.mapNotNull { tier ->
            val key = tier.key ?: return@mapNotNull null
            val choice = playbackQualityChoiceFromKey(key) ?: return@mapNotNull null
            val label = tier.label?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (choice.toPlaybackQualityKey() != key || tier.value != key.substringAfter(':') ||
                !choice.matchesSongType(type) || (forDownload && (tier.downloadable != true || !choice.canDownload(type)))) {
                return@mapNotNull null
            }
            DownloadQualityOption(labelRes = 0, choice = choice, label = label)
        }.distinctBy { it.choice }
    }
    return if (type.isPlaybackTrial) {
        MusicServicePlaybackQuality.catalog(type)
            .map { DownloadQualityOption(it.labelRes, DownloadQualityChoice.MusicService(type, it)) }
            .filter { !forDownload || it.choice.canDownload(type) }
    } else legacyQualityOptions(type).filter { !forDownload || it.choice.canDownload(type) }
}

/** 历史已受理任务仍按稳定键解析，试听档不可下载。 */
fun DownloadQualityChoice.canDownload(type: SongType): Boolean =
    matchesSongType(type) &&
        (this !is DownloadQualityChoice.MusicService ||
            (type != SongType.APPLE && quality != MusicServicePlaybackQuality.PREVIEW.wireValue))

private fun legacyQualityOptions(type: SongType): List<DownloadQualityOption> = when (type) {
    SongType.KG -> kgDownloadOptions
    SongType.KGL -> kgLitePlaybackOptions
    SongType.WY -> wyDownloadOptions
    SongType.KW -> kwDownloadOptions
    SongType.CLOUD -> cloudDownloadOptions
    else -> emptyList()
}

private val kgLitePlaybackOptions = listOf(
    DownloadQualityOption(R.string.quality_kg_128, DownloadQualityChoice.KugouLite("128")),
    DownloadQualityOption(R.string.quality_kg_320, DownloadQualityChoice.KugouLite("320")),
    DownloadQualityOption(R.string.quality_kg_flac, DownloadQualityChoice.KugouLite("flac")),
    DownloadQualityOption(R.string.quality_kg_high, DownloadQualityChoice.KugouLite("high")),
    DownloadQualityOption(R.string.quality_kg_viper_atmos, DownloadQualityChoice.KugouLite("viper_atmos")),
    DownloadQualityOption(R.string.quality_kg_viper_clear, DownloadQualityChoice.KugouLite("viper_clear")),
    DownloadQualityOption(R.string.quality_kg_viper_tape, DownloadQualityChoice.KugouLite("viper_tape")),
    DownloadQualityOption(R.string.quality_kg_viper_hifi, DownloadQualityChoice.KugouLite("viper_hifi")),
    DownloadQualityOption(R.string.quality_kg_dolby, DownloadQualityChoice.KugouLite("dolby")),
    DownloadQualityOption(R.string.quality_kg_multichannel, DownloadQualityChoice.KugouLite("multichannel")),
    DownloadQualityOption(R.string.quality_kg_acappella, DownloadQualityChoice.KugouLite("acappella")),
    DownloadQualityOption(R.string.quality_kg_super, DownloadQualityChoice.KugouLite("super")),
)
private val kgLiteQualityChoices = kgLitePlaybackOptions.map { it.choice }.toSet()

/** 12 档：128 / 320 / flac / high / viper_atmos / viper_clear / viper_tape / viper_hifi / dolby / multichannel / acappella / super */
private val kgDownloadOptions = listOf(
    DownloadQualityOption(R.string.quality_kg_128, DownloadQualityChoice.Kugou("128")),
    DownloadQualityOption(R.string.quality_kg_320, DownloadQualityChoice.Kugou("320")),
    DownloadQualityOption(R.string.quality_kg_flac, DownloadQualityChoice.Kugou("flac")),
    DownloadQualityOption(R.string.quality_kg_high, DownloadQualityChoice.Kugou("high")),
    DownloadQualityOption(R.string.quality_kg_viper_atmos, DownloadQualityChoice.Kugou("viper_atmos")),
    DownloadQualityOption(R.string.quality_kg_viper_clear, DownloadQualityChoice.Kugou("viper_clear")),
    DownloadQualityOption(R.string.quality_kg_viper_tape, DownloadQualityChoice.Kugou("viper_tape")),
    DownloadQualityOption(R.string.quality_kg_viper_hifi, DownloadQualityChoice.Kugou("viper_hifi")),
    DownloadQualityOption(R.string.quality_kg_dolby, DownloadQualityChoice.Kugou("dolby")),
    DownloadQualityOption(R.string.quality_kg_multichannel, DownloadQualityChoice.Kugou("multichannel")),
    DownloadQualityOption(R.string.quality_kg_acappella, DownloadQualityChoice.Kugou("acappella")),
    DownloadQualityOption(R.string.quality_kg_super, DownloadQualityChoice.Kugou("super")),
)

private val wyDownloadOptions = listOf(
    DownloadQualityOption(R.string.quality_wy_br_128, DownloadQualityChoice.NeteaseBr(128_000)),
    DownloadQualityOption(R.string.quality_wy_br_320, DownloadQualityChoice.NeteaseBr(320_000)),
    DownloadQualityOption(R.string.quality_wy_br_max, DownloadQualityChoice.NeteaseBr(999_000)),
    DownloadQualityOption(R.string.quality_wy_standard, DownloadQualityChoice.NeteaseLevel("standard")),
    DownloadQualityOption(R.string.quality_wy_higher, DownloadQualityChoice.NeteaseLevel("higher")),
    DownloadQualityOption(R.string.quality_wy_exhigh, DownloadQualityChoice.NeteaseLevel("exhigh")),
    DownloadQualityOption(R.string.quality_wy_lossless, DownloadQualityChoice.NeteaseLevel("lossless")),
    DownloadQualityOption(R.string.quality_wy_hires, DownloadQualityChoice.NeteaseLevel("hires")),
    DownloadQualityOption(R.string.quality_wy_surround, DownloadQualityChoice.NeteaseLevel("jyeffect")),
    DownloadQualityOption(R.string.quality_wy_sky, DownloadQualityChoice.NeteaseLevel("sky")),
    DownloadQualityOption(R.string.quality_wy_dolby, DownloadQualityChoice.NeteaseLevel("dolby")),
    DownloadQualityOption(R.string.quality_wy_master, DownloadQualityChoice.NeteaseLevel("jymaster")),
)

private val kwDownloadOptions = listOf(
    DownloadQualityOption(R.string.quality_kw_standard, DownloadQualityChoice.Kuwo("standard")),
    DownloadQualityOption(R.string.quality_kw_exhigh, DownloadQualityChoice.Kuwo("exhigh")),
    DownloadQualityOption(R.string.quality_kw_lossless, DownloadQualityChoice.Kuwo("lossless")),
)

private val cloudDownloadOptions = listOf(
    DownloadQualityOption(R.string.quality_cloud_default, DownloadQualityChoice.CloudDefault),
)
