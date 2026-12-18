package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.util.Log
import android.view.ViewTreeObserver
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.use
import cn.partialy.pm.R
import com.airbnb.lottie.LottieAnimationView
import com.google.android.material.color.MaterialColors

enum class PmStateKind(@get:RawRes val animation: Int, @get:DrawableRes val fallback: Int) {
    LIST_EMPTY(R.raw.pm_empty_list, R.drawable.ic_empty_128),
    SEARCH_EMPTY(R.raw.pm_empty_search, R.drawable.ic_search_24),
    FAVORITE_EMPTY(R.raw.pm_empty_favorite, R.drawable.ic_love_24),
    ERROR(R.raw.pm_state_error, R.drawable.ic_msg_error_24),
    NETWORK(R.raw.pm_state_network, R.drawable.ic_msg_error_24),
    CLOUD_KG_UNAUTH(R.raw.pm_cloud_kugou_unauth, R.drawable.ic_empty_128),
    CLOUD_WY_UNAUTH(R.raw.pm_cloud_netease_unauth, R.drawable.ic_empty_128),
}

class PmStateIllustrationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LottieAnimationView(context, attrs) {
    var stateKind = PmStateKind.LIST_EMPTY
        set(value) {
            if (field == value) return
            field = value
            updatePlayback()
        }

    private var requestedKind: PmStateKind? = null
    private var aggregatedVisible = false
    private var staticFrameShown = false
    private val visibleArea = Rect()
    // ViewPager2 保留相邻页，父容器裁剪后的可见面积才代表插画进入了视口。
    private val checkViewport = ViewTreeObserver.OnPreDrawListener {
        updatePlayback()
        true
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
        repeatCount = ValueAnimator.INFINITE
        setFailureListener {
            Log.w("PmStateIllustration", "状态动效资源解析失败", it)
            if (requestedKind == PmStateKind.FAVORITE_EMPTY) {
                val color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
                val fallback = ContextCompat.getDrawable(context, PmStateKind.FAVORITE_EMPTY.fallback)?.mutate()
                fallback?.setTint(color)
                if (fallback != null) setImageDrawable(fallback)
            }
        }
        addLottieOnCompositionLoadedListener { updatePlayback() }
        context.obtainStyledAttributes(attrs, R.styleable.PmStateIllustrationView).use {
            stateKind = PmStateKind.entries[it.getInt(R.styleable.PmStateIllustrationView_pmStateKind, 0)]
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (aggregatedVisible != isVisible) {
            if (isVisible) viewTreeObserver.addOnPreDrawListener(checkViewport)
            else viewTreeObserver.removeOnPreDrawListener(checkViewport)
        }
        aggregatedVisible = isVisible
        updatePlayback()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(checkViewport)
        aggregatedVisible = false
        pauseAnimation()
        super.onDetachedFromWindow()
    }

    private fun updatePlayback() {
        if (!aggregatedVisible || !getGlobalVisibleRect(visibleArea)) {
            if (isAnimating) pauseAnimation()
            return
        }
        if (requestedKind != stateKind) {
            cancelAnimation()
            requestedKind = stateKind
            staticFrameShown = false
            setFallbackResource(stateKind.fallback)
            setAnimation(stateKind.animation)
            return
        }
        if (composition == null) return
        if (ValueAnimator.areAnimatorsEnabled()) {
            staticFrameShown = false
            if (!isAnimating) resumeAnimation()
        } else if (!staticFrameShown) {
            staticFrameShown = true
            pauseAnimation()
            progress = 0.25f
        }
    }
}
