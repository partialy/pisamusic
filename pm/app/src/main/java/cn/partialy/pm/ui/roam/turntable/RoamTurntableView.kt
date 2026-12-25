package cn.partialy.pm.ui.roam.turntable

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.PowerManager
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.audioanalysis.model.AudioAnalysisCapability
import cn.partialy.pm.ui.home.MiniPlayerCoverMotionState
import cn.partialy.pm.ui.roam.skin.BuiltinTurntableSkins
import cn.partialy.pm.ui.roam.skin.TurntableAnchorSpec
import cn.partialy.pm.ui.roam.skin.TurntableChassisMode
import cn.partialy.pm.ui.roam.skin.TurntableFxPreset
import cn.partialy.pm.ui.roam.skin.TurntableSkinSpec
import cn.partialy.pm.ui.widget.PmGlassLightController
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 纯原生拟真黑胶唱机主视图（L1-L6 调度 + 物理惯性 + 重力传感器门控 + 飞盘落轴联动）。
 */
internal class RoamTurntableView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class PlatterTarget(
        val centerXInAncestor: Float,
        val centerYInAncestor: Float,
        val diameterPx: Float,
    )

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val choreographer = Choreographer.getInstance()

    private val chassisBaker = TurntableChassisBaker()
    private val vinylRenderer = TurntableVinylRenderer()
    private val tonearmRenderer = TurntableTonearmRenderer()
    private val fxRenderer = TurntableFxOverlayRenderer()
    private val spinState = MiniPlayerCoverMotionState()

    private var skinSpec: TurntableSkinSpec = BuiltinTurntableSkins.OBSIDIAN
    private var fxPreset: TurntableFxPreset = TurntableFxPreset.AUTO
    private var ambientLightEnabled: Boolean = false
    private var vinylTranslucentEnabled: Boolean = true
    private var coverAccent: Int = Color.parseColor("#38BDF8")
    private var lightDirX: Float = PmGlassLightController.DEFAULT_X
    private var lightDirY: Float = PmGlassLightController.DEFAULT_Y

    private var foregroundActive = false
    private var sensorRegistered = false
    private var audioAnalysisManager: AudioAnalysisManager? = null
    private var spectrumSubscription: AutoCloseable? = null

    private var songKey: String? = null
    private var wantPlaying = false
    private var dragAnticipation = 0f
    private var deckCursorText: String = ""

    private val engravedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textSize = 8.8f
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }
    private val engravedShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textSize = 8.8f
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }

    // 唱臂与频闪灯平滑过渡态
    private var armProgress = 0f // 0 = 停靠, 1 = 落针
    private var strobePower = 0f

    // 飞盘入盘/旧碟弹出/落轴回弹态
    private var recordHiddenForFlight = false
    private var bounceActive = false
    private var bounceElapsed = 0f
    private var recordScale = 1f

    val hasRecordOnPlatter: Boolean
        get() = songKey != null && !recordHiddenForFlight

    private var acrylicBackdrop: TurntableAcrylicBackdropView? = null
    private val plinthRect = RectF()
    private val selfLoc = IntArray(2)
    private val ancestorLoc = IntArray(2)

    private var frameScheduled = false
    private var lastFrameNanos = 0L

    private var downX = 0f
    private var downY = 0f

    var onPlatterTap: (() -> Unit)? = null
    var onChassisTap: (() -> Unit)? = null

    private val lightListener = PmGlassLightController.Listener { lx, ly ->
        lightDirX = lx
        lightDirY = ly
        acrylicBackdrop?.updateLightDirection(lx, ly)
        if (foregroundActive) {
            scheduleFrameIfNeeded()
            invalidate()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            val dtSec = if (lastFrameNanos == 0L) 0.016f else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos

            val spinningChanged = spinState.step(dtSec)

            val wantArmOnRecord = wantPlaying && songKey != null && !recordHiddenForFlight && dragAnticipation < 0.45f
            val targetArm = if (wantArmOnRecord) 1f else 0f
            val armStep = dtSec / TurntableTonearmRenderer.ARM_TRANSITION_DURATION_SEC
            val prevArm = armProgress
            armProgress = if (ValueAnimator.areAnimatorsEnabled()) {
                moveToward(armProgress, targetArm, armStep)
            } else {
                targetArm
            }
            // 落针瞬间触发轻微星尘迸发
            if (prevArm < 0.96f && armProgress >= 0.96f && targetArm == 1f) {
                fxRenderer.triggerBurst(skinSpec.anchors.stylusDropX, skinSpec.anchors.stylusDropY)
            }

            val targetStrobe = if (wantPlaying && songKey != null && !recordHiddenForFlight) 1f else 0f
            strobePower = moveToward(strobePower, targetStrobe, dtSec / 0.30f)

            if (bounceActive) {
                bounceElapsed += dtSec
                val t = (bounceElapsed / 0.28f).coerceIn(0f, 1f)
                recordScale = 1f - 0.024f * sin(t * Math.PI).toFloat()
                if (t >= 1f) {
                    bounceActive = false
                    recordScale = 1f
                }
            }

            fxRenderer.step(dtSec, wantPlaying && songKey != null)

            invalidate()
            if (shouldContinueFrames() || spinningChanged) {
                if (shouldContinueFrames()) {
                    scheduleFrameIfNeeded()
                } else {
                    lastFrameNanos = 0L
                }
            } else {
                lastFrameNanos = 0L
            }
        }
    }

    fun attachAudioAnalysisManager(manager: AudioAnalysisManager?) {
        audioAnalysisManager = manager
        syncSpectrumSubscription()
    }

    fun bindAcrylicBackdrop(view: TurntableAcrylicBackdropView?, backdropSource: View?, excludeBranch: View?) {
        acrylicBackdrop = view
        view?.bindBackdropSource(backdropSource, excludeBranch)
        syncAcrylicBackdropGeometry()
    }

    fun setSkin(spec: TurntableSkinSpec) {
        if (skinSpec.id == spec.id) return
        skinSpec = spec
        syncAcrylicBackdropGeometry()
        if (width > 0 && height > 0) {
            chassisBaker.ensureBaked(width, height, skinSpec)
        }
        syncSpectrumSubscription()
        invalidate()
        scheduleFrameIfNeeded()
    }

    fun setFxPreset(preset: TurntableFxPreset) {
        if (fxPreset == preset) return
        fxPreset = preset
        syncSpectrumSubscription()
        invalidate()
        scheduleFrameIfNeeded()
    }

    fun setAmbientLightConfig(enabled: Boolean, vinylTranslucent: Boolean) {
        if (ambientLightEnabled == enabled && vinylTranslucentEnabled == vinylTranslucent) return
        ambientLightEnabled = enabled
        vinylTranslucentEnabled = vinylTranslucent
        invalidate()
        scheduleFrameIfNeeded()
    }

    fun setCoverArtwork(bitmap: Bitmap?, accentColor: Int?) {
        vinylRenderer.setArtwork(bitmap, accentColor)
        if (accentColor != null) coverAccent = accentColor
        invalidate()
    }

    /** 设置右下角激光雕刻纯数字游标（例如 `1/99`），空串不绘制。 */
    fun setDeckCursorText(text: String) {
        if (deckCursorText == text) return
        deckCursorText = text
        invalidate()
    }

    fun snapshotRecordArtwork(): Pair<Bitmap?, Int> = vinylRenderer.snapshotArtwork()

    fun setPlaybackState(songKey: String?, isPlaying: Boolean) {
        this.songKey = songKey
        this.wantPlaying = isPlaying
        spinState.reconcile(
            songKey = songKey,
            isPlaying = isPlaying,
            active = foregroundActive,
            reduceMotion = !ValueAnimator.areAnimatorsEnabled(),
        )
        if (!ValueAnimator.areAnimatorsEnabled()) {
            armProgress = if (isPlaying && songKey != null) 1f else 0f
            strobePower = if (isPlaying && songKey != null) 1f else 0f
        }
        invalidate()
        scheduleFrameIfNeeded()
    }

    fun setForegroundActive(active: Boolean) {
        if (foregroundActive == active) return
        foregroundActive = active
        spinState.reconcile(
            songKey = songKey,
            isPlaying = wantPlaying,
            active = active,
            reduceMotion = !ValueAnimator.areAnimatorsEnabled(),
        )
        syncSensorRegistration()
        syncSpectrumSubscription()
        if (active) {
            syncAcrylicBackdropGeometry()
            acrylicBackdrop?.notifyBackdropChanged()
            scheduleFrameIfNeeded()
            invalidate()
        } else {
            cancelFrame()
        }
    }

    /** 选碟台上拖迎碟进度 `0f..1f`：`>=0.45f` 提前抬臂退回停靠位并显现中心轴对准虚线环。 */
    fun setDragAnticipation(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (abs(dragAnticipation - clamped) < 0.005f) return
        dragAnticipation = clamped
        invalidate()
        scheduleFrameIfNeeded()
    }

    /** 旧盘脱落时调用：立即隐藏转盘静态黑胶并抬起唱臂，由外层弹出飞盘接管直飞顶部动画。 */
    fun beginEjectingRecord() {
        recordHiddenForFlight = true
        dragAnticipation = 0f
        invalidate()
        scheduleFrameIfNeeded()
    }

    /** 空盘首次入盘时调用：保持空盘态等待飞盘落轴。 */
    fun beginIncomingRecordFlight() {
        dragAnticipation = 0f
        invalidate()
        scheduleFrameIfNeeded()
    }

    /** 取消飞行时恢复盘面显示。 */
    fun cancelRecordFlight() {
        if (!recordHiddenForFlight) return
        recordHiddenForFlight = false
        invalidate()
        scheduleFrameIfNeeded()
    }

    /** 飞盘精准抵达盘心瞬间调用：切新封面 + 落轴弹性回弹 + 星尘迸发 + 触发触感。 */
    fun onRecordLanded(bitmap: Bitmap?, accentColor: Int?, newSongKey: String? = null) {
        recordHiddenForFlight = false
        dragAnticipation = 0f
        if (newSongKey != null) {
            songKey = newSongKey
            spinState.reconcile(
                songKey = songKey,
                isPlaying = wantPlaying,
                active = foregroundActive,
                reduceMotion = !ValueAnimator.areAnimatorsEnabled(),
            )
        }
        if (bitmap != null || accentColor != null) {
            vinylRenderer.setArtwork(bitmap, accentColor)
        }
        if (accentColor != null) coverAccent = accentColor
        bounceActive = true
        bounceElapsed = 0f
        recordScale = 0.976f
        fxRenderer.triggerBurst(skinSpec.anchors.platterCx, skinSpec.anchors.platterCy)
        performHapticFeedback(
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            },
        )
        invalidate()
        scheduleFrameIfNeeded()
    }

    fun getPlatterTargetInAncestor(ancestor: View): PlatterTarget {
        val a = skinSpec.anchors
        val cxLocal = a.platterCx * width
        val cyLocal = a.platterCy * height
        val diameter = a.vinylRadiusNorm * a.shortEdge(width.toFloat(), height.toFloat()) * 2f
        getLocationInWindow(selfLoc)
        ancestor.getLocationInWindow(ancestorLoc)
        return PlatterTarget(
            centerXInAncestor = (selfLoc[0] - ancestorLoc[0]) + cxLocal,
            centerYInAncestor = (selfLoc[1] - ancestorLoc[1]) + cyLocal,
            diameterPx = diameter.coerceAtLeast(1f),
        )
    }

    fun getPlinthRectInSelf(): RectF =
        skinSpec.anchors.resolvePlinthRect(width.toFloat(), height.toFloat(), plinthRect)

    fun release() {
        foregroundActive = false
        cancelFrame()
        syncSensorRegistration()
        releaseSpectrumSubscription()
        chassisBaker.release()
        vinylRenderer.release()
        acrylicBackdrop = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val ratio = TurntableAnchorSpec.LOGICAL_WIDTH / TurntableAnchorSpec.LOGICAL_HEIGHT
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(0)
        val availH = MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(0)
        val (w, h) = if (availW > 0 && availH > 0) {
            if (availW / availH.toFloat() > ratio) {
                (availH * ratio).roundToInt() to availH
            } else {
                availW to (availW / ratio).roundToInt()
            }
        } else {
            val fallbackW = (320f * density).roundToInt()
            fallbackW to (fallbackW / ratio).roundToInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            chassisBaker.ensureBaked(w, h, skinSpec)
            syncAcrylicBackdropGeometry()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val a = skinSpec.anchors
        val shortEdge = a.shortEdge(w, h)
        val platterCx = a.platterCx * w
        val platterCy = a.platterCy * h
        val vinylR = a.vinylRadiusNorm * shortEdge
        val strobeOuterR = a.strobeOuterRadiusNorm * shortEdge

        // L1：1:1 离屏烘焙静态机身（稳态每帧仅 1 次 drawBitmap）
        val chassis = chassisBaker.ensureBaked(width, height, skinSpec)
        if (chassis != null) {
            canvas.drawBitmap(chassis, 0f, 0f, null)
        }

        // 右下角纯数字激光雕刻游标（磁头暂停位右侧、音调推子下方、与左侧 33⅓ RPM 同基线）
        drawEngravedDeckCursor(canvas, w, h)

        // L2 + L3：旋转频闪点阵 + 空转盘止滑垫/黑胶碟面 + 中心圆封
        vinylRenderer.draw(
            canvas = canvas,
            cx = platterCx,
            cy = platterCy,
            vinylR = vinylR,
            strobeOuterR = strobeOuterR,
            angleDeg = spinState.angleDeg,
            lightDirX = lightDirX,
            lightDirY = lightDirY,
            sheenTint = skinSpec.palette.vinylSheenTint,
            coverAccent = coverAccent,
            strobeColor = if (skinSpec.palette.strobeColorMode == cn.partialy.pm.ui.roam.skin.StrobeColorMode.FOLLOW_COVER) {
                coverAccent
            } else {
                skinSpec.palette.strobeColor
            },
            strobePower = strobePower,
            hasRecord = hasRecordOnPlatter,
            ambientLightEnabled = ambientLightEnabled,
            vinylTranslucentEnabled = vinylTranslucentEnabled,
            recordScale = recordScale,
            recordOffsetX = 0f,
            recordOffsetY = 0f,
            recordAlpha = 1f,
            dragAnticipation = dragAnticipation,
        )

        // L4 + L5：频闪光锥 + 石英锁微灯 + S 型唱臂
        val armAngle = TurntableTonearmRenderer.REST_ANGLE_DEG +
            (TurntableTonearmRenderer.PLAY_ANGLE_DEG - TurntableTonearmRenderer.REST_ANGLE_DEG) * armProgress
        tonearmRenderer.draw(
            canvas = canvas,
            width = w,
            height = h,
            skin = skinSpec,
            coverAccent = coverAccent,
            armAngleDeg = armAngle,
            liftProgress = 1f - armProgress,
            strobePower = strobePower,
        )

        // L6：星尘 / 落针迸发 / 霓虹外圈律动环
        fxRenderer.draw(
            canvas = canvas,
            width = w,
            height = h,
            cx = platterCx,
            cy = platterCy,
            strobeOuterR = strobeOuterR,
            skin = skinSpec,
            userMode = fxPreset,
            coverAccent = coverAccent,
            isPlaying = wantPlaying && songKey != null,
            audioFrame = audioAnalysisManager?.currentFrame(),
            powerSave = powerManager.isPowerSaveMode,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                if (moved <= touchSlop * 1.6f) {
                    val a = skinSpec.anchors
                    val cx = a.platterCx * width
                    val cy = a.platterCy * height
                    val r = a.vinylRadiusNorm * a.shortEdge(width.toFloat(), height.toFloat())
                    val dist = hypot((event.x - cx).toDouble(), (event.y - cy).toDouble())
                    if (dist <= r * 1.04 && hasRecordOnPlatter) {
                        onPlatterTap?.invoke()
                    } else {
                        onChassisTap?.invoke()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSensorRegistration()
        syncSpectrumSubscription()
    }

    override fun onDetachedFromWindow() {
        cancelFrame()
        if (sensorRegistered) {
            sensorRegistered = false
            PmGlassLightController.unregister(lightListener)
        }
        releaseSpectrumSubscription()
        super.onDetachedFromWindow()
    }

    private fun syncAcrylicBackdropGeometry() {
        val view = acrylicBackdrop ?: return
        val showGlass = skinSpec.chassisMode == TurntableChassisMode.PROCEDURAL_GLASS
        view.visibility = if (showGlass) VISIBLE else GONE
        if (!showGlass || width <= 0 || height <= 0) return

        val rect = getPlinthRectInSelf()
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams
        val wPx = rect.width().roundToInt().coerceAtLeast(1)
        val hPx = rect.height().roundToInt().coerceAtLeast(1)
        val ml = (left + rect.left).roundToInt()
        val mt = (top + rect.top).roundToInt()
        if (lp != null && (lp.width != wPx || lp.height != hPx || lp.leftMargin != ml || lp.topMargin != mt)) {
            lp.width = wPx
            lp.height = hPx
            lp.leftMargin = ml
            lp.topMargin = mt
            view.layoutParams = lp
        }
        val a = skinSpec.anchors
        val shortEdge = a.shortEdge(width.toFloat(), height.toFloat())
        view.configureGeometry(
            cornerRadiusPx = a.plinthCornerNorm * shortEdge,
            holeCx = a.platterCx * width - rect.left,
            holeCy = a.platterCy * height - rect.top,
            holeRadius = a.wellRadiusNorm * shortEdge,
        )
    }

    private fun syncSensorRegistration() {
        val shouldListen = isAttachedToWindow &&
            foregroundActive &&
            !powerManager.isPowerSaveMode &&
            ValueAnimator.areAnimatorsEnabled()
        if (shouldListen && !sensorRegistered) {
            sensorRegistered = true
            PmGlassLightController.register(
                context = context,
                listener = lightListener,
                displayRotationProvider = { display?.rotation ?: android.view.Surface.ROTATION_0 },
            )
        } else if (!shouldListen && sensorRegistered) {
            sensorRegistered = false
            PmGlassLightController.unregister(lightListener)
            lightDirX = PmGlassLightController.DEFAULT_X
            lightDirY = PmGlassLightController.DEFAULT_Y
        }
    }

    private fun syncSpectrumSubscription() {
        val effective = fxRenderer.resolveEffectivePreset(skinSpec, fxPreset)
        val needSpectrum = isAttachedToWindow &&
            foregroundActive &&
            !powerManager.isPowerSaveMode &&
            (effective == TurntableFxPreset.NEON_RING || effective == TurntableFxPreset.BOTH)
        if (needSpectrum) {
            if (spectrumSubscription == null) {
                spectrumSubscription = audioAnalysisManager?.subscribe(setOf(AudioAnalysisCapability.SPECTRUM))
            }
        } else {
            releaseSpectrumSubscription()
        }
    }

    private fun releaseSpectrumSubscription() {
        runCatching { spectrumSubscription?.close() }
        spectrumSubscription = null
    }

    private fun shouldContinueFrames(): Boolean {
        if (!foregroundActive || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return false
        val targetArm = if (wantPlaying && songKey != null && !recordHiddenForFlight && dragAnticipation < 0.45f) 1f else 0f
        val targetStrobe = if (wantPlaying && songKey != null && !recordHiddenForFlight) 1f else 0f
        return spinState.needsNextFrame() ||
            abs(armProgress - targetArm) > 0.002f ||
            abs(strobePower - targetStrobe) > 0.005f ||
            bounceActive ||
            fxRenderer.hasActiveEffects(skinSpec, fxPreset, wantPlaying && songKey != null)
    }

    private fun scheduleFrameIfNeeded() {
        if (!frameScheduled && shouldContinueFrames()) {
            frameScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun cancelFrame() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(frameCallback)
        }
        lastFrameNanos = 0L
    }

    private fun drawEngravedDeckCursor(canvas: Canvas, width: Float, height: Float) {
        val text = deckCursorText
        if (text.isBlank()) return
        val sx = width / TurntableAnchorSpec.LOGICAL_WIDTH
        val sy = height / TurntableAnchorSpec.LOGICAL_HEIGHT
        val save = canvas.save()
        canvas.scale(sx, sy)

        val x = if (skinSpec.showScrews) 306f else 312f
        val y = 258f
        val pal = skinSpec.palette
        engravedShadowPaint.color = pal.engravedShadowColor
        engravedTextPaint.color = pal.engravedTextColor
        // 透明亚克力皮肤追加一层微偏移底影，保证在亮暗流光背景下清晰锐利
        if (skinSpec.chassisMode == TurntableChassisMode.PROCEDURAL_GLASS) {
            canvas.drawText(text, x, y - 0.6f, engravedShadowPaint)
        }
        canvas.drawText(text, x, y + 0.9f, engravedShadowPaint)
        canvas.drawText(text, x, y, engravedTextPaint)
        canvas.restoreToCount(save)
    }

    private fun moveToward(current: Float, target: Float, maxDelta: Float): Float =
        when {
            abs(target - current) <= maxDelta -> target
            target > current -> current + maxDelta
            else -> current - maxDelta
        }
}
