package cn.partialy.pm.ui.download

import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.network.config.MusicSourceRuntime

/** 显示实际音质档位；最高可用请求不能据此推断实际码率。 */
object DownloadQualityLabelFormatter {
    fun format(context: Context, key: String): String {
        val normalizedKey = key.lowercase()
        return MusicSourceRuntime.qualityTier(normalizedKey)?.label?.takeIf { it.isNotBlank() }
            ?: legacyLabel(context, normalizedKey)
    }

    private fun legacyLabel(context: Context, key: String): String = when (key) {
        "wy-br:128000", "kg:128", "kg-lite:128", "wy-level:standard", "kw:standard", "qq:standard" -> "128"
        "wy-br:192000", "wy-level:higher" -> "192"
        "wy-br:320000", "kg:320", "kg-lite:320", "wy-level:exhigh", "kw:exhigh", "qq:high" -> "320"
        "kg:flac", "kg-lite:flac" -> "FLAC"
        "kg:high", "kg-lite:high" -> "HIGH"
        "kg:viper_atmos", "kg-lite:viper_atmos" -> "ATMOS"
        "kg:viper_clear", "kg-lite:viper_clear" -> "CLEAR"
        "kg:viper_tape", "kg-lite:viper_tape" -> "TAPE"
        "kg:viper_hifi", "kg-lite:viper_hifi" -> "HIFI"
        "kg:dolby", "kg-lite:dolby" -> "DOLBY"
        "kg:multichannel", "kg-lite:multichannel" -> "MULTI"
        "kg:acappella", "kg-lite:acappella" -> "VOCAL"
        "kg:super", "kg-lite:super" -> "SUPER"
        "wy-level:lossless", "kw:lossless", "qq:lossless" -> "LOSSLESS"
        "wy-level:hires" -> "HI-RES"
        "wy-level:jyeffect" -> "SURROUND"
        "wy-level:sky" -> "SKY"
        "wy-level:dolby", "qq:dolby" -> "DOLBY"
        "wy-level:jymaster", "qq:master" -> "MASTER"
        "wy-level:vivid" -> "VIVID"
        "qq:ultra" -> "OGG 640K"
        "qq:ogg_320" -> "OGG 320K"
        "qq:ogg_192" -> "OGG 192K"
        "qq:ogg_96" -> "OGG 96K"
        "qq:aac_192" -> "AAC 192K"
        "qq:aac_96" -> "AAC 96K"
        "qq:aac_48" -> "AAC 48K"
        "qq:atmos" -> "臻品 2.0"
        "qq:atmos_51" -> "全景声 5.1"
        "qq:atmos_71" -> "全景声 7.1"
        "qq:dts_x" -> "DTS:X"
        "qq:nac" -> "AI Codec"
        "wy-br:999000", "wy-br:max", "br:max" -> context.getString(R.string.download_row_quality_max)
        "cloud:default" -> context.getString(R.string.download_row_quality_default)
        else -> context.getString(R.string.download_row_quality_unknown)
    }
}
