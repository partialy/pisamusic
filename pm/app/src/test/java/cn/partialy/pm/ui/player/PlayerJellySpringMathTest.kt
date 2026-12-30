package cn.partialy.pm.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlayerJellySpringMathTest {

    // 以参考视频 576×1280 归一化比例的典型竖屏尺寸做断言
    private val fullRect = PlayerJellySpringMath.RectBounds(0f, 0f, 576f, 1280f)
    private val miniRect = PlayerJellySpringMath.RectBounds(20f, 1153f, 500f, 1228f)
    private val playerCover = PlayerJellySpringMath.RectBounds(104f, 175f, 472f, 543f)
    private val miniCover = PlayerJellySpringMath.RectBounds(30f, 1158f, 95f, 1223f)
    private val playerTitle = PlayerJellySpringMath.RectBounds(39f, 700f, 480f, 740f)
    private val miniTitle = PlayerJellySpringMath.RectBounds(121f, 1170f, 340f, 1200f)

    @Test
    fun `computeTravelDistancePx uses real top delta and falls back when invalid`() {
        val realD = PlayerJellySpringMath.computeTravelDistancePx(
            fullTopPx = 0f,
            miniTopPx = 1153f,
            containerHeightPx = 1280f,
            minValidTravelPx = 120f,
        )
        assertEquals(1153f, realD, 0.01f)

        val fallbackD = PlayerJellySpringMath.computeTravelDistancePx(
            fullTopPx = 0f,
            miniTopPx = 50f,
            containerHeightPx = 1280f,
            minValidTravelPx = 120f,
        )
        assertEquals(960f, fallbackD, 0.01f)
    }

    @Test
    fun `progressFromFingerDrag is exact 1 to 1 and symmetric on reverse drag`() {
        val d = 1000f
        assertEquals(0.9f, PlayerJellySpringMath.progressFromFingerDrag(1f, 100f, d), 0.0001f)
        assertEquals(1f, PlayerJellySpringMath.progressFromFingerDrag(0.9f, -100f, d), 0.0001f)
        assertEquals(0f, PlayerJellySpringMath.progressFromFingerDrag(0.2f, 400f, d), 0.0001f)
        assertEquals(1f, PlayerJellySpringMath.progressFromFingerDrag(0.8f, -400f, d), 0.0001f)
    }

    @Test
    fun `shortestSignedAngleDeg normalizes angles into minus 180 to 180`() {
        assertEquals(-10f, PlayerJellySpringMath.shortestSignedAngleDeg(350f), 0.001f)
        assertEquals(-90f, PlayerJellySpringMath.shortestSignedAngleDeg(270f), 0.001f)
        assertEquals(90f, PlayerJellySpringMath.shortestSignedAngleDeg(90f), 0.001f)
        assertEquals(180f, PlayerJellySpringMath.shortestSignedAngleDeg(180f), 0.001f)
        assertEquals(180f, PlayerJellySpringMath.shortestSignedAngleDeg(-180f), 0.001f)
        assertEquals(0f, PlayerJellySpringMath.shortestSignedAngleDeg(720f), 0.001f)
    }

    @Test
    fun `expand spring 145 and 0_90 matches target lift pacing and settles cleanly`() {
        val p132 = PlayerJellySpringMath.sampleSpring(
            0f, 1f, 0f, 0.132f, PlayerJellySpringMath.EXPAND_SPRING,
        ).value
        val p283 = PlayerJellySpringMath.sampleSpring(
            0f, 1f, 0f, 0.283f, PlayerJellySpringMath.EXPAND_SPRING,
        ).value
        val p426 = PlayerJellySpringMath.sampleSpring(
            0f, 1f, 0f, 0.426f, PlayerJellySpringMath.EXPAND_SPRING,
        ).value

        assertEquals(0.50f, p132, 0.05f)
        assertEquals(0.90f, p283, 0.05f)
        assertEquals(0.99f, p426, 0.03f)

        val collapseEnd = PlayerJellySpringMath.sampleSpring(
            0.6f, 0f, -1.2f, 0.45f, PlayerJellySpringMath.COLLAPSE_SPRING,
        )
        assertEquals(0f, collapseEnd.value, 0.01f)
    }

    @Test
    fun `height driven docking locks single row below 1_4h and keeps title always visible without colliding controls`() {
        val controlsWidth = 140f
        val controlsRightInset = 8f
        val controlsGapToTitle = 12f

        fun sample(
            c: Float,
            bottomTailPx: Float = 0f,
            miniSurfaceAlphaFraction: Float = 1f,
            initialPressScale: Float = 1f,
            miniCoverRotationDeg: Float = 350f,
        ) = PlayerJellySpringMath.evaluateMorphFrame(
            progress = 1f - c,
            fullRect = fullRect,
            miniRect = miniRect,
            screenCornerRadiusPx = 56f,
            miniCornerRadiusPx = 37.5f,
            playerCoverRect = playerCover,
            miniCoverRect = miniCover,
            playerCoverRadiusPx = 22f,
            miniCoverRadiusPx = 32.5f,
            miniCoverRotationDeg = miniCoverRotationDeg,
            initialPressScale = initialPressScale,
            miniCardElevationPx = 4f,
            dragElevationPx = 20f,
            miniSurfaceAlphaFraction = miniSurfaceAlphaFraction,
            playerTitleRect = playerTitle,
            miniTitleRect = miniTitle,
            playerTitleBaselineY = 732f,
            miniTitleBaselineY = 1196f,
            playerTitleTextSizePx = 32f,
            miniTitleTextSizePx = 24f,
            collisionBufferPx = 24f,
            coverTitleGapPx = 14f,
            controlsWidthPx = controlsWidth,
            controlsRightInsetPx = controlsRightInset,
            controlsTopLocalY = 0f,
            controlsGapToTitlePx = controlsGapToTitle,
            controlsSlideDistancePx = 14f,
            bottomTailPx = bottomTailPx,
        )

        // 高于 3.6h 时 d = 0，播放器背景保持 1.0 不透明
        val at50 = sample(0.50f)
        assertTrue("Expected heightRatio > 3.6 at c=0.50, got ${at50.heightRatio}", at50.heightRatio > 3.6f)
        assertEquals(0f, at50.dockProgress, 0.001f)
        assertEquals(0f, at50.surfaceBlend, 0.001f)
        assertEquals(1f, at50.playerBackgroundAlpha, 0.001f)
        assertEquals(1f, at50.fullTitleAlpha, 0.001f)

        // 全程单一主歌名可见，彻底消除 0.905 闪空，且右侧宽度绝不入侵播放按钮
        for (c in listOf(0.85f, 0.905f, 0.94f, 0.97f, 0.99f, 1.0f)) {
            val f = sample(c)
            assertEquals("Title must stay fully visible at c=$c", 1f, f.fullTitleAlpha, 0.001f)
            val controlsLeftEdge = f.cardBounds.right - controlsRightInset - controlsWidth * f.controlsScale
            if (f.controlsAlpha > 0.25f) {
                assertTrue(
                    "Title right (${f.titleLeft + f.availableTitleWidthPx}) must stay left of controls ($controlsLeftEdge) at c=$c",
                    f.titleLeft + f.availableTitleWidthPx <= controlsLeftEdge - controlsGapToTitle + 0.5f,
                )
            }
        }

        // 低于 1.4h 且带下沿拖尾时，内部单行已锁定在 cardTop，仅底边继续收缩
        val dockedWithTail = sample(1.0f, bottomTailPx = 7.5f)
        assertTrue(dockedWithTail.heightRatio < 1.4f)
        assertEquals(1f, dockedWithTail.dockProgress, 0.001f)
        assertEquals(dockedWithTail.cardBounds.top, dockedWithTail.controlsTopY, 0.01f)
        assertEquals(-10f, dockedWithTail.coverRotationDeg, 0.01f)
        assertEquals(4f, dockedWithTail.cardElevationPx, 0.01f)
        assertEquals(1f, dockedWithTail.surfaceBlend, 0.001f)
        assertEquals(1f, dockedWithTail.playerBackgroundAlpha, 0.001f)
        assertEquals(1f, dockedWithTail.controlsAlpha, 0.001f)
        assertEquals(1f, dockedWithTail.artistSuffixAlpha, 0.001f)

        // 半透明玻璃迷你条仅在尾段让出背景透明度
        val glassEnd = sample(1.0f, miniSurfaceAlphaFraction = 0.65f)
        assertEquals(0.65f, glassEnd.playerBackgroundAlpha, 0.01f)

        // 展开起步从按压缩放平滑抬起至 1.0
        assertEquals(0.972f, sample(1.0f, initialPressScale = 0.972f).pressLiftScale, 0.001f)
        assertEquals(1f, sample(0.50f, initialPressScale = 0.972f).pressLiftScale, 0.001f)
    }

    @Test
    fun `playerMorphInertia tail is zero on slow release bounded on flick and settles within 140ms`() {
        val density = 3f
        val miniHeight = 52f * density

        val slow = PlayerMorphInertia()
        slow.reset(0.4f)
        slow.triggerBottomTailImpulse(downwardVelocityPxPerSec = 100f, miniHeightPx = miniHeight)
        val slowSnap = slow.step(0f, 0.016f, density)
        assertEquals(0f, slowSnap.bottomTailPx, 0.01f)

        val fast = PlayerMorphInertia()
        fast.reset(0.15f)
        fast.triggerBottomTailImpulse(downwardVelocityPxPerSec = 2800f, miniHeightPx = miniHeight)
        var peakTail = 0f
        var settledAtMs = -1
        for (i in 1..20) {
            val snap = fast.step(0f, 0.010f, density)
            peakTail = maxOf(peakTail, snap.bottomTailPx)
            if (settledAtMs < 0 && i >= 6 && snap.bottomTailPx < miniHeight * 0.01f) {
                settledAtMs = i * 10
            }
        }
        val cap = miniHeight * PlayerMorphInertia.MAX_BOTTOM_TAIL_FRACTION
        assertTrue("Expected noticeable tail on fast flick, got $peakTail", peakTail > cap * 0.35f)
        assertTrue("Expected tail <= $cap, got $peakTail", peakTail <= cap + 0.01f)
        assertTrue("Expected tail to settle within 140ms, settledAtMs=$settledAtMs", settledAtMs in 1..140)
    }

    @Test
    fun `playerMorphInertia bounds offsets and converges to rest`() {
        val inertia = PlayerMorphInertia()
        inertia.reset(1f)
        val density = 3f

        var maxBottomLag = 0f
        var maxWidthDelta = 0f
        var maxCoverOffset = 0f
        var maxTitleOffset = 0f
        var target = 1f
        repeat(40) { i ->
            target = (1f - i * 0.04f).coerceAtLeast(0.2f)
            val snap = inertia.step(target, 0.016f, density)
            maxBottomLag = maxOf(maxBottomLag, abs(snap.bottomProgress - target))
            maxWidthDelta = maxOf(maxWidthDelta, abs(snap.widthBreathScale - 1f))
            maxCoverOffset = maxOf(maxCoverOffset, abs(snap.coverOffsetYPx))
            maxTitleOffset = maxOf(maxTitleOffset, abs(snap.titleOffsetYPx))
        }
        assertTrue("Bottom lag should be bounded <= 0.046, got $maxBottomLag", maxBottomLag <= 0.046f)
        assertTrue("Width breath should be bounded <= 0.012, got $maxWidthDelta", maxWidthDelta <= 0.012f)
        assertTrue("Cover inertia should be bounded <= 5dp, got $maxCoverOffset", maxCoverOffset <= 5f * density + 0.1f)
        assertTrue("Title inertia should be bounded <= 3.5dp, got $maxTitleOffset", maxTitleOffset <= 3.5f * density + 0.1f)
        assertTrue("Expected non-zero inertia during rapid drag", maxCoverOffset > 0.5f && maxBottomLag > 0.005f)

        var settledSnap = inertia.step(0.2f, 0.016f, density)
        repeat(80) {
            settledSnap = inertia.step(0.2f, 0.016f, density)
        }
        assertTrue("Inertia should settle after finger stops", inertia.isSettled(0.2f))
        assertEquals(0.2f, settledSnap.bottomProgress, 0.002f)
        assertEquals(1f, settledSnap.widthBreathScale, 0.001f)
        assertEquals(0f, settledSnap.coverOffsetYPx, 0.5f)
        assertEquals(0f, settledSnap.titleOffsetYPx, 0.5f)
    }

    @Test
    fun `title shifts right to avoid colliding with shrinking cover in late collapse`() {
        val overlappingPlayerTitle = PlayerJellySpringMath.RectBounds(20f, 520f, 400f, 560f)
        val frame = PlayerJellySpringMath.evaluateMorphFrame(
            progress = 0.22f,
            fullRect = fullRect,
            miniRect = miniRect,
            screenCornerRadiusPx = 56f,
            miniCornerRadiusPx = 37.5f,
            playerCoverRect = playerCover,
            miniCoverRect = miniCover,
            playerCoverRadiusPx = 22f,
            miniCoverRadiusPx = 32.5f,
            playerTitleRect = overlappingPlayerTitle,
            miniTitleRect = PlayerJellySpringMath.RectBounds(80f, 1170f, 340f, 1200f),
            playerTitleBaselineY = 550f,
            miniTitleBaselineY = 1196f,
            playerTitleTextSizePx = 32f,
            miniTitleTextSizePx = 24f,
            collisionBufferPx = 32f,
            coverTitleGapPx = 14f,
        )
        val coverRight = frame.coverBounds!!.right
        assertTrue(
            "Expected titleLeft (${frame.titleLeft}) to clear cover right ($coverRight)",
            frame.titleLeft >= coverRight,
        )
    }

    @Test
    fun `decideReleaseTarget uses velocity projection and distance when near stationary`() {
        val d = 1000f
        val stationary = 140f
        assertEquals(1f, PlayerJellySpringMath.decideReleaseTarget(0.55f, 60f, d, stationary), 0.001f)
        assertEquals(0f, PlayerJellySpringMath.decideReleaseTarget(0.45f, -60f, d, stationary), 0.001f)
        assertEquals(0f, PlayerJellySpringMath.decideReleaseTarget(0.65f, 1500f, d, stationary), 0.001f)
        assertEquals(1f, PlayerJellySpringMath.decideReleaseTarget(0.35f, -1500f, d, stationary), 0.001f)
    }

    @Test
    fun `velocityToProgressVelocity uses exact travel distance scale without forced minimum`() {
        assertEquals(-0.5f, PlayerJellySpringMath.velocityToProgressVelocity(500f, 1000f), 0.001f)
        assertEquals(0f, PlayerJellySpringMath.velocityToProgressVelocity(0f, 1000f), 0.001f)
    }

    @Test
    fun `live glass backdrop fades player background smoothly down to zero`() {
        fun sample(c: Float) = PlayerJellySpringMath.evaluateMorphFrame(
            progress = 1f - c,
            fullRect = fullRect,
            miniRect = miniRect,
            screenCornerRadiusPx = 56f,
            miniCornerRadiusPx = 37.5f,
            miniSurfaceAlphaFraction = 0.75f,
            useLiveGlassBackdrop = true,
        )

        val high = sample(0.50f)
        assertEquals(0f, high.dockProgress, 0.001f)
        assertEquals(1f, high.playerBackgroundAlpha, 0.001f)

        val mid = sample(0.92f)
        assertTrue("Expected dockProgress in transition range, got ${mid.dockProgress}", mid.dockProgress in 0.1f..0.95f)
        assertEquals(1f - mid.surfaceBlend, mid.playerBackgroundAlpha, 0.001f)

        val end = sample(1.0f)
        assertEquals(1f, end.dockProgress, 0.001f)
        assertEquals(1f, end.surfaceBlend, 0.001f)
        assertEquals(0f, end.playerBackgroundAlpha, 0.001f)
    }

    @Test
    fun `collapse spring produces single vertical overshoot rebound matching reference pacing`() {
        val density = 3f
        val travelPx = 680f * density
        val maxOvershootPx = 14f * density

        assertEquals(0f, PlayerJellySpringMath.computeCollapseOvershootYPx(0f, travelPx, maxOvershootPx), 0.001f)
        assertEquals(0f, PlayerJellySpringMath.computeCollapseOvershootYPx(0.2f, travelPx, maxOvershootPx), 0.001f)
        val capped = PlayerJellySpringMath.computeCollapseOvershootYPx(-2f, travelPx, maxOvershootPx)
        assertTrue("Expected soft cap strictly below maxOvershootPx, got $capped", capped in (maxOvershootPx * 0.99f)..maxOvershootPx)

        var peakOvershootDp = 0f
        var peakTimeMs = 0
        var maxSecondaryPositivePx = 0f
        var sawNegative = false
        for (ms in 0..580 step 5) {
            val state = PlayerJellySpringMath.sampleSpring(
                start = 1f,
                target = 0f,
                initialVelocity = 0f,
                timeSec = ms / 1000f,
                params = PlayerJellySpringMath.COLLAPSE_SPRING,
            )
            if (state.value < 0f) {
                sawNegative = true
                val yDp = PlayerJellySpringMath.computeCollapseOvershootYPx(
                    rawProgress = state.value,
                    travelDistancePx = travelPx,
                    maxOvershootPx = maxOvershootPx,
                ) / density
                if (yDp > peakOvershootDp) {
                    peakOvershootDp = yDp
                    peakTimeMs = ms
                }
            } else if (sawNegative) {
                maxSecondaryPositivePx = maxOf(maxSecondaryPositivePx, state.value * travelPx)
            }
        }

        val endState = PlayerJellySpringMath.sampleSpring(
            start = 1f,
            target = 0f,
            initialVelocity = 0f,
            timeSec = 0.62f,
            params = PlayerJellySpringMath.COLLAPSE_SPRING,
        )
        val endOffsetDp = abs(endState.value * travelPx) / density

        assertTrue("Expected peak time in 200..340ms, got ${peakTimeMs}ms", peakTimeMs in 200..340)
        assertTrue("Expected overshoot peak in 9..13.5dp, got ${peakOvershootDp}dp", peakOvershootDp in 9f..13.5f)
        assertTrue("Expected secondary rebound < 1dp, got ${maxSecondaryPositivePx / density}dp", maxSecondaryPositivePx / density < 1f)
        assertTrue("Expected settled < 0.5dp at 620ms, got ${endOffsetDp}dp", endOffsetDp < 0.5f)
    }
}
