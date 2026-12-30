package cn.partialy.pm.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.roundToInt

/**
 * 大屏顶栏右上角圆形玻璃图标按钮（站内通知、侧栏形变菜单等）：
 * - 复用 `BottomNavEffect`（磨砂 / 液态玻璃 / 经典）材质、`PmCapsuleOuterShadow` 与动态边缘高光；
 * - 支持小红点与未读数字气泡角标（置于圆裁切容器外层，不被圆形 Outline 裁掉）。
 */
class PmGlassIconOrbButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val orbSizePx = dp(42f)
    private val badgePadPx = dp(4f)

    private val orbCard = FrameLayout(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        elevation = 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val size = minOf(view.width, view.height)
                if (size > 0) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        clipToOutline = true
    }

    private val glassView = PmFeatheredGlassView(context).apply {
        observeBackdropSourceChanges = false
        useBottomNavLiquidMaterial = true
        featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        edgeFeatherEnabled = false
        glassProgress = 1f
    }

    private val iconView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val redDotView = View(context).apply {
        setBackgroundResource(R.drawable.bg_sidebar_red_dot)
        visibility = GONE
        isClickable = false
        isFocusable = false
    }

    private val unreadBadgeView = TextView(context).apply {
        setBackgroundResource(R.drawable.bg_im_unread_bubble)
        fontFeatureSettings = "tnum"
        gravity = Gravity.CENTER
        includeFontPadding = false
        minWidth = dp(16f)
        setPadding(dp(4f), 0, dp(4f), 0)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
        typeface = Typeface.DEFAULT_BOLD
        visibility = GONE
        isClickable = false
        isFocusable = false
    }

    private val shadowRect = RectF()
    private val shadowClipPath = Path()
    private val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private var backdropSource: View? = null
    private var backdropExclude: View? = null
    private var lastEffect = SettingsPrefs.BottomNavEffect.Frosted
    private var sensorHighlightEnabled = true
    private var hostActive = false
    private var backdropRecordingPaused = false
    private var lightSensorRegistered = false

    private val lightDirectionListener = PmGlassLightController.Listener { lx, ly ->
        if (!isLiquidGlassActive()) return@Listener
        glassView.updateLiquidLightDirection(lx, ly)
    }

    init {
        isClickable = true
        isFocusable = true
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(false)
        refreshShadowPaints()

        orbCard.addView(glassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        orbCard.addView(iconView, LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        addView(orbCard, LayoutParams(orbSizePx, orbSizePx, Gravity.CENTER))
        addView(
            redDotView,
            LayoutParams(dp(7f), dp(7f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(7f)
                marginEnd = dp(7f)
            },
        )
        addView(
            unreadBadgeView,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(16f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(0f)
                marginEnd = dp(0f)
            },
        )

        applyAppearanceFromPrefs()
    }

    /** 供 `TabletMorphDrawerOverlay` 精确以内部 42dp 圆形按钮为形变起点并捕获同级红点/角标。 */
    val morphAnchorView: View get() = orbCard

    fun setIcon(@DrawableRes resId: Int) {
        iconView.setImageResource(resId)
    }

    fun setRedDotVisible(visible: Boolean) {
        redDotView.isVisible = visible
    }

    fun setBadgeCount(count: Int) {
        if (count <= 0) {
            unreadBadgeView.visibility = GONE
        } else {
            unreadBadgeView.text = if (count > 99) "99+" else count.toString()
            unreadBadgeView.visibility = VISIBLE
        }
    }

    fun setBadgeText(text: String?) {
        val clean = text?.trim().orEmpty()
        if (clean.isEmpty()) {
            unreadBadgeView.visibility = GONE
        } else {
            unreadBadgeView.text = clean
            unreadBadgeView.visibility = VISIBLE
        }
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSource === source && backdropExclude === excludeBranch) return
        backdropSource = source
        backdropExclude = excludeBranch
        glassView.bindBackdropSource(source, excludeBranch)
    }

    fun setBackdropRecordingPaused(paused: Boolean) {
        if (backdropRecordingPaused == paused) return
        backdropRecordingPaused = paused
        glassView.setBackdropRecordingPaused(paused)
        if (!paused) notifyBackdropChanged()
    }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        syncLightSensorRegistration()
    }

    fun applyAppearanceFromPrefs() {
        refreshShadowPaints()
        lastEffect = SettingsPrefs.getBottomNavEffect(context)
        sensorHighlightEnabled = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(context)

        val liquidActive = isLiquidGlassActive()
        val frostedLensActive = lastEffect == SettingsPrefs.BottomNavEffect.Frosted
        val glassTint = ContextCompat.getColor(context, R.color.floating_nav_glass_surface)
        val solidBg = ContextCompat.getColor(context, R.color.floating_nav_solid_surface)
        val iconTint = ContextCompat.getColor(context, R.color.mine_refreshed_text_primary)

        glassView.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        glassView.edgeFeatherEnabled = false
        glassView.useBottomNavLiquidMaterial = true
        glassView.liquidGlassEnabled = liquidActive
        glassView.frostedLensEnabled = frostedLensActive
        glassView.frostedGlassEnabled = lastEffect != SettingsPrefs.BottomNavEffect.Classic
        glassView.setSurfaceColors(glassTint, solidBg)
        glassView.glassProgress = 1f
        glassView.bindBackdropSource(backdropSource, backdropExclude)

        orbCard.foreground = if (liquidActive || frostedLensActive) {
            null
        } else {
            ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
        }
        iconView.imageTintList = ColorStateList.valueOf(iconTint)
        syncLightSensorRegistration()
        notifyBackdropChanged()
        invalidate()
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE || backdropRecordingPaused) return
        glassView.notifyBackdropChanged()
    }

    fun release() {
        unregisterLightSensor()
        glassView.bindBackdropSource(null, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLightSensorRegistration()
    }

    override fun onDetachedFromWindow() {
        unregisterLightSensor()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncLightSensorRegistration()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearanceFromPrefs()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalSize = orbSizePx + badgePadPx * 2
        orbCard.measure(
            MeasureSpec.makeMeasureSpec(orbSizePx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(orbSizePx, MeasureSpec.EXACTLY),
        )
        redDotView.measure(
            MeasureSpec.makeMeasureSpec(dp(7f), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(7f), MeasureSpec.EXACTLY),
        )
        unreadBadgeView.measure(
            MeasureSpec.makeMeasureSpec(totalSize, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(dp(16f), MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(totalSize, totalSize)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!PmFeatheredGlassView.isAnyRecordingBackdrop && orbCard.visibility == VISIBLE && orbCard.width > 0) {
            val inset = if (isLiquidGlassActive()) PmBottomNavGlassShape.CONTOUR_INSET_PX else 0f
            val left = orbCard.left + inset
            val top = orbCard.top + inset
            val right = orbCard.right - inset
            val bottom = orbCard.bottom - inset
            shadowRect.set(left, top, right, bottom)
            val radius = minOf(shadowRect.width(), shadowRect.height()) * 0.5f
            if (radius > 0f) {
                shadowClipPath.rewind()
                shadowClipPath.addRoundRect(shadowRect, radius, radius, Path.Direction.CW)
                val save = canvas.save()
                canvas.clipOutPath(shadowClipPath)
                canvas.drawRoundRect(shadowRect, radius, radius, ambientShadowPaint)
                canvas.drawRoundRect(shadowRect, radius, radius, contactShadowPaint)
                canvas.restoreToCount(save)
            }
        }
        super.dispatchDraw(canvas)
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        animate().cancel()
        animate()
            .scaleX(if (pressed) 0.93f else 1f)
            .scaleY(if (pressed) 0.93f else 1f)
            .setDuration(if (pressed) 110L else 180L)
            .start()
    }

    private fun refreshShadowPaints() {
        PmCapsuleOuterShadow.configurePaints(
            ambientPaint = ambientShadowPaint,
            contactPaint = contactShadowPaint,
            density = density,
            isNight = isNightTheme(),
            alphaScale = 1f,
        )
    }

    private fun isLiquidGlassActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun syncLightSensorRegistration() {
        val shouldListen = isAttachedToWindow &&
            hostActive &&
            visibility == VISIBLE &&
            isLiquidGlassActive() &&
            sensorHighlightEnabled
        if (shouldListen) {
            if (!lightSensorRegistered) {
                lightSensorRegistered = true
                PmGlassLightController.register(
                    context = context,
                    listener = lightDirectionListener,
                    displayRotationProvider = { display?.rotation ?: Surface.ROTATION_0 },
                )
            }
        } else {
            unregisterLightSensor()
            glassView.updateLiquidLightDirection(PmGlassLightController.DEFAULT_X, PmGlassLightController.DEFAULT_Y)
        }
    }

    private fun unregisterLightSensor() {
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
    }

    private fun dp(value: Float): Int = (value * density).roundToInt()
}
