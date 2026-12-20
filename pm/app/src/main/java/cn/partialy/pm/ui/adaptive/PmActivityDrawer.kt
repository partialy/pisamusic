package cn.partialy.pm.ui.adaptive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Outline
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.SideSheetSwipeContainer
import kotlin.math.roundToInt

/** 透明 Activity 的全屏遮罩和内容容器，沿用侧拉栏的手势仲裁。 */
internal class PmActivityDrawer(
    context: Context,
    content: View,
    onDismissRequested: () -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val drawerWidth = (430f * density).roundToInt()
    private val interpolator = LinearInterpolator()
    private var entering = false
    private var closing = false

    private val scrim = View(context).apply {
        setBackgroundColor(0x66000000)
        contentDescription = context.getString(R.string.pm_activity_drawer_close)
        setOnClickListener { onDismissRequested() }
    }
    private val drawer = SideSheetSwipeContainer(
        context = context,
        swipeEnabledProvider = { !entering && !closing },
        onDragProgress = { scrim.alpha = 1f - it },
        onDismissRequested = onDismissRequested,
        onCancelDrag = {
            scrim.animate().alpha(1f).setDuration(200L).setInterpolator(interpolator).start()
        },
    ).apply {
        val radius = 20f * density
        setBackgroundResource(R.color.home_page_bg)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // 右边的圆角延伸到窗口外，内容紧贴右边缘。
                outline.setRoundRect(0, 0, view.width + radius.roundToInt(), view.height, radius)
            }
        }
        clipToOutline = true
        elevation = 12f * density
        isClickable = true
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    init {
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(drawer, LayoutParams(drawerWidth, LayoutParams.MATCH_PARENT, Gravity.RIGHT))
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safeRight = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            ).right
            if (safeRight != drawer.paddingRight) drawer.updatePadding(right = safeRight)
            insets
        }
    }

    fun enter(animate: Boolean, onEntered: (() -> Unit)?) {
        if (!animate || !drawerAnimationsEnabled()) {
            if (onEntered != null) doOnPreDraw { if (!closing) onEntered() }
            return
        }
        entering = true
        drawer.translationX = drawerWidth.toFloat()
        drawer.visibility = INVISIBLE
        // 遮罩从透明开始淡入，内容从下一帧开始滑入。
        scrim.alpha = 0f
        doOnPreDraw {
            if (closing) return@doOnPreDraw
            scrim.animate().alpha(1f).setDuration(TRANSITION_DURATION_MS).setInterpolator(interpolator).start()
            drawer.postOnAnimation {
                if (closing) return@postOnAnimation
                drawer.visibility = VISIBLE
                drawer.animate().translationX(0f).setDuration(TRANSITION_DURATION_MS).setInterpolator(interpolator)
                    .withEndAction {
                        entering = false
                        onEntered?.invoke()
                    }
                    .start()
            }
        }
    }

    fun close(onClosed: () -> Unit) {
        if (closing) return
        closing = true
        scrim.animate().cancel()
        drawer.animate().cancel()
        if (!isLaidOut || !isAttachedToWindow || !drawerAnimationsEnabled()) {
            onClosed()
            return
        }
        scrim.animate().alpha(0f).setDuration(TRANSITION_DURATION_MS).setInterpolator(interpolator).start()
        drawer.animate().translationX(drawer.width.toFloat()).setDuration(TRANSITION_DURATION_MS).setInterpolator(interpolator)
            .withEndAction(onClosed)
            .start()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        closing || super.dispatchTouchEvent(ev)

    private fun drawerAnimationsEnabled(): Boolean =
        ValueAnimator.areAnimatorsEnabled() &&
            Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) > 0f

    private companion object {
        const val TRANSITION_DURATION_MS = 300L
    }
}
