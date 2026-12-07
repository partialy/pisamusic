package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import cn.partialy.pm.R
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable

/**
 * Keep AndroidX pull/settle behavior and accessibility. Only replace its decorative
 * indicator image (1.1.0 uses one direct CircleImageView); never touch target content.
 */
class PmBrandSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SwipeRefreshLayout(context, attrs) {
    private val brand = LottieDrawable().apply { repeatCount = ValueAnimator.INFINITE }
    // The superclass creates its indicator before XML adds content; keep the actual view, not its class name.
    private val indicator: ImageView? = getChildAt(0) as? ImageView
    private val drawListener = ViewTreeObserver.OnPreDrawListener {
        val visible = indicator?.let { it.isShown && it.visibility == View.VISIBLE } == true
        if (visible && isRefreshing && ValueAnimator.areAnimatorsEnabled() && brand.composition != null) {
            if (!brand.isAnimating) brand.resumeAnimation()
        } else if (brand.isAnimating) {
            brand.pauseAnimation()
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setProgressBackgroundColorSchemeResource(R.color.pm_loading_surface)
        val icon = indicator
        if (icon != null) {
            icon.setImageResource(R.drawable.ic_pm_brand_loading_static)
            LottieCompositionFactory.fromRawRes(context, R.raw.pisamusic_loading).addListener { composition ->
                if (indicator === icon && isAttachedToWindow) {
                    brand.setComposition(composition)
                    brand.progress = 0.25f
                    icon.setImageDrawable(brand)
                }
            }
        }
        viewTreeObserver.addOnPreDrawListener(drawListener)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(drawListener)
        brand.pauseAnimation()
        super.onDetachedFromWindow()
    }
}
