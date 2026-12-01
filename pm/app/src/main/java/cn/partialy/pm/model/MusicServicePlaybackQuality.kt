package cn.partialy.pm.model

import androidx.annotation.StringRes
import cn.partialy.pm.R

/** 平台音质目录。歌曲和当前上游账号的可用性在指定档位取链时确认。 */
enum class MusicServicePlaybackQuality(val wireValue: String, @StringRes val labelRes: Int) {
    MASTER("master", R.string.quality_ms_master),
    SPATIAL("spatial", R.string.quality_ms_spatial),
    HIRES("hires", R.string.quality_ms_hires),
    LOSSLESS("lossless", R.string.quality_ms_lossless),
    HIGH("high", R.string.quality_ms_high),
    HIGHER("higher", R.string.quality_ms_higher),
    STANDARD("standard", R.string.quality_ms_standard),
    LOW("low", R.string.quality_ms_low),
    PREVIEW("preview", R.string.quality_ms_preview);

    companion object {
        fun catalog(type: SongType): List<MusicServicePlaybackQuality> = when (type) {
            SongType.QQ -> listOf(STANDARD)
            SongType.SODA -> listOf(STANDARD, HIGHER, HIGH, SPATIAL, LOSSLESS, HIRES, PREVIEW)
            SongType.MIGU -> listOf(LOW, STANDARD, HIGH, LOSSLESS, HIRES, SPATIAL, MASTER)
            SongType.QIANQIAN -> listOf(LOW, STANDARD, HIGH, LOSSLESS)
            SongType.FIVESING -> listOf(STANDARD, HIGHER, HIGH)
            SongType.BILIBILI -> listOf(LOW, STANDARD, HIGH)
            SongType.APPLE -> listOf(PREVIEW)
            SongType.JAMENDO, SongType.JOOX -> listOf(STANDARD)
            else -> emptyList()
        }

        // 试听不是完整歌曲音质，SODA 显示在最后但仍保留原 rank=0。
        fun rank(type: SongType, wireValue: String): Int {
            val tiers = catalog(type)
            if (type != SongType.SODA) return tiers.indexOfFirst { it.wireValue == wireValue }
            if (wireValue == PREVIEW.wireValue) return 0
            val index = tiers.indexOfFirst { it.wireValue == wireValue }
            return if (index < 0) -1 else index + 1
        }

        fun autoOrder(type: SongType): List<MusicServicePlaybackQuality> = when (type) {
            SongType.SODA -> listOf(STANDARD, HIGHER, HIGH)
            SongType.MIGU, SongType.QIANQIAN -> listOf(STANDARD, HIGH, LOW)
            SongType.FIVESING -> listOf(STANDARD, HIGHER, HIGH)
            SongType.BILIBILI -> listOf(STANDARD, LOW)
            SongType.APPLE -> listOf(PREVIEW)
            SongType.JAMENDO, SongType.JOOX -> listOf(STANDARD)
            else -> emptyList()
        }
    }
}
