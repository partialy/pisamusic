package cn.partialy.pm.ui.widget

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
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.media3.common.Player
import cn.partialy.pm.R
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.FloatingBottomNavMotionSpec
import cn.partialy.pm.ui.home.FloatingNavCoverTapStateMachine
import cn.partialy.pm.ui.home.MiniPlayerCoverMotion
import cn.partialy.pm.ui.home.drawerSwipeContains
import cn.partialy.pm.utils.SettingsPrefs
import coil.dispose
import coil.load
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * PM 悬浮磨砂胶囊底部导航栏（支持「单岛」与「双岛」双形态）。
 * - 内置充裕阴影画布留白 + 双层柔光外投影（clipOutPath 镂空本体，彻底杜绝阴影裁切与玻璃内部发灰）。
 * - 类 macOS Dock 流体缓动（PathInterpolator(0.16f, 1f, 0.3f, 1f)）：舒缓从容的胶囊滑动、图标微抬、槽位收拢与触控缩放反馈。
 * - Tab 支持：手指按下并左右滑动时灰色选中胶囊实时跟随、释放停在哪个 Tab 即触发哪个 Tab；长按 300ms 轻震并呼出导航栏样式设置。
 * - 封面支持：常驻直达播放页；非常驻支持开关控制「双击封面打开播放界面」（关闭时单击零延迟即时响应）。
 */
class PmFloatingBottomNavView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class Tab {
        HOME,
        FM,
        DISCOVER,
        MINE,
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    private val shadowPadHorizontalPx: Int = dp(14f)
    private val shadowPadTopPx: Int = dp(8f)
    private val shadowPadBottomPx: Int = dp(14f)
    private val touchSlopPx: Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val activeColor: Int
        get() = ContextCompat.getColor(context, R.color.floating_nav_tab_active)
    private val inactiveColor: Int
        get() = ContextCompat.getColor(context, R.color.floating_nav_tab_inactive)

    private var currentStyle: SettingsPrefs.BottomNavStyle = SettingsPrefs.BottomNavStyle.SingleIsland
    private var coverPosition: SettingsPrefs.BottomNavCoverPosition = SettingsPrefs.BottomNavCoverPosition.Right
    private var persistentMiniPlayer: Boolean = false
    private var coverOpenPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode =
        SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
    private var tapHapticEnabled: Boolean = true
    private var longPressHapticEnabled: Boolean = true
    private var dragHapticEnabled: Boolean = true
    private var configuredOnce: Boolean = false
    private var lastEffect: SettingsPrefs.BottomNavEffect? = null
    private var sensorHighlightEnabled: Boolean = true
    private var lightSensorRegistered: Boolean = false

    private val lightDirectionListener = PmGlassLightController.Listener { lx, ly ->
        if (!isDropletInteractionActive()) return@Listener
        singleGlassView.updateLiquidLightDirection(lx, ly)
        dualNavGlassView.updateLiquidLightDirection(lx, ly)
        dualOrbGlassView.updateLiquidLightDirection(lx, ly)
        singleLiquidDroplet.updateLightDirection(lx, ly)
        dualLiquidDroplet.updateLightDirection(lx, ly)
    }

    private var selectedTab: Tab = Tab.HOME
    private var expandProgress: Float = 0f
    private var roamMorphProgress: Float = 0f
    private var roamDarkSurfaceApplied: Boolean = false

    private var hostActive: Boolean = false
    private var latestSongKey: String? = null
    private var latestIsPlaying: Boolean = false
    private var latestPlaybackState: Int = Player.STATE_IDLE
    private var latestPlayWhenReady: Boolean = false
    private var latestSnapshot: PlaybackClockSnapshot? = null

    private var backdropSource: View? = null
    private var backdropExclude: View? = null

    private val tapStateMachine = FloatingNavCoverTapStateMachine()
    private var pendingSingleTapRunnable: Runnable? = null

    var onTabSelected: ((Tab) -> Unit)? = null
    var onToggleMiniPlayer: (() -> Unit)? = null
    var onOpenPlayer: (() -> Unit)? = null
    var onCollapseRequested: (() -> Unit)? = null
    var onLongPressOpenStyleSettings: (() -> Unit)? = null
    var onRoamBackClick: (() -> Unit)? = null

    // ===== Zero-allocation Outer Soft Shadow Paints =====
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

    // ===== Single Island Views =====
    private val singlePillCard: FrameLayout
    private val singleGlassView: PmFeatheredGlassView
    private val singleIndicator: PmBottomNavIndicator
    private val singleLiquidDroplet: PmBottomNavLiquidDroplet
    private val singleRow: LinearLayout
    private val singleTabViews: Map<Tab, TabItemHolder>
    private val singleCenterSlot: FrameLayout
    private val singleCoverBtn: FrameLayout
    private val singleProgressRing: MiniPlayerProgressRingView
    private val singleCoverImage: ShapeableImageView
    private val singleCoverMotion: MiniPlayerCoverMotion
    private val singleCenterExpandedWidthPx: Int = dp(58f)
    private val singleRoamBackIcon: ImageView

    // ===== Dual Island Views =====
    private val dualRow: LinearLayout
    private val dualNavCard: FrameLayout
    private val dualNavGlassView: PmFeatheredGlassView
    private val dualIndicator: PmBottomNavIndicator
    private val dualLiquidDroplet: PmBottomNavLiquidDroplet
    private val dualTabRow: LinearLayout
    private val dualTabViews: Map<Tab, TabItemHolder>
    private val dualRoamBackIcon: ImageView
    private val dualSpacer: View
    private val dualOrbCard: FrameLayout
    private val dualOrbGlassView: PmFeatheredGlassView
    private val dualOrbVinylFace: FrameLayout
    private val dualProgressRing: MiniPlayerProgressRingView
    private val dualCoverImage: ShapeableImageView
    private val dualCoverMotion: MiniPlayerCoverMotion
    private val dualOrbAltFace: FrameLayout
    private val dualOrbCollapseGroup: FrameLayout
    private val dualOrbCountdownRing: CountdownRingView
    private val dualOrbEqView: MiniEqualizerBarsView

    private var singleIndicatorAnim: ValueAnimator? = null
    private var dualIndicatorAnim: ValueAnimator? = null
    private var singleIndicatorInitialized = false
    private var dualIndicatorInitialized = false

    private val singleDropletPhysics = PmLiquidDropletPhysics(animateSurface = true)
    private val dualDropletPhysics = PmLiquidDropletPhysics(animateSurface = true)
    private var singlePhysicsRunning = false
    private var dualPhysicsRunning = false
    private var singlePhysicsLastMs = 0L
    private var dualPhysicsLastMs = 0L

