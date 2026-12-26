package cn.partialy.pm.ui.home.fm.radio

import android.graphics.Color
import cn.partialy.pm.network.fm.FmSource

/**
 * 1:1 复刻定稿 `home-fm-radio-canvas-design.html` 的纯净单色系色板（K 白→蓝 / Q 浅绿 / Y 浅红）。
 * 严禁引入彩虹多色渐变。
 */
data class FmRadioPalette(
    val isDark: Boolean,
    val shellTop: Int,
    val shellMid: Int,
    val shellBot: Int,
    val faceTop: Int,
    val faceBot: Int,
    val rimHi: Int,
    val rimLo: Int,
    val faceInsetShadow: Int,
    val shadow: Int,
    val auraRgba: Int,
    val accent: Int,
    val accentLight: Int,
    val accentSoft: Int,
    val ringStart: Int,
    val ringTrack: Int,
    val shimmerMid: Int,
    val shimmerBright: Int,
    val knobGlow: Int,
    val btnShadow: Int,
    val metalA: Int,
    val metalB: Int,
    val metalC: Int,
    val cdTintA: Int,
    val cdTintB: Int,
    val cdTintC: Int,
    val wellBg: Int,
    val text: Int,
    val sub: Int,
    val keyBg: Int,
    val keyFg: Int,
    val glassBg: Int,
    val footColor: Int,
    val holeColor: Int,
) {
    companion object {
        private fun rgba(r: Int, g: Int, b: Int, a: Float): Int =
            Color.argb((a * 255f).toInt().coerceIn(0, 255), r, g, b)

        private fun hex(value: String): Int = Color.parseColor(value)

        fun of(source: FmSource, isDark: Boolean): FmRadioPalette {
            if (!isDark) {
                return when (source) {
                    FmSource.K -> FmRadioPalette(
                        isDark = false,
                        shellTop = hex("#FFFFFF"), shellMid = hex("#F2F8FF"), shellBot = hex("#DFEEFF"),
                        faceTop = hex("#FFFFFF"), faceBot = hex("#F5FAFF"),
                        rimHi = rgba(255, 255, 255, 0.98f), rimLo = rgba(43, 140, 255, 0.20f),
                        faceInsetShadow = rgba(30, 90, 168, 0.12f),
                        shadow = rgba(43, 140, 255, 0.14f),
                        auraRgba = rgba(124, 196, 255, 0.22f),
                        accent = hex("#2B8CFF"), accentLight = hex("#7CC4FF"),
                        accentSoft = rgba(43, 140, 255, 0.11f),
                        ringStart = hex("#D6ECFF"), ringTrack = rgba(43, 140, 255, 0.14f),
                        shimmerMid = rgba(43, 140, 255, 0.72f), shimmerBright = rgba(124, 196, 255, 0.94f),
                        knobGlow = rgba(43, 140, 255, 0.42f), btnShadow = rgba(43, 140, 255, 0.34f),
                        metalA = hex("#FFFFFF"), metalB = hex("#CFD8E4"), metalC = hex("#7B889C"),
                        cdTintA = hex("#D9ECFF"), cdTintB = hex("#FFFFFF"), cdTintC = hex("#C2E0FF"),
                        wellBg = rgba(20, 90, 175, 0.065f),
                        text = hex("#141B26"), sub = hex("#5D6E82"),
                        keyBg = hex("#EAF3FF"), keyFg = hex("#3B5775"), glassBg = hex("#121A28"),
                        footColor = hex("#334155"), holeColor = hex("#F4F7FB"),
                    )
                    FmSource.Q -> FmRadioPalette(
                        isDark = false,
                        shellTop = hex("#FFFFFF"), shellMid = hex("#F0FBF6"), shellBot = hex("#DCF5EA"),
                        faceTop = hex("#FFFFFF"), faceBot = hex("#F4FCF8"),
                        rimHi = rgba(255, 255, 255, 0.98f), rimLo = rgba(52, 190, 137, 0.20f),
                        faceInsetShadow = rgba(22, 118, 84, 0.12f),
                        shadow = rgba(52, 190, 137, 0.14f),
                        auraRgba = rgba(128, 226, 187, 0.22f),
                        accent = hex("#34BE89"), accentLight = hex("#80E2BB"),
                        accentSoft = rgba(52, 190, 137, 0.12f),
                        ringStart = hex("#D8F8EA"), ringTrack = rgba(52, 190, 137, 0.15f),
                        shimmerMid = rgba(52, 190, 137, 0.72f), shimmerBright = rgba(128, 226, 187, 0.94f),
                        knobGlow = rgba(52, 190, 137, 0.42f), btnShadow = rgba(52, 190, 137, 0.34f),
                        metalA = hex("#FFFFFF"), metalB = hex("#CDDAD5"), metalC = hex("#788E86"),
                        cdTintA = hex("#D5F5E8"), cdTintB = hex("#FFFFFF"), cdTintC = hex("#BCECD8"),
                        wellBg = rgba(20, 125, 88, 0.065f),
                        text = hex("#13231D"), sub = hex("#557065"),
                        keyBg = hex("#E6F7F0"), keyFg = hex("#2F5C4B"), glassBg = hex("#10201A"),
                        footColor = hex("#334155"), holeColor = hex("#F4F7FB"),
                    )
                    FmSource.Y -> FmRadioPalette(
                        isDark = false,
                        shellTop = hex("#FFFFFF"), shellMid = hex("#FFF4F6"), shellBot = hex("#FCE2E6"),
                        faceTop = hex("#FFFFFF"), faceBot = hex("#FFF7F8"),
                        rimHi = rgba(255, 255, 255, 0.98f), rimLo = rgba(239, 107, 126, 0.20f),
                        faceInsetShadow = rgba(166, 56, 76, 0.12f),
                        shadow = rgba(239, 107, 126, 0.14f),
                        auraRgba = rgba(251, 168, 181, 0.22f),
                        accent = hex("#EF6B7E"), accentLight = hex("#FBA8B5"),
                        accentSoft = rgba(239, 107, 126, 0.11f),
                        ringStart = hex("#FFE0E5"), ringTrack = rgba(239, 107, 126, 0.15f),
                        shimmerMid = rgba(239, 107, 126, 0.72f), shimmerBright = rgba(251, 168, 181, 0.94f),
                        knobGlow = rgba(239, 107, 126, 0.42f), btnShadow = rgba(239, 107, 126, 0.34f),
                        metalA = hex("#FFFFFF"), metalB = hex("#DBD3D7"), metalC = hex("#8C7E84"),
                        cdTintA = hex("#FDE0E5"), cdTintB = hex("#FFFFFF"), cdTintC = hex("#F9CCD4"),
                        wellBg = rgba(175, 58, 78, 0.065f),
                        text = hex("#22171A"), sub = hex("#7A6369"),
                        keyBg = hex("#FCEDEF"), keyFg = hex("#6B424C"), glassBg = hex("#1C1518"),
                        footColor = hex("#334155"), holeColor = hex("#F4F7FB"),
                    )
                }
            }
            return when (source) {
                FmSource.K -> FmRadioPalette(
                    isDark = true,
                    shellTop = hex("#1F2B3F"), shellMid = hex("#172030"), shellBot = hex("#111723"),
                    faceTop = hex("#1A2333"), faceBot = hex("#131926"),
                    rimHi = rgba(150, 204, 255, 0.26f), rimLo = rgba(0, 0, 0, 0.72f),
                    faceInsetShadow = rgba(0, 0, 0, 0.64f),
                    shadow = rgba(0, 0, 0, 0.58f),
                    auraRgba = rgba(77, 163, 255, 0.14f),
                    accent = hex("#4DA3FF"), accentLight = hex("#96CCFF"),
                    accentSoft = rgba(77, 163, 255, 0.18f),
                    ringStart = hex("#D6ECFF"), ringTrack = rgba(150, 204, 255, 0.15f),
                    shimmerMid = rgba(77, 163, 255, 0.75f), shimmerBright = rgba(150, 204, 255, 0.95f),
                    knobGlow = rgba(77, 163, 255, 0.45f), btnShadow = rgba(43, 140, 255, 0.38f),
                    metalA = hex("#DCE7F5"), metalB = hex("#6D7E96"), metalC = hex("#232C3B"),
                    cdTintA = hex("#283E5C"), cdTintB = hex("#A4CCF5"), cdTintC = hex("#1B2B40"),
                    wellBg = rgba(255, 255, 255, 0.065f),
                    text = hex("#F5F8FC"), sub = hex("#8EA2BA"),
                    keyBg = rgba(255, 255, 255, 0.08f), keyFg = hex("#D6E7FA"), glassBg = hex("#0B101A"),
                    footColor = hex("#07090E"), holeColor = hex("#141820"),
                )
                FmSource.Q -> FmRadioPalette(
                    isDark = true,
                    shellTop = hex("#1A2E29"), shellMid = hex("#142320"), shellBot = hex("#0F1A18"),
                    faceTop = hex("#162622"), faceBot = hex("#111D1B"),
                    rimHi = rgba(150, 235, 208, 0.25f), rimLo = rgba(0, 0, 0, 0.72f),
                    faceInsetShadow = rgba(0, 0, 0, 0.64f),
                    shadow = rgba(0, 0, 0, 0.58f),
                    auraRgba = rgba(76, 212, 160, 0.14f),
                    accent = hex("#4CD4A0"), accentLight = hex("#96EBD0"),
                    accentSoft = rgba(76, 212, 160, 0.18f),
                    ringStart = hex("#D8F8EA"), ringTrack = rgba(150, 235, 208, 0.15f),
                    shimmerMid = rgba(76, 212, 160, 0.75f), shimmerBright = rgba(150, 235, 208, 0.95f),
                    knobGlow = rgba(76, 212, 160, 0.45f), btnShadow = rgba(52, 190, 137, 0.38f),
                    metalA = hex("#D4ECE4"), metalB = hex("#658078"), metalC = hex("#1F2E2A"),
                    cdTintA = hex("#22453B"), cdTintB = hex("#9EE0CA"), cdTintC = hex("#162E27"),
                    wellBg = rgba(255, 255, 255, 0.065f),
                    text = hex("#F4FBF8"), sub = hex("#89A89D"),
                    keyBg = rgba(255, 255, 255, 0.08f), keyFg = hex("#D3F2E6"), glassBg = hex("#091311"),
                    footColor = hex("#07090E"), holeColor = hex("#141820"),
                )
                FmSource.Y -> FmRadioPalette(
                    isDark = true,
                    shellTop = hex("#322026"), shellMid = hex("#24181D"), shellBot = hex("#191115"),
                    faceTop = hex("#261A1F"), faceBot = hex("#1C1317"),
                    rimHi = rgba(253, 179, 190, 0.25f), rimLo = rgba(0, 0, 0, 0.72f),
                    faceInsetShadow = rgba(0, 0, 0, 0.64f),
                    shadow = rgba(0, 0, 0, 0.58f),
                    auraRgba = rgba(244, 122, 140, 0.14f),
                    accent = hex("#F47A8C"), accentLight = hex("#FDB3BE"),
                    accentSoft = rgba(244, 122, 140, 0.18f),
                    ringStart = hex("#FFE0E5"), ringTrack = rgba(253, 179, 190, 0.15f),
                    shimmerMid = rgba(244, 122, 140, 0.75f), shimmerBright = rgba(253, 179, 190, 0.95f),
                    knobGlow = rgba(244, 122, 140, 0.45f), btnShadow = rgba(239, 107, 126, 0.38f),
                    metalA = hex("#EBD9DD"), metalB = hex("#7D6B71"), metalC = hex("#2B2226"),
                    cdTintA = hex("#4D2F38"), cdTintB = hex("#E8B3BE"), cdTintC = hex("#301D23"),
                    wellBg = rgba(255, 255, 255, 0.065f),
                    text = hex("#FCF5F7"), sub = hex("#A68F96"),
                    keyBg = rgba(255, 255, 255, 0.08f), keyFg = hex("#F0D7DC"), glassBg = hex("#120C0E"),
                    footColor = hex("#07090E"), holeColor = hex("#141820"),
                )
            }
        }
    }
}
