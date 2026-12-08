package cn.partialy.pm.ui.player.theme

import android.graphics.Color
import cn.partialy.pm.ui.home.MiniPlayerCoverMotionState
import cn.partialy.pm.ui.player.theme.cover.VinylRecordStageView
import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.model.ButtonIconPackId
import cn.partialy.pm.ui.player.theme.model.ButtonShellScope
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonGroup
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeButtonAndCoverStageTest {

    @Test
    fun buttonShellScopeRulesMatchDesignSpec() {
        // NONE 底壳在任何范围下都不启用
        for (scope in ButtonShellScope.entries) {
            for (group in PlayerButtonGroup.entries) {
                assertFalse(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.NONE, scope, group))
            }
        }

        // LOWER 默认覆盖功能区 + 控制区 11 键，顶栏保持通透无底
        assertFalse(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROZEN, ButtonShellScope.LOWER, PlayerButtonGroup.HEADER))
        assertTrue(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROZEN, ButtonShellScope.LOWER, PlayerButtonGroup.ACTION))
        assertTrue(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROZEN, ButtonShellScope.LOWER, PlayerButtonGroup.CONTROL))

        // ALL 覆盖全部 13 键
        for (group in PlayerButtonGroup.entries) {
            assertTrue(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.LIQUID, ButtonShellScope.ALL, group))
        }

        // CONTROLS 仅覆盖底部 5 控制键
        assertFalse(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROSTED, ButtonShellScope.CONTROLS, PlayerButtonGroup.HEADER))
        assertFalse(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROSTED, ButtonShellScope.CONTROLS, PlayerButtonGroup.ACTION))
        assertTrue(PlayerButtonStylePolicy.shouldApplyShell(ButtonShellStyle.FROSTED, ButtonShellScope.CONTROLS, PlayerButtonGroup.CONTROL))
    }

    @Test
    fun buttonVisualDiametersPreserveTouchAvoidance() {
        assertEquals(38f, PlayerButtonStylePolicy.shellDiameterDpFor(PlayerButtonGroup.HEADER, false), 0.001f)
        assertEquals(38f, PlayerButtonStylePolicy.shellDiameterDpFor(PlayerButtonGroup.ACTION, false), 0.001f)
        assertEquals(42f, PlayerButtonStylePolicy.shellDiameterDpFor(PlayerButtonGroup.CONTROL, false), 0.001f)
        assertEquals(56f, PlayerButtonStylePolicy.shellDiameterDpFor(PlayerButtonGroup.CONTROL, true), 0.001f)
    }

    @Test
    fun buttonColorParsingAndIconSlotResolutionHandlePacksAndCustomAssets() {
        assertEquals(0xFFD8F3FF.toInt(), PlayerButtonStylePolicy.parseColorOrDefault("#D8F3FF", Color.WHITE))
        assertEquals(0x80BCE8FF.toInt(), PlayerButtonStylePolicy.parseColorOrDefault("#80BCE8FF", Color.WHITE))
        assertEquals(Color.WHITE, PlayerButtonStylePolicy.parseColorOrDefault("bad-hex", Color.WHITE))

        // PM 原生图标包不注入自定义 SVG 覆盖
        val (pmRoot, pmSlots) = PlayerButtonStylePolicy.resolveIconSlotMap(
            ThemeButtonsSpec(iconPack = ButtonIconPackId.PM.id),
            themeAssetRootPath = null,
        )
        assertNull(pmRoot)
        assertTrue(pmSlots.isEmpty())

        // 内置 BUBBLE / FROST 图标包映射到对应内置资产根路径，包含完整 15 语义槽位
        val (bubbleRoot, bubbleSlots) = PlayerButtonStylePolicy.resolveIconSlotMap(
            ThemeButtonsSpec(iconPack = ButtonIconPackId.BUBBLE.id),
            themeAssetRootPath = null,
        )
        assertEquals("${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_SPARKLING_WATER}", bubbleRoot)
        assertEquals(15, bubbleSlots.size)
        assertEquals("assets/icons/play.svg", bubbleSlots[ThemeIds.SLOT_PLAY])
        assertEquals("assets/icons/pause.svg", bubbleSlots[ThemeIds.SLOT_PAUSE])

        val (frostRoot, frostSlots) = PlayerButtonStylePolicy.resolveIconSlotMap(
            ThemeButtonsSpec(iconPack = ButtonIconPackId.FROST.id),
            themeAssetRootPath = null,
        )
        assertEquals("${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_WINTER_SNOW}", frostRoot)
        assertEquals(15, frostSlots.size)

        // 显式 iconAssets 优先使用主题自身 assetRootPath（支持未来 Admin ZIP 下发）
        val customMap = mapOf(ThemeIds.SLOT_PLAY to "assets/icons/custom_play.svg")
        val (customRoot, resolvedCustom) = PlayerButtonStylePolicy.resolveIconSlotMap(
            ThemeButtonsSpec(iconPack = ButtonIconPackId.PM.id, iconAssets = customMap),
            themeAssetRootPath = "/data/user/0/cn.partialy.pm/files/player-themes/sakura/1",
        )
        assertEquals("/data/user/0/cn.partialy.pm/files/player-themes/sakura/1", customRoot)
        assertEquals(customMap, resolvedCustom)
    }

    @Test
    fun vinylMotionReusesMiniPlayerInertiaAndCoverLinkageRules() {
        assertTrue(CoverStageType.CLASSIC_DISC.allowsCoverLinkage)
        assertFalse(CoverStageType.VINYL_PLAYER.allowsCoverLinkage)
        assertTrue(VinylRecordStageView.TONEARM_LIFTED_DEG < VinylRecordStageView.TONEARM_ENGAGED_DEG)
        assertEquals(580L, VinylRecordStageView.TONEARM_ANIM_DURATION_MS)

        // 复用 MiniPlayerCoverMotionState：20秒/圈 (18°/s)，480ms 起转、380ms 惯性停转
        val motion = MiniPlayerCoverMotionState()
        motion.reconcile(songKey = "kg:1001", isPlaying = true, active = true, reduceMotion = false)
        assertEquals(MiniPlayerCoverMotionState.Phase.ACCELERATING, motion.phase)

        repeat(20) { motion.step(0.03f) }
        assertEquals(MiniPlayerCoverMotionState.Phase.RUNNING, motion.phase)
        assertEquals(18f, motion.angularVelocityDegPerSec, 0.01f)
        assertTrue(motion.angleDeg > 0f)

        // 暂停进入惯性减速并停稳
        motion.reconcile(songKey = "kg:1001", isPlaying = false, active = true, reduceMotion = false)
        assertEquals(MiniPlayerCoverMotionState.Phase.DECELERATING, motion.phase)
        repeat(20) { motion.step(0.03f) }
        assertEquals(MiniPlayerCoverMotionState.Phase.STOPPED, motion.phase)
        assertEquals(0f, motion.angularVelocityDegPerSec, 0.001f)
    }
}
