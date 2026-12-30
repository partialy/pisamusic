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
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 大屏（平板横屏）顶部居中悬浮主导航胶囊：
 * - 复用底栏磨砂 / 液态玻璃 / 经典三态引擎与重力感应动态边缘高光；
 * - 最左侧为占位「三条杠」图标按钮（不移动主 Tab 指示器）；
 * - 中间为纯文字 `首页 / FM / 发现 / 我的`（无上方图标）；
 * - 最右侧为放大镜搜索图标按钮（参与主 Tab 选中与水滴滑移）；
 * - 支持点击切项、按住当前选中项横向拖动切项以及 300ms 长按震动呼出导航栏设置。
 */
class PmTabletTopNavBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class Tab {
        HOME,
        FM,
        DISCOVER,
        MINE,
        SEARCH,
    }

    private val density = resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val insetPx = dp(PmTabletTopTabStyle.INDICATOR_INSET_DP)
    private val pillHeightPx = dp(PmTabletTopTabStyle.PILL_HEIGHT_DP)
    private val overflowPadH = dp(PmTabletTopTabStyle.OVERFLOW_HORIZONTAL_DP)
    private val overflowPadV = dp(PmTabletTopTabStyle.OVERFLOW_VERTICAL_DP)
    private val itemGapPx = dp(PmTabletTopTabStyle.ITEM_GAP_DP)
    private val iconSlotWidthPx = dp(38f)
    private val macDockEase = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private val pillCard = PmTabletTopTabStyle.createPill(context)
    internal val pillWidthPx: Int get() = pillCard.measuredWidth

    private val glassView = PmTabletTopTabStyle.createGlass(context).apply {
        observeBackdropSourceChanges = false
    }

    private val indicatorView = View(context).apply {
        setBackgroundResource(R.drawable.bg_floating_nav_indicator)
        isClickable = false
        isFocusable = false
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(insetPx, insetPx, insetPx, insetPx)
        clipChildren = false
        clipToPadding = false
    }

    private val liquidDroplet = PmBottomNavLiquidDroplet(
        context = context,
        useBottomNavMaterial = true,
    ).apply {
        visibility = GONE
    }

    private val dropletPhysics = PmLiquidDropletPhysics(animateSurface = true)
    private var physicsRunning = false
    private var physicsLastMs = 0L

    private val pillShadow = PmTabletTopTabStyle.Shadow(density)

    private val leadingPlaceholderBtn: FrameLayout
    private val leadingPlaceholderIcon: ImageView
    private val selectableTabs: List<Tab> = listOf(Tab.HOME, Tab.FM, Tab.DISCOVER, Tab.MINE, Tab.SEARCH)
    private val tabSlots = mutableListOf<FrameLayout>()
    private val tabLabels = mutableMapOf<Tab, TextView>()
    private var searchTabIcon: ImageView? = null
    private var mineUnreadBadge: TextView? = null

    private var selectedTab: Tab = Tab.HOME
    private var indicatorInitialized = false
    private var indicatorAnimator: ValueAnimator? = null
    private var currentIndicatorWidthPx = 0
    private var lastAppliedIndicatorX = 0f
    private var lastAppliedIndicatorW = 0

    private var activeColor = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
    private var inactiveColor = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)
    private var tapHapticEnabled = true
    private var longPressHapticEnabled = true
    private var dragHapticEnabled = true
    private var sensorHighlightEnabled = true
    private var lastEffect = SettingsPrefs.BottomNavEffect.Frosted
    private var hostActive = false
    private var backdropRecordingPaused = false
    private var lightSensorRegistered = false

    private var backdropSource: View? = null
    private var backdropExclude: View? = null

    var onTabSelected: ((Tab) -> Unit)? = null
    var onLeadingPlaceholderClick: (() -> Unit)? = null
    var onLongPressOpenStyleSettings: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private var downIndex = -1
    private var downOnPlaceholder = false
    private var hoveredIndex = -1
    private var isFingerDragging = false
    private var longPressTriggered = false
    private var velocityTracker: VelocityTracker? = null

    private val longPressRunnable = Runnable {
        if ((downIndex < 0 && !downOnPlaceholder) || isFingerDragging || longPressTriggered) return@Runnable
        longPressTriggered = true
        resetAllPressScales()
        if (longPressHapticEnabled) {
            performHapticFeedback(
                HapticFeedbackConstants.LONG_PRESS,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
            )
        }
        onLongPressOpenStyleSettings?.invoke()
    }

    private val physicsTick = object : Runnable {
        override fun run() {
            if (!physicsRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - physicsLastMs).coerceIn(1L, 33L)) / 1000f
            physicsLastMs = now
            val active = dropletPhysics.step(dt)
            applyLiquidSurfaceMotion()
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            if (active && isAttachedToWindow && isDropletInteractionActive()) {
                postOnAnimation(this)
            } else {
                physicsRunning = false
            }
        }
    }

    private val lightDirectionListener = PmGlassLightController.Listener { lx, ly ->
        if (!isDropletInteractionActive()) return@Listener
        glassView.updateLiquidLightDirection(lx, ly)
        liquidDroplet.updateLightDirection(lx, ly)
    }

    init {
        isHapticFeedbackEnabled = true
        setWillNotDraw(false)
        setBackgroundColor(Color.TRANSPARENT)
        elevation = 0f
        clipChildren = false
        clipToPadding = false
        glassView.onBackdropRecorded = {
            if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
                liquidDroplet.invalidate()
            }
        }

        // 最左侧占位按钮（三条杠）
        leadingPlaceholderIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_menu_24)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        leadingPlaceholderBtn = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.open_menu)
            addView(
                leadingPlaceholderIcon,
                LayoutParams(dp(20f), dp(20f), Gravity.CENTER),
            )
        }
        row.addView(
            leadingPlaceholderBtn,
            LinearLayout.LayoutParams(iconSlotWidthPx, LayoutParams.MATCH_PARENT),
        )

        // 中间 4 个纯文字 Tab + 右侧搜索图标
        val textTabDefs = listOf(
            Tab.HOME to R.string.title_home,
            Tab.FM to R.string.nav_fm,
            Tab.DISCOVER to R.string.home_note,
            Tab.MINE to R.string.mine,
        )
        textTabDefs.forEach { (tab, titleRes) ->
            val title = context.getString(titleRes)
            val tv = PmTabletTopTabStyle.createLabel(context, title)
            val slot = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                contentDescription = title
                addView(tv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
            }
            if (tab == Tab.MINE) {
                val badge = TextView(context).apply {
                    setBackgroundResource(R.drawable.bg_im_unread_bubble)
                    fontFeatureSettings = "tnum"
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    minWidth = dp(15f)
                    setPadding(dp(4f), 0, dp(4f), 0)
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                    typeface = Typeface.DEFAULT_BOLD
                    visibility = GONE
                }
                mineUnreadBadge = badge
                slot.addView(
                    badge,
                    LayoutParams(LayoutParams.WRAP_CONTENT, dp(15f), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(2f)
                        marginEnd = dp(3f)
                    },
                )
            }
            tabLabels[tab] = tv
            tabSlots.add(slot)
            row.addView(
                slot,
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                    marginStart = itemGapPx
                },
            )
        }

        // 右侧搜索图标 Tab
        val searchIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_search_24)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        searchTabIcon = searchIcon
        val searchSlot = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.search)
            addView(searchIcon, LayoutParams(dp(19f), dp(19f), Gravity.CENTER))
        }
        tabSlots.add(searchSlot)
        row.addView(
            searchSlot,
            LinearLayout.LayoutParams(iconSlotWidthPx, LayoutParams.MATCH_PARENT).apply {
                marginStart = itemGapPx
            },
        )

        pillCard.addView(glassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pillCard.addView(
            indicatorView,
            LayoutParams(0, LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            },
        )
        pillCard.addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        addView(pillCard, LayoutParams(LayoutParams.WRAP_CONTENT, pillHeightPx))
        addView(liquidDroplet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        liquidDroplet.bindOverlayTargets(renderLayer = pillCard, targetCard = pillCard)

        attachTouchListener()
        applyAppearanceFromPrefs()
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSource === source && backdropExclude === excludeBranch) return
        backdropSource = source
        backdropExclude = excludeBranch
        glassView.bindBackdropSource(source, excludeBranch)
        liquidDroplet.bindBackdropSource(source, excludeBranch)
    }

    fun setBackdropRecordingPaused(paused: Boolean) {
        if (backdropRecordingPaused == paused) return
        backdropRecordingPaused = paused
        glassView.setBackdropRecordingPaused(paused)
        liquidDroplet.visibility = if (!paused && isDropletInteractionActive()) VISIBLE else GONE
        if (!paused) notifyBackdropChanged()
    }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        if (!active) {
            cancelActiveTouch()
            stopDropletPhysicsLoop()
        }
        syncLightSensorRegistration()
    }

    fun setMineUnreadBadge(count: Int) {
        val badge = mineUnreadBadge ?: return
        if (count <= 0) {
            badge.visibility = GONE
        } else {
            badge.text = if (count > 99) "99+" else count.toString()
            badge.visibility = VISIBLE
        }
    }

    fun getSelectedTab(): Tab = selectedTab

    fun setSelectedTab(tab: Tab, animate: Boolean = true) {
        val index = selectableTabs.indexOf(tab).coerceAtLeast(0)
        if (tab == selectedTab && indicatorInitialized) return
        selectedTab = tab
        updateItemStyles(index)
        if (!animate || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            stopIndicatorAnimation()
            stopDropletPhysicsLoop()
            snapIndicatorToIndex(index)
        } else {
            animateIndicatorToIndex(index)
        }
    }

    fun applyAppearanceFromPrefs() {
        pillShadow.updateTheme(isNightTheme())
        lastEffect = SettingsPrefs.getBottomNavEffect(context)
        sensorHighlightEnabled = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(context)
        tapHapticEnabled = SettingsPrefs.isBottomNavTapHapticEnabled(context)
        longPressHapticEnabled = SettingsPrefs.isBottomNavLongPressHapticEnabled(context)
        dragHapticEnabled = SettingsPrefs.isBottomNavDragHapticEnabled(context)
        activeColor = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
        inactiveColor = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)

        val liquidActive = isLiquidGlassActive()
        val frostedLensActive = isFrostedLensActive()
        val dropletActive = liquidActive || frostedLensActive
        val night = isNightTheme()
        val fallbackBg = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)

        liquidDroplet.setFallbackBaseColor(fallbackBg)
        liquidDroplet.renderMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PmBottomNavLiquidDroplet.RenderMode.LIQUID_REFRACTION
        } else {
            PmBottomNavLiquidDroplet.RenderMode.FROSTED_LENS
        }
        PmTabletTopTabStyle.applyGlassSurface(
            glassView, liquidDroplet, liquidActive, frostedLensActive,
            liveBackdrop = lastEffect != SettingsPrefs.BottomNavEffect.Classic,
        )
        glassView.bindBackdropSource(backdropSource, backdropExclude)

        indicatorView.setBackgroundResource(R.drawable.bg_floating_nav_indicator)
        if (dropletActive) {
            pillCard.foreground = null
            indicatorView.visibility = INVISIBLE
            liquidDroplet.visibility = if (backdropRecordingPaused) GONE else VISIBLE
            liquidDroplet.setNightTheme(night)
            liquidDroplet.bindBackdropSource(backdropSource, backdropExclude)
        } else {
            stopDropletPhysicsLoop()
            pillCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            liquidDroplet.visibility = GONE
            indicatorView.visibility = VISIBLE
            resetLiquidSurfaceTransform()
        }

        val highlighted = if (isFingerDragging && hoveredIndex in tabSlots.indices) hoveredIndex else selectableTabs.indexOf(selectedTab).coerceAtLeast(0)
        updateItemStyles(highlighted)
        snapIndicatorToIndex(highlighted)
        syncLightSensorRegistration()
        notifyBackdropChanged()
        invalidate()
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE || backdropRecordingPaused) return
        glassView.notifyBackdropChanged()
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
        }
    }

    fun release() {
        removeCallbacks(longPressRunnable)
        stopIndicatorAnimation()
        stopDropletPhysicsLoop()
        unregisterLightSensor()
        recycleVelocityTracker()
        indicatorView.animate().cancel()
        tabSlots.forEach { it.animate().cancel() }
        leadingPlaceholderBtn.animate().cancel()
        liquidDroplet.release()
        glassView.bindBackdropSource(null, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLightSensorRegistration()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        stopDropletPhysicsLoop()
        unregisterLightSensor()
        recycleVelocityTracker()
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
        val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE / 2
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val maxPillW = (maxW - overflowPadH * 2).coerceAtLeast(1)
        row.measure(
            MeasureSpec.makeMeasureSpec(maxPillW, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(pillHeightPx, MeasureSpec.EXACTLY),
        )
        val pillW = row.measuredWidth.coerceAtLeast(1)
        pillCard.measure(
            MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(pillHeightPx, MeasureSpec.EXACTLY),
        )
        val totalW = pillW + overflowPadH * 2
        val totalH = pillHeightPx + overflowPadV * 2
        liquidDroplet.measure(
            MeasureSpec.makeMeasureSpec(totalW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(totalH, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(totalW, totalH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val totalW = right - left
        val totalH = bottom - top
        val pillW = pillCard.measuredWidth
        val pillH = pillCard.measuredHeight
        pillCard.layout(overflowPadH, overflowPadV, overflowPadH + pillW, overflowPadV + pillH)
        liquidDroplet.layout(0, 0, totalW, totalH)

        val idx = selectableTabs.indexOf(selectedTab).coerceAtLeast(0)
        val indH = (pillH - insetPx * 2).coerceAtLeast(1)
        val indW = if (lastAppliedIndicatorW > 0) lastAppliedIndicatorW else tabSlots.getOrNull(idx)?.width ?: 0
        indicatorView.layout(0, insetPx, indW, insetPx + indH)
        indicatorView.pivotX = indW * 0.5f
        indicatorView.pivotY = indH * 0.5f

        val targetW = tabSlots.getOrNull(idx)?.width ?: 0
        if (targetW > 0 && (!indicatorInitialized || (indicatorAnimator?.isRunning != true && !isFingerDragging && !physicsRunning))) {
            snapIndicatorToIndex(idx)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        pillShadow.draw(canvas, pillCard, isLiquidGlassActive())
        super.dispatchDraw(canvas)
    }

    private fun applyLiquidSurfaceMotion() {
        val w = pillCard.width.toFloat()
        val h = pillCard.height.toFloat()
        if (w <= 1f || h <= 1f) return
        val expandPx = dpF(2.0f) * dropletPhysics.surfaceExpansion
        pillCard.pivotX = w * 0.5f
        pillCard.pivotY = h * 0.5f
        pillCard.scaleX = ((w + expandPx * 2f) / w).coerceIn(0.98f, 1.04f)
        pillCard.scaleY = ((h + expandPx * 2f) / h).coerceIn(0.98f, 1.06f)
        pillCard.translationX = (dpF(3.2f) * dropletPhysics.surfaceShift).coerceIn(-dpF(6f), dpF(6f))
        invalidate()
    }

    private fun resetLiquidSurfaceTransform() {
        pillCard.scaleX = 1f
        pillCard.scaleY = 1f
        pillCard.translationX = 0f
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

    private fun startDropletPhysicsLoop() {
        if (!physicsRunning && isDropletInteractionActive()) {
            physicsRunning = true
            physicsLastMs = SystemClock.uptimeMillis()
            postOnAnimation(physicsTick)
        }
    }

    private fun stopDropletPhysicsLoop() {
        removeCallbacks(physicsTick)
        physicsRunning = false
    }

    private fun syncLightSensorRegistration() {
        val shouldListen = isAttachedToWindow &&
            hostActive &&
            visibility == VISIBLE &&
            isDropletInteractionActive() &&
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
            liquidDroplet.updateLightDirection(PmGlassLightController.DEFAULT_X, PmGlassLightController.DEFAULT_Y)
        }
    }

    private fun unregisterLightSensor() {
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun computeCenterBounds(pillWidth: Float): Pair<Float, Float> {
        val first = tabSlots.first()
        val last = tabSlots.last()
        val minCx = first.left + pillWidth * 0.5f
        val maxCx = (last.right - pillWidth * 0.5f).coerceAtLeast(minCx)
        return minCx to maxCx
    }

    private fun interpolateWidthAtX(fingerX: Float): Float {
        val centers = tabSlots.map { (it.left + it.right) * 0.5f }
        if (fingerX <= centers.first()) return tabSlots.first().width.toFloat().coerceAtLeast(1f)
        if (fingerX >= centers.last()) return tabSlots.last().width.toFloat().coerceAtLeast(1f)
        for (i in 0 until centers.lastIndex) {
            if (fingerX >= centers[i] && fingerX <= centers[i + 1]) {
                val span = (centers[i + 1] - centers[i]).coerceAtLeast(1f)
                val t = ((fingerX - centers[i]) / span).coerceIn(0f, 1f)
                return (tabSlots[i].width + (tabSlots[i + 1].width - tabSlots[i].width) * t).coerceAtLeast(1f)
            }
        }
        return tabSlots.first().width.toFloat().coerceAtLeast(1f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchListener() {
        row.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val onPlaceholder = event.x >= leadingPlaceholderBtn.left && event.x <= leadingPlaceholderBtn.right
                    val hitTab = if (onPlaceholder) -1 else findDirectTabIndexAtX(event.x)
                    if (!onPlaceholder && hitTab < 0) return@setOnTouchListener false

                    downX = event.x
                    downY = event.y
                    downOnPlaceholder = onPlaceholder
                    downIndex = hitTab
                    hoveredIndex = hitTab
                    isFingerDragging = false
                    longPressTriggered = false
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }

                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, PmFloatingBottomNavView.TAB_LONG_PRESS_DURATION_MS)

                    val selectedIdx = selectableTabs.indexOf(selectedTab)
                    if (!onPlaceholder && isDropletInteractionActive() && hitTab == selectedIdx && ValueAnimator.areAnimatorsEnabled()) {
                        dropletPhysics.onPressDown(atCurrentTab = true)
                        startDropletPhysicsLoop()
                    } else {
                        val pressTarget = if (onPlaceholder) leadingPlaceholderBtn else tabSlots[hitTab]
                        animateItemPress(pressTarget, pressed = true)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (downIndex < 0 && !downOnPlaceholder) return@setOnTouchListener false
                    velocityTracker?.addMovement(event)
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx) {
                        removeCallbacks(longPressRunnable)
                    }
                    if (!downOnPlaceholder && !longPressTriggered && !isFingerDragging && abs(dx) > touchSlopPx * 0.65f) {
                        isFingerDragging = true
                        stopIndicatorAnimation()
                        resetAllPressScales()
                        if (isDropletInteractionActive() && ValueAnimator.areAnimatorsEnabled()) {
                            val pillW = interpolateWidthAtX(event.x)
                            val (minCx, maxCx) = computeCenterBounds(pillW)
                            dropletPhysics.onDragStart(event.x, pillW, minCx, maxCx)
                            startDropletPhysicsLoop()
                        } else {
                            animateJellyScale(active = true)
                        }
                    }
                    if (isFingerDragging) {
                        updateDraggedIndicator(event.x)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    velocityTracker?.addMovement(event)
                    recycleVelocityTracker()
                    val wasLongPressed = longPressTriggered
                    val wasPlaceholder = downOnPlaceholder
                    val initialDown = downIndex
                    val wasDragging = isFingerDragging
                    downOnPlaceholder = false
                    downIndex = -1
                    isFingerDragging = false
                    longPressTriggered = false
                    resetAllPressScales()
                    v.parent?.requestDisallowInterceptTouchEvent(false)

                    if (wasLongPressed) {
                        hoveredIndex = -1
                        return@setOnTouchListener true
                    }

                    if (wasPlaceholder) {
                        hoveredIndex = -1
                        val inside = event.x >= leadingPlaceholderBtn.left - dpF(8f) &&
                            event.x <= leadingPlaceholderBtn.right + dpF(8f) &&
                            event.y >= -dpF(18f) && event.y <= row.height + dpF(18f)
                        if (inside) {
                            if (tapHapticEnabled) {
                                performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                            onLeadingPlaceholderClick?.invoke()
                        }
                        return@setOnTouchListener true
                    }

                    if (initialDown < 0) {
                        hoveredIndex = -1
                        if (!isDropletInteractionActive()) animateJellyScale(active = false)
                        return@setOnTouchListener true
                    }

                    val selectedIdx = selectableTabs.indexOf(selectedTab).coerceAtLeast(0)
                    if (wasDragging) {
                        val targetIdx = findNearestTabIndexAtX(event.x).takeIf { it >= 0 }
                            ?: hoveredIndex.takeIf { it >= 0 }
                            ?: selectedIdx
                        hoveredIndex = -1
                        val targetTab = selectableTabs[targetIdx]
                        val changed = targetTab != selectedTab
                        selectedTab = targetTab
                        updateItemStyles(targetIdx)
                        if (isDropletInteractionActive()) {
                            val slot = tabSlots[targetIdx]
                            if (slot.width > 0) {
                                dropletPhysics.onReleaseTo(
                                    targetCenterX = (slot.left + slot.right) * 0.5f,
                                    targetWidth = slot.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                                liquidDroplet.updateDropletState(dropletPhysics.snapshot())
                                startDropletPhysicsLoop()
                            }
                        } else {
                            animateJellyScale(active = false)
                            animateIndicatorToIndex(targetIdx, withJellyPulse = false)
                        }
                        if (changed) onTabSelected?.invoke(targetTab)
                    } else {
                        hoveredIndex = -1
                        val insideVertical = event.y >= -dpF(20f) && event.y <= row.height + dpF(20f)
                        val releasedIdx = findDirectTabIndexAtX(event.x)
                        val validTap = insideVertical && (releasedIdx == initialDown || abs(event.x - downX) <= touchSlopPx)
                        if (!isDropletInteractionActive()) {
                            animateJellyScale(active = false)
                        } else if (initialDown == selectedIdx) {
                            val slot = tabSlots[selectedIdx]
                            if (slot.width > 0) {
                                dropletPhysics.onReleaseTo(
                                    targetCenterX = (slot.left + slot.right) * 0.5f,
                                    targetWidth = slot.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                                startDropletPhysicsLoop()
                            }
                        }
                        if (validTap) {
                            if (tapHapticEnabled) {
                                performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                            val targetTab = selectableTabs[initialDown]
                            if (targetTab != selectedTab) {
                                selectedTab = targetTab
                                updateItemStyles(initialDown)
                                animateIndicatorToIndex(initialDown, withJellyPulse = true)
                                onTabSelected?.invoke(targetTab)
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    cancelActiveTouch()
                    true
                }

                else -> false
            }
        }
    }

    private fun cancelActiveTouch() {
        removeCallbacks(longPressRunnable)
        recycleVelocityTracker()
        val wasDragging = isFingerDragging
        downOnPlaceholder = false
        downIndex = -1
        hoveredIndex = -1
        isFingerDragging = false
        longPressTriggered = false
        resetAllPressScales()
        val selectedIdx = selectableTabs.indexOf(selectedTab).coerceAtLeast(0)
        if (isDropletInteractionActive()) {
            val slot = tabSlots.getOrNull(selectedIdx)
            if (slot != null && slot.width > 0) {
                dropletPhysics.onReleaseTo(
                    targetCenterX = (slot.left + slot.right) * 0.5f,
                    targetWidth = slot.width.toFloat(),
                    animate = ValueAnimator.areAnimatorsEnabled(),
                )
                startDropletPhysicsLoop()
            }
            if (wasDragging) updateItemStyles(selectedIdx)
        } else {
            animateJellyScale(active = false)
            if (wasDragging) {
                updateItemStyles(selectedIdx)
                animateIndicatorToIndex(selectedIdx, withJellyPulse = false)
            }
        }
    }

    private fun updateDraggedIndicator(fingerX: Float) {
        val first = tabSlots.first()
        val last = tabSlots.last()
        val pillW = interpolateWidthAtX(fingerX)
        if (isDropletInteractionActive()) {
            velocityTracker?.computeCurrentVelocity(1000)
            val vx = velocityTracker?.xVelocity ?: 0f
            val (minCx, maxCx) = computeCenterBounds(pillW)
            dropletPhysics.onDragMove(fingerX, vx, pillW, minCx, maxCx)
            startDropletPhysicsLoop()
            liquidDroplet.invalidate()
        } else {
            val minLeft = first.left.toFloat()
            val maxLeft = (last.right - pillW).coerceAtLeast(minLeft)
            applyIndicatorBounds((fingerX - pillW * 0.5f).coerceIn(minLeft, maxLeft), pillW.roundToInt().coerceAtLeast(1))
        }
        val nearest = findNearestTabIndexAtX(fingerX)
        if (nearest >= 0 && nearest != hoveredIndex) {
            hoveredIndex = nearest
            updateItemStyles(nearest)
            if (dragHapticEnabled) {
                performHapticFeedback(
                    HapticFeedbackConstants.CLOCK_TICK,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
        }
    }

    private fun snapIndicatorToIndex(index: Int) {
        val target = tabSlots.getOrNull(index) ?: return
        if (target.width <= 0) return
        if (isDropletInteractionActive()) {
            dropletPhysics.snapTo((target.left + target.right) * 0.5f, target.width.toFloat())
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
        }
        applyIndicatorBounds(target.left.toFloat(), target.width)
        indicatorView.scaleX = 1f
        indicatorView.scaleY = 1f
        indicatorInitialized = true
    }

    private fun animateIndicatorToIndex(index: Int, withJellyPulse: Boolean = true) {
        val target = tabSlots.getOrNull(index) ?: return
        if (target.width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            snapIndicatorToIndex(index)
            return
        }
        if (isDropletInteractionActive()) {
            dropletPhysics.onTapSwitchTo(
                targetCenterX = (target.left + target.right) * 0.5f,
                targetWidth = target.width.toFloat(),
                animate = true,
            )
            liquidDroplet.updateDropletState(dropletPhysics.snapshot())
            startDropletPhysicsLoop()
            applyIndicatorBounds(target.left.toFloat(), target.width)
            indicatorInitialized = true
            return
        }
        val startX = if (indicatorInitialized) lastAppliedIndicatorX else target.left.toFloat()
        val startW = if (lastAppliedIndicatorW > 0) lastAppliedIndicatorW else target.width
        val endX = target.left.toFloat()
        val endW = target.width
        stopIndicatorAnimation()
        indicatorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = INDICATOR_SLIDE_DURATION_MS
            interpolator = macDockEase
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val x = startX + (endX - startX) * f
                val w = (startW + (endW - startW) * f).roundToInt().coerceAtLeast(1)
                applyIndicatorBounds(x, w)
                if (withJellyPulse) {
                    val pulse = sin(anim.animatedFraction * PI).toFloat()
                    indicatorView.scaleX = 1f + 0.06f * pulse
                    indicatorView.scaleY = 1f + 0.07f * pulse
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    indicatorAnimator = null
                    if (!isFingerDragging) {
                        indicatorView.scaleX = 1f
                        indicatorView.scaleY = 1f
                    }
                }
            })
            start()
        }
        indicatorInitialized = true
    }

    private fun applyIndicatorBounds(x: Float, w: Int) {
        lastAppliedIndicatorX = x
        lastAppliedIndicatorW = w
        if (currentIndicatorWidthPx != w) {
            currentIndicatorWidthPx = w
            val safeH = (pillCard.height.takeIf { it > 0 } ?: pillHeightPx) - insetPx * 2
            indicatorView.layout(0, insetPx, w, insetPx + safeH.coerceAtLeast(1))
            indicatorView.pivotX = w * 0.5f
            indicatorView.pivotY = safeH * 0.5f
        }
        indicatorView.translationX = x
    }

    private fun updateItemStyles(highlightedIndex: Int) {
        val highlightedTab = selectableTabs.getOrNull(highlightedIndex) ?: Tab.HOME
        leadingPlaceholderIcon.imageTintList = ColorStateList.valueOf(inactiveColor)
        tabLabels.forEach { (tab, tv) ->
            val selected = tab == highlightedTab
            tv.setTextColor(if (selected) activeColor else inactiveColor)
            tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        searchTabIcon?.imageTintList = ColorStateList.valueOf(
            if (highlightedTab == Tab.SEARCH) activeColor else inactiveColor,
        )
        if (isDropletInteractionActive() && liquidDroplet.visibility == VISIBLE) {
            liquidDroplet.invalidate()
        }
    }

    private fun animateItemPress(target: View, pressed: Boolean) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        target.animate().cancel()
        target.animate()
            .scaleX(if (pressed) 0.92f else 1f)
            .scaleY(if (pressed) 0.92f else 1f)
            .setDuration(if (pressed) 130L else 240L)
            .setInterpolator(macDockEase)
            .start()
    }

    private fun resetAllPressScales() {
        if (leadingPlaceholderBtn.scaleX != 1f || leadingPlaceholderBtn.scaleY != 1f) {
            animateItemPress(leadingPlaceholderBtn, pressed = false)
        }
        tabSlots.forEach { slot ->
            if (slot.scaleX != 1f || slot.scaleY != 1f) {
                animateItemPress(slot, pressed = false)
            }
        }
    }

    private fun animateJellyScale(active: Boolean) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        indicatorView.animate().cancel()
        indicatorView.animate()
            .scaleX(if (active) 1.06f else 1f)
            .scaleY(if (active) 1.08f else 1f)
            .setDuration(if (active) 180L else 250L)
            .setInterpolator(macDockEase)
            .start()
    }

    private fun stopIndicatorAnimation() {
        indicatorAnimator?.removeAllListeners()
        indicatorAnimator?.cancel()
        indicatorAnimator = null
    }

    private fun findDirectTabIndexAtX(x: Float): Int =
        tabSlots.indexOfFirst { slot -> slot.width > 0 && x >= slot.left && x <= slot.right }

    private fun findNearestTabIndexAtX(x: Float): Int {
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        tabSlots.forEachIndexed { idx, slot ->
            val dist = abs(x - (slot.left + slot.right) * 0.5f)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    private companion object {
        const val INDICATOR_SLIDE_DURATION_MS = 340L
    }
}