    private val singlePhysicsTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - singlePhysicsLastMs).coerceIn(1L, 33L)) / 1000f
            singlePhysicsLastMs = now
            val keepGoing = singleDropletPhysics.step(dt)
            applyLiquidSurfaceMotion(isSingle = true)
            singleLiquidDroplet.updateDropletState(singleDropletPhysics.snapshot())
            if (keepGoing && isDropletInteractionActive() && singlePillCard.isVisible) {
                postOnAnimation(this)
            } else {
                singlePhysicsRunning = false
            }
        }
    }

    private val dualPhysicsTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - dualPhysicsLastMs).coerceIn(1L, 33L)) / 1000f
            dualPhysicsLastMs = now
            val keepGoing = dualDropletPhysics.step(dt)
            applyLiquidSurfaceMotion(isSingle = false)
            dualLiquidDroplet.updateDropletState(dualDropletPhysics.snapshot())
            if (keepGoing && isDropletInteractionActive() && dualRow.isVisible) {
                postOnAnimation(this)
            } else {
                dualPhysicsRunning = false
            }
        }
    }

    private val singleGestureController: TabStripGestureController
    private val dualGestureController: TabStripGestureController

    private val pillOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private val circleShapeModel = ShapeAppearanceModel.builder()
        .setAllCornerSizes(RelativeCornerSize(0.5f))
        .build()

    private class TabItemHolder(
        val tab: Tab,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val badge: TextView? = null,
    )

    init {
        isHapticFeedbackEnabled = true
        clipChildren = false
        clipToPadding = false
        setPadding(shadowPadHorizontalPx, shadowPadTopPx, shadowPadHorizontalPx, shadowPadBottomPx)
        refreshShadowPaints()

        // --- Build Single Island ---
        singleGlassView = createIslandGlassView()
        singleIndicator = PmBottomNavIndicator(context)
        singleLiquidDroplet = PmBottomNavLiquidDroplet(context, useBottomNavMaterial = true).apply {
            visibility = GONE
        }
        singleGlassView.onBackdropRecorded = {
            if (isDropletInteractionActive() && singleLiquidDroplet.visibility == VISIBLE) {
                singleLiquidDroplet.invalidate()
            }
        }
        singleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), 0)
            clipChildren = false
            clipToPadding = false
        }

        val singleHome = createTabItem(Tab.HOME, R.drawable.ic_nav_home_24, R.string.title_home)
        val singleFm = createTabItem(Tab.FM, R.drawable.ic_nav_fm_24, R.string.nav_fm)
        val singleDiscover = createTabItem(Tab.DISCOVER, R.drawable.ic_nav_discover_24, R.string.home_note)
        val singleMine = createTabItem(Tab.MINE, R.drawable.ic_nav_mine_24, R.string.mine)
        singleTabViews = linkedMapOf(
            Tab.HOME to singleHome,
            Tab.FM to singleFm,
            Tab.DISCOVER to singleDiscover,
            Tab.MINE to singleMine,
        )

        val singleVinylBundle = createVinylCoverBundle()
        singleProgressRing = singleVinylBundle.ring
        singleCoverImage = singleVinylBundle.cover
        singleCoverMotion = MiniPlayerCoverMotion(singleCoverImage)
        singleCoverBtn = singleVinylBundle.host.apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.floating_nav_cover_action)
            attachCoverGestureController(this)
        }
        singleCenterSlot = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            addView(
                singleCoverBtn,
                LayoutParams(dp(48f), dp(48f), Gravity.CENTER),
            )
        }

        singleRow.addView(singleHome.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        singleRow.addView(singleFm.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        singleRow.addView(singleCenterSlot, LinearLayout.LayoutParams(singleCenterExpandedWidthPx, dp(52f)))
        singleRow.addView(singleDiscover.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        singleRow.addView(singleMine.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        singleRoamBackIcon = createRoamBackIcon()
        singlePillCard = createPillCard(heightPx = dp(60f), isCircle = false).apply {
            addView(singleGlassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(
                singleIndicator,
                LayoutParams(dp(72f), dp(52f)).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                },
            )
            addView(singleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(singleRoamBackIcon, LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
            setOnTouchListener { v, event ->
                if (roamMorphProgress > 0.5f) handleRoamBackTouch(v, event) else false
            }
        }
        singleLiquidDroplet.bindOverlayTargets(renderLayer = singlePillCard, targetCard = singlePillCard)
        singleGestureController = TabStripGestureController(
            isSingle = true,
            stripView = singleRow,
            indicator = singleIndicator,
            tabMap = singleTabViews,
            excludedCenterSlot = singleCenterSlot,
        )
        singleRow.setOnTouchListener(singleGestureController)
        singleRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateSingleCoverObstacle()
            if (singleIndicatorAnim?.isRunning != true &&
                !singlePhysicsRunning &&
                !singleGestureController.isDragging
            ) {
                snapIndicatorToSelected(isSingle = true)
            }
        }

        // --- Build Dual Island ---
        dualNavGlassView = createIslandGlassView()
        dualIndicator = PmBottomNavIndicator(context)
        dualLiquidDroplet = PmBottomNavLiquidDroplet(context, useBottomNavMaterial = true).apply {
            visibility = GONE
        }
        dualNavGlassView.onBackdropRecorded = {
            if (isDropletInteractionActive() && dualLiquidDroplet.visibility == VISIBLE) {
                dualLiquidDroplet.invalidate()
            }
        }
        dualTabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), 0)
            clipChildren = false
            clipToPadding = false
        }
        val dualHome = createTabItem(Tab.HOME, R.drawable.ic_nav_home_24, R.string.title_home)
        val dualFm = createTabItem(Tab.FM, R.drawable.ic_nav_fm_24, R.string.nav_fm)
        val dualDiscover = createTabItem(Tab.DISCOVER, R.drawable.ic_nav_discover_24, R.string.home_note)
        val dualMine = createTabItem(Tab.MINE, R.drawable.ic_nav_mine_24, R.string.mine)
        dualTabViews = linkedMapOf(
            Tab.HOME to dualHome,
            Tab.FM to dualFm,
            Tab.DISCOVER to dualDiscover,
            Tab.MINE to dualMine,
        )
        listOf(dualHome, dualFm, dualDiscover, dualMine).forEach { holder ->
            dualTabRow.addView(holder.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        dualRoamBackIcon = createRoamBackIcon()
        dualNavCard = createPillCard(heightPx = dp(58f), isCircle = false).apply {
            addView(dualNavGlassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(
                dualIndicator,
                LayoutParams(dp(64f), dp(50f)).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                },
            )
            addView(dualTabRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(dualRoamBackIcon, LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
            setOnTouchListener { v, event ->
                if (roamMorphProgress > 0.5f) handleRoamBackTouch(v, event) else false
            }
        }
        dualGestureController = TabStripGestureController(
            isSingle = false,
            stripView = dualTabRow,
            indicator = dualIndicator,
            tabMap = dualTabViews,
            excludedCenterSlot = null,
        )
        dualTabRow.setOnTouchListener(dualGestureController)
        dualTabRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (dualIndicatorAnim?.isRunning != true &&
                !dualPhysicsRunning &&
                !dualGestureController.isDragging
            ) {
                snapIndicatorToSelected(isSingle = false)
            }
        }

        dualSpacer = View(context)

        dualOrbGlassView = createIslandGlassView()
        val dualVinylBundle = createVinylCoverBundle()
        dualProgressRing = dualVinylBundle.ring
        dualCoverImage = dualVinylBundle.cover
        dualCoverMotion = MiniPlayerCoverMotion(dualCoverImage)
        dualOrbVinylFace = FrameLayout(context).apply {
            addView(dualVinylBundle.host, LayoutParams(dp(48f), dp(48f), Gravity.CENTER))
        }

        dualOrbCountdownRing = CountdownRingView(context)
        val collapseCircle = View(context).apply {
            setBackgroundResource(R.drawable.bg_floating_nav_collapse_circle)
        }
        val collapseIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_down_24)
            imageTintList = ColorStateList.valueOf(activeColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        dualOrbCollapseGroup = FrameLayout(context).apply {
            addView(dualOrbCountdownRing, LayoutParams(dp(48f), dp(48f), Gravity.CENTER))
            addView(collapseCircle, LayoutParams(dp(38f), dp(38f), Gravity.CENTER))
            addView(collapseIcon, LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
        }
        dualOrbEqView = MiniEqualizerBarsView(context).apply {
            setBarColor(activeColor)
            visibility = GONE
        }
        dualOrbAltFace = FrameLayout(context).apply {
            alpha = 0f
            scaleX = 0.74f
            scaleY = 0.74f
            addView(dualOrbCollapseGroup, LayoutParams(dp(48f), dp(48f), Gravity.CENTER))
            addView(dualOrbEqView, LayoutParams(dp(22f), dp(18f), Gravity.CENTER))
        }

        dualOrbCard = createPillCard(heightPx = dp(58f), isCircle = true).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.floating_nav_cover_action)
            addView(dualOrbGlassView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(dualOrbVinylFace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(dualOrbAltFace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            attachCoverGestureController(this)
        }

        dualRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            visibility = GONE
        }
        rebuildDualRowOrder()
        dualLiquidDroplet.bindOverlayTargets(renderLayer = dualRow, targetCard = dualNavCard)

        addView(singlePillCard, LayoutParams(LayoutParams.MATCH_PARENT, dp(60f), Gravity.BOTTOM or Gravity.START))
        addView(dualRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(58f), Gravity.BOTTOM))
        // 液滴覆盖层以 0x0 加入并在 onLayout 铺满整个含留白画布，不撑大高度且彻底脱离卡片裁切
        addView(singleLiquidDroplet, LayoutParams(0, 0))
        addView(dualLiquidDroplet, LayoutParams(0, 0))

        applyTabVisualColors(highlightedTab = selectedTab, animate = false)
        applyAppearanceFromPrefs(forceNotifyBackdrop = false)
    }

    /** 实际岛体视觉高度（不含周围透明阴影留白）。 */
    fun visualIslandHeightPx(): Int =
        if (currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) dp(58f) else dp(60f)

    /** 返回当前形态用于功能引导镂空高亮的真实岛体视图（不含透明阴影留白）。 */
    fun guideHighlightViews(): List<View> =
        if (currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) {
            listOf(dualNavCard, dualOrbCard)
        } else {
            listOf(singlePillCard)
        }

    /** 仅判断触摸点是否落在真实悬浮岛体上，透明阴影留白穿透不拦截。 */
    fun isTouchingIsland(screenX: Float, screenY: Float): Boolean {
        if (!isVisible) return false
        return if (currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) {
            dualNavCard.drawerSwipeContains(screenX, screenY) ||
                (roamMorphProgress <= 0.5f && dualOrbCard.drawerSwipeContains(screenX, screenY))
        } else {
            singlePillCard.drawerSwipeContains(screenX, screenY)
        }
    }

    /**
     * 原地将单/双岛底栏锚定左侧平滑收拢为液态玻璃返回圆岛。
     * @param progress 0f = 正常导航栏，1f = 左侧正圆返回岛
     */
    fun setRoamMorphProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        roamMorphProgress = p
        if (p > 0.001f) {
            cancelPendingSingleTap()
            singleGestureController.cancel()
            dualGestureController.cancel()
            stopDropletPhysicsLoops()
        }

        val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(dp(60f))
        val tabFade = (1f - p / 0.45f).coerceIn(0f, 1f)
        val tabShiftX = -dpF(24f) * (1f - tabFade)
        val backP = ((p - 0.40f) / 0.60f).coerceIn(0f, 1f)
        val orbP = (p / 0.55f).coerceIn(0f, 1f)
        val dropletActive = isDropletInteractionActive()
        val landscapeShift = PmAdaptiveMetrics.isLandscape(context)
        val clipCard = !dropletActive || p > 0.45f
        singlePillCard.clipToOutline = clipCard
        singlePillCard.clipChildren = clipCard
        dualNavCard.clipToOutline = clipCard
        dualNavCard.clipChildren = clipCard

        // --- Single Island ---
        if (p <= 0.001f) {
            if (singlePillCard.layoutParams.width != LayoutParams.MATCH_PARENT) {
                singlePillCard.updateLayoutParams { width = LayoutParams.MATCH_PARENT }
            }
            singlePillCard.scaleX = 1f
            singlePillCard.scaleY = 1f
            singlePillCard.translationX = 0f
        } else {
            val orbDia = dp(60f)
            val targetW = (contentW + (orbDia - contentW) * p).roundToInt().coerceAtLeast(orbDia)
            if (singlePillCard.layoutParams.width != targetW) {
                singlePillCard.updateLayoutParams { width = targetW }
            }
            singlePillCard.translationX = if (landscapeShift) {
                ((contentW - orbDia) * 0.5f).coerceAtLeast(0f) * p
            } else {
                0f
            }
        }
        singleRow.alpha = tabFade
        singleRow.translationX = tabShiftX
        singleRow.visibility = if (tabFade <= 0.001f) INVISIBLE else VISIBLE
        singleIndicator.alpha = tabFade
        singleLiquidDroplet.alpha = tabFade
        if (p > 0.45f) {
            singleLiquidDroplet.visibility = GONE
        } else if (dropletActive && currentStyle == SettingsPrefs.BottomNavStyle.SingleIsland) {
            singleLiquidDroplet.visibility = VISIBLE
        }
        singleRoamBackIcon.isVisible = backP > 0.01f
        singleRoamBackIcon.alpha = backP
        singleRoamBackIcon.translationX = dpF(10f) * (1f - backP)

        // --- Dual Island ---
        if (p <= 0.001f) {
            dualNavCard.updateLayoutParams<LinearLayout.LayoutParams> {
                width = 0
                weight = 1f
            }
            dualNavCard.scaleX = 1f
            dualNavCard.scaleY = 1f
            dualNavCard.translationX = 0f
            dualSpacer.updateLayoutParams<LinearLayout.LayoutParams> { width = dp(10f) }
            dualOrbCard.updateLayoutParams<LinearLayout.LayoutParams> { width = dp(58f) }
            dualOrbCard.visibility = VISIBLE
            dualOrbCard.alpha = 1f
            dualOrbCard.scaleX = 1f
            dualOrbCard.scaleY = 1f
            dualOrbCard.translationX = 0f
        } else {
            val dualOrbSize = dp(58f)
            val fullNavW = (contentW - dualOrbSize - dp(10f)).coerceAtLeast(dualOrbSize)
            val targetNavW = (fullNavW + (dualOrbSize - fullNavW) * p).roundToInt().coerceAtLeast(dualOrbSize)
            dualNavCard.updateLayoutParams<LinearLayout.LayoutParams> {
                width = targetNavW
                weight = 0f
            }
            dualNavCard.translationX = if (landscapeShift) {
                ((contentW - dualOrbSize) * 0.5f).coerceAtLeast(0f) * p
            } else {
                0f
            }
            dualSpacer.updateLayoutParams<LinearLayout.LayoutParams> {
                width = (dp(10f) * (1f - orbP)).roundToInt()
            }
            if (coverPosition == SettingsPrefs.BottomNavCoverPosition.Left) {
                val leftOrbFade = (1f - orbP * 1.35f).coerceIn(0f, 1f)
                dualOrbCard.updateLayoutParams<LinearLayout.LayoutParams> {
                    width = (dualOrbSize * (1f - orbP)).roundToInt()
                }
                dualOrbCard.translationX = 0f
                dualOrbCard.isVisible = orbP < 0.74f
                dualOrbCard.alpha = leftOrbFade
            } else {
                dualOrbCard.updateLayoutParams<LinearLayout.LayoutParams> { width = dualOrbSize }
                dualOrbCard.translationX = -dpF(110f) * orbP
                dualOrbCard.visibility = if (orbP >= 0.98f) INVISIBLE else VISIBLE
                dualOrbCard.alpha = 1f - orbP
            }
            val orbScale = 1f - 0.5f * orbP
            dualOrbCard.scaleX = orbScale
            dualOrbCard.scaleY = orbScale
        }
        dualTabRow.alpha = tabFade
        dualTabRow.translationX = tabShiftX
        dualTabRow.visibility = if (tabFade <= 0.001f) INVISIBLE else VISIBLE
        dualIndicator.alpha = tabFade
        dualLiquidDroplet.alpha = tabFade
        if (p > 0.45f) {
            dualLiquidDroplet.visibility = GONE
        } else if (dropletActive && currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) {
            dualLiquidDroplet.visibility = VISIBLE
        }
        dualRoamBackIcon.isVisible = backP > 0.01f
        dualRoamBackIcon.alpha = backP
        dualRoamBackIcon.translationX = dpF(10f) * (1f - backP)

        // 暗底高通透折射染色
        val wantDark = p > 0.35f
        if (wantDark != roamDarkSurfaceApplied) {
            roamDarkSurfaceApplied = wantDark
            if (wantDark) {
                singleLiquidDroplet.backdropSampleTint = Color.TRANSPARENT
                dualLiquidDroplet.backdropSampleTint = Color.TRANSPARENT
                listOf(singleGlassView, dualNavGlassView).forEach { glass ->
                    glass.forceDarkSurface = true
                    glass.setSurfaceColors(ROAM_DARK_GLASS_TINT, ROAM_DARK_FALLBACK_BG)
                }
            } else {
                listOf(singleGlassView, dualNavGlassView).forEach { glass ->
                    glass.forceDarkSurface = false
                }
                applyAppearanceFromPrefs(forceNotifyBackdrop = visibility == VISIBLE)
            }
        }

        if (p <= 0.001f) {
            post {
                if (!singleGestureController.isDragging && !singlePhysicsRunning && singleIndicatorAnim?.isRunning != true) {
                    snapIndicatorToSelected(isSingle = true)
                }
                if (!dualGestureController.isDragging && !dualPhysicsRunning && dualIndicatorAnim?.isRunning != true) {
                    snapIndicatorToSelected(isSingle = false)
                }
            }
        } else if (p >= 0.999f) {
            if (singlePillCard.isVisible) {
                singlePillCard.invalidateOutline()
                singleGlassView.invalidateOutline()
            }
            if (dualRow.isVisible) {
                dualNavCard.invalidateOutline()
                dualNavGlassView.invalidateOutline()
            }
            post {
                if (roamMorphProgress >= 0.999f) {
                    notifyBackdropChanged()
                    invalidate()
                }
            }
        }
        notifyBackdropChanged()
        invalidate()
    }

    fun configure(
        style: SettingsPrefs.BottomNavStyle,
        coverPosition: SettingsPrefs.BottomNavCoverPosition,
        persistentMiniPlayer: Boolean,
        coverOpenPlayerMode: SettingsPrefs.BottomNavCoverOpenPlayerMode =
            SettingsPrefs.getBottomNavCoverOpenPlayerMode(context),
        tapHapticEnabled: Boolean = SettingsPrefs.isBottomNavTapHapticEnabled(context),
        longPressHapticEnabled: Boolean = SettingsPrefs.isBottomNavLongPressHapticEnabled(context),
        dragHapticEnabled: Boolean = SettingsPrefs.isBottomNavDragHapticEnabled(context),
    ) {
        val styleChanged = !configuredOnce || currentStyle != style
        val posChanged = !configuredOnce || this.coverPosition != coverPosition
        val persistChanged = !configuredOnce || this.persistentMiniPlayer != persistentMiniPlayer
        val openModeChanged = !configuredOnce || this.coverOpenPlayerMode != coverOpenPlayerMode
        val effect = SettingsPrefs.getBottomNavEffect(context)
        val effectChanged = lastEffect != effect
        val nextSensorEnabled = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(context)
        val sensorChanged = sensorHighlightEnabled != nextSensorEnabled

        configuredOnce = true
        currentStyle = style
        this.coverPosition = coverPosition
        this.persistentMiniPlayer = persistentMiniPlayer
        this.coverOpenPlayerMode = coverOpenPlayerMode
        this.tapHapticEnabled = tapHapticEnabled
        this.longPressHapticEnabled = longPressHapticEnabled
        this.dragHapticEnabled = dragHapticEnabled
        this.sensorHighlightEnabled = nextSensorEnabled
        if (openModeChanged && coverOpenPlayerMode != SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap) {
            cancelPendingSingleTap()
            tapStateMachine.reset()
        }

        if (!styleChanged && !posChanged && !persistChanged && !effectChanged && !sensorChanged) {
            return
        }

        singlePillCard.isVisible = style == SettingsPrefs.BottomNavStyle.SingleIsland
        dualRow.isVisible = style == SettingsPrefs.BottomNavStyle.DualIsland

        if (posChanged || styleChanged) {
            rebuildDualRowOrder()
        }
        if (persistChanged || styleChanged) {
            syncDualAltContent()
        }
        applyAppearanceFromPrefs(forceNotifyBackdrop = visibility == VISIBLE, effect = effect)
        setMiniPlayerExpandProgress(expandProgress)
        post {
            if (!singleGestureController.isDragging && !singlePhysicsRunning && singleIndicatorAnim?.isRunning != true) {
                snapIndicatorToSelected(isSingle = true)
            }
            if (!dualGestureController.isDragging && !dualPhysicsRunning && dualIndicatorAnim?.isRunning != true) {
                snapIndicatorToSelected(isSingle = false)
            }
            invalidate()
        }
        syncAnimationsActive()
    }

    fun setMineBadgeCount(count: Int) {
        val text = cn.partialy.pm.ui.im.ImFormatters.formatBadgeCount(count)
        listOf(singleTabViews[Tab.MINE]?.badge, dualTabViews[Tab.MINE]?.badge).forEach { badge ->
            if (badge == null) return@forEach
            badge.text = text
            badge.isVisible = text.isNotEmpty()
        }
        invalidateActiveDroplet()
    }

    fun setSelectedTab(tab: Tab, animate: Boolean = true) {
        val changed = selectedTab != tab
        selectedTab = tab
        if (singleGestureController.isDragging || dualGestureController.isDragging) {
            return
        }
        applyTabVisualColors(highlightedTab = selectedTab, animate = animate && changed)
        if (currentStyle == SettingsPrefs.BottomNavStyle.SingleIsland) {
            if (isDropletInteractionActive()) {
                if (animate && changed && singleIndicatorInitialized) {
                    animateIndicatorToTab(isSingle = true, tab = selectedTab)
                } else if (changed || !singlePhysicsRunning) {
                    snapIndicatorToSelected(isSingle = true)
                }
            } else if (animate && changed && singleIndicatorInitialized) {
                animateIndicatorToTab(isSingle = true, tab = selectedTab)
            } else if (changed || singleIndicatorAnim?.isRunning != true) {
                snapIndicatorToSelected(isSingle = true)
            }
        } else if (currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) {
            if (isDropletInteractionActive()) {
                if (animate && changed && dualIndicatorInitialized) {
                    animateIndicatorToTab(isSingle = false, tab = selectedTab)
                } else if (changed || !dualPhysicsRunning) {
                    snapIndicatorToSelected(isSingle = false)
                }
            } else if (animate && changed && dualIndicatorInitialized) {
                animateIndicatorToTab(isSingle = false, tab = selectedTab)
            } else if (changed || dualIndicatorAnim?.isRunning != true) {
                snapIndicatorToSelected(isSingle = false)
            }
        }
    }

    /** 0f = 迷你播放器收起，1f = 迷你播放器完全展开。 */
    fun setMiniPlayerExpandProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        expandProgress = p

        // Single Island: 中央封面槽位如 macOS Dock 图标收拢，4 Tab 丝滑靠拢均分
        val targetSlotWidth = FloatingBottomNavMotionSpec.singleCenterSlotWidth(p, singleCenterExpandedWidthPx)
        if (singleCenterSlot.layoutParams.width != targetSlotWidth) {
            singleCenterSlot.updateLayoutParams<LinearLayout.LayoutParams> {
                width = targetSlotWidth
            }
            if (isDropletInteractionActive()) {
                post {
                    updateSingleCoverObstacle()
                    if (!singleGestureController.isDragging && !singlePhysicsRunning) {
                        snapIndicatorToSelected(isSingle = true)
                    }
                    singleLiquidDroplet.invalidate()
                }
            }
        }
        val coverAlpha = FloatingBottomNavMotionSpec.singleCenterCoverAlpha(p)
        singleCoverBtn.alpha = coverAlpha
        val coverScale = 0.70f + 0.30f * (1f - p)
        singleCoverBtn.scaleX = coverScale
        singleCoverBtn.scaleY = coverScale
        singleCoverBtn.translationY = -dpF(10f) * p
        singleCoverBtn.isEnabled = p < 0.5f

        // Dual Island: 圆形封面岛与收起按钮/频谱柔顺交叉缩放旋转过渡
        val orbCoverAlpha = FloatingBottomNavMotionSpec.dualOrbCoverAlpha(p)
        val orbAltAlpha = FloatingBottomNavMotionSpec.dualOrbAltAlpha(p)
        dualOrbVinylFace.alpha = orbCoverAlpha
        val vinylScale = 0.74f + 0.26f * (1f - p)
        dualOrbVinylFace.scaleX = vinylScale
        dualOrbVinylFace.scaleY = vinylScale
        dualOrbVinylFace.translationY = -dpF(6f) * p

        dualOrbAltFace.alpha = orbAltAlpha
        val altScale = 0.74f + 0.26f * p
        dualOrbAltFace.scaleX = altScale
        dualOrbAltFace.scaleY = altScale
        dualOrbAltFace.rotation = -14f * (1f - p)

        syncDualAltContent()
        syncAnimationsActive()
    }

    fun startOrbCollapseCountdown(durationMs: Long = FloatingBottomNavMotionSpec.AUTO_COLLAPSE_DURATION_MS) {
        dualOrbCountdownRing.startCountdown(durationMs, onFinished = null)
    }

    fun cancelOrbCollapseCountdown() {
        dualOrbCountdownRing.cancelCountdown()
    }

    fun setHostActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        if (!active) {
            cancelPendingSingleTap()
            singleGestureController.cancel()
            dualGestureController.cancel()
        }
        syncLightSensorRegistration()
        syncAnimationsActive()
    }

    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSource === source && backdropExclude === excludeBranch) return
        backdropSource = source
        backdropExclude = excludeBranch
        singleGlassView.bindBackdropSource(source, excludeBranch)
        dualNavGlassView.bindBackdropSource(source, excludeBranch)
        dualOrbGlassView.bindBackdropSource(source, excludeBranch)
        singleLiquidDroplet.bindBackdropSource(source, excludeBranch)
        dualLiquidDroplet.bindBackdropSource(source, excludeBranch)
    }

    private fun isLiquidGlassActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun isFrostedLensActive(): Boolean =
        lastEffect == SettingsPrefs.BottomNavEffect.Frosted

    private fun isDropletInteractionActive(): Boolean =
        isLiquidGlassActive() || isFrostedLensActive()

    internal fun usesLiveMotionBackdrop(): Boolean = isFrostedLensActive()

    private fun invalidateActiveDroplet() {
        if (!isDropletInteractionActive()) return
        if (singlePillCard.isVisible) singleLiquidDroplet.invalidate()
        if (dualRow.isVisible) dualLiquidDroplet.invalidate()
    }

    private fun updateSingleCoverObstacle() {
        if (singleCenterSlot.width > dp(4f) && expandProgress < 0.85f) {
            singleDropletPhysics.setCoverObstacle(
                left = singleCenterSlot.left.toFloat(),
                right = singleCenterSlot.right.toFloat(),
            )
        } else {
            singleDropletPhysics.setCoverObstacle(Float.NaN, Float.NaN)
        }
    }

    private fun startDropletPhysicsLoop(isSingle: Boolean) {
        if (!isAttachedToWindow) return
        if (isSingle) {
            if (!singlePhysicsRunning) {
                singlePhysicsRunning = true
                singlePhysicsLastMs = SystemClock.uptimeMillis()
                postOnAnimation(singlePhysicsTick)
            }
        } else {
            if (!dualPhysicsRunning) {
                dualPhysicsRunning = true
                dualPhysicsLastMs = SystemClock.uptimeMillis()
                postOnAnimation(dualPhysicsTick)
            }
        }
    }

    private fun stopDropletPhysicsLoops() {
        removeCallbacks(singlePhysicsTick)
        removeCallbacks(dualPhysicsTick)
        singlePhysicsRunning = false
        dualPhysicsRunning = false
        singleDropletPhysics.releaseSurface(animate = false)
        dualDropletPhysics.releaseSurface(animate = false)
        applyLiquidSurfaceMotion(isSingle = true)
        applyLiquidSurfaceMotion(isSingle = false)
    }

    private fun applyLiquidSurfaceMotion(isSingle: Boolean) {
        val glass = if (isSingle) singleGlassView else dualNavGlassView
        if (glass.width <= 0 || glass.height <= 0) return
        val physics = if (isSingle) singleDropletPhysics else dualDropletPhysics
        val expansion = physics.surfaceExpansion
        val scaleX = 1f + dpF(9f) * expansion / glass.width
        val scaleY = 1f + dpF(4.6f) * expansion / glass.height
        val shift = dpF(3.2f) * physics.surfaceShift
        if (glass.scaleX == scaleX && glass.scaleY == scaleY && glass.translationX == shift) return

        // 只变换玻璃层，Tab 的绘制位置和手势坐标仍使用布局坐标。
        glass.scaleX = scaleX
        glass.scaleY = scaleY
        glass.translationX = shift
        glass.notifyBackdropChanged()
        invalidate()
    }

    private fun resetLightDirectionsToDefault() {
        val dx = PmGlassLightController.DEFAULT_X
        val dy = PmGlassLightController.DEFAULT_Y
        singleGlassView.updateLiquidLightDirection(dx, dy)
        dualNavGlassView.updateLiquidLightDirection(dx, dy)
        dualOrbGlassView.updateLiquidLightDirection(dx, dy)
        singleLiquidDroplet.updateLightDirection(dx, dy)
        dualLiquidDroplet.updateLightDirection(dx, dy)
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
                    displayRotationProvider = { display?.rotation ?: android.view.Surface.ROTATION_0 },
                )
            }
        } else {
            if (lightSensorRegistered) {
                lightSensorRegistered = false
                PmGlassLightController.unregister(lightDirectionListener)
            }
            resetLightDirectionsToDefault()
        }
    }

    private fun applyAppearanceFromPrefs(
        forceNotifyBackdrop: Boolean,
        effect: SettingsPrefs.BottomNavEffect = SettingsPrefs.getBottomNavEffect(context),
    ) {
        refreshShadowPaints()
        lastEffect = effect
        roamDarkSurfaceApplied = false
        val liquidActive = effect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val frostedLensActive = effect == SettingsPrefs.BottomNavEffect.Frosted
        val dropletActive = liquidActive || frostedLensActive
        val dropletRenderMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PmBottomNavLiquidDroplet.RenderMode.LIQUID_REFRACTION
        } else {
            PmBottomNavLiquidDroplet.RenderMode.FROSTED_LENS
        }
        val night = isNightTheme()
        val glassTint = ContextCompat.getColor(context, R.color.floating_nav_glass_surface)
        val frostedTint = if (frostedLensActive) ContextCompat.getColor(context, R.color.bottom_chrome_frosted_tint) else null
        val solidBg = ContextCompat.getColor(context, R.color.floating_nav_solid_surface)
        val fallbackBg = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)
        singleLiquidDroplet.setFallbackBaseColor(fallbackBg)
        dualLiquidDroplet.setFallbackBaseColor(fallbackBg)
        singleLiquidDroplet.backdropSampleTint = frostedTint ?: Color.TRANSPARENT
        dualLiquidDroplet.backdropSampleTint = frostedTint ?: Color.TRANSPARENT
        singleLiquidDroplet.renderMode = dropletRenderMode
        dualLiquidDroplet.renderMode = dropletRenderMode
        singlePillCard.clipToOutline = !dropletActive
        singlePillCard.clipChildren = !dropletActive
        dualNavCard.clipToOutline = !dropletActive
        dualNavCard.clipChildren = !dropletActive
        singleGlassView.clipToOutline = dropletActive
        dualNavGlassView.clipToOutline = dropletActive
        dualOrbGlassView.clipToOutline = dropletActive
        listOf(singleGlassView, dualNavGlassView, dualOrbGlassView).forEach { glass ->
            glass.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            glass.edgeFeatherEnabled = false
            glass.liquidGlassEnabled = liquidActive
            glass.frostedLensEnabled = frostedLensActive
            glass.frostedLensTintOverride = frostedTint
            glass.frostedGlassEnabled = effect != SettingsPrefs.BottomNavEffect.Classic
            glass.setSurfaceColors(glassTint, solidBg)
            glass.glassProgress = 1f
            glass.bindBackdropSource(backdropSource, backdropExclude)
            if (forceNotifyBackdrop && visibility == VISIBLE) {
                glass.notifyBackdropChanged()
            }
        }

        if (dropletActive) {
            singlePillCard.foreground = null
            dualNavCard.foreground = null
            dualOrbCard.foreground = null
            singleIndicator.visibility = INVISIBLE
            dualIndicator.visibility = INVISIBLE
            singleLiquidDroplet.visibility = if (currentStyle == SettingsPrefs.BottomNavStyle.SingleIsland) VISIBLE else GONE
            dualLiquidDroplet.visibility = if (currentStyle == SettingsPrefs.BottomNavStyle.DualIsland) VISIBLE else GONE
            singleLiquidDroplet.setNightTheme(night)
            dualLiquidDroplet.setNightTheme(night)
            singleLiquidDroplet.bindBackdropSource(backdropSource, backdropExclude)
            dualLiquidDroplet.bindBackdropSource(backdropSource, backdropExclude)
            updateSingleCoverObstacle()
            snapIndicatorToSelected(isSingle = true)
            snapIndicatorToSelected(isSingle = false)
        } else {
            stopDropletPhysicsLoops()
            singlePillCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            dualNavCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_pill_stroke)
            dualOrbCard.foreground = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_orb_stroke)
            singleLiquidDroplet.visibility = GONE
            dualLiquidDroplet.visibility = GONE
            singleIndicator.visibility = VISIBLE
            dualIndicator.visibility = VISIBLE
        }

        syncLightSensorRegistration()
        invalidate()
    }

    fun setSamplingTranslationYOffset(offsetPx: Float) {
        singleGlassView.samplingTranslationYOffset = offsetPx
        dualNavGlassView.samplingTranslationYOffset = offsetPx
        dualOrbGlassView.samplingTranslationYOffset = offsetPx
        singleLiquidDroplet.samplingTranslationYOffset = offsetPx
        dualLiquidDroplet.samplingTranslationYOffset = offsetPx
    }

    fun notifyBackdropChanged() {
        if (visibility != VISIBLE) return
        if (singlePillCard.isVisible) {
            singleGlassView.notifyBackdropChanged()
        }
        if (dualRow.isVisible) {
            dualNavGlassView.notifyBackdropChanged()
            dualOrbGlassView.notifyBackdropChanged()
        }
        invalidateActiveDroplet()
    }

    fun setBackdropRecordingPaused(paused: Boolean) {
        singleGlassView.setBackdropRecordingPaused(paused)
        dualNavGlassView.setBackdropRecordingPaused(paused)
        dualOrbGlassView.setBackdropRecordingPaused(paused)
    }

    fun updateCoverArtwork(data: Any?, keepPrevious: Boolean) {
        listOf(singleCoverImage, dualCoverImage).forEach { image ->
            val previous = image.drawable.takeIf { keepPrevious }
            if (data == null) {
                image.load(R.drawable.default_music_cover)
            } else {
                image.load(data) {
                    if (previous != null) placeholder(previous) else placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
            }
        }
    }

    fun clearCoverArtwork() {
        singleCoverImage.dispose()
        dualCoverImage.dispose()
        singleCoverImage.load(R.drawable.default_music_cover)
        dualCoverImage.load(R.drawable.default_music_cover)
    }

    fun updatePlaybackState(
        songKey: String?,
        isPlaying: Boolean,
        playbackState: Int,
        playWhenReady: Boolean,
        snapshot: PlaybackClockSnapshot?,
    ) {
        latestSongKey = songKey
        latestIsPlaying = isPlaying
        latestPlaybackState = playbackState
        latestPlayWhenReady = playWhenReady
        latestSnapshot = snapshot

        singleCoverMotion.reconcile(songKey, isPlaying)
        dualCoverMotion.reconcile(songKey, isPlaying)
        snapshot?.let { snap ->
            singleProgressRing.setPlaybackSnapshot(snap, playbackState, playWhenReady)
            dualProgressRing.setPlaybackSnapshot(snap, playbackState, playWhenReady)
        }
        dualOrbEqView.setPlaying(isPlaying && hostActive && dualOrbEqView.isVisible)
    }

    fun updatePlaybackClock(snapshot: PlaybackClockSnapshot) {
        latestSnapshot = snapshot
        singleProgressRing.setPlaybackSnapshot(snapshot, latestPlaybackState, latestPlayWhenReady)
        dualProgressRing.setPlaybackSnapshot(snapshot, latestPlaybackState, latestPlayWhenReady)
    }

    fun applyAccentColors(@ColorInt primary: Int, @ColorInt light: Int, @ColorInt head: Int) {
        val night = isNightTheme()
        singleProgressRing.setAccentColors(primary, light, head, night)
        dualProgressRing.setAccentColors(primary, light, head, night)
        dualOrbCountdownRing.setAccentColors(primary, light, night)
        dualOrbEqView.setBarColor(if (night) light else primary)
    }

    fun release() {
        stopDropletPhysicsLoops()
        if (lightSensorRegistered) {
            lightSensorRegistered = false
            PmGlassLightController.unregister(lightDirectionListener)
        }
        cancelPendingSingleTap()
        singleGestureController.cancel()
        dualGestureController.cancel()
        singleIndicator.resetLiquidDrag()
        dualIndicator.resetLiquidDrag()
        singleLiquidDroplet.release()
        dualLiquidDroplet.release()
        singleIndicatorAnim?.cancel()
        singleIndicatorAnim = null
        dualIndicatorAnim?.cancel()
        dualIndicatorAnim = null
        dualOrbCountdownRing.cancelCountdown()
        dualOrbEqView.setPlaying(false)
        singleCoverMotion.release()
        dualCoverMotion.release()
        singleProgressRing.release()
        dualProgressRing.release()
        singleCoverImage.dispose()
        dualCoverImage.dispose()
        bindBackdropSource(null, null)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val fullW = (right - left).coerceAtLeast(0)
        val fullH = (bottom - top).coerceAtLeast(0)
        if (fullW > 0 && fullH > 0) {
            val wSpec = MeasureSpec.makeMeasureSpec(fullW, MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(fullH, MeasureSpec.EXACTLY)
            singleLiquidDroplet.measure(wSpec, hSpec)
            singleLiquidDroplet.layout(0, 0, fullW, fullH)
            dualLiquidDroplet.measure(wSpec, hSpec)
            dualLiquidDroplet.layout(0, 0, fullW, fullH)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (singlePillCard.isVisible && singlePillCard.width > 0 && singlePillCard.height > 0) {
            drawOuterSoftShadow(canvas, singlePillCard, singleGlassView, offsetX = 0f, offsetY = 0f)
        } else if (dualRow.isVisible && dualRow.width > 0 && dualRow.height > 0) {
            val rowX = dualRow.left + dualRow.translationX
            val rowY = dualRow.top + dualRow.translationY
            if (dualNavCard.width > 0 && dualNavCard.height > 0) {
                drawOuterSoftShadow(canvas, dualNavCard, dualNavGlassView, offsetX = rowX, offsetY = rowY)
            }
            if (dualOrbCard.isVisible && dualOrbCard.alpha > 0.01f && dualOrbCard.width > 0 && dualOrbCard.height > 0) {
                drawOuterSoftShadow(canvas, dualOrbCard, dualOrbGlassView, offsetX = rowX, offsetY = rowY)
            }
        }
        super.dispatchDraw(canvas)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshShadowPaints()
        val night = isNightTheme()
        singleLiquidDroplet.setNightTheme(night)
        dualLiquidDroplet.setNightTheme(night)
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
        cancelPendingSingleTap()
        singleGestureController.cancel()
        dualGestureController.cancel()
        stopDropletPhysicsLoops()
        dualOrbEqView.setPlaying(false)
        super.onDetachedFromWindow()
    }

    private fun drawOuterSoftShadow(canvas: Canvas, card: View, glass: View, offsetX: Float, offsetY: Float) {
        val left = offsetX + card.left + card.translationX
        val top = offsetY + card.top + card.translationY
        val w = card.width.toFloat()
        val h = card.height.toFloat()
        val cx = left + w * 0.5f
        val cy = top + h * 0.5f
        val inset = if (isLiquidGlassActive()) PmBottomNavGlassShape.CONTOUR_INSET_PX else 0f
        val halfW = (w * 0.5f - inset) * card.scaleX
        val halfH = (h * 0.5f - inset) * card.scaleY

        shadowRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val radius = minOf(shadowRect.width(), shadowRect.height()) * 0.5f
        if (radius <= 0f) return

        shadowClipPath.rewind()
        shadowClipPath.addRoundRect(shadowRect, radius, radius, Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.translate(glass.translationX, 0f)
        canvas.scale(glass.scaleX, glass.scaleY, cx, cy)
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

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun isDualExpandedCollapseState(): Boolean =
        currentStyle == SettingsPrefs.BottomNavStyle.DualIsland &&
            !persistentMiniPlayer && expandProgress > 0.5f

    private fun handleCoverClick() {
        val isDualExpanded = isDualExpandedCollapseState()
        val now = SystemClock.uptimeMillis()
        val decision = tapStateMachine.onTap(
            nowMs = now,
            persistent = if (isDualExpanded) false else persistentMiniPlayer,
            openPlayerMode = if (isDualExpanded) {
                SettingsPrefs.BottomNavCoverOpenPlayerMode.Off
            } else {
                coverOpenPlayerMode
            },
        )
        when (decision) {
            FloatingNavCoverTapStateMachine.Decision.OPEN_PLAYER_PERSISTENT_TAP,
            FloatingNavCoverTapStateMachine.Decision.OPEN_PLAYER_DOUBLE_TAP,
            -> {
                cancelPendingSingleTap()
                onOpenPlayer?.invoke()
            }
            FloatingNavCoverTapStateMachine.Decision.IMMEDIATE_SINGLE_TAP -> {
                cancelPendingSingleTap()
                if (isDualExpanded) onCollapseRequested?.invoke() else onToggleMiniPlayer?.invoke()
            }
            FloatingNavCoverTapStateMachine.Decision.SCHEDULE_SINGLE_TAP -> {
                schedulePendingSingleTap {
                    if (isDualExpanded) onCollapseRequested?.invoke() else onToggleMiniPlayer?.invoke()
                }
            }
        }
    }

    private fun schedulePendingSingleTap(action: () -> Unit) {
        cancelPendingSingleTap()
        val runnable = Runnable {
            pendingSingleTapRunnable = null
            if (tapStateMachine.confirmPendingSingleTap(SystemClock.uptimeMillis())) {
                action()
            }
        }
        pendingSingleTapRunnable = runnable
        postDelayed(runnable, FloatingNavCoverTapStateMachine.DEFAULT_DOUBLE_TAP_WINDOW_MS)
    }

    private fun cancelPendingSingleTap() {
        pendingSingleTapRunnable?.let {
            removeCallbacks(it)
            pendingSingleTapRunnable = null
        }
    }

    private fun rebuildDualRowOrder() {
        dualRow.removeAllViews()
        val navLp = LinearLayout.LayoutParams(0, dp(58f), 1f)
        val spacerLp = LinearLayout.LayoutParams(dp(10f), 1)
        val orbLp = LinearLayout.LayoutParams(dp(58f), dp(58f))
        if (coverPosition == SettingsPrefs.BottomNavCoverPosition.Left) {
            dualRow.addView(dualOrbCard, orbLp)
            dualRow.addView(dualSpacer, spacerLp)
            dualRow.addView(dualNavCard, navLp)
        } else {
            dualRow.addView(dualNavCard, navLp)
            dualRow.addView(dualSpacer, spacerLp)
            dualRow.addView(dualOrbCard, orbLp)
        }
        if (isDropletInteractionActive()) {
            dualLiquidDroplet.invalidate()
        }
    }

    private fun syncDualAltContent() {
        val showEq = currentStyle == SettingsPrefs.BottomNavStyle.DualIsland && persistentMiniPlayer
        dualOrbEqView.isVisible = showEq
        dualOrbCollapseGroup.isVisible = !showEq
        dualOrbEqView.setPlaying(showEq && hostActive && latestIsPlaying && expandProgress > 0.5f)
    }

    private fun syncAnimationsActive() {
        val singleVinylActive = hostActive &&
            visibility == VISIBLE &&
            currentStyle == SettingsPrefs.BottomNavStyle.SingleIsland &&
            expandProgress < 0.85f
        val dualVinylActive = hostActive &&
            visibility == VISIBLE &&
            currentStyle == SettingsPrefs.BottomNavStyle.DualIsland &&
            expandProgress < 0.85f

        singleCoverMotion.setActive(singleVinylActive)
        singleProgressRing.setActive(singleVinylActive)
        dualCoverMotion.setActive(dualVinylActive)
        dualProgressRing.setActive(dualVinylActive)
        dualOrbEqView.setPlaying(
            hostActive &&
                visibility == VISIBLE &&
                currentStyle == SettingsPrefs.BottomNavStyle.DualIsland &&
                persistentMiniPlayer &&
                latestIsPlaying &&
                expandProgress > 0.5f,
        )
    }

    private fun applyTabVisualColors(highlightedTab: Tab, animate: Boolean) {
        val active = activeColor
        val inactive = inactiveColor
        val allowAnim = animate && ValueAnimator.areAnimatorsEnabled()
        listOf(singleTabViews, dualTabViews).forEach { map ->
            map.forEach { (tab, holder) ->
                val selected = tab == highlightedTab
                val color = if (selected) active else inactive
                holder.icon.imageTintList = ColorStateList.valueOf(color)
                holder.label.setTextColor(color)
                holder.label.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

                val targetIconScale = if (selected) 1.07f else 1f
                val targetIconTy = if (selected) -dpF(1.2f) else 0f
                if (allowAnim) {
                    holder.icon.animate().cancel()
                    holder.icon.animate()
                        .scaleX(targetIconScale)
                        .scaleY(targetIconScale)
                        .translationY(targetIconTy)
                        .setDuration(FloatingBottomNavMotionSpec.TAB_LIFT_DURATION_MS)
                        .setInterpolator(MAC_DOCK_EASE)
                        .start()
                } else {
                    holder.icon.animate().cancel()
                    holder.icon.scaleX = targetIconScale
                    holder.icon.scaleY = targetIconScale
                    holder.icon.translationY = targetIconTy
                }
            }
        }
        invalidateActiveDroplet()
    }

    private fun snapIndicatorToSelected(isSingle: Boolean) {
        val holder = (if (isSingle) singleTabViews else dualTabViews)[selectedTab] ?: return
        val indicator = if (isSingle) singleIndicator else dualIndicator
        val targetView = holder.container
        if (targetView.width <= 0) return
        val targetLeft = targetView.left.toFloat()
        val targetWidth = targetView.width
        if (isDropletInteractionActive()) {
            val physics = if (isSingle) singleDropletPhysics else dualDropletPhysics
            val droplet = if (isSingle) singleLiquidDroplet else dualLiquidDroplet
            physics.snapTo(targetLeft + targetWidth * 0.5f, targetWidth.toFloat())
            applyLiquidSurfaceMotion(isSingle)
            droplet.updateDropletState(physics.snapshot())
        }
        if (indicator.layoutParams.width != targetWidth) {
            indicator.updateLayoutParams { width = targetWidth }
        }
        indicator.translationX = targetLeft
        if (isSingle) singleIndicatorInitialized = true else dualIndicatorInitialized = true
    }

    private fun animateIndicatorToTab(isSingle: Boolean, tab: Tab) {
        val holder = (if (isSingle) singleTabViews else dualTabViews)[tab] ?: return
        val indicator = if (isSingle) singleIndicator else dualIndicator
        val targetView = holder.container
        if (targetView.width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            snapIndicatorToSelected(isSingle)
            return
        }
        if (isDropletInteractionActive()) {
            val physics = if (isSingle) singleDropletPhysics else dualDropletPhysics
            val droplet = if (isSingle) singleLiquidDroplet else dualLiquidDroplet
            physics.onTapSwitchTo(
                targetCenterX = targetView.left + targetView.width * 0.5f,
                targetWidth = targetView.width.toFloat(),
                animate = true,
            )
            droplet.updateDropletState(physics.snapshot())
            startDropletPhysicsLoop(isSingle)
            if (indicator.layoutParams.width != targetView.width) {
                indicator.updateLayoutParams { width = targetView.width }
            }
            indicator.translationX = targetView.left.toFloat()
            return
        }
        val startX = indicator.translationX
        val startW = indicator.layoutParams.width.takeIf { it > 0 } ?: targetView.width
        val endX = targetView.left.toFloat()
        val endW = targetView.width

        if (isSingle) singleIndicatorAnim?.cancel() else dualIndicatorAnim?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FloatingBottomNavMotionSpec.INDICATOR_SLIDE_DURATION_MS
            interpolator = MAC_DOCK_EASE
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                val rawFraction = va.animatedFraction
                indicator.translationX = startX + (endX - startX) * f
                val w = (startW + (endW - startW) * f).roundToInt().coerceAtLeast(1)
                if (indicator.layoutParams.width != w) {
                    indicator.updateLayoutParams { width = w }
                }
                indicator.pivotX = w * 0.5f
                if (indicator.height > 0) indicator.pivotY = indicator.height * 0.5f
                val pulse = sin(rawFraction * PI).toFloat()
                indicator.scaleX = 1f + 0.07f * pulse
                indicator.scaleY = 1f + 0.08f * pulse
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (isSingle && singleIndicatorAnim === animation) singleIndicatorAnim = null
                    if (!isSingle && dualIndicatorAnim === animation) dualIndicatorAnim = null
                    val dragging = if (isSingle) singleGestureController.isDragging else dualGestureController.isDragging
                    if (!cancelled && !dragging) {
                        indicator.scaleX = 1f
                        indicator.scaleY = 1f
                    }
                }
            })
            start()
        }
        if (isSingle) singleIndicatorAnim = anim else dualIndicatorAnim = anim
    }

    /**
     * 统一管理 Tab 栏的点击、300ms 长按震动呼出样式 Sheet、以及手指左右拖动胶囊实时跟随交互。
     */
    private inner class TabStripGestureController(
        private val isSingle: Boolean,
        private val stripView: LinearLayout,
        private val indicator: PmBottomNavIndicator,
        private val tabMap: Map<Tab, TabItemHolder>,
        private val excludedCenterSlot: View?,
    ) : OnTouchListener {

        var isDragging: Boolean = false
            private set

        private var downX = 0f
        private var downY = 0f
        private var downTab: Tab? = null
        private var hoveredTab: Tab? = null
        private var longPressTriggered = false
        private var velocityTracker: VelocityTracker? = null
        private val orderedTabs: List<TabItemHolder> = tabMap.values.toList()

        private fun dropletPhysics(): PmLiquidDropletPhysics =
            if (isSingle) singleDropletPhysics else dualDropletPhysics

        private fun recycleVelocityTracker() {
            velocityTracker?.recycle()
            velocityTracker = null
        }

        private val longPressRunnable = Runnable {
            if (downTab == null || isDragging || longPressTriggered) return@Runnable
            longPressTriggered = true
            resetAllTabPressScales()
            if (isDropletInteractionActive()) {
                val animate = ValueAnimator.areAnimatorsEnabled()
                val target = tabMap[selectedTab]?.container
                if (target != null && target.width > 0) {
                    dropletPhysics().onReleaseTo(
                        targetCenterX = target.left + target.width * 0.5f,
                        targetWidth = target.width.toFloat(),
                        animate = animate,
                    )
                } else {
                    dropletPhysics().releaseSurface(animate)
                }
                startDropletPhysicsLoop(isSingle)
            }
            if (longPressHapticEnabled) {
                stripView.performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
            onLongPressOpenStyleSettings?.invoke()
        }

        fun cancel() {
            stripView.removeCallbacks(longPressRunnable)
            recycleVelocityTracker()
            val wasDragging = isDragging
            isDragging = false
            longPressTriggered = false
            downTab = null
            hoveredTab = null
            resetAllTabPressScales()
            if (isDropletInteractionActive()) {
                val animate = ValueAnimator.areAnimatorsEnabled()
                val target = tabMap[selectedTab]?.container
                if (target != null && target.width > 0) {
                    dropletPhysics().onReleaseTo(
                        targetCenterX = target.left + target.width * 0.5f,
                        targetWidth = target.width.toFloat(),
                        animate = animate,
                    )
                } else {
                    dropletPhysics().releaseSurface(animate)
                }
                startDropletPhysicsLoop(isSingle)
                if (wasDragging) {
                    applyTabVisualColors(highlightedTab = selectedTab, animate = true)
                }
                return
            }
            if (!indicator.releaseLiquidDrag()) animateIndicatorDragScale(active = false)
            if (wasDragging) {
                applyTabVisualColors(highlightedTab = selectedTab, animate = true)
                animateIndicatorToTab(isSingle, selectedTab)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (roamMorphProgress > 0.5f) {
                val card = if (isSingle) singlePillCard else dualNavCard
                return handleRoamBackTouch(card, event)
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val slot = excludedCenterSlot
                    if (slot != null && slot.width > 0 && event.x >= slot.left && event.x <= slot.right) {
                        return false
                    }
                    val hit = findDirectTabAtX(event.x) ?: return false
                    downX = event.x
                    downY = event.y
                    downTab = hit.tab
                    hoveredTab = hit.tab
                    isDragging = false
                    longPressTriggered = false
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }

                    val animateLiquid = isDropletInteractionActive() && ValueAnimator.areAnimatorsEnabled()
                    if (animateLiquid) {
                        dropletPhysics().onPressDown(atCurrentTab = hit.tab == selectedTab)
                        startDropletPhysicsLoop(isSingle)
                    }
                    if (!animateLiquid || hit.tab != selectedTab) {
                        animateTabPressScale(hit.container, pressed = true)
                    }
                    stripView.removeCallbacks(longPressRunnable)
                    stripView.postDelayed(longPressRunnable, TAB_LONG_PRESS_DURATION_MS)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (downTab == null) return false
                    if (longPressTriggered) return true
                    velocityTracker?.addMovement(event)

                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!isDragging) {
                        if (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx) {
                            stripView.removeCallbacks(longPressRunnable)
                        }
                        if (abs(dx) > touchSlopPx * 0.65f) {
                            isDragging = true
                            stripView.parent?.requestDisallowInterceptTouchEvent(true)
                            if (isSingle) singleIndicatorAnim?.cancel() else dualIndicatorAnim?.cancel()
                            resetAllTabPressScales()
                            if (isDropletInteractionActive() && ValueAnimator.areAnimatorsEnabled()) {
                                val first = orderedTabs.first().container
                                val last = orderedTabs.last().container
                                val nearest = findNearestTabAtX(event.x)
                                val pillW = (nearest?.container?.width ?: first.width).toFloat().coerceAtLeast(1f)
                                val minCx = first.left + pillW * 0.5f
                                val maxCx = (last.right - pillW * 0.5f).coerceAtLeast(minCx)
                                dropletPhysics().onDragStart(event.x, pillW, minCx, maxCx)
                                startDropletPhysicsLoop(isSingle)
                            } else {
                                animateIndicatorDragScale(active = true)
                            }
                        }
                    }

                    if (isDragging) {
                        updateDraggedIndicator(event.x)
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    stripView.removeCallbacks(longPressRunnable)
                    velocityTracker?.addMovement(event)
                    recycleVelocityTracker()
                    val initialDown = downTab
                    val wasLongPressed = longPressTriggered
                    val wasDragging = isDragging

                    downTab = null
                    longPressTriggered = false
                    isDragging = false
                    resetAllTabPressScales()
                    stripView.parent?.requestDisallowInterceptTouchEvent(false)

                    if (wasLongPressed || initialDown == null) {
                        hoveredTab = null
                        if (!isDropletInteractionActive()) {
                            if (!indicator.releaseLiquidDrag()) animateIndicatorDragScale(active = false)
                        }
                        return true
                    }

                    if (wasDragging) {
                        val releaseTab = findNearestTabAtX(event.x)?.tab ?: hoveredTab ?: selectedTab
                        hoveredTab = null
                        val changed = releaseTab != selectedTab
                        selectedTab = releaseTab
                        applyTabVisualColors(highlightedTab = releaseTab, animate = true)
                        if (isDropletInteractionActive()) {
                            val target = tabMap[releaseTab]?.container
                            if (target != null && target.width > 0) {
                                dropletPhysics().onReleaseTo(
                                    targetCenterX = target.left + target.width * 0.5f,
                                    targetWidth = target.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                                startDropletPhysicsLoop(isSingle)
                            }
                        } else {
                            if (!indicator.releaseLiquidDrag()) animateIndicatorDragScale(active = false)
                            animateIndicatorToTab(isSingle, releaseTab)
                        }
                        if (changed || releaseTab == Tab.FM) {
                            onTabSelected?.invoke(releaseTab)
                        }
                    } else {
                        hoveredTab = null
                        val insideVertical = event.y >= -dpF(24f) && event.y <= stripView.height + dpF(24f)
                        val releasedOnTab = findDirectTabAtX(event.x)?.tab
                        if (isDropletInteractionActive()) {
                            val target = tabMap[selectedTab]?.container
                            if (initialDown == selectedTab && target != null && target.width > 0) {
                                dropletPhysics().onReleaseTo(
                                    targetCenterX = target.left + target.width * 0.5f,
                                    targetWidth = target.width.toFloat(),
                                    animate = ValueAnimator.areAnimatorsEnabled(),
                                )
                            } else {
                                dropletPhysics().releaseSurface(animate = ValueAnimator.areAnimatorsEnabled())
                            }
                            startDropletPhysicsLoop(isSingle)
                        } else {
                            if (!indicator.releaseLiquidDrag()) animateIndicatorDragScale(active = false)
                        }
                        if (insideVertical && (releasedOnTab == initialDown || abs(event.x - downX) <= touchSlopPx)) {
                            if (tapHapticEnabled) {
                                stripView.performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                                )
                            }
                            onTabSelected?.invoke(initialDown)
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    stripView.parent?.requestDisallowInterceptTouchEvent(false)
                    cancel()
                    return true
                }
            }
            return false
        }

        private fun updateDraggedIndicator(fingerX: Float) {
            if (orderedTabs.isEmpty()) return
            val first = orderedTabs.first().container
            val last = orderedTabs.last().container
            val nearest = findNearestTabAtX(fingerX) ?: return
            val pillW = nearest.container.width.toFloat().coerceAtLeast(1f)
            val minLeft = first.left.toFloat()
            val maxLeft = (last.right - pillW).coerceAtLeast(minLeft)
            val desiredLeft = (fingerX - pillW * 0.5f).coerceIn(minLeft, maxLeft)

            if (isDropletInteractionActive()) {
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val minCx = first.left + pillW * 0.5f
                val maxCx = (last.right - pillW * 0.5f).coerceAtLeast(minCx)
                dropletPhysics().onDragMove(fingerX, vx, pillW, minCx, maxCx, dragDisplacementPx = fingerX - downX)
                startDropletPhysicsLoop(isSingle)
            } else {
                val pillWInt = pillW.roundToInt()
                if (indicator.layoutParams.width != pillWInt) {
                    indicator.updateLayoutParams { width = pillWInt }
                }
                indicator.translationX = desiredLeft
            }

            if (hoveredTab != nearest.tab) {
                hoveredTab = nearest.tab
                applyTabVisualColors(highlightedTab = nearest.tab, animate = true)
                if (dragHapticEnabled) {
                    stripView.performHapticFeedback(
                        HapticFeedbackConstants.CLOCK_TICK,
                        HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                    )
                }
            }
        }

        private fun findDirectTabAtX(x: Float): TabItemHolder? =
            orderedTabs.firstOrNull { holder ->
                val c = holder.container
                c.width > 0 && x >= c.left && x <= c.right
            }

        private fun findNearestTabAtX(x: Float): TabItemHolder? {
            val centers = orderedTabs.map { (it.container.left + it.container.right) * 0.5f }
            val idx = resolveNearestTabIndex(x, centers)
            return orderedTabs.getOrNull(idx)
        }

        private fun animateTabPressScale(target: View, pressed: Boolean) {
            if (!ValueAnimator.areAnimatorsEnabled()) return
            target.animate().cancel()
            target.animate()
                .scaleX(if (pressed) 0.93f else 1f)
                .scaleY(if (pressed) 0.93f else 1f)
                .setDuration(if (pressed) 140L else 260L)
                .setInterpolator(MAC_DOCK_EASE)
                .start()
        }

        private fun resetAllTabPressScales() {
            orderedTabs.forEach { holder ->
                val c = holder.container
                if (c.scaleX != 1f || c.scaleY != 1f) {
                    animateTabPressScale(c, pressed = false)
                }
            }
        }

        private fun animateIndicatorDragScale(active: Boolean) {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                indicator.scaleX = 1f
                indicator.scaleY = 1f
                return
            }
            indicator.animate().cancel()
            indicator.animate()
                .scaleX(if (active) 1.03f else 1f)
                .scaleY(if (active) 1.04f else 1f)
                .setDuration(if (active) 180L else 260L)
                .setInterpolator(MAC_DOCK_EASE)
                .start()
        }
    }

    /**
     * 统一接管封面点击、按压缩放反馈与 300ms 长按打开播放界面：
     * - 仅在非常驻 + 「长按打开播放界面」 + 非双岛收起按钮态时响应长按；
     * - 长按成功后跟随「长按触感」开关触发震动，并拦截抬手单击。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachCoverGestureController(target: View, pressedScale: Float = 0.92f) {
        var downX = 0f
        var downY = 0f
        var longPressTriggered = false
        var active = false

        val longPressRunnable = Runnable {
            if (!active || longPressTriggered) return@Runnable
            val allowLongPress = !persistentMiniPlayer &&
                !isDualExpandedCollapseState() &&
                coverOpenPlayerMode == SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
            if (!allowLongPress) return@Runnable
            longPressTriggered = true
            cancelPendingSingleTap()
            tapStateMachine.reset()
            if (ValueAnimator.areAnimatorsEnabled()) {
                target.animate().cancel()
                target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260L)
                    .setInterpolator(MAC_DOCK_EASE)
                    .withUpdateAction { invalidate() }
                    .start()
            }
            if (longPressHapticEnabled) {
                target.performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
            onOpenPlayer?.invoke()
        }

        target.setOnTouchListener { v, event ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    longPressTriggered = false
                    active = true
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .setDuration(150L)
                            .setInterpolator(MAC_DOCK_EASE)
                            .withUpdateAction { invalidate() }
                            .start()
                    }
                    v.removeCallbacks(longPressRunnable)
                    val shouldScheduleLongPress = !persistentMiniPlayer &&
                        !isDualExpandedCollapseState() &&
                        coverOpenPlayerMode == SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
                    if (shouldScheduleLongPress) {
                        v.postDelayed(longPressRunnable, TAB_LONG_PRESS_DURATION_MS)
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!active) return@setOnTouchListener false
                    if (abs(event.x - downX) > touchSlopPx || abs(event.y - downY) > touchSlopPx) {
                        v.removeCallbacks(longPressRunnable)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPressRunnable)
                    val wasLongPressed = longPressTriggered
                    val wasActive = active
                    active = false
                    longPressTriggered = false
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(300L)
                            .setInterpolator(MAC_DOCK_EASE)
                            .withUpdateAction { invalidate() }
                            .start()
                    }
                    if (wasActive && !wasLongPressed) {
                        val slop = touchSlopPx
                        val inside = event.x >= -slop && event.x <= v.width + slop &&
                            event.y >= -slop && event.y <= v.height + slop
                        if (inside) {
                            handleCoverClick()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    active = false
                    longPressTriggered = false
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(260L)
                            .setInterpolator(MAC_DOCK_EASE)
                            .withUpdateAction { invalidate() }
                            .start()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun android.view.ViewPropertyAnimator.withUpdateAction(action: () -> Unit): android.view.ViewPropertyAnimator =
        setUpdateListener { action() }

    private fun createRoamBackIcon(): ImageView =
        ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_left_24)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
            visibility = GONE
        }

    private fun handleRoamBackTouch(card: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    card.animate().cancel()
                    card.animate()
                        .scaleX(0.91f)
                        .scaleY(0.91f)
                        .setDuration(140L)
                        .setInterpolator(MAC_DOCK_EASE)
                        .withUpdateAction { invalidate() }
                        .start()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    card.animate().cancel()
                    card.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(260L)
                        .setInterpolator(MAC_DOCK_EASE)
                        .withUpdateAction { invalidate() }
                        .start()
                }
                val inside = event.x >= -touchSlopPx && event.x <= card.width + touchSlopPx &&
                    event.y >= -touchSlopPx && event.y <= card.height + touchSlopPx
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
                    card.animate().cancel()
                    card.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(MAC_DOCK_EASE)
                        .withUpdateAction { invalidate() }
                        .start()
                }
                return true
            }
        }
        return true
    }

    private fun createIslandGlassView(): PmFeatheredGlassView =
        PmFeatheredGlassView(context).apply {
            useBottomNavLiquidMaterial = true
            outlineProvider = pillOutlineProvider
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            edgeFeatherEnabled = false
            glassProgress = 1f
        }

    private fun createPillCard(heightPx: Int, isCircle: Boolean): FrameLayout =
        FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            foreground = ContextCompat.getDrawable(
                context,
                if (isCircle) R.drawable.bg_floating_nav_orb_stroke else R.drawable.bg_floating_nav_pill_stroke,
            )
            // 使用父容器外镂空柔光阴影，禁用系统 elevation 防止裁切与玻璃内部发灰
            elevation = 0f
            outlineProvider = pillOutlineProvider
            clipToOutline = true
            minimumHeight = heightPx
        }

    private fun createTabItem(
        tab: Tab,
        @DrawableRes iconRes: Int,
        @StringRes labelRes: Int,
    ): TabItemHolder {
        val icon = ImageView(context).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val label = TextView(context).apply {
            setText(labelRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            includeFontPadding = false
        }
        val badgeView = if (tab == Tab.MINE) {
            TextView(context).apply {
                setBackgroundResource(R.drawable.bg_im_unread_bubble)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                gravity = Gravity.CENTER
                minWidth = dp(15f)
                setPadding(dp(4f), 0, dp(4f), 0)
                isVisible = false
            }
        } else {
            null
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            // 触摸统一交由 TabStripGestureController 接管以实现点击、300ms 长按及手指拖动胶囊跟随
            isClickable = false
            isFocusable = false
            contentDescription = context.getString(labelRes)
            if (badgeView != null) {
                val iconHost = FrameLayout(context).apply {
                    clipChildren = false
                    clipToPadding = false
                    addView(icon, LayoutParams(dp(21f), dp(21f), Gravity.CENTER))
                    addView(
                        badgeView,
                        LayoutParams(LayoutParams.WRAP_CONTENT, dp(15f), Gravity.TOP or Gravity.END).apply {
                            topMargin = -dp(3f)
                            marginEnd = -dp(4f)
                        },
                    )
                }
                addView(iconHost, LinearLayout.LayoutParams(dp(40f), dp(22f)))
            } else {
                addView(icon, LinearLayout.LayoutParams(dp(21f), dp(21f)))
            }
            addView(
                label,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(2f) },
            )
        }
        return TabItemHolder(tab, container, icon, label, badgeView)
    }

    private data class VinylBundle(
        val host: FrameLayout,
        val ring: MiniPlayerProgressRingView,
        val cover: ShapeableImageView,
    )

    private fun createVinylCoverBundle(): VinylBundle {
        val ring = MiniPlayerProgressRingView(context)
        val disc = View(context).apply {
            setBackgroundResource(R.drawable.bg_mini_player_vinyl)
            isClickable = false
            isFocusable = false
        }
        val cover = ShapeableImageView(context).apply {
            shapeAppearanceModel = circleShapeModel
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.default_music_cover)
            isClickable = false
            isFocusable = false
        }
        val host = FrameLayout(context).apply {
            addView(ring, LayoutParams(dp(48f), dp(48f), Gravity.CENTER))
            addView(disc, LayoutParams(dp(41f), dp(41f), Gravity.CENTER))
            addView(cover, LayoutParams(dp(35f), dp(35f), Gravity.CENTER))
        }
        return VinylBundle(host, ring, cover)
    }

    /** 双岛常驻模式下的轻量 3 条律动频谱指示器（零分配 onDraw）。 */
    private class MiniEqualizerBarsView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private var phase = 0f
        private var playing = false
        private var animator: ValueAnimator? = null

        fun setBarColor(@ColorInt color: Int) {
            if (paint.color == color) return
            paint.color = color
            invalidate()
        }

        fun setPlaying(active: Boolean) {
            if (playing == active) return
            playing = active
            if (active && ValueAnimator.areAnimatorsEnabled()) {
                if (animator == null) {
                    animator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
                        duration = 1200L
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            phase = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            } else {
                animator?.cancel()
                animator = null
                invalidate()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barW = 3f * density
            val gap = 3.2f * density
            val totalW = barW * 3f + gap * 2f
            val startX = (w - totalW) * 0.5f
            val radius = barW * 0.5f

            val fractions = if (playing) {
                floatArrayOf(
                    0.35f + 0.50f * ((sin(phase.toDouble()) + 1.0) * 0.5).toFloat(),
                    0.45f + 0.55f * ((sin(phase + 1.9) + 1.0) * 0.5).toFloat(),
                    0.32f + 0.54f * ((sin(phase + 3.8) + 1.0) * 0.5).toFloat(),
                )
            } else {
                floatArrayOf(0.38f, 0.62f, 0.44f)
            }
            for (i in 0..2) {
                val left = startX + i * (barW + gap)
                val barH = (h * fractions[i]).coerceAtLeast(barW)
                rect.set(left, h - barH, left + barW, h)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }

    /** 返回当前悬浮底栏中用作播放器共享元素转场起点的封面圆岛视图。 */
    fun resolvePlayerAnchorView(): View? = when {
        dualRow.isVisible && dualOrbCard.isShown -> dualOrbCard
        singleRow.isVisible && singleCoverBtn.isShown -> singleCoverBtn
        else -> null
    }

    /** 返回当前悬浮底栏中实际展示专辑封面的 ImageView。 */
    fun resolvePlayerCoverView(): ImageView? = when {
        dualRow.isVisible && dualCoverImage.isShown -> dualCoverImage
        singleRow.isVisible && singleCoverImage.isShown -> singleCoverImage
        else -> null
    }

    companion object {
        const val TAB_LONG_PRESS_DURATION_MS = 300L
        internal const val ROAM_DARK_GLASS_TINT = 0x38121622
        internal const val ROAM_DARK_FALLBACK_BG = 0xCC151924.toInt()

        /** 类 macOS Dock 优雅缓动：顺滑起步 + 从容绵长收尾，无过冲。 */
        val MAC_DOCK_EASE = PathInterpolator(0.16f, 1f, 0.3f, 1f)

        /** 根据手指横向坐标匹配距离最近的 Tab 索引（支持中间夹封面槽位的非均匀分布）。 */
        internal fun resolveNearestTabIndex(fingerX: Float, tabCentersX: List<Float>): Int {
            if (tabCentersX.isEmpty()) return -1
            var bestIdx = 0
            var bestDist = abs(fingerX - tabCentersX[0])
            for (i in 1 until tabCentersX.size) {
                val d = abs(fingerX - tabCentersX[i])
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            return bestIdx
        }
    }
}
