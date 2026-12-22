package cn.partialy.pm.ui.home

import android.content.SharedPreferences
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.PmLiquidDropletPhysics
import cn.partialy.pm.utils.SettingsPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingNavBottomBarStateTest {

    @Test
    fun bottomNavStylePositionAndOpenModeMappingDefaultsSafely() {
        assertEquals(SettingsPrefs.BottomNavStyle.Classic, SettingsPrefs.BottomNavStyle.fromPrefValue(0))
        assertEquals(SettingsPrefs.BottomNavStyle.SingleIsland, SettingsPrefs.BottomNavStyle.fromPrefValue(1))
        assertEquals(SettingsPrefs.BottomNavStyle.DualIsland, SettingsPrefs.BottomNavStyle.fromPrefValue(2))
        assertEquals(SettingsPrefs.BottomNavStyle.SingleIsland, SettingsPrefs.BottomNavStyle.fromPrefValue(99))

        assertFalse(SettingsPrefs.BottomNavStyle.Classic.isFloating)
        assertTrue(SettingsPrefs.BottomNavStyle.SingleIsland.isFloating)
        assertTrue(SettingsPrefs.BottomNavStyle.DualIsland.isFloating)

        assertEquals(SettingsPrefs.BottomNavCoverPosition.Left, SettingsPrefs.BottomNavCoverPosition.fromPrefValue(0))
        assertEquals(SettingsPrefs.BottomNavCoverPosition.Right, SettingsPrefs.BottomNavCoverPosition.fromPrefValue(1))
        assertEquals(SettingsPrefs.BottomNavCoverPosition.Right, SettingsPrefs.BottomNavCoverPosition.fromPrefValue(-1))

        assertEquals(
            SettingsPrefs.BottomNavCoverOpenPlayerMode.Off,
            SettingsPrefs.BottomNavCoverOpenPlayerMode.fromPrefValue(0),
        )
        assertEquals(
            SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap,
            SettingsPrefs.BottomNavCoverOpenPlayerMode.fromPrefValue(1),
        )
        assertEquals(
            SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress,
            SettingsPrefs.BottomNavCoverOpenPlayerMode.fromPrefValue(2),
        )
        assertEquals(
            SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress,
            SettingsPrefs.BottomNavCoverOpenPlayerMode.fromPrefValue(88),
        )
    }

    @Test
    fun bottomNavConfigMigrationRunsOnceAndPreservesUserRollbackToClassic() {
        val prefs = InMemorySharedPreferences()
        // 模拟老版本升级前已有旧配置（经典样式 + 常驻开启）
        prefs.edit()
            .putInt("bottom_nav_style", SettingsPrefs.BottomNavStyle.Classic.prefValue)
            .putBoolean("floating_nav_mini_player_persistent", true)
            .apply()

        assertTrue(SettingsPrefs.migrateBottomNavConfig(prefs))
        assertEquals(SettingsPrefs.CURRENT_BOTTOM_NAV_CONFIG_VERSION, prefs.getInt("bottom_nav_config_version", 0))
        assertEquals(SettingsPrefs.BottomNavStyle.SingleIsland.prefValue, prefs.getInt("bottom_nav_style", -1))
        assertFalse(prefs.getBoolean("floating_nav_mini_player_persistent", true))
        assertEquals(
            SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress.prefValue,
            prefs.getInt("bottom_nav_cover_open_player_mode", -1),
        )
        assertTrue(prefs.getBoolean("bottom_nav_tap_haptic_enabled", false))
        assertTrue(prefs.getBoolean("bottom_nav_long_press_haptic_enabled", false))
        assertTrue(prefs.getBoolean("bottom_nav_drag_haptic_enabled", false))

        // 用户主动切回经典样式并关闭点击触感后，再次调用迁移不得覆盖
        prefs.edit()
            .putInt("bottom_nav_style", SettingsPrefs.BottomNavStyle.Classic.prefValue)
            .putBoolean("bottom_nav_tap_haptic_enabled", false)
            .apply()

        assertFalse(SettingsPrefs.migrateBottomNavConfig(prefs))
        assertEquals(SettingsPrefs.BottomNavStyle.Classic.prefValue, prefs.getInt("bottom_nav_style", -1))
        assertFalse(prefs.getBoolean("bottom_nav_tap_haptic_enabled", true))
    }

    @Test
    fun coverTapStateMachineDistinguishesOffDoubleTapLongPressAndPersistent() {
        val sm = FloatingNavCoverTapStateMachine(doubleTapWindowMs = 240L)

        // 双击模式：首次点击挂起等待双击窗口，到期后确认单击
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.SCHEDULE_SINGLE_TAP,
            sm.onTap(
                nowMs = 1000L,
                persistent = false,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap,
            ),
        )
        assertFalse(sm.confirmPendingSingleTap(nowMs = 1150L))
        assertTrue(sm.confirmPendingSingleTap(nowMs = 1240L))
        assertFalse(sm.confirmPendingSingleTap(nowMs = 1400L))

        // 双击模式：240ms 内第二次点击命中双击，并取消挂起的单击
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.SCHEDULE_SINGLE_TAP,
            sm.onTap(
                nowMs = 2000L,
                persistent = false,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap,
            ),
        )
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.OPEN_PLAYER_DOUBLE_TAP,
            sm.onTap(
                nowMs = 2180L,
                persistent = false,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap,
            ),
        )
        assertFalse(sm.confirmPendingSingleTap(nowMs = 2500L))

        // 长按模式：单击零延迟即时响应，不进入双击等待
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.IMMEDIATE_SINGLE_TAP,
            sm.onTap(
                nowMs = 2600L,
                persistent = false,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress,
            ),
        )
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.IMMEDIATE_SINGLE_TAP,
            sm.onTap(
                nowMs = 2680L,
                persistent = false,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.Off,
            ),
        )
        assertFalse(sm.confirmPendingSingleTap(nowMs = 3000L))

        // 常驻态：无论打开模式为何，均立即直达播放页
        assertEquals(
            FloatingNavCoverTapStateMachine.Decision.OPEN_PLAYER_PERSISTENT_TAP,
            sm.onTap(
                nowMs = 3200L,
                persistent = true,
                openPlayerMode = SettingsPrefs.BottomNavCoverOpenPlayerMode.Off,
            ),
        )
    }

    @Test
    fun dragNearestTabResolvesAccuratelyAcrossUniformAndSplitSlots() {
        val centers = listOf(40f, 120f, 260f, 340f)
        assertEquals(0, PmFloatingBottomNavView.resolveNearestTabIndex(-10f, centers))
        assertEquals(0, PmFloatingBottomNavView.resolveNearestTabIndex(75f, centers))
        assertEquals(1, PmFloatingBottomNavView.resolveNearestTabIndex(150f, centers))
        assertEquals(2, PmFloatingBottomNavView.resolveNearestTabIndex(210f, centers))
        assertEquals(3, PmFloatingBottomNavView.resolveNearestTabIndex(380f, centers))
        assertEquals(300L, PmFloatingBottomNavView.TAB_LONG_PRESS_DURATION_MS)
    }

    @Test
    fun motionSpecProducesMonotonicLinearBoundariesWithoutOvershoot() {
        assertTrue(FloatingBottomNavMotionSpec.EXPAND_DURATION_MS >= 400L)
        assertTrue(FloatingBottomNavMotionSpec.COLLAPSE_DURATION_MS >= 360L)
        assertTrue(FloatingBottomNavMotionSpec.INDICATOR_SLIDE_DURATION_MS >= 350L)

        assertEquals(0f, FloatingBottomNavMotionSpec.miniPlayerAlpha(0f), 1e-4f)
        assertEquals(1f, FloatingBottomNavMotionSpec.miniPlayerAlpha(1f), 1e-4f)
        assertEquals(26f, FloatingBottomNavMotionSpec.miniPlayerTranslationY(0f, 26f), 1e-4f)
        assertEquals(0f, FloatingBottomNavMotionSpec.miniPlayerTranslationY(1f, 26f), 1e-4f)
        assertEquals(0.78f, FloatingBottomNavMotionSpec.miniPlayerScaleX(0f), 1e-4f)
        assertEquals(1f, FloatingBottomNavMotionSpec.miniPlayerScaleX(1f), 1e-4f)
        assertEquals(0.84f, FloatingBottomNavMotionSpec.miniPlayerScaleY(0f), 1e-4f)
        assertEquals(1f, FloatingBottomNavMotionSpec.miniPlayerScaleY(1f), 1e-4f)

        assertEquals(120, FloatingBottomNavMotionSpec.singleCenterSlotWidth(0f, 120))
        assertEquals(60, FloatingBottomNavMotionSpec.singleCenterSlotWidth(0.5f, 120))
        assertEquals(0, FloatingBottomNavMotionSpec.singleCenterSlotWidth(1f, 120))
        assertEquals(1f, FloatingBottomNavMotionSpec.singleCenterCoverAlpha(0f), 1e-4f)
        assertEquals(0f, FloatingBottomNavMotionSpec.singleCenterCoverAlpha(1f), 1e-4f)

        assertEquals(1f, FloatingBottomNavMotionSpec.dualOrbCoverAlpha(0f), 1e-4f)
        assertEquals(0f, FloatingBottomNavMotionSpec.dualOrbCoverAlpha(1f), 1e-4f)
        assertEquals(0f, FloatingBottomNavMotionSpec.dualOrbAltAlpha(0f), 1e-4f)
        assertEquals(1f, FloatingBottomNavMotionSpec.dualOrbAltAlpha(1f), 1e-4f)
    }

    @Test
    fun bottomNavGuideEligibilityRespectsStyleAndBlockingConditions() {
        assertTrue(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.SingleIsland,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = false,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = true,
                style = SettingsPrefs.BottomNavStyle.SingleIsland,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = false,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.Classic,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = false,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.DualIsland,
                startupNoticesFinished = false,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = false,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.SingleIsland,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = true,
                permissionGuideBusy = false,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.SingleIsland,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = true,
                drawerOpen = false,
            ),
        )
        assertFalse(
            BottomNavFeatureGuide.isEligible(
                completed = false,
                style = SettingsPrefs.BottomNavStyle.SingleIsland,
                startupNoticesFinished = true,
                hasBlockingLaunchAction = false,
                permissionGuideBusy = false,
                drawerOpen = true,
            ),
        )
    }

    @Test
    fun bottomNavLiquidSensorHighlightDefaultsTrueAndPersists() {
        val prefs = InMemorySharedPreferences()
        assertTrue(SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(prefs))
        SettingsPrefs.setBottomNavLiquidSensorHighlightEnabled(prefs, false)
        assertFalse(SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(prefs))
        SettingsPrefs.setBottomNavLiquidSensorHighlightEnabled(prefs, true)
        assertTrue(SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(prefs))
    }

    @Test
    fun liquidNavSurfaceExpandsOnTapWithoutShifting() {
        val physics = PmLiquidDropletPhysics(animateSurface = true)
        physics.snapTo(centerX = 50f, width = 100f)
        physics.onPressDown(atCurrentTab = false)
        repeat(5) { physics.step(1f / 60f) }
        assertTrue(physics.surfaceExpansion > 0f)
        assertEquals(0f, physics.snapshot().lensIntensity, 0f)

        physics.onTapSwitchTo(targetCenterX = 250f, targetWidth = 100f)
        repeat(6) { physics.step(1f / 60f) }
        assertTrue(physics.surfaceExpansion > 0.5f)
        assertEquals(0f, physics.surfaceShift, 0f)
        repeat(90) { physics.step(1f / 60f) }
        assertEquals(0f, physics.surfaceExpansion, 0f)
        assertEquals(0f, physics.surfaceShift, 0f)
    }

    @Test
    fun liquidNavSurfaceFollowsDragAndReturnsOnRelease() {
        val physics = PmLiquidDropletPhysics(animateSurface = true)
        physics.snapTo(centerX = 150f, width = 100f)
        physics.onPressDown(atCurrentTab = true)
        physics.onDragStart(fingerX = 150f, tabWidth = 100f, minCenterX = 50f, maxCenterX = 350f)
        physics.onDragMove(65f, -100f, 100f, 50f, 350f, dragDisplacementPx = -85f)
        repeat(12) { physics.step(1f / 60f) }
        assertTrue(physics.surfaceExpansion > 0.85f)
        assertTrue(physics.surfaceShift < -0.3f)

        physics.onDragMove(235f, 100f, 100f, 50f, 350f, dragDisplacementPx = 85f)
        repeat(12) { physics.step(1f / 60f) }
        assertTrue(physics.surfaceShift > 0.3f)

        physics.onReleaseTo(targetCenterX = 250f, targetWidth = 100f)
        repeat(90) { physics.step(1f / 60f) }
        assertEquals(0f, physics.surfaceExpansion, 0f)
        assertEquals(0f, physics.surfaceShift, 0f)
    }

    @Test
    fun liquidDropletPhysicsConvergesOnTapSwitchAndAttenuatesOverCover() {
        val physics = PmLiquidDropletPhysics()
        physics.setCoverObstacle(left = 180f, right = 260f)
        physics.snapTo(centerX = 60f, width = 80f)
        assertEquals(60f, physics.snapshot().centerX, 0.1f)
        assertEquals(1f, physics.snapshot().opacity, 0.01f)
        assertEquals(1f, physics.snapshot().refractGain, 0.01f)

        // 点击跨越中央封面切换到右侧 Tab：过程中放大镜先升后降，经过封面时透明度和折射衰减，最终精准落位
        physics.onTapSwitchTo(targetCenterX = 360f, targetWidth = 80f, animate = true)
        var maxLens = 0f
        var minOpacityOverCover = 1f
        var minRefractOverCover = 1f
        repeat(120) {
            physics.step(1f / 60f)
            val s = physics.snapshot()
            if (s.lensIntensity > maxLens) maxLens = s.lensIntensity
            if (s.centerX in 180f..260f) {
                if (s.opacity < minOpacityOverCover) minOpacityOverCover = s.opacity
                if (s.refractGain < minRefractOverCover) minRefractOverCover = s.refractGain
            }
        }
        val settled = physics.snapshot()
        assertTrue("Expected lensIntensity pulse > 0.5, got $maxLens", maxLens > 0.5f)
        assertTrue("Expected opacity attenuation over cover < 0.9, got $minOpacityOverCover", minOpacityOverCover < 0.9f)
        assertTrue("Expected refract attenuation over cover < 0.9, got $minRefractOverCover", minRefractOverCover < 0.9f)
        assertEquals(360f, settled.centerX, 0.5f)
        assertTrue("Expected lensIntensity settled < 0.05, got ${settled.lensIntensity}", settled.lensIntensity < 0.05f)
        assertEquals(1f, settled.opacity, 0.02f)
        assertEquals(1f, settled.refractGain, 0.02f)

        // 拖出右边界：橡皮筋限制位移，横向收紧、纵向微鼓
        physics.onDragStart(fingerX = 360f, tabWidth = 80f, minCenterX = 60f, maxCenterX = 360f)
        physics.onDragMove(fingerX = 460f, velocityPxPerSec = 0f, tabWidth = 80f, minCenterX = 60f, maxCenterX = 360f)
        repeat(45) { physics.step(1f / 60f) }
        val squeezed = physics.snapshot()
        assertTrue("Expected rubber-band centerX < 410f, got ${squeezed.centerX}", squeezed.centerX < 410f)
        assertTrue("Expected horizontal squeeze < 1.15, got ${squeezed.scaleX}", squeezed.scaleX < 1.15f)
        assertTrue("Expected vertical bulge > 1.35, got ${squeezed.scaleY}", squeezed.scaleY > 1.35f)
    }

    internal class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = hashSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
    }
}
