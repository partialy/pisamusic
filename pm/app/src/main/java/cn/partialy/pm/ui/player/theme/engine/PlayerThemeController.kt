package cn.partialy.pm.ui.player.theme.engine

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.ui.player.background.CoverFlowPalette
import cn.partialy.pm.ui.player.background.PlayerBackgroundController
import cn.partialy.pm.ui.player.controller.ProgressVisualObserver
import cn.partialy.pm.ui.player.controller.ProgressVisualState
import cn.partialy.pm.ui.player.controller.formatPlayerTime
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.RendererRegistry
import cn.partialy.pm.ui.player.theme.render.particle.SnowButtonTarget
import cn.partialy.pm.ui.player.theme.widget.ThemePlayerButton
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 主播放页主题总控：
 * - 观察 ThemeConfigRepository.profileFlow，实现经典/焕新/自定义主题的零打断热切换（不重建 Activity/Pager、不暂停播放）
 * - 统一协调 ClassicBackgroundAdapter 与 ThemeRenderSession（背景 / 氛围粒子 / 进度条 / 前景碎冰）
 * - 驱动单一 ThemeFrameScheduler，按背景/进度独立分频并在 onPause/隐藏/退场时立即停帧
 * - 渲染器发生任何异常时自动安全降级至经典模式兜底，不中断音乐播放
 */
