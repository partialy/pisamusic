package cn.partialy.pm.recognition

import android.Manifest
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.permission.PmPermissionManager
import cn.partialy.pm.player.MusicController
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 听歌识曲悬浮窗进程级控制器：
 * - 支持三种显示模式：关闭 / 仅外部（App 后台时显示）/ 全部（App 内外均显示）；
 * - 收起态为 48dp 可自由拖动并自动贴边的圆形浮球，展开态为黑色透明紧凑面板；
 * - 直接复用 [SongRecognitionSessionManager] 状态流，实现外部应用一键开始/停止识曲、展示最佳结果并快速返回 App。
 */
@Singleton
class SongRecognitionFloatingOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SongRecognitionSessionManager,
    private val musicController: MusicController,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _modeFlow = MutableStateFlow(SongRecognitionFloatingPrefs.readMode(context))
    val modeFlow: StateFlow<RecognitionFloatingMode> = _modeFlow.asStateFlow()

    private var initialized = false
    private var appInForeground = true
    private var expanded = false
    private var sideLeft = SongRecognitionFloatingPrefs.readSideLeft(context)
    private var posYFraction = SongRecognitionFloatingPrefs.readPosYFraction(context)

    private var overlayView: SongRecognitionFloatingView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var stateJob: Job? = null
    private var screenReceiverRegistered = false
    private var configCallbacksRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncOverlayVisibility()
        }
    }

    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            repositionWithinBounds()
        }

        override fun onLowMemory() = Unit
    }

    fun init() {
        if (initialized) return
        initialized = true
        syncRuntimeReceivers()
        syncOverlayVisibility()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        appInForeground = inForeground
        syncOverlayVisibility()
    }

    fun setMode(mode: RecognitionFloatingMode) {
        if (_modeFlow.value == mode) {
            syncOverlayVisibility()
            return
        }
        _modeFlow.value = mode
        SongRecognitionFloatingPrefs.writeMode(context, mode)
        if (mode == RecognitionFloatingMode.OFF) {
            expanded = false
        }
        syncRuntimeReceivers()
        syncOverlayVisibility()
    }

    fun refreshVisibility() {
        syncRuntimeReceivers()
        syncOverlayVisibility()
    }

    private fun shouldShowOverlay(): Boolean {
        val mode = _modeFlow.value
        if (mode == RecognitionFloatingMode.OFF) return false
        if (mode == RecognitionFloatingMode.EXTERNAL_ONLY && appInForeground) return false
        if (!Settings.canDrawOverlays(context)) return false
        if (!powerManager.isInteractive || keyguardManager.isKeyguardLocked) return false
        return true
    }

    private fun syncRuntimeReceivers() {
        val active = _modeFlow.value != RecognitionFloatingMode.OFF
        if (active) {
            if (stateJob == null) {
                stateJob = scope.launch {
                    sessionManager.state.collect { snap ->
                        overlayView?.bindSnapshot(snap)
                    }
                }
            }
            if (!screenReceiverRegistered) {
                screenReceiverRegistered = runCatching {
                    ContextCompat.registerReceiver(
                        context,
                        screenReceiver,
                        IntentFilter().apply {
                            addAction(Intent.ACTION_SCREEN_OFF)
                            addAction(Intent.ACTION_SCREEN_ON)
                            addAction(Intent.ACTION_USER_PRESENT)
                        },
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
            }
            if (!configCallbacksRegistered) {
                context.registerComponentCallbacks(configurationCallbacks)
                configCallbacksRegistered = true
            }
        } else {
            stateJob?.cancel()
            stateJob = null
            if (screenReceiverRegistered) {
                runCatching { context.unregisterReceiver(screenReceiver) }
                screenReceiverRegistered = false
            }
            if (configCallbacksRegistered) {
                context.unregisterComponentCallbacks(configurationCallbacks)
                configCallbacksRegistered = false
            }
        }
    }

    private fun syncOverlayVisibility() {
        if (!shouldShowOverlay()) {
            removeOverlay()
            return
        }
        if (overlayView == null) {
            attachOverlay()
        } else {
            overlayView?.setExpanded(expanded)
            overlayView?.bindSnapshot(sessionManager.state.value)
        }
    }

    private fun attachOverlay() {
        val (screenW, screenH) = screenSize()
        val themedContext = ContextThemeWrapper(context, R.style.Theme_Pm)
        val view = SongRecognitionFloatingView(themedContext, createViewCallbacks())
        view.setExpanded(expanded)
        view.bindSnapshot(sessionManager.state.value)

        val lp = buildLayoutParams(screenW, screenH)
        try {
            windowManager.addView(view, lp)
            overlayView = view
            layoutParams = lp
        } catch (_: RuntimeException) {
            runCatching { windowManager.removeView(view) }
            overlayView = null
            layoutParams = null
        }
    }

    private fun removeOverlay() {
        snapAnimator?.cancel()
        snapAnimator = null
        val view = overlayView ?: return
        overlayView = null
        layoutParams = null
        runCatching { windowManager.removeView(view) }
    }

    private fun createViewCallbacks() = object : SongRecognitionFloatingView.Callbacks {
        override fun onOrbDragged(rawDx: Float, rawDy: Float) {
            snapAnimator?.cancel()
            val view = overlayView ?: return
            val lp = layoutParams ?: return
            val (screenW, screenH) = screenSize()
            val orbPx = dp(SongRecognitionFloatingView.ORB_SIZE_DP)
            val margin = dp(EDGE_MARGIN_DP)
            lp.x = (lp.x + rawDx.roundToInt()).coerceIn(margin, (screenW - orbPx - margin).coerceAtLeast(margin))
            lp.y = (lp.y + rawDy.roundToInt()).coerceIn(minTopPx(), maxBottomPx(screenH, orbPx))
            safeUpdateLayout(view, lp)
        }

        override fun onOrbDragEnd() {
            val view = overlayView ?: return
            val lp = layoutParams ?: return
            val (screenW, screenH) = screenSize()
            val orbPx = dp(SongRecognitionFloatingView.ORB_SIZE_DP)
            val margin = dp(EDGE_MARGIN_DP)
            val centerX = lp.x + orbPx / 2f
            sideLeft = centerX < screenW / 2f
            val targetX = if (sideLeft) margin else (screenW - orbPx - margin).coerceAtLeast(margin)

            posYFraction = (lp.y.toFloat() / screenH.coerceAtLeast(1)).coerceIn(0.10f, 0.85f)
            SongRecognitionFloatingPrefs.writeSideLeft(context, sideLeft)
            SongRecognitionFloatingPrefs.writePosYFraction(context, posYFraction)

            snapAnimator?.cancel()
            val startX = lp.x
            snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
                duration = 240L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val currentView = overlayView ?: return@addUpdateListener
                    val currentLp = layoutParams ?: return@addUpdateListener
                    currentLp.x = anim.animatedValue as Int
                    safeUpdateLayout(currentView, currentLp)
                }
                start()
            }
        }

        override fun onOrbClick() {
            setExpandedState(true)
        }

        override fun onPanelDragged(rawDy: Float) {
            val view = overlayView ?: return
            val lp = layoutParams ?: return
            val (_, screenH) = screenSize()
            val panelH = view.height.takeIf { it > 0 } ?: dp(120)
            lp.y = (lp.y + rawDy.roundToInt()).coerceIn(minTopPx(), maxBottomPx(screenH, panelH))
            safeUpdateLayout(view, lp)
        }

        override fun onPanelDragEnd() {
            val lp = layoutParams ?: return
            val (_, screenH) = screenSize()
            posYFraction = (lp.y.toFloat() / screenH.coerceAtLeast(1)).coerceIn(0.10f, 0.85f)
            SongRecognitionFloatingPrefs.writePosYFraction(context, posYFraction)
        }

        override fun onStartOrRestartClick() {
            if (!PmPermissionManager.hasRuntime(context, Manifest.permission.RECORD_AUDIO)) {
                openRecognitionActivity()
                return
            }
            if (musicController.isPlaying.value) {
                musicController.pauseCurrent()
            }
            sessionManager.startSession()
        }

        override fun onStopClick() {
            sessionManager.stopOrFinalizeFromUser()
        }

        override fun onReturnAppClick() {
            openRecognitionActivity()
        }

        override fun onCollapseClick() {
            setExpandedState(false)
        }

        override fun onCloseClick() {
            setMode(RecognitionFloatingMode.OFF)
        }
    }

    private fun setExpandedState(expand: Boolean) {
        expanded = expand
        val view = overlayView ?: return
        val lp = layoutParams ?: return
        val (screenW, screenH) = screenSize()
        snapAnimator?.cancel()
        view.setExpanded(expand)
        val margin = dp(EDGE_MARGIN_DP)
        val widthPx = dp(if (expand) SongRecognitionFloatingView.PANEL_WIDTH_DP else SongRecognitionFloatingView.ORB_SIZE_DP)
        val estimatedHeightPx = dp(if (expand) 120 else SongRecognitionFloatingView.ORB_SIZE_DP)
        lp.x = if (sideLeft) margin else (screenW - widthPx - margin).coerceAtLeast(margin)
        lp.y = (screenH * posYFraction).roundToInt().coerceIn(minTopPx(), maxBottomPx(screenH, estimatedHeightPx))
        safeUpdateLayout(view, lp)
        view.bindSnapshot(sessionManager.state.value)
    }

    private fun repositionWithinBounds() {
        val view = overlayView ?: return
        val lp = layoutParams ?: return
        val (screenW, screenH) = screenSize()
        val margin = dp(EDGE_MARGIN_DP)
        val widthPx = dp(if (expanded) SongRecognitionFloatingView.PANEL_WIDTH_DP else SongRecognitionFloatingView.ORB_SIZE_DP)
        val heightPx = view.height.takeIf { it > 0 } ?: dp(if (expanded) 120 else SongRecognitionFloatingView.ORB_SIZE_DP)
        lp.x = if (sideLeft) margin else (screenW - widthPx - margin).coerceAtLeast(margin)
        lp.y = (screenH * posYFraction).roundToInt().coerceIn(minTopPx(), maxBottomPx(screenH, heightPx))
        safeUpdateLayout(view, lp)
    }

    private fun openRecognitionActivity() {
        val intent = Intent(context, SongRecognitionActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        runCatching { context.startActivity(intent) }
    }

    private fun buildLayoutParams(screenW: Int, screenH: Int): WindowManager.LayoutParams {
        val margin = dp(EDGE_MARGIN_DP)
        val widthPx = dp(if (expanded) SongRecognitionFloatingView.PANEL_WIDTH_DP else SongRecognitionFloatingView.ORB_SIZE_DP)
        val heightPx = dp(if (expanded) 120 else SongRecognitionFloatingView.ORB_SIZE_DP)
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (sideLeft) margin else (screenW - widthPx - margin).coerceAtLeast(margin)
            y = (screenH * posYFraction).roundToInt().coerceIn(minTopPx(), maxBottomPx(screenH, heightPx))
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun safeUpdateLayout(view: SongRecognitionFloatingView, lp: WindowManager.LayoutParams) {
        runCatching { windowManager.updateViewLayout(view, lp) }
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val metrics = context.resources.displayMetrics
            metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
        }
    }

    private fun minTopPx(): Int = dp(48)
    private fun maxBottomPx(screenH: Int, viewH: Int): Int =
        (screenH - viewH - dp(32)).coerceAtLeast(minTopPx())

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    companion object {
        private const val EDGE_MARGIN_DP = 10
    }
}
