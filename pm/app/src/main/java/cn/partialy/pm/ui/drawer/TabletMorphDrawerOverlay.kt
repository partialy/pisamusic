package cn.partialy.pm.ui.drawer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.MainDrawerContentBinding
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.PmCapsuleOuterShadow
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.anchoredmenu.Spring1D
import cn.partialy.pm.utils.SettingsPrefs
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * 大屏横屏「右上角按钮形变展开侧栏」单元素宿主。
 *
 * 将圆钮的实底、三条杠、描边、外投影与展开后的轻磨砂悬浮卡片合为同一个 GPU 裁剪容器：
 * - 点击瞬间 `liftAnimator` 立即浮起外投影；
 * - 前 35% 进度按钮实底淡为实时磨砂玻璃、三条杠缩放渐隐、角标提前淡出；
 * - 进度达到 88% 时触发 [TabletMorphDrawerContentAnimator] 四段入场（含底部四键 1-2-3-4 弹性依次入场）；
 * - 收起时内容速隐后弹簧逆向缩回右上角圆钮，三条杠复现、阴影随归零消散并粘回原按钮位置。
 */
class TabletMorphDrawerOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onDrawerActiveChanged: (Boolean) -> Unit = {}
    var onProgressChanged: (progress: Float, occupiedRightWidthPx: Int) -> Unit = { _, _ -> }

    var isDrawerActive: Boolean = false
        private set

    private val density = resources.displayMetrics.density
    private val contentAnimator = TabletMorphDrawerContentAnimator(density)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var backdropSourceView: View? = null
    private var attachedBinding: MainDrawerContentBinding? = null
    private var hiddenAnchorRef: WeakReference<View>? = null
    private var scrimView: View? = null

    private var safeLeftPx = 0
    private var safeTopPx = 0
    private var safeRightPx = 0
    private var safeBottomPx = 0

    private val startRect = RectF()
    private val endRect = RectF()
    private val curRect = RectF()
    private val localClipRect = RectF()
    private val shadowPath = Path()
    private val shadowLayerRect = RectF()
    private val strokeRect = RectF()
    private val shadowPadH = (18f * density).roundToInt()
    private val shadowPadTop = (12f * density).roundToInt()
    private val shadowPadBottom = (22f * density).roundToInt()

    private val selfLoc = IntArray(2)
    private val targetLoc = IntArray(2)

    private var curCornerRadius = 19f * density
    private var progress = 0f
    private var liftProgress = 0f
    private var targetOpen = false
    private var contentTriggered = false
    private var closeDelayRunnable: Runnable? = null
    private var liftAnimator: ValueAnimator? = null
    private var pendingOpenLayoutListener: OnLayoutChangeListener? = null

    // 红点 / 未读气泡替身（在 cardContainer 外层绘制，避免被动态圆角裁切）
    private var badgeDotVisible = false
    private val badgeDotRect = RectF()
    private var badgeText: String = ""
    private val badgePillRect = RectF()
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * density
        isFakeBoldText = true
    }

    private val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val buttonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val menuIconDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_menu_24)?.mutate()
    private val menuIconSizePx = (20f * density).roundToInt()

    private var buttonFillColor = ContextCompat.getColor(context, R.color.mine_refreshed_canvas_elevated)
    private var buttonHairlineColor = ContextCompat.getColor(context, R.color.mine_refreshed_hairline)
    private var glassRimColor = ContextCompat.getColor(context, R.color.tablet_morph_drawer_glass_rim)
    private var menuIconTint = ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary)
    private var badgeDotColor = ContextCompat.getColor(context, R.color.feedback_required_mark)
    private var badgeBubbleColor = ContextCompat.getColor(context, R.color.im_unread_red)
    private var lastShadowNight = isNightTheme()

    private val glassView = PmFeatheredGlassView(context).apply {
        featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
        edgeFeatherEnabled = false
        glassProgress = 1f
    }

    private val contentHost = FrameLayout(context)

    private val cardContainer: FrameLayout = object : FrameLayout(context) {
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val clampP = progress.coerceIn(0f, 1f)

            // 按钮实底跨淡层：p=0 完全等同原圆钮，展开前 30% 平滑透出轻磨砂玻璃
            val buttonFillAlpha = (1f - clampP / 0.30f).coerceIn(0f, 1f)
            if (buttonFillAlpha > 0.004f) {
                buttonFillPaint.color = buttonFillColor
                buttonFillPaint.alpha = (buttonFillAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawRoundRect(localClipRect, curCornerRadius, curCornerRadius, buttonFillPaint)
            }

            // 1dp 轮廓描边：从圆钮细边平滑过渡为玻璃高光细边
            val halfStroke = strokePaint.strokeWidth * 0.5f
            strokeRect.set(
                localClipRect.left + halfStroke,
                localClipRect.top + halfStroke,
                localClipRect.right - halfStroke,
                localClipRect.bottom - halfStroke,
            )
            strokePaint.color = ColorUtils.blendARGB(buttonHairlineColor, glassRimColor, clampP)
            val cornerStroke = (curCornerRadius - halfStroke).coerceAtLeast(0f)
            canvas.drawRoundRect(strokeRect, cornerStroke, cornerStroke, strokePaint)

            // 三条杠图标：精确锚定在右上角圆钮中心，展开前 35% 缩放渐隐，收起末段复现
            val iconAlpha = (1f - clampP / 0.35f).coerceIn(0f, 1f)
            val icon = menuIconDrawable
            if (icon != null && iconAlpha > 0.004f) {
                val iconScale = 0.76f + 0.24f * iconAlpha
                val anchorCx = startRect.centerX() - endRect.left
                val anchorCy = startRect.centerY() - endRect.top
                val half = menuIconSizePx * 0.5f
                canvas.save()
                canvas.translate(anchorCx, anchorCy)
                canvas.scale(iconScale, iconScale)
                icon.setBounds(-half.roundToInt(), -half.roundToInt(), half.roundToInt(), half.roundToInt())
                icon.setTint(menuIconTint)
                icon.alpha = (iconAlpha * 255f).roundToInt().coerceIn(0, 255)
                icon.draw(canvas)
                canvas.restore()
            }
        }
    }.apply {
        clipChildren = true
        clipToPadding = true
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val l = localClipRect.left.roundToInt()
                val t = localClipRect.top.roundToInt()
                val r = localClipRect.right.roundToInt()
                val b = localClipRect.bottom.roundToInt()
                if (r <= l || b <= t) {
                    outline.setEmpty()
                } else {
                    outline.setRoundRect(l, t, r, b, curCornerRadius)
                }
            }
        }
    }

    private val morphSpring = Spring1D(
        initialValue = 0f,
        dampingRatio = EXPAND_DAMPING,
        stiffness = EXPAND_STIFFNESS,
        threshold = 0.0012f,
        onUpdate = { value ->
            applyMorphFrame(value)
            if (targetOpen && !contentTriggered && value >= REVEAL_THRESHOLD) {
                triggerContentReveal()
            }
        },
        onSettled = {
            if (!targetOpen) {
                finishCloseSettled()
            } else {
                applyMorphFrame(1f)
                if (!contentTriggered) triggerContentReveal()
            }
        },
    )

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        visibility = INVISIBLE
        isClickable = false
        isFocusable = false
        refreshThemeColors()
        configureShadowPaints(lastShadowNight)
        glassView.setBackdropRecordingPaused(true)
        cardContainer.addView(
            glassView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        cardContainer.addView(
            contentHost,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(cardContainer, LayoutParams(0, 0))
    }

    fun bindBackdropSource(source: View?) {
        backdropSourceView = source
        glassView.bindBackdropSource(source)
    }

    fun bindScrimView(scrim: View?) {
        scrimView = scrim
        scrim?.setOnClickListener {
            if (isDrawerActive) close()
        }
    }

    fun updateSystemSafeInsets(left: Int, top: Int, right: Int, bottom: Int) {
        safeLeftPx = left.coerceAtLeast(0)
        safeTopPx = top.coerceAtLeast(0)
        safeRightPx = right.coerceAtLeast(0)
        safeBottomPx = bottom.coerceAtLeast(0)
    }

    fun open(anchorButton: View?, drawerBinding: MainDrawerContentBinding) {
        if (width <= 0 || height <= 0) {
            cancelPendingOpen()
            if (visibility == GONE) visibility = INVISIBLE
            val listener = object : OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View,
                    left: Int,
                    top: Int,
                    right: Int,
                    bottom: Int,
                    oldLeft: Int,
                    oldTop: Int,
                    oldRight: Int,
                    oldBottom: Int,
                ) {
                    if (right - left <= 0 || bottom - top <= 0) return
                    removeOnLayoutChangeListener(this)
                    if (pendingOpenLayoutListener === this) {
                        pendingOpenLayoutListener = null
                        open(anchorButton, drawerBinding)
                    }
                }
            }
            pendingOpenLayoutListener = listener
            addOnLayoutChangeListener(listener)
            requestLayout()
            return
        }
        cancelPendingOpen()
        cancelCloseDelay()
        refreshThemeColors()
        glassView.frostedGlassEnabled = SettingsPrefs.isHeaderFrostedGlassEnabled(context)
        glassView.bindBackdropSource(backdropSourceView)
        glassView.setBackdropRecordingPaused(false)
        val wasActive = isDrawerActive
        attachedBinding = drawerBinding
        attachDrawerContentIfNeeded(drawerBinding)

        if (!wasActive) {
            measureAnchorAndTarget(anchorButton)
            applyCardContainerLayoutBounds()
            captureAnchorBadgeSnapshot(anchorButton)
            hideAnchorAtomically(anchorButton)
            contentAnimator.prepareHidden(drawerBinding)
            progress = 0f
            liftProgress = 0f
            contentTriggered = false
            visibility = VISIBLE
            setActive(true)
            updateScrimVisibility(true)
            applyMorphFrame(0f)
        } else {
            // 收起途中再次点击打开，无缝反接当前位置与速度
            contentAnimator.prepareHidden(drawerBinding)
            contentTriggered = false
            updateScrimVisibility(true)
        }
        if (glassView.width > 0 && glassView.height > 0) {
            glassView.notifyBackdropChanged()
        } else {
            cardContainer.doOnLayout {
                if (isDrawerActive || targetOpen) glassView.notifyBackdropChanged()
            }
        }

        targetOpen = true
        if (!ValueAnimator.areAnimatorsEnabled()) {
            stopLiftAnimator()
            liftProgress = 1f
            morphSpring.snapTo(1f)
            triggerContentReveal()
            return
        }

        // 点击瞬间 90ms 快速浮起外投影，模拟按钮从页面抬起
        animateLiftTo(1f, durationMs = 90L)
        morphSpring.animateTo(
            newTarget = 1f,
            dampingRatio = EXPAND_DAMPING,
            stiffness = EXPAND_STIFFNESS,
        )
    }

    fun close() {
        cancelPendingOpen()
        if (!isDrawerActive && !targetOpen) return
        cancelCloseDelay()
        targetOpen = false
        contentTriggered = false
        attachedBinding?.let { contentAnimator.playFastHide(it) }

        if (!ValueAnimator.areAnimatorsEnabled()) {
            closeImmediately()
            return
        }

        // 先快速淡出内容，45ms 后逆向缩回圆形按钮
        val runnable = Runnable {
            closeDelayRunnable = null
            if (targetOpen) return@Runnable
            morphSpring.animateTo(
                newTarget = 0f,
                dampingRatio = COLLAPSE_DAMPING,
                stiffness = COLLAPSE_STIFFNESS,
            )
            animateLiftTo(0f, durationMs = 260L)
        }
        closeDelayRunnable = runnable
        mainHandler.postDelayed(runnable, 45L)
    }

    fun closeImmediately() {
        cancelPendingOpen()
        cancelCloseDelay()
        stopLiftAnimator()
        morphSpring.stop()
        targetOpen = false
        contentTriggered = false
        progress = 0f
        liftProgress = 0f
        attachedBinding?.let { contentAnimator.restoreAllImmediate(it) }
        finishCloseSettled()
    }

    fun detachDrawerContentTo(phonePanel: ViewGroup, drawerBinding: MainDrawerContentBinding) {
        if (isDrawerActive || targetOpen) {
            closeImmediately()
        }
        val root = drawerBinding.root
        if (root.parent === phonePanel) return
        (root.parent as? ViewGroup)?.removeView(root)
        contentAnimator.restoreAllImmediate(drawerBinding)
        root.setBackgroundColor(ContextCompat.getColor(context, R.color.drawer_page_bg))
        restoreFeatureCardAppearance(drawerBinding)
        phonePanel.addView(
            root,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    fun release() {
        cancelPendingOpen()
        cancelCloseDelay()
        stopLiftAnimator()
        morphSpring.stop()
        attachedBinding?.let { contentAnimator.cancelAll(it) }
        restoreHiddenAnchor()
        glassView.setBackdropRecordingPaused(true)
        attachedBinding = null
        scrimView = null
        backdropSourceView = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (isDrawerActive && oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) {
            closeImmediately()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isDrawerActive) return false
        return if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (!curRect.contains(ev.x, ev.y)) {
                // 卡片外触摸透传给遮罩或左侧避让后的底部悬浮栏/迷你播放器
                false
            } else if (!targetOpen || !contentTriggered) {
                // 内容显现前或退场期间拦截点击，避免误触不可见抽屉项
                true
            } else {
                super.onInterceptTouchEvent(ev)
            }
        } else {
            super.onInterceptTouchEvent(ev)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDrawerActive) return false
        // 卡片内部的空白触摸由卡片消费，不穿透到下方遮罩误关
        return curRect.contains(event.x, event.y)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (PmFeatheredGlassView.isAnyRecordingBackdrop) return
        if (visibility != VISIBLE || curRect.isEmpty) return
        val clampP = progress.coerceIn(0f, 1f)
        // 展开瞬间随 liftProgress 抬起阴影；收起末段随 clampP 消散粘回页面
        val shadowAlpha = if (targetOpen) {
            liftProgress.coerceIn(0f, 1f)
        } else {
            minOf(liftProgress, (clampP / 0.38f).coerceIn(0f, 1f))
        }
        if (shadowAlpha <= 0.004f) return

        val night = isNightTheme()
        if (night != lastShadowNight) {
            lastShadowNight = night
            configureShadowPaints(night)
        }

        shadowPath.rewind()
        shadowPath.addRoundRect(curRect, curCornerRadius, curCornerRadius, Path.Direction.CW)

        if (shadowAlpha < 0.995f) {
            shadowLayerRect.set(
                curRect.left - shadowPadH,
                curRect.top - shadowPadTop,
                curRect.right + shadowPadH,
                curRect.bottom + shadowPadBottom,
            )
            val layerAlpha = (shadowAlpha * 255f).roundToInt().coerceIn(0, 255)
            val layerSave = canvas.saveLayerAlpha(shadowLayerRect, layerAlpha)
            canvas.clipOutPath(shadowPath)
            canvas.drawRoundRect(curRect, curCornerRadius, curCornerRadius, ambientShadowPaint)
            canvas.drawRoundRect(curRect, curCornerRadius, curCornerRadius, contactShadowPaint)
            canvas.restoreToCount(layerSave)
        } else {
            val save = canvas.save()
            canvas.clipOutPath(shadowPath)
            canvas.drawRoundRect(curRect, curCornerRadius, curCornerRadius, ambientShadowPaint)
            canvas.drawRoundRect(curRect, curCornerRadius, curCornerRadius, contactShadowPaint)
            canvas.restoreToCount(save)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (visibility != VISIBLE) return
        val clampP = progress.coerceIn(0f, 1f)
        val badgeAlpha = (1f - clampP / 0.25f).coerceIn(0f, 1f)
        if (badgeAlpha <= 0.004f) return
        val scale = 0.60f + 0.40f * badgeAlpha

        if (badgeText.isNotEmpty() && !badgePillRect.isEmpty) {
            badgePaint.color = badgeBubbleColor
            badgePaint.alpha = (badgeAlpha * 255f).roundToInt().coerceIn(0, 255)
            badgeTextPaint.alpha = (badgeAlpha * 255f).roundToInt().coerceIn(0, 255)
            val r = badgePillRect.height() * 0.5f
            canvas.save()
            canvas.scale(scale, scale, badgePillRect.centerX(), badgePillRect.centerY())
            canvas.drawRoundRect(badgePillRect, r, r, badgePaint)
            val fm = badgeTextPaint.fontMetrics
            val baseline = badgePillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(badgeText, badgePillRect.centerX(), baseline, badgeTextPaint)
            canvas.restore()
        } else if (badgeDotVisible && !badgeDotRect.isEmpty) {
            badgePaint.color = badgeDotColor
            badgePaint.alpha = (badgeAlpha * 255f).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.scale(scale, scale, badgeDotRect.centerX(), badgeDotRect.centerY())
            canvas.drawOval(badgeDotRect, badgePaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        cancelPendingOpen()
        cancelCloseDelay()
        stopLiftAnimator()
        morphSpring.stop()
        glassView.setBackdropRecordingPaused(true)
        attachedBinding?.let { contentAnimator.cancelAll(it) }
        restoreHiddenAnchor()
        super.onDetachedFromWindow()
    }

    private fun triggerContentReveal() {
        if (contentTriggered || !targetOpen) return
        contentTriggered = true
        attachedBinding?.let { contentAnimator.playSegmentedReveal(it) }
    }

    private fun applyMorphFrame(value: Float) {
        progress = value
        val shapeP = value.coerceIn(-0.02f, 1.05f)
        val clampP = value.coerceIn(0f, 1f)

        val curL = lerp(startRect.left, endRect.left, shapeP)
        val curT = lerp(startRect.top, endRect.top, shapeP)
        val curR = lerp(startRect.right, endRect.right, shapeP)
        val curB = lerp(startRect.bottom, endRect.bottom, shapeP)
        curRect.set(curL, curT, curR, curB)
        curCornerRadius = lerp(startRect.width() * 0.5f, dp(24f), clampP)

        localClipRect.set(
            curL - endRect.left,
            curT - endRect.top,
            curR - endRect.left,
            curB - endRect.top,
        )
        cardContainer.invalidateOutline()
        cardContainer.invalidate()
        invalidate()

        scrimView?.alpha = clampP
        val targetOccupiedRight = (width - endRect.left).roundToInt().coerceAtLeast(0)
        onProgressChanged(clampP, targetOccupiedRight)
    }

    private fun finishCloseSettled() {
        restoreHiddenAnchor()
        attachedBinding?.let { contentAnimator.restoreAllImmediate(it) }
        glassView.setBackdropRecordingPaused(true)
        visibility = INVISIBLE
        updateScrimVisibility(false)
        onProgressChanged(0f, 0)
        setActive(false)
    }

    private fun setActive(active: Boolean) {
        if (isDrawerActive == active) return
        isDrawerActive = active
        onDrawerActiveChanged(active)
    }

    private fun updateScrimVisibility(show: Boolean) {
        val scrim = scrimView ?: return
        if (show) {
            scrim.visibility = VISIBLE
            scrim.isClickable = true
        } else {
            scrim.alpha = 0f
            scrim.visibility = GONE
            scrim.isClickable = false
        }
    }

    private fun attachDrawerContentIfNeeded(binding: MainDrawerContentBinding) {
        val root = binding.root
        if (root.parent !== contentHost) {
            (root.parent as? ViewGroup)?.removeView(root)
            contentHost.addView(
                root,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
            )
        }
        // 在玻璃卡片内让抽屉根节点保持透明，并把横栏列表区包装成 18dp 圆角轻透分组卡
        root.setBackgroundColor(Color.TRANSPARENT)
        applyFloatingFeatureCardAppearance(binding)
    }

    private fun applyFloatingFeatureCardAppearance(binding: MainDrawerContentBinding) {
        val card = binding.drawerFeatureCard
        card.radius = dp(18f)
        card.setCardBackgroundColor(ContextCompat.getColor(context, R.color.tablet_morph_drawer_list_surface))
        card.strokeWidth = dp(1f).roundToInt().coerceAtLeast(1)
        card.strokeColor = ContextCompat.getColor(context, R.color.tablet_morph_drawer_list_stroke)
        card.cardElevation = 0f
        val lp = card.layoutParams as? MarginLayoutParams ?: return
        val marginH = dp(12f).roundToInt()
        if (lp.marginStart != marginH || lp.marginEnd != marginH) {
            lp.marginStart = marginH
            lp.marginEnd = marginH
            card.layoutParams = lp
        }
    }

    private fun restoreFeatureCardAppearance(binding: MainDrawerContentBinding) {
        val card = binding.drawerFeatureCard
        card.radius = 0f
        card.setCardBackgroundColor(Color.TRANSPARENT)
        card.strokeWidth = 0
        card.cardElevation = 0f
        val lp = card.layoutParams as? MarginLayoutParams ?: return
        if (lp.marginStart != 0 || lp.marginEnd != 0) {
            lp.marginStart = 0
            lp.marginEnd = 0
            card.layoutParams = lp
        }
    }

    private fun measureAnchorAndTarget(anchorButton: View?) {
        val hostW = width
        val hostH = height
        getLocationInWindow(selfLoc)

        if (anchorButton != null && anchorButton.isAttachedToWindow && anchorButton.width > 0 && anchorButton.height > 0) {
            anchorButton.getLocationInWindow(targetLoc)
            val l = (targetLoc[0] - selfLoc[0]).toFloat()
            val t = (targetLoc[1] - selfLoc[1]).toFloat()
            startRect.set(l, t, l + anchorButton.width, t + anchorButton.height)
        } else {
            val size = dp(38f)
            val r = hostW - safeRightPx - dp(36f)
            val t = safeTopPx + dp(9f)
            startRect.set(r - size, t, r, t + size)
        }

        val endW = PmAdaptiveMetrics.computeWideDrawerWidthPx(hostW, density).toFloat()
        val endR = (startRect.right + dp(2f)).coerceAtMost((hostW - safeRightPx - dp(12f)))
        val endL = (endR - endW).coerceAtLeast(safeLeftPx + dp(16f))
        val endT = (startRect.top - dp(2f)).coerceAtLeast(safeTopPx + dp(8f))
        val endB = (hostH - safeBottomPx - dp(18f)).coerceAtLeast(endT + dp(320f).coerceAtMost(hostH - endT))
        endRect.set(endL, endT, endL + endW, endB)
    }

    private fun applyCardContainerLayoutBounds() {
        val endW = endRect.width().roundToInt().coerceAtLeast(1)
        val endH = endRect.height().roundToInt().coerceAtLeast(1)
        val lp = (cardContainer.layoutParams as? LayoutParams) ?: LayoutParams(endW, endH)
        lp.width = endW
        lp.height = endH
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = endRect.left.roundToInt()
        lp.topMargin = endRect.top.roundToInt()
        cardContainer.layoutParams = lp
    }

    private fun captureAnchorBadgeSnapshot(anchorButton: View?) {
        badgeDotVisible = false
        badgeText = ""
        badgeDotRect.setEmpty()
        badgePillRect.setEmpty()
        val parent = anchorButton?.parent as? ViewGroup ?: return
        getLocationInWindow(selfLoc)
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child === anchorButton || !child.isVisible || child.width <= 0 || child.height <= 0) continue
            child.getLocationInWindow(targetLoc)
            val l = (targetLoc[0] - selfLoc[0]).toFloat()
            val t = (targetLoc[1] - selfLoc[1]).toFloat()
            if (child is TextView && !child.text.isNullOrBlank()) {
                badgeText = child.text.toString()
                badgePillRect.set(l, t, l + child.width, t + child.height)
            } else if (child !is TextView) {
                badgeDotVisible = true
                badgeDotRect.set(l, t, l + child.width, t + child.height)
            }
        }
    }

    private fun hideAnchorAtomically(anchorButton: View?) {
        restoreHiddenAnchor()
        if (anchorButton == null) return
        // 若按钮位于 42dp 角标容器内，整体 INVISIBLE 交接（不改 layout，防顶栏抖动）
        val parent = anchorButton.parent as? ViewGroup
        val targetToHide = if (parent != null && parent.childCount <= 4 && parent.width <= dp(56f)) {
            parent
        } else {
            anchorButton
        }
        targetToHide.visibility = INVISIBLE
        hiddenAnchorRef = WeakReference(targetToHide)
    }

    private fun restoreHiddenAnchor() {
        hiddenAnchorRef?.get()?.visibility = VISIBLE
        hiddenAnchorRef = null
    }

    private fun animateLiftTo(target: Float, durationMs: Long) {
        stopLiftAnimator()
        liftAnimator = ValueAnimator.ofFloat(liftProgress, target).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                liftProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopLiftAnimator() {
        liftAnimator?.cancel()
        liftAnimator = null
    }

    private fun cancelPendingOpen() {
        pendingOpenLayoutListener?.let { removeOnLayoutChangeListener(it) }
        pendingOpenLayoutListener = null
    }

    private fun cancelCloseDelay() {
        closeDelayRunnable?.let { mainHandler.removeCallbacks(it) }
        closeDelayRunnable = null
    }

    private fun refreshThemeColors() {
        buttonFillColor = ContextCompat.getColor(context, R.color.mine_refreshed_canvas_elevated)
        buttonHairlineColor = ContextCompat.getColor(context, R.color.mine_refreshed_hairline)
        glassRimColor = ContextCompat.getColor(context, R.color.tablet_morph_drawer_glass_rim)
        menuIconTint = ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary)
        badgeDotColor = ContextCompat.getColor(context, R.color.feedback_required_mark)
        badgeBubbleColor = ContextCompat.getColor(context, R.color.im_unread_red)
        glassView.setSurfaceColors(
            tintColor = ContextCompat.getColor(context, R.color.tablet_morph_drawer_glass_tint),
            fallbackColor = ContextCompat.getColor(context, R.color.tablet_morph_drawer_glass_fallback),
        )
        val night = isNightTheme()
        if (night != lastShadowNight) {
            lastShadowNight = night
            configureShadowPaints(night)
        }
    }

    private fun configureShadowPaints(night: Boolean) {
        PmCapsuleOuterShadow.configurePaints(
            ambientPaint = ambientShadowPaint,
            contactPaint = contactShadowPaint,
            density = density,
            isNight = night,
            alphaScale = 1f,
        )
    }

    private fun isNightTheme(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun dp(value: Float): Float = value * density

    private companion object {
        const val EXPAND_STIFFNESS = 260f
        const val EXPAND_DAMPING = 0.80f
        const val COLLAPSE_STIFFNESS = 340f
        const val COLLAPSE_DAMPING = 0.92f
        const val REVEAL_THRESHOLD = 0.88f
    }
}
