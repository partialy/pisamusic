package cn.partialy.pm.ui.home.fm.radio

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.WyFmMood
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.ui.widget.MiniPlayerProgressRingState
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 首页 FM 实体收音机纯原生 Canvas 控件（逻辑比例 `348 × 224`）：
 * - 静态厚外壳离屏烘焙（拉杆天线、物理顶键、橡胶脚、喷砂微粒、内嵌面板）；
 * - 左侧大圆封 + CD 金属托盘外圈 + 最外圈实时进度环（订阅 `PlaybackClockSnapshot`，缓冲 195° 单色彗星流光）；
 * - 右侧滚花金属旋钮上下摩擦调系统媒体音量（`flags = 0` 不弹系统条，单次 ±3 格防误触，25ms 棘轮声 + 震动，右下 `VOL` 短暂高亮）；
 * - 离屏 / 切 Tab / 暂停且无动画时自动停帧，零后台空转。
 */
class HomeFmRadioView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onPlayPauseClicked()
        fun onNextClicked()
        fun onSecondaryActionClicked() // Y: 不喜欢跳过 / K: 上一首 / Q: 换种子
        fun onYMoodSelected(mood: WyFmMood)
        fun onKDropdownClicked()
        fun onQDropdownClicked()
        fun onKnobTapHint()
    }

    private data class HitRegion(val id: String, val rect: RectF)

    private val density = resources.displayMetrics.density
    private val cabinetRenderer = FmRadioCabinetRenderer()
    private val cdRenderer = FmRadioCdProgressRenderer()
    private val ringState = MiniPlayerProgressRingState()
    private val knobPhysics = FmRadioVolumeKnobPhysics(density)
    private var audioEngine: FmRadioKnobAudioEngine? = null
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 16.5f
    }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        textSize = 12.2f
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 13.2f
    }
    private val monoPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 9.8f
    }
    private val tempRect = RectF()
    private val tempPath = Path()
    private val hitRegions = ArrayList<HitRegion>(6)
    private val hitKnob = HitRegion(HIT_VOLUME_KNOB, cabinetRenderer.knobHitRect)
    private val hitKDropdown = HitRegion(HIT_K_DROPDOWN, RectF(226f, 33f, 316f, 57f))
    private val hitQDropdown = HitRegion(HIT_Q_DROPDOWN, RectF(164f, 33f, 278f, 57f))
    private val hitSecondary = HitRegion(HIT_SECONDARY, RectF(142f + 19f - 21f, 158f - 21f, 142f + 19f + 21f, 158f + 21f))
    private val hitPlay = HitRegion(HIT_PLAY, RectF(142f + 84f - 25f, 158f - 25f, 142f + 84f + 25f, 158f + 25f))
    private val hitNext = HitRegion(HIT_NEXT, RectF(142f + 149f - 21f, 158f - 21f, 142f + 149f + 21f, 158f + 21f))

    private var cachedStageShaderKey: Int = Int.MIN_VALUE
    private var playBtnShader: LinearGradient? = null
    private var fetchingWaveShader: LinearGradient? = null
    private val primarySpecularShader = LinearGradient(
        142f + 84f, 158f - 23f, 142f + 84f, 158f + 23f,
        intArrayOf(Color.argb(86, 255, 255, 255), Color.TRANSPARENT, Color.argb(24, 0, 0, 0)),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val secondarySpecularShader = LinearGradient(
        142f + 19f, 158f - 19f, 142f + 19f, 158f + 19f,
        intArrayOf(Color.argb(118, 255, 255, 255), Color.TRANSPARENT, Color.argb(24, 0, 0, 0)),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val nextSpecularShader = LinearGradient(
        142f + 149f, 158f - 19f, 142f + 149f, 158f + 19f,
        intArrayOf(Color.argb(118, 255, 255, 255), Color.TRANSPARENT, Color.argb(24, 0, 0, 0)),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    private var cachedFittedTitleSrc: String? = null
    private var cachedFittedTitle: String = ""
    private var cachedFittedSubSrc: String? = null
    private var cachedFittedSub: String = ""
    private var cachedDropdownLabelSrc: String? = null
    private var cachedDropdownWidth: Float = -1f
    private var cachedDropdownFitted: String = ""

    private var listener: Listener? = null
    private var source: FmSource = FmSource.Y
    private var songTitle: String = "点击下方频道开始调频"
    private var songSubtitle: String = "FM 私人电台"
    private var isPlaying: Boolean = false
    private var isFetchingNext: Boolean = false
    private var yMoodIndex: Int = 0
    private var ySceneActive: Boolean = false
    private var kDropdownLabel: String = "专注"
    private var qDropdownLabel: String = "相似 · 推荐"

    private var latestSnapshot: PlaybackClockSnapshot? = null
    private var latestPlaybackState: Int = Player.STATE_IDLE
    private var latestPlayWhenReady: Boolean = false

    private var volume: Int = 9
    private var volumeMax: Int = 15
    private var volumeHighlightUntilMs: Long = 0L
    private var knobScrollPx: Float = 0f
    private var knobActive: Boolean = false
    private var draggingKnobPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var lastKnobTouchY: Float = 0f
    private var lastKnobEventTimeMs: Long = 0L
    private var knobVelocityTracker: VelocityTracker? = null
    private var pressedHitId: String? = null

    private var discAngleDeg: Float = 0f
    private var needleFreq: Float = 88.6f
    private var targetFreq: Float = 88.6f
    private var currentScale: Float = 1f

    private var hostActive: Boolean = false
    private var frameScheduled: Boolean = false
    private var lastFrameMs: Long = 0L
    private val choreographer = Choreographer.getInstance()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == VOLUME_CHANGED_ACTION) {
                syncSystemVolume()
                invalidate()
            }
        }
    }
    private var volumeReceiverRegistered = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!canAnimate()) return
            val nowMs = SystemClock.elapsedRealtime()
            val dtSec = if (lastFrameMs == 0L) 0.016f else ((nowMs - lastFrameMs) / 1000f).coerceIn(0f, 0.05f)
            lastFrameMs = nowMs
            val reduceMotion = !ValueAnimator.areAnimatorsEnabled()

            val buffering = isFetchingNext || (latestPlaybackState == Player.STATE_BUFFERING && latestPlayWhenReady)
            if (isPlaying && !buffering && !reduceMotion) {
                discAngleDeg = (discAngleDeg + dtSec * 24f) % 360f
            }
            if (abs(needleFreq - targetFreq) > 0.02f) {
                needleFreq += (targetFreq - needleFreq) * min(1f, dtSec * 8f)
            } else {
                needleFreq = targetFreq
            }

            if (isFetchingNext) {
                ringState.setPreview(ringState.fraction, buffering = true, nowMs = nowMs, reduceMotion = reduceMotion)
            } else {
                latestSnapshot?.let { snap ->
                    ringState.updateFromSnapshot(snap, latestPlaybackState, latestPlayWhenReady, nowMs, reduceMotion)
                }
            }

            invalidate()
            scheduleFrameIfNeeded(nowMs)
        }
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    private fun ensureAudioEngine(): FmRadioKnobAudioEngine =
        audioEngine ?: FmRadioKnobAudioEngine().also { audioEngine = it }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        if (active) {
            syncSystemVolume()
            registerVolumeReceiver()
            lastFrameMs = 0L
            invalidate()
            scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
        } else {
            stopFrameLoop()
            unregisterVolumeReceiver()
        }
    }

    fun setSource(next: FmSource) {
        if (source == next) return
        source = next
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setSongInfo(title: String, subtitle: String, isFetching: Boolean = false) {
        songTitle = title.ifBlank { "--" }
        songSubtitle = subtitle.ifBlank { "未知歌手" }
        if (isFetchingNext != isFetching) {
            isFetchingNext = isFetching
            val nowMs = SystemClock.elapsedRealtime()
            val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
            if (isFetching) {
                ringState.setPreview(ringState.fraction, buffering = true, nowMs = nowMs, reduceMotion = reduceMotion)
            }
        }
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setCoverBitmap(bitmap: Bitmap?) {
        cdRenderer.updateCover(bitmap)
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        if (isPlaying == playing) return
        isPlaying = playing
        lastFrameMs = 0L
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setPlaybackSnapshot(snapshot: PlaybackClockSnapshot, playbackState: Int, playWhenReady: Boolean) {
        latestSnapshot = snapshot
        latestPlaybackState = playbackState
        latestPlayWhenReady = playWhenReady
        if (!isFetchingNext) {
            ringState.updateFromSnapshot(
                snapshot = snapshot,
                playbackState = playbackState,
                playWhenReady = playWhenReady,
                nowMs = SystemClock.elapsedRealtime(),
                reduceMotion = !ValueAnimator.areAnimatorsEnabled(),
            )
        }
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setYState(mood: WyFmMood, sceneActive: Boolean) {
        yMoodIndex = mood.ordinal
        ySceneActive = sceneActive
        targetFreq = if (sceneActive) targetFreq else mood.freqMHz
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setTargetFrequency(freqMHz: Float) {
        targetFreq = freqMHz.coerceIn(87.5f, 108.0f)
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setKDropdownLabel(label: String, freqMHz: Float) {
        kDropdownLabel = label.ifBlank { "专注" }
        targetFreq = freqMHz.coerceIn(87.5f, 108.0f)
        invalidate()
        scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
    }

    fun setQDropdownLabel(label: String) {
        qDropdownLabel = label.ifBlank { "相似 · 推荐" }
        invalidate()
    }

    /** 提供给上层动画分段器 PmSegmentedControl 精确覆盖 Y 顶部 4 档心态区。 */
    fun getYMoodSegmentRect(): RectF {
        val s = currentScale
        return RectF(154f * s, 30f * s, 318f * s, 58f * s)
    }

    /** 提供给透明锚点 View 精确覆盖 K 下拉框的位置（返回 View 局部坐标）。 */
    fun getKDropdownAnchorRect(): RectF {
        val s = currentScale
        return RectF(226f * s, 33f * s, 316f * s, 57f * s)
    }

    /** 提供给透明锚点 View 精确覆盖 Q 种子下拉框的位置（返回 View 局部坐标）。 */
    fun getQDropdownAnchorRect(): RectF {
        val s = currentScale
        return RectF(164f * s, 33f * s, 278f * s, 57f * s)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val targetW = if (widthMode == MeasureSpec.UNSPECIFIED) {
            (FmRadioCabinetRenderer.LOGICAL_W * density).roundToInt()
        } else {
            widthSize
        }
        val targetH = (targetW * (FmRadioCabinetRenderer.LOGICAL_H / FmRadioCabinetRenderer.LOGICAL_W)).roundToInt()
        setMeasuredDimension(
            resolveSize(targetW, widthMeasureSpec),
            resolveSize(targetH, heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        currentScale = if (w > 0 && h > 0) {
            min(w / FmRadioCabinetRenderer.LOGICAL_W, h / FmRadioCabinetRenderer.LOGICAL_H)
        } else {
            1f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (hostActive) {
            registerVolumeReceiver()
            scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
        }
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        unregisterVolumeReceiver()
        recycleKnobVelocityTracker()
        cabinetRenderer.release()
        audioEngine?.release()
        audioEngine = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            stopFrameLoop()
        } else if (hostActive) {
            scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val isDark = isNightMode()
        val pal = FmRadioPalette.of(source, isDark)
        val nowMs = SystemClock.elapsedRealtime()
        val sourceKey = (source.ordinal shl 1) or (if (isDark) 1 else 0)

        // 1. 静态厚外壳离屏烘焙
        cabinetRenderer.drawStaticCabinet(canvas, width, height, source, pal)

        canvas.save()
        canvas.scale(currentScale, currentScale)
        hitRegions.clear()
        hitRegions.add(hitKnob)

        // 2. 动态滚花旋钮与右下铭牌（无遮罩、无抖动）
        cabinetRenderer.drawDynamicForeground(
            canvas = canvas,
            source = source,
            pal = pal,
            knobScrollPx = knobScrollPx,
            knobActive = knobActive,
            volume = volume,
            volumeMax = volumeMax,
            volumeHighlightActive = nowMs < volumeHighlightUntilMs,
        )

        // 3. 顶部差异化控制条
        drawTopHeaderStrip(canvas, pal, nowMs)

        // 4. 左侧 CD 金属托盘 + 实时进度环
        val buffering = isFetchingNext || ringState.bufferingActive || ringState.shimmerAlpha > 0.005f
        cdRenderer.draw(
            canvas = canvas,
            pal = pal,
            sourceKey = sourceKey,
            cx = 78f,
            cy = 129f,
            fraction = ringState.fraction,
            buffering = buffering,
            shimmerAlpha = ringState.shimmerAlpha,
            shimmerHeadDeg = ringState.shimmerHeadDeg,
            discAngleDeg = discAngleDeg,
        )

        // 5. 歌曲文字与 3 枚实体圆钮
        drawSongStage(canvas, pal, sourceKey, nowMs)

        canvas.restore()
    }

    private fun drawTopHeaderStrip(canvas: Canvas, pal: FmRadioPalette, nowMs: Long) {
        val sx = 28f
        val sy = 33f
        when (source) {
            FmSource.Y -> {
                labelPaint.color = pal.text
                labelPaint.textAlign = Paint.Align.LEFT
                canvas.drawText("私人 FM", sx, sy + 16f, labelPaint)
                monoPaint.color = pal.sub
                monoPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(String.format("%.1f MHz", needleFreq), sx + 55f, sy + 16f, monoPaint)
                // 右侧 4 档心态拨键由上层原生 PmSegmentedControl（fmYMoodSegment）承载动画滑移
            }
            FmSource.K -> {
                val gX = sx
                val gW = 190f
                val gH = 24f
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.color = pal.glassBg
                tempRect.set(gX, sy, gX + gW, sy + gH)
                canvas.drawRoundRect(tempRect, 12f, 12f, paint)

                paint.style = Paint.Style.STROKE
                for (i in 0..24) {
                    val tx = gX + 12f + (i / 24f) * (gW - 24f)
                    val major = i % 6 == 0
                    paint.color = Color.argb(if (major) 122 else 42, 255, 255, 255)
                    paint.strokeWidth = if (major) 1.1f else 0.7f
                    canvas.drawLine(tx, sy + 6f, tx, sy + if (major) 16f else 12f, paint)
                }
                val nf = ((needleFreq - 87.5f) / 21.0f).coerceIn(0f, 1f)
                val nx = gX + 12f + nf * (gW - 24f)
                paint.color = pal.accentLight
                paint.strokeWidth = 2.4f
                paint.setShadowLayer(6f, 0f, 0f, pal.accent)
                canvas.drawLine(nx, sy + 3f, nx, sy + 21f, paint)
                paint.clearShadowLayer()

                val pX = 226f
                val pW = 90f
                val pH = 24f
                hitRegions.add(hitKDropdown)
                drawDropdownCapsule(canvas, pal, pX, sy, pW, pH, kDropdownLabel)
            }
            FmSource.Q -> {
                labelPaint.color = pal.text
                labelPaint.textAlign = Paint.Align.LEFT
                canvas.drawText("猜你喜欢", sx, sy + 16f, labelPaint)

                val pX = 164f
                val pW = 114f
                val pH = 24f
                hitRegions.add(hitQDropdown)
                drawDropdownCapsule(canvas, pal, pX, sy, pW, pH, qDropdownLabel)

                // 4 格清浅绿信号柱
                paint.style = Paint.Style.FILL
                paint.shader = null
                for (b in 0 until 4) {
                    val bh = 4f + b * 2.8f
                    val active = b < 3 || sin(nowMs * 0.004) > -0.2
                    tempRect.set(288f + b * 6.5f, sy + 19f - bh, 288f + b * 6.5f + 3.6f, sy + 19f)
                    paint.color = when {
                        !active -> pal.wellBg
                        b >= 2 -> pal.accent
                        else -> pal.accentLight
                    }
                    canvas.drawRoundRect(tempRect, 1.5f, 1.5f, paint)
                }
            }
        }
    }

    private fun drawDropdownCapsule(
        canvas: Canvas,
        pal: FmRadioPalette,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        label: String,
    ) {
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = pal.accentSoft
        tempRect.set(x, y, x + w, y + h)
        canvas.drawRoundRect(tempRect, 12f, 12f, paint)

        paint.color = pal.accent
        canvas.drawCircle(x + 10f, y + 12f, 3.0f, paint)

        val oldSize = labelPaint.textSize
        labelPaint.textSize = 11f
        labelPaint.textAlign = Paint.Align.LEFT
        labelPaint.color = pal.text
        if (cachedDropdownLabelSrc != label || cachedDropdownWidth != w) {
            cachedDropdownLabelSrc = label
            cachedDropdownWidth = w
            cachedDropdownFitted = TextUtils.ellipsize(label, labelPaint, w - 32f, TextUtils.TruncateAt.END).toString()
        }
        canvas.drawText(cachedDropdownFitted, x + 17f, y + 16f, labelPaint)
        labelPaint.textSize = oldSize

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = pal.accent
        tempPath.reset()
        tempPath.moveTo(x + w - 14f, y + 10.5f)
        tempPath.lineTo(x + w - 10.5f, y + 14f)
        tempPath.lineTo(x + w - 7f, y + 10.5f)
        canvas.drawPath(tempPath, paint)
    }

    private fun drawSongStage(canvas: Canvas, pal: FmRadioPalette, sourceKey: Int, nowMs: Long) {
        val tx = 142f
        val maxW = 172f
        val cy = 158f

        if (cachedStageShaderKey != sourceKey || playBtnShader == null || fetchingWaveShader == null) {
            cachedStageShaderKey = sourceKey
            playBtnShader = LinearGradient(tx + 62f, cy - 23f, tx + 108f, cy + 23f, pal.accentLight, pal.accent, Shader.TileMode.CLAMP)
            fetchingWaveShader = LinearGradient(tx, 110f, tx + 130f, 122f, pal.accentLight, pal.accent, Shader.TileMode.CLAMP)
        }

        if (isFetchingNext) {
            titlePaint.color = pal.text
            titlePaint.textSize = 14.5f
            canvas.drawText("正在调频拉取下一首…", tx, 97f, titlePaint)
            titlePaint.textSize = 16.5f
            paint.style = Paint.Style.FILL
            paint.shader = fetchingWaveShader
            paint.alpha = 166
            for (i in 0 until 12) {
                val bh = 3f + abs(sin(nowMs * 0.011 + i * 0.55)).toFloat() * 8f
                tempRect.set(tx + i * 11f, 116f - bh * 0.5f, tx + i * 11f + 5f, 116f + bh * 0.5f)
                canvas.drawRoundRect(tempRect, 2.5f, 2.5f, paint)
            }
            paint.alpha = 255
            paint.shader = null
        } else {
            titlePaint.color = pal.text
            if (cachedFittedTitleSrc != songTitle) {
                cachedFittedTitleSrc = songTitle
                cachedFittedTitle = TextUtils.ellipsize(songTitle, titlePaint, maxW, TextUtils.TruncateAt.END).toString()
            }
            canvas.drawText(cachedFittedTitle, tx, 96f, titlePaint)

            subPaint.color = pal.sub
            if (cachedFittedSubSrc != songSubtitle) {
                cachedFittedSubSrc = songSubtitle
                cachedFittedSub = TextUtils.ellipsize(songSubtitle, subPaint, maxW, TextUtils.TruncateAt.END).toString()
            }
            canvas.drawText(cachedFittedSub, tx, 117f, subPaint)
        }

        hitRegions.add(hitSecondary)
        drawCircleButton(canvas, HIT_SECONDARY, tx + 19f, cy, 19f, pal.keyBg, null, secondarySpecularShader, pal.keyFg, isPrimary = false, shadowColor = 0) { c, cx, by ->
            when (source) {
                FmSource.Y -> drawBrokenHeartGlyph(c, cx, by, pal)
                FmSource.K -> drawPrevGlyph(c, cx, by)
                FmSource.Q -> drawRefreshGlyph(c, cx, by)
            }
        }
        hitRegions.add(hitPlay)
        drawCircleButton(canvas, HIT_PLAY, tx + 84f, cy, 23f, 0, playBtnShader, primarySpecularShader, Color.WHITE, isPrimary = true, shadowColor = pal.btnShadow) { c, cx, by ->
            drawPlayPauseGlyph(c, cx, by, isPlaying)
        }
        hitRegions.add(hitNext)
        drawCircleButton(canvas, HIT_NEXT, tx + 149f, cy, 19f, pal.accentSoft, null, nextSpecularShader, pal.accent, isPrimary = false, shadowColor = 0) { c, cx, by ->
            drawNextGlyph(c, cx, by)
        }
    }

    private fun drawCircleButton(
        canvas: Canvas,
        id: String,
        cx: Float,
        cy: Float,
        r: Float,
        bgColor: Int,
        bgShader: Shader?,
        specularShader: Shader,
        fgColor: Int,
        isPrimary: Boolean,
        shadowColor: Int,
        glyph: (Canvas, Float, Float) -> Unit,
    ) {
        canvas.save()
        if (pressedHitId == id) {
            canvas.scale(0.91f, 0.91f, cx, cy)
        }
        paint.style = Paint.Style.FILL
        paint.shader = bgShader
        if (bgShader == null) paint.color = bgColor
        if (isPrimary) {
            paint.setShadowLayer(10f, 0f, 4f, shadowColor)
        }
        canvas.drawCircle(cx, cy, r, paint)
        paint.clearShadowLayer()
        paint.shader = null

        // 物理球面顶光高光
        paint.shader = specularShader
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null

        paint.color = fgColor
        paint.style = Paint.Style.FILL
        glyph(canvas, cx, cy)
        canvas.restore()
    }

    private fun drawPlayPauseGlyph(canvas: Canvas, cx: Float, cy: Float, playing: Boolean) {
        if (playing) {
            tempRect.set(cx - 5.5f, cy - 6.8f, cx - 1.7f, cy + 6.8f)
            canvas.drawRoundRect(tempRect, 1.5f, 1.5f, paint)
            tempRect.set(cx + 1.7f, cy - 6.8f, cx + 5.5f, cy + 6.8f)
            canvas.drawRoundRect(tempRect, 1.5f, 1.5f, paint)
        } else {
            tempPath.reset()
            tempPath.moveTo(cx - 4f, cy - 7f)
            tempPath.lineTo(cx + 7f, cy)
            tempPath.lineTo(cx - 4f, cy + 7f)
            tempPath.close()
            canvas.drawPath(tempPath, paint)
        }
    }

    private fun drawNextGlyph(canvas: Canvas, cx: Float, cy: Float) {
        tempPath.reset()
        tempPath.moveTo(cx - 5.5f, cy - 5.2f)
        tempPath.lineTo(cx + 2.2f, cy)
        tempPath.lineTo(cx - 5.5f, cy + 5.2f)
        tempPath.close()
        canvas.drawPath(tempPath, paint)
        tempRect.set(cx + 3.2f, cy - 5.2f, cx + 5.5f, cy + 5.2f)
        canvas.drawRoundRect(tempRect, 1f, 1f, paint)
    }

    private fun drawPrevGlyph(canvas: Canvas, cx: Float, cy: Float) {
        tempRect.set(cx - 5.5f, cy - 5.2f, cx - 3.2f, cy + 5.2f)
        canvas.drawRoundRect(tempRect, 1f, 1f, paint)
        tempPath.reset()
        tempPath.moveTo(cx + 5.5f, cy - 5.2f)
        tempPath.lineTo(cx - 2.2f, cy)
        tempPath.lineTo(cx + 5.5f, cy + 5.2f)
        tempPath.close()
        canvas.drawPath(tempPath, paint)
    }

    private fun drawBrokenHeartGlyph(canvas: Canvas, cx: Float, cy: Float, pal: FmRadioPalette) {
        canvas.save()
        canvas.translate(cx, cy)
        tempPath.reset()
        tempPath.moveTo(0f, 6.2f)
        tempPath.cubicTo(-9f, 0.5f, -8.5f, -6.5f, -3.5f, -6.5f)
        tempPath.cubicTo(-1.2f, -6.5f, 0f, -4.5f, 0f, -4.5f)
        tempPath.cubicTo(0f, -4.5f, 1.2f, -6.5f, 3.5f, -6.5f)
        tempPath.cubicTo(8.5f, -6.5f, 9f, 0.5f, 0f, 6.2f)
        canvas.drawPath(tempPath, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = if (pal.isDark) Color.parseColor("#1C1820") else Color.WHITE
        tempPath.reset()
        tempPath.moveTo(0.4f, -4.5f)
        tempPath.lineTo(-1.2f, -0.5f)
        tempPath.lineTo(1.2f, 1.0f)
        tempPath.lineTo(-0.5f, 4.8f)
        canvas.drawPath(tempPath, paint)
        canvas.restore()
    }

    private fun drawRefreshGlyph(canvas: Canvas, cx: Float, cy: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f
        paint.strokeCap = Paint.Cap.ROUND
        tempRect.set(cx - 5.5f, cy - 5.5f, cx + 5.5f, cy + 5.5f)
        canvas.drawArc(tempRect, 20f, 290f, false, paint)
        tempPath.reset()
        tempPath.moveTo(cx + 2.8f, cy - 6.8f)
        tempPath.lineTo(cx + 5.5f, cy - 3.6f)
        tempPath.lineTo(cx + 1.8f, cy - 2.8f)
        canvas.drawPath(tempPath, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val lx = event.x / currentScale.coerceAtLeast(0.01f)
        val ly = event.y / currentScale.coerceAtLeast(0.01f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitRegions.firstOrNull { it.rect.contains(lx, ly) } ?: return false
                if (hit.id == HIT_VOLUME_KNOB) {
                    ensureAudioEngine()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    draggingKnobPointerId = event.getPointerId(0)
                    lastKnobTouchY = event.y
                    lastKnobEventTimeMs = event.eventTime
                    recycleKnobVelocityTracker()
                    knobVelocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    knobActive = true
                    knobPhysics.beginGesture()
                    volumeHighlightUntilMs = SystemClock.elapsedRealtime() + VOLUME_HIGHLIGHT_MS
                    invalidate()
                    scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
                    return true
                }
                pressedHitId = hit.id
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingKnobPointerId != MotionEvent.INVALID_POINTER_ID) {
                    val idx = event.findPointerIndex(draggingKnobPointerId)
                    if (idx < 0) return true
                    val curY = event.getY(idx)
                    val dy = curY - lastKnobTouchY
                    val dtMs = (event.eventTime - lastKnobEventTimeMs).coerceAtLeast(1L)
                    lastKnobTouchY = curY
                    lastKnobEventTimeMs = event.eventTime
                    knobVelocityTracker?.addMovement(event)
                    knobVelocityTracker?.computeCurrentVelocity(1000)
                    val vy = knobVelocityTracker?.getYVelocity(draggingKnobPointerId)
                    val frame = knobPhysics.onDragDelta(dy, dtMs = dtMs, velocityYPxPerSec = vy)
                    knobScrollPx += frame.scrollDeltaPx
                    handleKnobFrameEvents(frame.events)
                    volumeHighlightUntilMs = SystemClock.elapsedRealtime() + VOLUME_HIGHLIGHT_MS
                    invalidate()
                    scheduleFrameIfNeeded(SystemClock.elapsedRealtime())
                    return true
                }
                return pressedHitId != null
            }
            MotionEvent.ACTION_UP -> {
                if (draggingKnobPointerId != MotionEvent.INVALID_POINTER_ID) {
                    val wasTap = knobPhysics.endGesture()
                    draggingKnobPointerId = MotionEvent.INVALID_POINTER_ID
                    knobActive = false
                    recycleKnobVelocityTracker()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasTap) listener?.onKnobTapHint()
                    invalidate()
                    return true
                }
                val id = pressedHitId
                pressedHitId = null
                invalidate()
                if (id != null) {
                    val stillInside = hitRegions.firstOrNull { it.id == id }?.rect?.contains(lx, ly) == true
                    if (stillInside) dispatchHitAction(id)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedHitId = null
                if (draggingKnobPointerId != MotionEvent.INVALID_POINTER_ID) {
                    knobPhysics.endGesture()
                    draggingKnobPointerId = MotionEvent.INVALID_POINTER_ID
                    knobActive = false
                    recycleKnobVelocityTracker()
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleKnobFrameEvents(events: List<KnobStepEvent>) {
        if (events.isEmpty()) return
        var upCount = 0
        var downCount = 0
        var limitHit = false
        for (event in events) {
            when (event) {
                KnobStepEvent.StepUp -> upCount += 1
                KnobStepEvent.StepDown -> downCount += 1
                KnobStepEvent.LimitReached -> limitHit = true
            }
        }
        if (upCount > 0 || downCount > 0) {
            val netSteps = upCount - downCount
            if (netSteps > 0) {
                adjustSystemVolumeSteps(AudioManager.ADJUST_RAISE, netSteps, FmRadioKnobAudioEngine.ClickType.UP)
            } else if (netSteps < 0) {
                adjustSystemVolumeSteps(AudioManager.ADJUST_LOWER, -netSteps, FmRadioKnobAudioEngine.ClickType.DOWN)
            }
        }
        if (limitHit) {
            ensureAudioEngine().play(FmRadioKnobAudioEngine.ClickType.LIMIT)
            performLimitHaptic()
        }
    }

    private fun adjustSystemVolumeSteps(
        direction: Int,
        steps: Int,
        clickType: FmRadioKnobAudioEngine.ClickType,
    ) {
        val before = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(volume)
        // flags = 0：不弹出系统原生音量条遮挡收音机界面
        repeat(steps.coerceAtLeast(1)) {
            runCatching { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
        }
        val after = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(before)
        volume = after
        volumeMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(volumeMax).coerceAtLeast(1)
        volumeHighlightUntilMs = SystemClock.elapsedRealtime() + VOLUME_HIGHLIGHT_MS
        if (after == before) {
            ensureAudioEngine().play(FmRadioKnobAudioEngine.ClickType.LIMIT)
            performLimitHaptic()
        } else {
            ensureAudioEngine().play(clickType)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun recycleKnobVelocityTracker() {
        knobVelocityTracker?.recycle()
        knobVelocityTracker = null
    }

    private fun performLimitHaptic() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        performHapticFeedback(constant)
    }

    private fun dispatchHitAction(id: String) {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        when {
            id == HIT_PLAY -> listener?.onPlayPauseClicked()
            id == HIT_NEXT -> listener?.onNextClicked()
            id == HIT_SECONDARY -> listener?.onSecondaryActionClicked()
            id == HIT_K_DROPDOWN -> listener?.onKDropdownClicked()
            id == HIT_Q_DROPDOWN -> listener?.onQDropdownClicked()
            id.startsWith("y_mode_") -> {
                val idx = id.removePrefix("y_mode_").toIntOrNull() ?: return
                WyFmMood.entries.getOrNull(idx)?.let { listener?.onYMoodSelected(it) }
            }
        }
    }

    private fun syncSystemVolume() {
        volumeMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1)
        volume = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(volume).coerceIn(0, volumeMax)
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        val filter = IntentFilter(VOLUME_CHANGED_ACTION)
        runCatching {
            ContextCompat.registerReceiver(context, volumeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            volumeReceiverRegistered = true
        }
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        runCatching { context.unregisterReceiver(volumeReceiver) }
        volumeReceiverRegistered = false
    }

    private fun canAnimate(): Boolean = hostActive && isAttachedToWindow && isShown

    private fun needsMoreFrames(nowMs: Long): Boolean {
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        val highlightPending = nowMs < volumeHighlightUntilMs
        val needleMoving = abs(needleFreq - targetFreq) > 0.02f
        val shimmerActive = isFetchingNext || ringState.bufferingActive || ringState.shimmerAlpha > 0.005f
        val playingAdvance = isPlaying && !reduceMotion
        return highlightPending || needleMoving || shimmerActive || playingAdvance ||
            ringState.needsNextFrame(latestSnapshot, nowMs, reduceMotion)
    }

    private fun scheduleFrameIfNeeded(nowMs: Long) {
        if (!canAnimate() || frameScheduled) return
        if (!needsMoreFrames(nowMs)) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(frameCallback)
        }
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private companion object {
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val VOLUME_HIGHLIGHT_MS = 1650L
        const val HIT_VOLUME_KNOB = "volume_knob"
        const val HIT_PLAY = "play"
        const val HIT_NEXT = "next"
        const val HIT_SECONDARY = "secondary"
        const val HIT_K_DROPDOWN = "k_dropdown"
        const val HIT_Q_DROPDOWN = "q_dropdown"
    }
}
