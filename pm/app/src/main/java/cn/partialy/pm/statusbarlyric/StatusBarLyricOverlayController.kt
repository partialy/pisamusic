package cn.partialy.pm.statusbarlyric

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.core.content.ContextCompat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.player.LyricPreviewSamples
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterlude
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.utils.LyricDisplayPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class StatusBarLyricOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicController: MusicController,
    private val lyricRepository: LyricRepository,
    private val matches: LocalLyricMatchRepository,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    private var scope: CoroutineScope? = null
    private var config = StatusBarLyricPrefs.read(context)
    private var effects = StatusBarLyricEffectConfigRepository.DEFAULT
    private var overlayView: StatusBarLyricView? = null
    private var latestLines: List<LyricLine> = emptyList()
    private var latestInterludes: List<KaraokeInterlude> = emptyList()
    private var latestEffectiveSecondaryMode = SecondaryLyricMode.OFF
    private var previewEffectiveSecondaryMode = SecondaryLyricMode.OFF
    private var latestSongKey: String? = null
    private var lyricRevision = 0L
    private var resumeGeneration = 0L
    private var latestPlaying = false
    private var loadJob: Job? = null
    private var serviceActive = false
    private var settingsPreviewActive = false
    private var previewSession = 0L
    private var previewStartedAt = 0L
    private var lastLayout: WindowSpec? = null
    private var screenReceiverRegistered = false
    private var configCallbackRegistered = false
    private val frameProvider: () -> StatusBarLyricPlaybackState? = { frameState() }
    private val main = Handler(Looper.getMainLooper())
    private val renderConfig = Runnable { render() }
    private fun scheduleConfigRender() {
        main.removeCallbacks(renderConfig)
        main.post(renderConfig)
    }

    private data class WindowSpec(val width: Int, val height: Int, val x: Int, val y: Int)

    private fun recomputeSecondaryModes() {
        latestEffectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(latestLines, config.secondaryMode)
        previewEffectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(LyricPreviewSamples.lines, config.secondaryMode)
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        config = StatusBarLyricPrefs.read(context)
        recomputeSecondaryModes()
        scheduleConfigRender()
    }
    private val effectListener: (LyricEffectConfig) -> Unit = {
        effects = it
        scheduleConfigRender()
    }
    private val fontListener: (ActiveLyricTypeface) -> Unit = {
        scheduleConfigRender()
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            resumeGeneration++
            render()
        }
    }
    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) { render() }
        override fun onLowMemory() = Unit
    }

    fun start() {
        serviceActive = true
        ensureStarted()
        render()
    }

    fun stop() {
        serviceActive = false
        if (!shutdownIfIdle()) render()
    }

    fun showSettingsPreview() {
        if (!settingsPreviewActive) {
            settingsPreviewActive = true
            previewSession++
            previewStartedAt = SystemClock.elapsedRealtime()
        }
        ensureStarted()
        render()
    }

    fun hideSettingsPreview() {
        settingsPreviewActive = false
        if (!shutdownIfIdle()) render()
    }

    fun showWidthBounds() {
        render()
        overlayView?.showBounds()
    }

    private fun ensureStarted() {
        if (scope != null) return
        config = StatusBarLyricPrefs.read(context)
        effects = StatusBarLyricEffectConfigRepository.read(context)
        recomputeSecondaryModes()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        StatusBarLyricPrefs.prefs(context).registerOnSharedPreferenceChangeListener(prefListener)
        StatusBarLyricEffectConfigRepository.addListener(effectListener)
        LyricFontManager.getInstance(context).addListener(fontListener)
        screenReceiverRegistered = runCatching {
            ContextCompat.registerReceiver(context, screenReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        context.registerComponentCallbacks(configurationCallbacks)
        configCallbackRegistered = true
        observePlayback()
    }

    private fun shutdownIfIdle(): Boolean {
        if (serviceActive || settingsPreviewActive) return false
        StatusBarLyricPrefs.prefs(context).unregisterOnSharedPreferenceChangeListener(prefListener)
        StatusBarLyricEffectConfigRepository.removeListener(effectListener)
        LyricFontManager.getInstance(context).removeListener(fontListener)
        main.removeCallbacks(renderConfig)
        if (screenReceiverRegistered) {
            runCatching { context.unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        if (configCallbackRegistered) {
            context.unregisterComponentCallbacks(configurationCallbacks)
            configCallbackRegistered = false
        }
        loadJob?.cancel()
        loadJob = null
        scope?.cancel()
        scope = null
        latestLines = emptyList()
        latestInterludes = emptyList()
        latestEffectiveSecondaryMode = SecondaryLyricMode.OFF
        previewEffectiveSecondaryMode = SecondaryLyricMode.OFF
        latestSongKey = null
        latestPlaying = false
        removeOverlay()
        return true
    }

    private fun observePlayback() {
        val activeScope = scope ?: return
        activeScope.launch {
            combine(musicController.currentSong, matches.versions) { song, _ -> song to matches.version(song) }
                .distinctUntilChanged { old, new -> songKey(old.first) == songKey(new.first) && old.second == new.second }
                .collectLatest { (song, _) ->
                    latestSongKey = songKey(song)
                    latestLines = emptyList()
                    latestInterludes = emptyList()
                    latestEffectiveSecondaryMode = SecondaryLyricMode.OFF
                    lyricRevision++
                    loadJob?.cancel()
                    removeOverlay()
                    if (song != null) loadLyrics(song)
                    render()
                }
        }
        activeScope.launch {
            combine(musicController.isPlaying, musicController.playbackClockSnapshot) { playing, clock ->
                playing to clock
            }.collect { (playing, clock) ->
                val effective = playing && clock.isPlaying
                val playingChanged = latestPlaying != effective
                if (playingChanged) resumeGeneration++
                latestPlaying = effective
                if (playingChanged || overlayView == null) {
                    render()
                } else {
                    refreshOverlayPlayback()
                }
            }
        }
    }

    private fun loadLyrics(song: SongInfo) {
        val activeScope = scope ?: return
        val requestRevision = lyricRevision
        val key = songKey(song)
        loadJob = activeScope.launch {
            val content = withContext(Dispatchers.IO) { lyricRepository.loadLyrics(song) }
            ensureActive()
            if (key != latestSongKey || requestRevision != lyricRevision) return@launch
            latestLines = if (content.hasLyrics) content.lines else emptyList()
            latestInterludes = if (content.hasLyrics) KaraokeInterlude.build(content.lines, content.format) else emptyList()
            recomputeSecondaryModes()
            render()
        }
    }

    private fun frameState(): StatusBarLyricPlaybackState? {
        val clock = musicController.playbackClockSnapshot.value
        val now = SystemClock.elapsedRealtime()
        val word = LyricDisplayPrefs.isUseWordLyricEnabled(context)
        if ((config.enabled || settingsPreviewActive) && latestPlaying &&
            clock.isPlaying && songKey(musicController.currentSong.value) == latestSongKey) {
            val position = clock.positionAt(now)
            val epoch = StatusBarLyricEpoch(latestSongKey, lyricRevision, clock.mediaGeneration,
                clock.discontinuityGeneration, resumeGeneration = resumeGeneration)
            val advancing = clock.isAdvancingAt(now)
            val effectiveSecondary = latestEffectiveSecondaryMode
            val reserveSecondary = effectiveSecondary != SecondaryLyricMode.OFF
            latestInterludes.firstOrNull { it.contains(position) }?.let {
                return StatusBarLyricPlaybackState.Interlude(
                    it, position, epoch, advancing, clock.playbackSpeed, reserveSecondaryRow = reserveSecondary,
                )
            }
            val line = LyricParser.findCurrentLine(latestLines, position)
            if (line != null && line.line.lineText.isNotBlank()) {
                return StatusBarLyricPlaybackState.Line(
                    current = line,
                    positionMs = position,
                    epoch = epoch,
                    wordMode = word && line.line.hasWordTiming,
                    advancing = advancing,
                    speed = clock.playbackSpeed,
                    nextStartMs = latestLines.getOrNull(line.index + 1)?.startTime,
                    secondaryText = line.line.secondaryText(effectiveSecondary),
                    reserveSecondaryRow = reserveSecondary,
                )
            }
        }
        if (!settingsPreviewActive) return null
        val animate = ValueAnimator.areAnimatorsEnabled()
        val elapsed = (now - previewStartedAt).coerceAtLeast(0L)
        val position = if (animate) LyricPreviewSamples.positionAt(elapsed) else 3800L
        val lines = LyricPreviewSamples.lines
        val line = LyricParser.findCurrentLine(lines, position) ?: return null
        val effectiveSecondary = previewEffectiveSecondaryMode
        return StatusBarLyricPlaybackState.Line(
            current = line,
            positionMs = position,
            epoch = StatusBarLyricEpoch(null, 0L, 0L, 0L, previewSession, resumeGeneration),
            wordMode = word && line.line.hasWordTiming,
            advancing = animate,
            speed = 1f,
            preview = true,
            previewCycle = elapsed / LyricPreviewSamples.DURATION_MS,
            nextStartMs = lines.getOrNull(line.index + 1)?.startTime ?: LyricPreviewSamples.DURATION_MS,
            secondaryText = line.line.secondaryText(effectiveSecondary),
            reserveSecondaryRow = effectiveSecondary != SecondaryLyricMode.OFF,
        )
    }

    /** 持续播放期间的轻量 160ms 进度刷新：跳过权限/屏幕/窗口测量等系统服务查询。 */
    private fun refreshOverlayPlayback() {
        val view = overlayView ?: return render()
        if (scope == null) {
            removeOverlay()
            return
        }
        val state = frameState() ?: run {
            removeOverlay()
            return
        }
        if (state.reserveSecondaryRow != view.reservesSecondaryRow()) {
            render()
            return
        }
        view.refresh(state)
    }

    private fun render() {
        if (scope == null || !Settings.canDrawOverlays(context) || !power.isInteractive || keyguard.isKeyguardLocked) {
            removeOverlay()
            return
        }
        val state = frameState() ?: run { removeOverlay(); return }
        val view = overlayView ?: StatusBarLyricView(context)
        val metrics = context.resources.displayMetrics
        val windowWidth: Int
        val windowHeight: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = windowManager.currentWindowMetrics.bounds
            windowWidth = bounds.width().coerceAtLeast(1)
            windowHeight = bounds.height().coerceAtLeast(1)
        } else {
            windowWidth = metrics.widthPixels.coerceAtLeast(1)
            windowHeight = metrics.heightPixels.coerceAtLeast(1)
        }
        val padding = dp(4)
        if (view.paddingLeft != padding) view.setPadding(padding, 0, padding, 0)
        val geo = view.configure(config, effects, windowHeight, state.reserveSecondaryRow, frameProvider)
        val width = (windowWidth * config.widthPercent / 100f).roundToInt()
            .coerceIn(minOf(dp(120), windowWidth), windowWidth)
        val spec = WindowSpec(width, geo.height, ((windowWidth - width) * config.xPercent / 100f).roundToInt(), geo.windowY)
        try {
            if (overlayView == null) {
                windowManager.addView(view, buildLayoutParams(spec))
                overlayView = view
                lastLayout = spec
            } else if (lastLayout != spec) {
                windowManager.updateViewLayout(view, buildLayoutParams(spec))
                lastLayout = spec
            }
            view.refresh(state)
        } catch (_: RuntimeException) {
            if (overlayView == null) runCatching { windowManager.removeView(view) }
            removeOverlay()
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        overlayView = null
        lastLayout = null
        view.setScreenActive(false)
        runCatching { windowManager.removeView(view) }
    }

    private fun buildLayoutParams(spec: WindowSpec) = WindowManager.LayoutParams(
        spec.width, spec.height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = spec.x
        y = spec.y
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun songKey(song: SongInfo?): String? = song?.let { "${it.type.name}:${it.id}" }
    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
