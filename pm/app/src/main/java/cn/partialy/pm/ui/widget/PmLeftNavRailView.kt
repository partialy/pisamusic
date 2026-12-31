package cn.partialy.pm.ui.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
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
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import cn.partialy.pm.R
import cn.partialy.pm.ui.home.FloatingBottomNavMotionSpec
import cn.partialy.pm.ui.home.drawerSwipeContains
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 横屏左侧竖排纯图标悬浮胶囊导航栏。
 * - 固定展示 4 项纯图标 Tab（首页 / 搜索 / 发现 / 我的），放置于左下角封面岛上方；
 * - 复用「底栏效果」（磨砂 / 液态玻璃 / 经典实底）、外镂空柔光阴影与动态边缘高光；
 * - 液态玻璃模式通过 [PmBottomNavLiquidDroplet]（verticalOrientation=true）+ [PmLiquidDropletPhysics]
 *   实现竖向果冻水滴滑移与上下拖动跟手；
 * - 支持点击切换、按住上下拖动切项及 300ms 长按震动呼出导航栏设置。
 */
class PmLeftNavRailView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    private val shadowPadHorizontalPx: Int = dp(12f)
    private val shadowPadVerticalPx: Int = dp(10f)
    private val railWidthPx: Int = dp(52f)
    private val itemHeightPx: Int = dp(46f)
    private val stripVerticalPadPx: Int = dp(4f)
    private val touchSlopPx: Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val activeColor: Int
        get() = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
    private val inactiveColor: Int
        get() = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)

    private var tapHapticEnabled: Boolean = true
    private var longPressHapticEnabled: Boolean = true
    private var dragHapticEnabled: Boolean = true
    private var configuredOnce: Boolean = false
    private var lastEffect: SettingsPrefs.BottomNavEffect? = null
    private var sensorHighlightEnabled: Boolean = true
    private var lightSensorRegistered: Boolean = false
    private var hostActive: Boolean = false

    private var selectedTab: PmFloatingBottomNavView.Tab = PmFloatingBottomNavView.Tab.HOME
    private var roamMorphProgress: Float = 0f
    private var roamDarkSurfaceApplied: Boolean = false
    private val totalRailHeightPx: Int = itemHeightPx * 4 + stripVerticalPadPx * 2

    private var backdropSource: View? = null
    private var backdropExclude: View? = null

    var onTabSelected: ((PmFloatingBottomNavView.Tab) -> Unit)? = null
    var onLongPressOpenStyleSettings: (() -> Unit)? = null
    var onRoamBackClick: (() -> Unit)? = null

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

    private val pillOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private class TabItemHolder(
        val tab: PmFloatingBottomNavView.Tab,
        val container: FrameLayout,
        val icon: ImageView,
        val badge: TextView? = null,
    )

    private val pillCard: FrameLayout
    private val glassView: PmFeatheredGlassView
    private val indicator: PmBottomNavIndicator
    private val liquidDroplet: PmBottomNavLiquidDroplet
    private val tabColumn: LinearLayout
    private val roamBackIcon: ImageView
    private val tabViews: Map<PmFloatingBottomNavView.Tab, TabItemHolder>

    private var indicatorAnim: ValueAnimator? = null
    private var indicatorInitialized = false

    private val dropletPhysics = PmLiquidDropletPhysics(animateSurface = true)
    private var physicsRunning = false
    private var physicsLastMs = 0L

    private val lightDirectionListener = PmGlassLightController.Listener { lx, ly ->
        if (!isDropletInteractionActive()) return@Listener
        glassView.updateLiquidLightDirection(lx, ly)
        liquidDroplet.updateLightDirection(lx, ly)
    }

    private val physicsTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - physicsLastMs).coerceIn(1L, 33L)) / 1000f
            physicsLastMs = now
            val keepGoing = dropletPhysics.step(dt)
            applyLiquidSurfaceMotion()
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            if (keepGoing && isDropletInteractionActive() && isVisible) {
                postOnAnimation(this)
            } else {
                physicsRunning = false
            }
        }
    }

    private val gestureController: VerticalTabGestureController

    init {
        isHapticFeedbackEnabled = true
        clipChildren = false
        clipToPadding = false
        setPadding(shadowPadHorizontalPx, shadowPadVerticalPx, shadowPadHorizontalPx, shadowPadVerticalPx)
        refreshShadowPaints()

        glassView = PmFeatheredGlassView(context).apply {
            useBottomNavLiquidMaterial = true
            outlineProvider = pillOutlineProvider
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            edgeFeatherEnabled = false
            glassProgress = 1f
            onBackdropRecorded = {
                if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
                    liquidDroplet.invalidate()
                }
            }
        }
        indicator = PmBottomNavIndicator(context)
        liquidDroplet = PmBottomNavLiquidDroplet(
            context = context,
            useBottomNavMaterial = true,
            verticalOrientation = true,
        ).apply {
            visibility = GONE
        }

        tabColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, stripVerticalPadPx, 0, stripVerticalPadPx)
            clipChildren = false
            clipToPadding = false
        }

        val home = createTabItem(PmFloatingBottomNavView.Tab.HOME, R.drawable.ic_nav_home_24, R.string.title_home)
        val fm = createTabItem(PmFloatingBottomNavView.Tab.FM, R.drawable.ic_nav_fm_24, R.string.nav_fm)
        val discover = createTabItem(PmFloatingBottomNavView.Tab.DISCOVER, R.drawable.ic_nav_discover_24, R.string.home_note)
        val mine = createTabItem(PmFloatingBottomNavView.Tab.MINE, R.drawable.ic_nav_mine_24, R.string.mine)
        tabViews = linkedMapOf(
            PmFloatingBottomNavView.Tab.HOME to home,
            PmFloatingBottomNavView.Tab.FM to fm,
            PmFloatingBottomNavView.Tab.DISCOVER to discover,
            PmFloatingBottomNavView.Tab.MINE to mine,
        )
        listOf(home, fm, discover, mine).forEach { holder ->
            tabColumn.addView(holder.container, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, itemHeightPx))
        }

        roamBackIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_left_24)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
            visibility = GONE
        }
        minimumHeight = totalRailHeightPx + shadowPadVerticalPx * 2
        pillCard = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            elevation = 0f
            outlineProvider = pillOutlineProvider
            clipToOutline = true
            addView(glassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(
                indicator,
                LayoutParams(railWidthPx - dp(8f), itemHeightPx).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                },
            )
            addView(tabColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(roamBackIcon, LayoutParams(dp(22f), dp(22f), Gravity.CENTER))
        }
        liquidDroplet.bindOverlayTargets(renderLayer = pillCard, targetCard = pillCard)

        gestureController = VerticalTabGestureController()
        tabColumn.setOnTouchListener(gestureController)
        tabColumn.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (indicatorAnim?.isRunning != true && !physicsRunning && !gestureController.isDragging) {
                snapIndicatorToSelected()
            }
        }

        addView(pillCard, LayoutParams(railWidthPx, totalRailHeightPx, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        addView(liquidDroplet, LayoutParams(0, 0))

        applyTabVisualColors(highlightedTab = selectedTab, animate = false)
        applyAppearanceFromPrefs(forceNotifyBackdrop = false)
    }

    /** 实际胶囊视觉宽度（不含透明阴影留白）。 */
    fun visualIslandWidthPx(): Int = railWidthPx

    /** 透明阴影单侧水平留白像素，用于与左下角封面岛左边缘精准对齐。 */
    fun shadowHorizontalPaddingPx(): Int = shadowPadHorizontalPx

    /** 透明阴影单侧垂直留白像素。 */
    fun shadowVerticalPaddingPx(): Int = shadowPadVerticalPx

    /** 仅判断触摸点是否落在真实左侧胶囊上，透明阴影留白穿透不拦截。 */
    fun isTouchingIsland(screenX: Float, screenY: Float): Boolean {
        if (!isVisible) return false
        return pillCard.drawerSwipeContains(screenX, screenY)
    }

    /** 锚定底部将竖排胶囊收拢为左下角 52dp 液态玻璃返回圆岛。 */
    fun setRoamMorphProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        roamMorphProgress = p
        if (p > 0.001f) gestureController.cancel()

        val targetH = (totalRailHeightPx + (railWidthPx - totalRailHeightPx) * p)
            .roundToInt()
            .coerceAtLeast(railWidthPx)
        if (pillCard.layoutParams.height != targetH) {
            pillCard.updateLayoutParams { height = targetH }
        }
        val tabFade = (1f - p / 0.45f).coerceIn(0f, 1f)
        val backP = ((p - 0.40f) / 0.60f).coerceIn(0f, 1f)
        tabColumn.alpha = tabFade
        indicator.alpha = tabFade
        liquidDroplet.alpha = tabFade
        if (p > 0.45f) {
            liquidDroplet.visibility = GONE
        } else if (isDropletInteractionActive()) {
            liquidDroplet.visibility = VISIBLE
        }
        roamBackIcon.isVisible = backP > 0.01f
        roamBackIcon.alpha = backP
        roamBackIcon.translationX = dpF(8f) * (1f - backP)

        val wantDark = p > 0.35f
        if (wantDark != roamDarkSurfaceApplied) {
            roamDarkSurfaceApplied = wantDark
            if (wantDark) {
                liquidDroplet.backdropSampleTint = Color.TRANSPARENT
                glassView.forceDarkSurface = true
                glassView.setSurfaceColors(
                    PmFloatingBottomNavView.ROAM_DARK_GLASS_TINT,
                    PmFloatingBottomNavView.ROAM_DARK_FALLBACK_BG,
                )
            } else {
                glassView.forceDarkSurface = false
                applyAppearanceFromPrefs(forceNotifyBackdrop = visibility == VISIBLE)
            }
        }
        if (p <= 0.001f) {
            pillCard.scaleX = 1f
            pillCard.scaleY = 1f
        }
        notifyBackdropChanged()
        invalidate()
    }

    fun configure(
        tapHapticEnabled: Boolean = SettingsPrefs.isBottomNavTapHapticEnabled(context),
        longPressHapticEnabled: Boolean = SettingsPrefs.isBottomNavLongPressHapticEnabled(context),
        dragHapticEnabled: Boolean = SettingsPrefs.isBottomNavDragHapticEnabled(context),
    ) {
        val effect = SettingsPrefs.getBottomNavEffect(context)
        val effectChanged = !configuredOnce || lastEffect != effect
        val nextSensorEnabled = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(context)
        val sensorChanged = !configuredOnce || sensorHighlightEnabled != nextSensorEnabled

        configuredOnce = true
        this.tapHapticEnabled = tapHapticEnabled
        this.longPressHapticEnabled = longPressHapticEnabled
        this.dragHapticEnabled = dragHapticEnabled
        this.sensorHighlightEnabled = nextSensorEnabled

        if (!effectChanged && !sensorChanged) return
        applyAppearanceFromPrefs(forceNotifyBackdrop = visibility == VISIBLE, effect = effect)
        post {
            if (!gestureController.isDragging && !physicsRunning && indicatorAnim?.isRunning != true) {
                snapIndicatorToSelected()
            }
            invalidate()
        }
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = this) {
        backdropSource = source
        backdropExclude = excludeBranch
        glassView.bindBackdropSource(source, excludeBranch)
        liquidDroplet.bindBackdropSource(source, excludeBranch)
    }

    fun setMineBadgeCount(count: Int) {
        val text = cn.partialy.pm.ui.im.ImFormatters.formatBadgeCount(count)
        val badge = tabViews[PmFloatingBottomNavView.Tab.MINE]?.badge ?: return
        badge.text = text
        badge.isVisible = text.isNotEmpty()
        if (isDropletInteractionActive()) liquidDroplet.invalidate()
    }

    fun setSelectedTab(tab: PmFloatingBottomNavView.Tab, animate: Boolean = true) {
        val changed = selectedTab != tab
        selectedTab = tab
        if (gestureController.isDragging) return
        applyTabVisualColors(highlightedTab = selectedTab, animate = animate && changed)
        if (isDropletInteractionActive()) {
            if (animate && changed && indicatorInitialized) {
                animateIndicatorToTab(selectedTab)
            } else if (changed || !physicsRunning) {
                snapIndicatorToSelected()
            }
        } else if (animate && changed && indicatorInitialized) {
            animateIndicatorToTab(selectedTab)
        } else if (changed || indicatorAnim?.isRunning != true) {
            snapIndicatorToSelected()
        }
    }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        syncLightSensorRegistration()
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE) return
        glassView.notifyBackdropChanged()
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
        }
    }

    fun setBackdropRecordingPaused(paused: Boolean) {
        glassView.setBackdropRecordingPaused(paused)
    }

    fun release() {
        indicatorAnim?.cancel()
        indicatorAnim = null
        gestureController.cancel()
        stopPhysicsLoop()
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
        glassView.bindBackdropSource(null, null)
        liquidDroplet.release()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w > 0 && h > 0) {
            liquidDroplet.layout(0, 0, w, h)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (pillCard.isVisible && pillCard.width > 0 && pillCard.height > 0) {
            drawOuterSoftShadow(canvas)
        }
        super.dispatchDraw(canvas)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshShadowPaints()
        liquidDroplet.setNightTheme(isNightTheme())
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLightSensorRegistration()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncLightSensorRegistration()
    }

    override fun onDetachedFromWindow() {
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
        gestureController.cancel()
        stopPhysicsLoop()
        super.onDetachedFromWindow()
    }

    private fun isLiquidGlassActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun isFrostedLensActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.Frosted

    private fun isDropletInteractionActive(): Boolean =
        isLiquidGlassActive() || isFrostedLensActive()

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun syncLightSensorRegistration() {
        val shouldListen = isAttachedToWindow &&
            visibility == VISIBLE &&
            hostActive &&
            isDropletInteractionActive() &&
            sensorHighlightEnabled
        if (shouldListen) {
            if (!lightSensorRegistered) {
                lightSensorRegistered = true
                PmGlassLightController.register(
                    context = context,
                    listener = lightDirectionListener,
                    displayRotationProvider = { display?.rotation ?: android.view.Surface.ROTATION_0 },
                )
            }
        } else {
            if (lightSensorRegistered) {
                lightSensorRegistered = false
                PmGlassLightController.unregister(lightDirectionListener)
            }
            glassView.updateLiquidLightDirection(PmGlassLightController.DEFAULT_X, PmGlassLightController.DEFAULT_Y)
            liquidDroplet.updateLightDirection(PmGlassLightController.DEFAULT_X, PmGlassLightController.DEFAULT_Y)
        }
    }

    private fun applyAppearanceFromPrefs(
        forceNotifyBackdrop: Boolean,
        effect: SettingsPrefs.BottomNavEffect = SettingsPrefs.getBottomNavEffect(context),
    ) {
        refreshShadowPaints()
        lastEffect = effect
        val liquidActive = effect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val frostedLensActive = effect == SettingsPrefs.BottomNavEffect.Frosted
        val dropletActive = liquidActive || frostedLensActive
        val night = isNightTheme()
        val glassTint = ContextCompat.getColor(context, R.color.floating_nav_glass_surface)
        val frostedTint = if (frostedLensActive) ContextCompat.getColor(context, R.color.bottom_chrome_frosted_tint) else null
        val solidBg = ContextCompat.getColor(context, R.color.floating_nav_solid_surface)
        val fallbackBg = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)

        liquidDroplet.setFallbackBaseColor(fallbackBg)
        liquidDroplet.backdropSampleTint = frostedTint ?: Color.TRANSPARENT
        liquidDroplet.renderMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PmBottomNavLiquidDroplet.RenderMode.LIQUID_REFRACTION
        } else {
            PmBottomNavLiquidDroplet.RenderMode.FROSTED_LENS
        }
        pillCard.clipToOutline = !dropletActive
        pillCard.clipChildren = !dropletActive
        glassView.clipToOutline = dropletActive

        glassView.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        glassView.edgeFeatherEnabled = false
        glassView.liquidGlassEnabled = liquidActive
        glassView.frostedLensEnabled = frostedLensActive
        glassView.frostedLensTintOverride = frostedTint
        glassView.frostedGlassEnabled = effect != SettingsPrefs.BottomNavEffect.Classic
        glassView.setSurfaceColors(glassTint, solidBg)
        glassView.glassProgress = 1f
        glassView.bindBackdropSource(backdropSource, backdropExclude)
        if (forceNotifyBackdrop && visibility == VISIBLE) {
            glassView.notifyBackdropChanged()
        }

        if (dropletActive) {
            pillCard.foreground = null
            indicator.visibility = INVISIBLE
            liquidDroplet.visibility = VISIBLE
            liquidDroplet.setNightTheme(night)
            liquidDroplet.bindBackdropSource(backdropSource, backdropExclude)
            snapIndicatorToSelected()
        } else {
            stopPhysicsLoop()
            pillCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            liquidDroplet.visibility = GONE
            indicator.visibility = VISIBLE
        }

        syncLightSensorRegistration()
        invalidate()
    }

    private fun drawOuterSoftShadow(canvas: Canvas) {
        val left = pillCard.left + pillCard.translationX
        val top = pillCard.top + pillCard.translationY
        val w = pillCard.width.toFloat()
        val h = pillCard.height.toFloat()
        val cx = left + w * 0.5f
        val cy = top + h * 0.5f
        val inset = if (isLiquidGlassActive()) PmBottomNavGlassShape.CONTOUR_INSET_PX else 0f
        val halfW = (w * 0.5f - inset) * pillCard.scaleX
        val halfH = (h * 0.5f - inset) * pillCard.scaleY

        shadowRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val radius = minOf(shadowRect.width(), shadowRect.height()) * 0.5f
        if (radius <= 0f) return

        shadowClipPath.rewind()
        shadowClipPath.addRoundRect(shadowRect, radius, radius, Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.translate(0f, glassView.translationY)
        canvas.scale(glassView.scaleX, glassView.scaleY, cx, cy)
        canvas.clipOutPath(shadowClipPath)
        canvas.drawRoundRect(shadowRect, radius, radius, ambientShadowPaint)
        canvas.drawRoundRect(shadowRect, radius, radius, contactShadowPaint)
        canvas.restoreToCount(saveCount)
    }

    private fun refreshShadowPaints() {
        PmCapsuleOuterShadow.configurePaints(
            ambientPaint = ambientShadowPaint,
            contactPaint = contactShadowPaint,
            density = density,
            isNight = isNightTheme(),
        )
    }

    private fun applyTabVisualColors(highlightedTab: PmFloatingBottomNavView.Tab, animate: Boolean) {
        val active = activeColor
        val inactive = inactiveColor
        val allowAnim = animate && ValueAnimator.areAnimatorsEnabled()
        tabViews.forEach { (tab, holder) ->
            val selected = tab == highlightedTab
            val color = if (selected) active else inactive
            holder.icon.imageTintList = ColorStateList.valueOf(color)
            val targetScale = if (selected) 1.09f else 1f
            if (allowAnim) {
                holder.icon.animate().cancel()
                holder.icon.animate()
                    .scaleX(targetScale)
                    .scaleY(targetScale)
                    .setDuration(FloatingBottomNavMotionSpec.TAB_LIFT_DURATION_MS)
                    .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                    .start()
            } else {
                holder.icon.animate().cancel()
                holder.icon.scaleX = targetScale
                holder.icon.scaleY = targetScale
            }
        }
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
        }
    }

    private fun snapIndicatorToSelected() {
        val holder = tabViews[selectedTab] ?: return
        val targetView = holder.container
        if (targetView.height <= 0) return
        val targetTop = targetView.top.toFloat()
        val targetHeight = targetView.height
        if (isDropletInteractionActive()) {
            dropletPhysics.snapTo(targetTop + targetHeight * 0.5f, targetHeight.toFloat())
            applyLiquidSurfaceMotion()
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
        }
        if (indicator.layoutParams.height != targetHeight) {
            indicator.updateLayoutParams { height = targetHeight }
        }
        indicator.translationY = targetTop
        indicatorInitialized = true
    }

    private fun animateIndicatorToTab(tab: PmFloatingBottomNavView.Tab) {
        val holder = tabViews[tab] ?: return
        val targetView = holder.container
        if (targetView.height <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            snapIndicatorToSelected()
            return
        }
        if (isDropletInteractionActive()) {
            dropletPhysics.onTapSwitchTo(
                targetCenterX = targetView.top + targetView.height * 0.5f,
                targetWidth = targetView.height.toFloat(),
                animate = true,
            )
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            startPhysicsLoop()
            if (indicator.layoutParams.height != targetView.height) {
                indicator.updateLayoutParams { height = targetView.height }
            }
            indicator.translationY = targetView.top.toFloat()
            return
        }
        val startY = indicator.translationY
        val startH = indicator.layoutParams.height.takeIf { it > 0 } ?: targetView.height
        val endY = targetView.top.toFloat()
        val endH = targetView.height

        indicatorAnim?.cancel()
        indicatorAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FloatingBottomNavMotionSpec.INDICATOR_SLIDE_DURATION_MS
            interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                val rawFraction = va.animatedFraction
                indicator.translationY = startY + (endY - startY) * f
                val h = (startH + (endH - startH) * f).roundToInt().coerceAtLeast(1)
                if (indicator.layoutParams.height != h) {
                    indicator.updateLayoutParams { height = h }
                }
                if (indicator.width > 0) indicator.pivotX = indicator.width * 0.5f
                indicator.pivotY = h * 0.5f
                val pulse = sin(rawFraction * PI).toFloat()
                indicator.scaleX = 1f + 0.08f * pulse
                indicator.scaleY = 1f + 0.07f * pulse
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (indicatorAnim === animation) indicatorAnim = null
                    if (!cancelled && !gestureController.isDragging) {
                        indicator.scaleX = 1f
                        indicator.scaleY = 1f
                    }
                }
            })
            start()
        }
    }

    private fun startPhysicsLoop() {
        if (!isDropletInteractionActive()) return
        if (physicsRunning) return
        physicsRunning = true
        physicsLastMs = SystemClock.uptimeMillis()
        postOnAnimation(physicsTick)
    }

    private fun stopPhysicsLoop() {
        if (!physicsRunning) return
        physicsRunning = false
        removeCallbacks(physicsTick)
        dropletPhysics.releaseSurface(animate = false)
        applyLiquidSurfaceMotion()
    }

    private fun applyLiquidSurfaceMotion() {
        val w = pillCard.width.toFloat()
        val h = pillCard.height.toFloat()
        if (w <= 1f || h <= 1f) return
        val exp = dropletPhysics.surfaceExpansion
        val shift = dropletPhysics.surfaceShift
        val expandPx = dpF(2.0f) * exp
        val sx = (w + expandPx * 2f) / w
        val sy = (h + expandPx * 2f) / h
        val ty = dpF(3.2f) * shift
        glassView.pivotX = w * 0.5f
        glassView.pivotY = h * 0.5f
        glassView.scaleX = sx
        glassView.scaleY = sy
        glassView.translationY = ty
        invalidate()
    }

    private fun createTabItem(
        tab: PmFloatingBottomNavView.Tab,
        @DrawableRes iconRes: Int,
        @StringRes labelRes: Int,
    ): TabItemHolder {
        val icon = ImageView(context).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val badgeView = if (tab == PmFloatingBottomNavView.Tab.MINE) {
            TextView(context).apply {
                setBackgroundResource(R.drawable.bg_im_unread_bubble)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                gravity = Gravity.CENTER
                minWidth = dp(14f)
                setPadding(dp(3.5f), 0, dp(3.5f), 0)
                isVisible = false
            }
        } else {
            null
        }
        val container = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            contentDescription = context.getString(labelRes)
            addView(icon, LayoutParams(dp(22f), dp(22f), Gravity.CENTER))
            if (badgeView != null) {
                addView(
                    badgeView,
                    LayoutParams(LayoutParams.WRAP_CONTENT, dp(14f), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(6f)
                        marginEnd = dp(6f)
                    },
                )
            }
        }
        return TabItemHolder(tab = tab, container = container, icon = icon, badge = badgeView)
    }

    private inner class VerticalTabGestureController : OnTouchListener {
        var isDragging: Boolean = false
            private set

        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var downX = 0f
        private var downY = 0f
        private var dragOriginY = 0f
        private var longPressTriggered = false
        private var hoveredTab: PmFloatingBottomNavView.Tab? = null
        private var velocityTracker: VelocityTracker? = null

        private val longPressRunnable = Runnable {
            if (activePointerId == MotionEvent.INVALID_POINTER_ID || isDragging || longPressTriggered) return@Runnable
            longPressTriggered = true
            if (longPressHapticEnabled) {
                performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
            if (isDropletInteractionActive()) {
                val target = tabViews[selectedTab]?.container
                if (target != null && target.height > 0) {
                    dropletPhysics.onReleaseTo(
                        targetCenterX = target.top + target.height * 0.5f,
                        targetWidth = target.height.toFloat(),
                        animate = true,
                    )
                    startPhysicsLoop()
                }
            }
            onLongPressOpenStyleSettings?.invoke()
        }

        fun cancel() {
            tabColumn.removeCallbacks(longPressRunnable)
            velocityTracker?.recycle()
            velocityTracker = null
            activePointerId = MotionEvent.INVALID_POINTER_ID
            isDragging = false
            longPressTriggered = false
            hoveredTab = null
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (roamMorphProgress > 0.5f) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (ValueAnimator.areAnimatorsEnabled()) {
                            pillCard.animate().cancel()
                            pillCard.animate()
                                .scaleX(0.91f)
                                .scaleY(0.91f)
                                .setDuration(140L)
                                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                                .start()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (ValueAnimator.areAnimatorsEnabled()) {
                            pillCard.animate().cancel()
                            pillCard.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(260L)
                                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                                .start()
                        }
                        val inside = event.x >= -touchSlopPx && event.x <= pillCard.width + touchSlopPx &&
                            event.y >= -touchSlopPx && event.y <= pillCard.height + touchSlopPx
                        if (inside) {
                            if (tapHapticEnabled) {
                                performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                            onRoamBackClick?.invoke()
                        }
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (ValueAnimator.areAnimatorsEnabled()) {
                            pillCard.animate().cancel()
                            pillCard.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(220L)
                                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                                .start()
                        }
                        return true
                    }
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    downX = event.x
                    downY = event.y
                    dragOriginY = event.y
                    isDragging = false
                    longPressTriggered = false
                    hoveredTab = findTabAtY(event.y)
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.removeCallbacks(longPressRunnable)
                    v.postDelayed(longPressRunnable, PmFloatingBottomNavView.TAB_LONG_PRESS_DURATION_MS)
                    if (isDropletInteractionActive()) {
                        dropletPhysics.onPressDown(atCurrentTab = hoveredTab == selectedTab)
                        startPhysicsLoop()
                    }
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || longPressTriggered) return true
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx < 0) return true
                    val x = event.getX(idx)
                    val y = event.getY(idx)
                    velocityTracker?.addMovement(event)

                    if (!isDragging) {
                        val dy = abs(y - downY)
                        val dx = abs(x - downX)
                        if (dy > touchSlopPx || dx > touchSlopPx * 1.4f) {
                            v.removeCallbacks(longPressRunnable)
                            if (dy >= dx * 0.8f) {
                                isDragging = true
                                dragOriginY = y
                                indicatorAnim?.cancel()
                                if (isDropletInteractionActive()) {
                                    val (minC, maxC, itemH) = tabAxisMetrics()
                                    dropletPhysics.onDragStart(y, itemH, minC, maxC)
                                    startPhysicsLoop()
                                }
                            }
                        }
                    }

                    if (isDragging) {
                        val nextTab = findTabAtY(y)
                        if (nextTab != null && nextTab != hoveredTab) {
                            hoveredTab = nextTab
                            applyTabVisualColors(highlightedTab = nextTab, animate = true)
                            if (dragHapticEnabled) {
                                performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                        }
                        if (isDropletInteractionActive()) {
                            velocityTracker?.computeCurrentVelocity(1000)
                            val vy = velocityTracker?.getYVelocity(activePointerId) ?: 0f
                            val (minC, maxC, itemH) = tabAxisMetrics()
                            dropletPhysics.onDragMove(
                                fingerX = y,
                                velocityPxPerSec = vy,
                                tabWidth = itemH,
                                minCenterX = minC,
                                maxCenterX = maxC,
                                dragDisplacementPx = y - dragOriginY,
                            )
                            startPhysicsLoop()
                        } else {
                            val (minC, maxC, itemH) = tabAxisMetrics()
                            val clampedC = y.coerceIn(minC, maxC)
                            indicator.translationY = clampedC - itemH * 0.5f
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPressRunnable)
                    val wasDragging = isDragging
                    val wasLongPressed = longPressTriggered
                    val idx = event.findPointerIndex(activePointerId)
                    val upY = if (idx >= 0) event.getY(idx) else downY
                    val targetTab = if (wasDragging) hoveredTab ?: findTabAtY(upY) else findTabAtY(upY)
                    cancel()
                    if (wasLongPressed) return true

                    val finalTab = targetTab ?: selectedTab
                    val changed = finalTab != selectedTab
                    selectedTab = finalTab
                    applyTabVisualColors(highlightedTab = finalTab, animate = true)
                    if (isDropletInteractionActive()) {
                        val holder = tabViews[finalTab]?.container
                        if (holder != null && holder.height > 0) {
                            if (wasDragging) {
                                dropletPhysics.onReleaseTo(
                                    targetCenterX = holder.top + holder.height * 0.5f,
                                    targetWidth = holder.height.toFloat(),
                                    animate = true,
                                )
                            } else {
                                dropletPhysics.onTapSwitchTo(
                                    targetCenterX = holder.top + holder.height * 0.5f,
                                    targetWidth = holder.height.toFloat(),
                                    animate = true,
                                )
                            }
                            startPhysicsLoop()
                        }
                    } else {
                        animateIndicatorToTab(finalTab)
                    }
                    if (!wasDragging && tapHapticEnabled) {
                        performHapticFeedback(
                            HapticFeedbackConstants.CLOCK_TICK,
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                        )
                    }
                    if (changed || !wasDragging ||
                        finalTab == PmFloatingBottomNavView.Tab.HOME ||
                        finalTab == PmFloatingBottomNavView.Tab.FM
                    ) {
                        onTabSelected?.invoke(finalTab)
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancel()
                    applyTabVisualColors(highlightedTab = selectedTab, animate = true)
                    if (isDropletInteractionActive()) {
                        val holder = tabViews[selectedTab]?.container
                        if (holder != null && holder.height > 0) {
                            dropletPhysics.onReleaseTo(
                                targetCenterX = holder.top + holder.height * 0.5f,
                                targetWidth = holder.height.toFloat(),
                                animate = true,
                            )
                            startPhysicsLoop()
                        }
                    } else {
                        animateIndicatorToTab(selectedTab)
                    }
                    return true
                }
            }
            return false
        }

        private fun findTabAtY(y: Float): PmFloatingBottomNavView.Tab? {
            var nearest: PmFloatingBottomNavView.Tab? = null
            var minDist = Float.MAX_VALUE
            tabViews.forEach { (tab, holder) ->
                val c = holder.container
                if (c.height > 0) {
                    val center = c.top + c.height * 0.5f
                    val dist = abs(y - center)
                    if (dist < minDist) {
                        minDist = dist
                        nearest = tab
                    }
                }
            }
            return nearest
        }

        private fun tabAxisMetrics(): Triple<Float, Float, Float> {
            val containers = tabViews.values.map { it.container }.filter { it.height > 0 }
            if (containers.isEmpty()) return Triple(0f, 0f, itemHeightPx.toFloat())
            val first = containers.first()
            val last = containers.last()
            val minC = first.top + first.height * 0.5f
            val maxC = last.top + last.height * 0.5f
            return Triple(minC, maxC, first.height.toFloat())
        }
    }
}
