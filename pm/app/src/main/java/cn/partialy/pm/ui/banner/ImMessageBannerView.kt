package cn.partialy.pm.ui.banner

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.utils.SettingsPrefs
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.imageview.ShapeableImageView
import kotlin.math.abs

/**
 * 顶部专用 IM 新消息横幅：
 * 圆角 18dp、默认清透磨砂并与外观「顶栏磨砂」开关联动、44dp 圆形头像 + 昵称/官方标 + 单行摘要 + 右上时间 + 右下计数；
 * 复用 PmNotificationBannerHost 队列、安全区与上滑手势，上滑/超时关闭不标已读。
 */
internal class ImMessageBannerView(context: Context) : FrameLayout(context), PmBannerCard {
    override val asView: View get() = this
    private val glass = PmFeatheredGlassView(context)
    private val corner = dp(18).toFloat()
    private val roundedOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, corner)
            outline.alpha = 1f
        }
    }
    private val strokeOverlay = View(context).apply {
        isClickable = false
        isFocusable = false
        background = GradientDrawable().apply {
            cornerRadius = corner
            setStroke(dp(1), ContextCompat.getColor(context, R.color.im_banner_stroke))
        }
    }
    private val card = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val foreground = getChildAt(1)
            measureChild(foreground, widthMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(
                resolveSize(foreground.measuredWidth, widthMeasureSpec),
                resolveSize(foreground.measuredHeight, heightMeasureSpec),
            )
            val wSpec = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
            getChildAt(0).measure(wSpec, hSpec)
            getChildAt(2).measure(wSpec, hSpec)
        }
    }.apply {
        outlineProvider = roundedOutline
        clipToOutline = true
    }

    private val content = LayoutInflater.from(context)
        .inflate(R.layout.view_im_message_banner, card, false)
    private val avatarView = content.findViewById<ShapeableImageView>(R.id.imBannerAvatar)
    private val nameView = content.findViewById<TextView>(R.id.imBannerName)
    private val officialTag = content.findViewById<TextView>(R.id.imBannerOfficialTag)
    private val timeView = content.findViewById<TextView>(R.id.imBannerTime)
    private val previewView = content.findViewById<TextView>(R.id.imBannerPreview)
    private val countView = content.findViewById<TextView>(R.id.imBannerCount)

    private var overlayMode = false
    private var spec: BannerSpec? = null
    override var onActivate: (() -> Unit)? = null
    override var onSwipe: (() -> Unit)? = null
    override var onTouching: ((Boolean) -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        clipChildren = false
        clipToPadding = false
        outlineProvider = roundedOutline
        elevation = dp(10).toFloat()
        addView(card, LayoutParams(-1, -2))
        glass.apply {
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            edgeFeatherEnabled = false
            liquidCornerRadiusPx = corner
            setSurfaceColors(
                ContextCompat.getColor(context, R.color.im_banner_glass_tint),
                ContextCompat.getColor(context, R.color.im_banner_fallback_bg),
            )
            glassProgress = 1f
        }
        syncGlassMode(samplingEnabled = true)
        card.addView(glass, LayoutParams(-1, -1))
        card.addView(content, LayoutParams(-1, -2))
        card.addView(strokeOverlay, LayoutParams(-1, -1))
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun syncGlassMode(samplingEnabled: Boolean) {
        if (overlayMode) {
            glass.liquidGlassEnabled = false
            glass.frostedGlassEnabled = false
            strokeOverlay.isVisible = true
            return
        }
        val prefEnabled = SettingsPrefs.isHeaderFrostedGlassEnabled(context)
        val frosted = samplingEnabled && prefEnabled
        val liquid = frosted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        glass.liquidCornerRadiusPx = corner
        glass.liquidGlassEnabled = liquid
        glass.frostedGlassEnabled = frosted
        strokeOverlay.isVisible = !liquid
    }

    override fun bind(value: BannerSpec, clickable: Boolean) {
        spec = value
        syncGlassMode(samplingEnabled = true)
        val im = value.imMessage
        if (im != null) {
            nameView.text = im.peerDisplayName.ifBlank { value.title }
            officialTag.isVisible = im.isOfficial
            timeView.text = ImFormatters.formatConversationTime(context, im.timestampMs)
            previewView.text = im.preview.ifBlank { value.content }
            val badgeText = ImFormatters.formatBadgeCount(im.count)
            countView.isVisible = badgeText.isNotEmpty()
            countView.text = badgeText
            if (im.peerAvatarUrl.isNotBlank()) {
                avatarView.load(im.peerAvatarUrl) {
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.ic_pm_icon)
                    error(R.drawable.ic_pm_icon)
                }
            } else {
                avatarView.setImageResource(R.drawable.ic_pm_icon)
            }
            contentDescription = listOf(im.peerDisplayName, im.preview).filter { it.isNotBlank() }.joinToString("：")
        } else {
            nameView.text = value.title
            officialTag.isVisible = false
            timeView.text = ""
            previewView.text = value.content
            val badgeText = ImFormatters.formatBadgeCount(value.badgeCount)
            countView.isVisible = badgeText.isNotEmpty()
            countView.text = badgeText
            avatarView.setImageResource(R.drawable.ic_pm_icon)
            contentDescription = "${value.title}：${value.content}"
        }
        isClickable = clickable
    }

    override fun bindBackdrop(source: FrameLayout, exclude: View) {
        if (overlayMode) return
        glass.bindBackdropSource(source, exclude)
        glass.notifyBackdropChanged()
    }

    override fun setOverlayMode(enabled: Boolean) {
        overlayMode = enabled
        if (enabled) glass.bindBackdropSource(null)
        syncGlassMode(samplingEnabled = !enabled)
    }

    override fun syncSamplingPosition() {
        glass.samplingTranslationYOffset = translationY
    }

    override fun setSamplingEnabled(enabled: Boolean) {
        if (overlayMode) return
        syncGlassMode(samplingEnabled = enabled)
        if (enabled && SettingsPrefs.isHeaderFrostedGlassEnabled(context)) glass.notifyBackdropChanged()
    }

    override fun release() {
        tracker?.recycle()
        tracker = null
        animate().cancel()
        glass.bindBackdropSource(null)
        onActivate = null
        onSwipe = null
        onTouching = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val value = spec ?: return false
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isClickable && !value.swipeDismissible) return false
                downX = event.rawX
                downY = event.rawY
                dragging = false
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                onTouching?.invoke(true)
                animate().cancel()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                val dy = event.rawY - downY
                if (value.swipeDismissible && !dragging && dy < -touchSlop && abs(dy) > abs(event.rawX - downX)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    translationY = dy.coerceAtMost(0f)
                    syncSamplingPosition()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.addMovement(event)
                tracker?.computeCurrentVelocity(1000)
                val velocity = tracker?.yVelocity ?: 0f
                tracker?.recycle()
                tracker = null
                val up = event.actionMasked == MotionEvent.ACTION_UP
                val dismiss = up && dragging && (-translationY >= height * .35f || velocity < -dp(800))
                val tap = up && !dragging && abs(event.rawX - downX) < touchSlop && abs(event.rawY - downY) < touchSlop
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dismiss) onSwipe?.invoke()
                else {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        animate().translationY(0f).setDuration(180)
                            .setUpdateListener { syncSamplingPosition() }.start()
                    } else {
                        translationY = 0f
                        syncSamplingPosition()
                    }
                    onTouching?.invoke(false)
                    if (tap && isClickable) performClick()
                }
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onActivate?.invoke()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (spec?.swipeDismissible == true) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id && spec?.swipeDismissible == true) {
            onSwipe?.invoke()
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()
}