internal class PlayerThemeController(
    private val activity: BaseActivity,
    private val binding: ActivityPlayerBinding,
    private val scope: LifecycleCoroutineScope,
    private val onProgressTick: () -> Unit,
    private val readProgressVisualState: () -> ProgressVisualState,
    private val setProgressExternalDriving: (Boolean) -> Unit,
    private val onPlanApplied: ((ResolvedThemePlan) -> Unit)? = null,
    private val frozenButtonsProvider: () -> List<ThemePlayerButton> = { emptyList() },
    private val classicCoverViewProvider: () -> View? = { null },
    private val rendererRegistry: RendererRegistry = RendererRegistry.default,
) : ProgressVisualObserver {

    private val backgroundController = PlayerBackgroundController(
        legacyBackground = binding.blurredBgImageView,
        flowingBackground = binding.flowingCoverBackgroundView,
        scope = scope,
        scrim = binding.bgScrim,
    ).apply {
        onPaletteResolved = ::handleCoverPaletteResolved
    }

    private val classicBackgroundAdapter = ClassicBackgroundAdapter(backgroundController)

    val session: ThemeRenderSession = ThemeRenderSession(
        context = activity.applicationContext,
        density = activity.resources.displayMetrics.density,
        rendererRegistry = rendererRegistry,
        onRendererFault = ::handleRendererFault,
    )

    private val frameScheduler = ThemeFrameScheduler(
        canSchedule = ::canScheduleFrames,
        wantsBackgroundTick = ::wantsBackgroundFrame,
        wantsProgressTick = ::wantsProgressFrame,
        onTick = ::handleScheduledTick,
    )

    private var profileJob: Job? = null
    private var started = false
    private var resumed = false
    private var released = false
    private var planApplied = false

    private val hostAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (released) return
            syncSchedulerState()
            v.post { if (!released) syncSchedulerState() }
        }

        override fun onViewDetachedFromWindow(v: View) {
            frameScheduler.stop()
        }
    }

    private var currentPlan: ResolvedThemePlan = ResolvedThemePlan.classic(ClassicBackgroundStyle.COVER_FLOW)
    private var currentSongKey: String = "empty"
    private var currentCoverModel: Any? = null
    private var currentDurationMs: Long = 0L
    private var isPlaying: Boolean = false
    private var isBuffering: Boolean = false
    private var latestCoverPalette: ThemeCoverPalette = ThemeCoverPalette.DEFAULT

    private val progressBarLocation = IntArray(2)
    private val overlayLocation = IntArray(2)
    private val effectRootLocation = IntArray(2)
    private val targetViewLocation = IntArray(2)
    private val coverRectScratch = RectF()

    fun setup() {
        if (released) return
        binding.playerRoot.addOnAttachStateChangeListener(hostAttachListener)
        binding.themeBackgroundView.onHostVisibilityChanged = ::onHostVisibilityChanged
        binding.themeEffectView.onHostVisibilityChanged = ::onHostVisibilityChanged
        binding.themeForegroundEffectView.onHostVisibilityChanged = ::onHostVisibilityChanged
        session.bindSnowInteractions(
            buttonTargetsProvider = ::collectFrozenButtonTargets,
            coverBoundsProvider = ::resolveClassicCoverBounds,
        )
        classicBackgroundAdapter.setFlowConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(activity))
        applyProfile(ThemeConfigRepository.read(activity))

        profileJob?.cancel()
        profileJob = scope.launch {
            ThemeConfigRepository.profileFlow(activity).collectLatest { profile ->
                if (!released) {
                    applyProfile(profile)
                }
            }
        }
    }

    private fun collectFrozenButtonTargets(): List<SnowButtonTarget> {
        val frozen = frozenButtonsProvider()
        if (frozen.isEmpty()) return emptyList()
        val host = binding.themeEffectView
        if (!host.isAttachedToWindow || host.width <= 0 || host.height <= 0) return emptyList()
        host.getLocationInWindow(effectRootLocation)
        val targets = ArrayList<SnowButtonTarget>(frozen.size)
        for (btn in frozen) {
            if (!btn.isAttachedToWindow || !btn.isShown || btn.width <= 0 || btn.height <= 0) continue
            btn.getLocationInWindow(targetViewLocation)
            val cx = (targetViewLocation[0] - effectRootLocation[0]) + btn.width * 0.5f
            val cy = (targetViewLocation[1] - effectRootLocation[1]) + btn.height * 0.5f
            val r = btn.visualShellRadiusPx()
            if (r > 4f) {
                targets += SnowButtonTarget(
                    centerX = cx,
                    centerY = cy,
                    radius = r,
                    onSnowHit = { hitX, hitY, delta ->
                        btn.accumulateSnow(delta)
                        session.spawnSnowSpark(hitX, hitY)
                    },
                )
            }
        }
        return targets
    }

    private fun resolveClassicCoverBounds(): RectF? {
        val coverView = classicCoverViewProvider() ?: return null
        val fgView = binding.themeForegroundEffectView
        if (!coverView.isAttachedToWindow || !fgView.isAttachedToWindow ||
            coverView.width <= 0 || coverView.height <= 0
        ) {
            return null
        }
        fgView.getLocationInWindow(effectRootLocation)
        coverView.getLocationInWindow(targetViewLocation)
        val left = (targetViewLocation[0] - effectRootLocation[0]).toFloat()
        val top = (targetViewLocation[1] - effectRootLocation[1]).toFloat()
        coverRectScratch.set(left, top, left + coverView.width, top + coverView.height)
        return coverRectScratch
    }

    fun currentPlan(): ResolvedThemePlan = currentPlan

    fun isCoverLinkageAllowed(): Boolean =
        currentPlan.withUserCoverLinkageSetting(
            SettingsPrefs.isPlayerCoverLinkageEnabled(activity),
        ).isCoverLinkageAllowed

    fun onStart() {
        if (released) return
        started = true
        classicBackgroundAdapter.onStart()
        syncSchedulerState()
    }

    fun onResume() {
        if (released) return
        resumed = true
        classicBackgroundAdapter.setFlowConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(activity))
        applyProfile(ThemeConfigRepository.read(activity))
        syncSchedulerState()
        binding.playerRoot.post { if (!released) syncSchedulerState() }
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (released) return
        if (hasFocus) {
            syncSchedulerState()
        }
    }

    private fun onHostVisibilityChanged() {
        if (released) return
        syncSchedulerState()
    }

    fun onPause() {
        resumed = false
        frameScheduler.stop()
        binding.scrubBubbleOverlay.hide(immediate = true)
    }

    fun onStop() {
        started = false
        resumed = false
        frameScheduler.stop()
        classicBackgroundAdapter.onStop()
        binding.scrubBubbleOverlay.hide(immediate = true)
    }

    fun bindSong(songKey: String, coverModel: Any?, durationMs: Long) {
        if (released) return
        val changed = songKey != currentSongKey
        currentSongKey = songKey
        currentCoverModel = coverModel
        currentDurationMs = durationMs.coerceAtLeast(0L)
        classicBackgroundAdapter.bind(songKey, coverModel)
        if (changed) {
            session.dispatchEvent(ThemePlaybackEvent.SongChanged(songKey, currentDurationMs))
            syncSessionStateAndInvalidate()
        }
    }

    fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean) {
        if (released) return
        val changed = this.isPlaying != isPlaying || this.isBuffering != isBuffering
        this.isPlaying = isPlaying
        this.isBuffering = isBuffering
        if (changed) {
            session.dispatchEvent(ThemePlaybackEvent.PlaybackChanged(isPlaying, isBuffering))
        }
        syncSessionStateAndInvalidate()
        syncSchedulerState()
    }

    /**
     * 全屏只读触摸旁路（由 PlayerActivity.dispatchTouchEvent 喂入，绝不消费或拦截任何事件）。
     */
    fun onRootTouchEvent(event: MotionEvent) {
        if (released || !resumed) return
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return
        if (currentPlan.mode != PlayerThemeMode.REFRESHED) return
        if (currentPlan.background.rendererId != ThemeIds.BG_UNDERWATER) return
        if (!session.hasActiveBackgroundCanvas) return
        if (currentPlan.performance.reduceMotion || !ValueAnimator.areAnimatorsEnabled()) return

        session.dispatchEvent(ThemePlaybackEvent.TouchRipple(event.x, event.y))
        binding.themeBackgroundView.invalidate()
        syncSchedulerState()
    }

    fun dispatchButtonTap(slot: String, centerX: Float, centerY: Float) {
        if (released || currentPlan.mode != PlayerThemeMode.REFRESHED) return
        session.dispatchEvent(ThemePlaybackEvent.ButtonTap(slot, centerX, centerY))
        if (session.hasActiveForegroundCanvas) {
            binding.themeForegroundEffectView.invalidate()
        }
        syncSchedulerState()
    }

    override fun onProgressVisualState(state: ProgressVisualState) {
        if (released) return
        currentDurationMs = state.durationMs
        session.syncState(buildRenderState(state))
        if (binding.progressBar.isStylizedActive()) {
            binding.progressBar.invalidate()
        }
        if (state.isScrubbing && binding.progressBar.isStylizedActive()) {
            updateScrubBubble(state.scrubFraction, state.scrubPositionMs)
        }
    }

    override fun onScrubStarted(fraction: Float, positionMs: Long) {
        if (released) return
        session.dispatchEvent(ThemePlaybackEvent.ScrubStarted(fraction))
        if (binding.progressBar.isStylizedActive()) {
            updateScrubBubble(fraction, positionMs)
            binding.progressBar.invalidate()
        }
        syncSchedulerState()
    }

    override fun onScrubMoved(fraction: Float, positionMs: Long) {
        if (released) return
        session.dispatchEvent(ThemePlaybackEvent.ScrubMoved(fraction, positionMs))
        if (binding.progressBar.isStylizedActive()) {
            updateScrubBubble(fraction, positionMs)
            binding.progressBar.invalidate()
        }
    }

    override fun onScrubEnded(fraction: Float, positionMs: Long) {
        if (released) return
        binding.scrubBubbleOverlay.hide()
        session.dispatchEvent(ThemePlaybackEvent.ScrubEnded(fraction, positionMs))
        if (binding.progressBar.isStylizedActive()) {
            binding.progressBar.invalidate()
        }
        syncSchedulerState()
    }

    override fun onScrubCancelled() {
        if (released) return
        binding.scrubBubbleOverlay.hide()
        session.dispatchEvent(ThemePlaybackEvent.ScrubCancelled)
        if (binding.progressBar.isStylizedActive()) {
            binding.progressBar.invalidate()
        }
        syncSchedulerState()
    }

    fun release() {
        if (released) return
        released = true
        started = false
        resumed = false
        profileJob?.cancel()
        profileJob = null
        binding.playerRoot.removeOnAttachStateChangeListener(hostAttachListener)
        binding.themeBackgroundView.onHostVisibilityChanged = null
        binding.themeEffectView.onHostVisibilityChanged = null
        binding.themeForegroundEffectView.onHostVisibilityChanged = null
        frameScheduler.release()
        setProgressExternalDriving(false)
        binding.themeBackgroundView.bindSession(null)
        binding.themeEffectView.bindSession(null)
        binding.themeForegroundEffectView.bindSession(null)
        binding.progressBar.bindSession(null)
        binding.scrubBubbleOverlay.hide(immediate = true)
        session.release()
        classicBackgroundAdapter.release()
    }

    private fun applyProfile(profile: PlayerThemeProfile) {
        val userLinkage = SettingsPrefs.isPlayerCoverLinkageEnabled(activity)
        val plan = ThemeConfigRepository.resolvePlan(activity)
            .withUserCoverLinkageSetting(userLinkage)
        if (planApplied && plan == currentPlan) {
            syncSessionStateAndInvalidate()
            syncSchedulerState()
            return
        }
        applyResolvedPlan(plan)
    }

    private fun applyResolvedPlan(plan: ResolvedThemePlan) {
        currentPlan = plan
        planApplied = true
        session.applyPlan(plan)

        val useClassicBg = plan.mode == PlayerThemeMode.CLASSIC ||
            !session.hasActiveBackgroundCanvas ||
            isClassicBackgroundRenderer(plan.background.rendererId)

        if (useClassicBg) {
            val classicStyle = resolveClassicBackgroundStyle(plan)
            binding.themeBackgroundView.bindSession(null)
            binding.themeBackgroundView.visibility = View.GONE
            classicBackgroundAdapter.activate(classicStyle)
        } else {
            classicBackgroundAdapter.deactivate()
            binding.themeBackgroundView.visibility = View.VISIBLE
            binding.themeBackgroundView.bindSession(session)
            applyScrimAlpha(plan.background.scrimAlpha)
        }

        if (session.hasActiveEffectCanvas) {
            binding.themeEffectView.visibility = View.VISIBLE
            binding.themeEffectView.bindSession(session)
        } else {
            binding.themeEffectView.bindSession(null)
            binding.themeEffectView.visibility = View.GONE
        }

        if (session.hasActiveForegroundCanvas) {
            binding.themeForegroundEffectView.visibility = View.VISIBLE
            binding.themeForegroundEffectView.bindSession(session)
        } else {
            binding.themeForegroundEffectView.bindSession(null)
            binding.themeForegroundEffectView.visibility = View.GONE
        }

        if (plan.mode == PlayerThemeMode.REFRESHED && session.hasActiveProgressCanvas) {
            binding.progressBar.bindSession(session)
            setProgressExternalDriving(true)
        } else {
            binding.progressBar.bindSession(null)
            binding.scrubBubbleOverlay.hide(immediate = true)
            setProgressExternalDriving(false)
        }

        frameScheduler.configure(plan.performance, readDisplayRefreshRateHz())
        syncSessionStateAndInvalidate()
        onPlanApplied?.invoke(plan)
        syncSchedulerState()
    }

    private fun isClassicBackgroundRenderer(rendererId: String): Boolean =
        rendererId == ThemeIds.BG_CLASSIC ||
            rendererId == ThemeIds.BG_FLOWING ||
            rendererId == ThemeIds.BG_BLUR ||
            rendererId == ThemeIds.BG_BLACK

    private fun resolveClassicBackgroundStyle(plan: ResolvedThemePlan): ClassicBackgroundStyle {
        if (plan.mode == PlayerThemeMode.CLASSIC) return plan.classicBackground
        return when (plan.background.rendererId) {
            ThemeIds.BG_BLUR -> ClassicBackgroundStyle.COVER_BLUR
            ThemeIds.BG_BLACK -> ClassicBackgroundStyle.BLACK
            else -> ClassicBackgroundStyle.COVER_FLOW
        }
    }

    private fun applyScrimAlpha(scrimAlpha: Float) {
        val alphaInt = (scrimAlpha.coerceIn(0f, 0.85f) * 255f).roundToInt()
        binding.bgScrim.setBackgroundColor(Color.argb(alphaInt, 0, 0, 0))
    }

    private fun handleCoverPaletteResolved(songKey: String, palette: CoverFlowPalette) {
        if (released || songKey != currentSongKey) return
        val mapped = ThemeCoverPalette(
            baseColor = palette.baseColor,
            accentColors = palette.blobColors,
        )
        latestCoverPalette = mapped
        session.dispatchEvent(ThemePlaybackEvent.CoverPaletteChanged(songKey, mapped))
    }

    private fun handleRendererFault(slot: String, error: Throwable) {
        if (released) return
        when (slot) {
            "background" -> {
                binding.themeBackgroundView.bindSession(null)
                binding.themeBackgroundView.visibility = View.GONE
                classicBackgroundAdapter.activate(currentPlan.classicBackground)
            }
            "effect" -> {
                binding.themeEffectView.bindSession(null)
                binding.themeEffectView.visibility = View.GONE
            }
            "foreground" -> {
                binding.themeForegroundEffectView.bindSession(null)
                binding.themeForegroundEffectView.visibility = View.GONE
            }
            "progress" -> {
                binding.progressBar.bindSession(null)
                binding.scrubBubbleOverlay.hide(immediate = true)
                setProgressExternalDriving(false)
            }
        }
        syncSchedulerState()
    }

    private fun handleScheduledTick(decision: FramePaceController.TickDecision) {
        if (released) return
        val visual = readProgressVisualState()
        val baseState = buildRenderState(visual)

        if (decision.renderBackground) {
            session.stepBackgroundAndEffects(decision.backgroundDeltaSeconds, baseState)
            if (session.hasActiveBackgroundCanvas) binding.themeBackgroundView.invalidate()
            if (session.hasActiveEffectCanvas) binding.themeEffectView.invalidate()
            if (session.hasActiveForegroundCanvas) binding.themeForegroundEffectView.invalidate()
        }
        if (decision.renderProgress) {
            onProgressTick()
            val refreshedVisual = readProgressVisualState()
            session.stepProgress(decision.progressDeltaSeconds, buildRenderState(refreshedVisual))
            if (binding.progressBar.isStylizedActive()) {
                binding.progressBar.invalidate()
            }
        }
    }

    private fun syncSessionStateAndInvalidate() {
        val visual = readProgressVisualState()
        session.syncState(buildRenderState(visual))
        if (session.hasActiveBackgroundCanvas) binding.themeBackgroundView.invalidate()
        if (session.hasActiveEffectCanvas) binding.themeEffectView.invalidate()
        if (session.hasActiveForegroundCanvas) binding.themeForegroundEffectView.invalidate()
        if (binding.progressBar.isStylizedActive()) binding.progressBar.invalidate()
    }

    private fun buildRenderState(visual: ProgressVisualState): ThemeRenderState =
        ThemeRenderState(
            positionMs = visual.positionMs,
            durationMs = visual.durationMs.coerceAtLeast(currentDurationMs),
            progressFraction = visual.progressFraction,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            isSeekable = visual.isSeekable,
            isScrubbing = visual.isScrubbing,
            scrubFraction = visual.scrubFraction,
            reduceMotion = currentPlan.performance.reduceMotion || !ValueAnimator.areAnimatorsEnabled(),
            songKey = currentSongKey,
            coverPalette = latestCoverPalette,
        )

    private fun updateScrubBubble(fraction: Float, positionMs: Long) {
        val bar = binding.progressBar
        val overlay = binding.scrubBubbleOverlay
        if (bar.width <= 0 || overlay.width <= 0) return
        val geometry = bar.computeTrackGeometry(fraction)
        bar.getLocationInWindow(progressBarLocation)
        overlay.getLocationInWindow(overlayLocation)
        val density = activity.resources.displayMetrics.density
        val centerX = (progressBarLocation[0] - overlayLocation[0]) + geometry.thumbX
        val topY = (progressBarLocation[1] - overlayLocation[1]) + (geometry.trackCenterY - 22f * density)
        overlay.showOrUpdate(formatPlayerTime(positionMs), centerX, topY)
    }

    private fun canScheduleFrames(): Boolean =
        !released &&
            started &&
            resumed &&
            binding.playerRoot.isAttachedToWindow &&
            binding.playerRoot.windowVisibility == View.VISIBLE &&
            binding.playerRoot.isShown

    private fun wantsBackgroundFrame(): Boolean {
        if (currentPlan.mode != PlayerThemeMode.REFRESHED) return false
        if (currentPlan.performance.reduceMotion) return false
        return session.hasActiveBackgroundCanvas ||
            session.hasActiveEffectCanvas ||
            session.hasActiveForegroundCanvas
    }

    private fun wantsProgressFrame(): Boolean {
        if (currentPlan.mode != PlayerThemeMode.REFRESHED) return false
        if (!session.hasActiveProgressCanvas) return false
        val visual = readProgressVisualState()
        return visual.isScrubbing || (isPlaying && !currentPlan.performance.reduceMotion)
    }

    private fun syncSchedulerState() {
        if (canScheduleFrames() && (wantsBackgroundFrame() || wantsProgressFrame())) {
            frameScheduler.start()
        } else {
            frameScheduler.stop()
        }
    }

    private fun readDisplayRefreshRateHz(): Float {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }
        return display?.refreshRate ?: 60f
    }
}
