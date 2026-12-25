package cn.partialy.pm.ui.roam.turntable

import org.junit.Assert.assertTrue
import org.junit.Test

class TurntableAmbientColorSpecTest {

    @Test
    fun `红色封面生成清新淡粉红马卡龙与高亮白光环`() {
        val redCover = 0xFFD92B3A.toInt()
        val p = TurntableAmbientColorSpec.resolve(coverAccent = redCover, hasRecord = true)

        val rimHsl = TurntableAmbientColorSpec.rgbToHsl(p.rimCoreColor)
        val innerHsl = TurntableAmbientColorSpec.rgbToHsl(p.vinylInnerGlowColor)
        val outerHsl = TurntableAmbientColorSpec.rgbToHsl(p.vinylOuterMacaronColor)

        assertTrue("白光厚环应柔和通透: l=${rimHsl[2]}", rimHsl[2] in 0.85f..0.95f)
        assertTrue("内环背光应柔和不刺眼: l=${innerHsl[2]}", innerHsl[2] in 0.78f..0.90f)
        assertTrue("外圈马卡龙不应过深也不过曝: l=${outerHsl[2]}", outerHsl[2] in 0.43f..0.60f)
        assertTrue("外圈应保持红粉色相: h=${outerHsl[0]}", outerHsl[0] < 25f || outerHsl[0] > 335f)
    }

    @Test
    fun `蓝色封面生成清新天蓝马卡龙且灰白与空盘不发暗`() {
        val blueCover = 0xFF1E40AF.toInt()
        val blue = TurntableAmbientColorSpec.resolve(coverAccent = blueCover, hasRecord = true)
        val blueOuterHsl = TurntableAmbientColorSpec.rgbToHsl(blue.vinylOuterMacaronColor)
        assertTrue("蓝色封面外圈应为天蓝马卡龙: h=${blueOuterHsl[0]}", blueOuterHsl[0] in 200f..250f)
        assertTrue("深蓝封面提亮后不应发暗: l=${blueOuterHsl[2]}", blueOuterHsl[2] >= 0.44f)

        val darkGray = 0xFF14161A.toInt()
        val gray = TurntableAmbientColorSpec.resolve(coverAccent = darkGray, hasRecord = true)
        val grayOuterHsl = TurntableAmbientColorSpec.rgbToHsl(gray.vinylOuterMacaronColor)
        assertTrue("灰黑封面应回退柔和冰蓝马卡龙: l=${grayOuterHsl[2]}", grayOuterHsl[2] in 0.50f..0.65f)

        val empty = TurntableAmbientColorSpec.resolve(coverAccent = darkGray, hasRecord = false)
        val emptyRimHsl = TurntableAmbientColorSpec.rgbToHsl(empty.rimCoreColor)
        assertTrue("空盘灯环应保持暖白高亮: l=${emptyRimHsl[2]}", emptyRimHsl[2] >= 0.92f)
    }
}
