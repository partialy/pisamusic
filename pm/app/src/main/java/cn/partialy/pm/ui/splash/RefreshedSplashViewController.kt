package cn.partialy.pm.ui.splash

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivitySplashRefreshedBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import coil.load
import coil.transform.CircleCropTransformation
import com.airbnb.lottie.LottieDrawable

/**
 * 焕新启动页（方案 A）视图与动效编排控制器：
 * - 两段式品牌主动画（0..36f 入场，36..144f 循环）
 * - 0.8s 书法轨迹手写字标（288ms 延迟起笔）
 * - 静谧 Slogan 从左到右揭示 + 底部无蓝点品牌标识
 * - 已登录态磨砂欢迎胶囊（含 5 档时段问候与用户头像）
 */
class RefreshedSplashViewController(
    private val binding: ActivitySplashRefreshedBinding,
    private val palette: SplashThemePalette,
    private val isNight: Boolean,
    private val session: AccountSessionStore.Session,
    private val avatarUrl: String?,
    onEnterLocalModeClick: () -> Unit,
) {
    private val context = binding.root.context
    private val density = context.resources.displayMetrics.density
    private val easeOutCubic = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private var released = false
    private var introCanceled = false
    private var sloganRevealAnimator: ValueAnimator? = null
    private val scheduledRunnables = mutableListOf<Runnable>()

    init {
        binding.splashAmbientBackdrop.setPalette(palette, isNight)
        val baseFooterBottomPx = (FOOTER_BASE_BOTTOM_DP * density).toInt()
        binding.splashFooterAnchor.applySystemBarsInsets { insets ->
            binding.splashFooterAnchor.updatePadding(bottom = baseFooterBottomPx + insets.bottom)
        }
        binding.btnEnterLocalMode.setOnClickListener { onEnterLocalModeClick() }
        applyCompactHeightIfNeeded()
        bindUserCapsule()
    }

    private fun applyCompactHeightIfNeeded() {
        val heightDp = context.resources.configuration.screenHeightDp
        if (heightDp in 1 until COMPACT_HEIGHT_THRESHOLD_DP) {
            binding.splashHeroGuideTop.setGuidelinePercent(0.08f)
            val compactLogoPx = (132f * density).toInt()
            binding.splashBrandLottie.layoutParams = binding.splashBrandLottie.layoutParams.apply {
                width = compactLogoPx
                height = compactLogoPx
            }
        }
    }

    private fun bindUserCapsule() {
        if (!session.loggedIn) {
            binding.splashUserCapsule.visibility = View.GONE
            return
        }
        val ringStart = if (isNight) palette.avatarRingDarkStart else palette.avatarRingLightStart
        val ringEnd = if (isNight) palette.avatarRingDarkEnd else palette.avatarRingLightEnd
        binding.splashUserAvatarRing.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(ringStart, ringEnd),
        ).apply {
            shape = GradientDrawable.OVAL
        }

        binding.splashUserGreetText.text = SplashGreetingPolicy.resolveGreetingText(context)
        binding.splashUserNickText.text = SplashGreetingPolicy.resolveDisplayNickname(context, session.user)
        if (avatarUrl.isNullOrBlank()) {
            binding.splashUserAvatar.load(R.drawable.ic_pm_icon) {
                transformations(CircleCropTransformation())
            }
        } else {
            binding.splashUserAvatar.load(avatarUrl) {
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
                transformations(CircleCropTransformation())
            }
        }
        binding.splashUserCapsule.visibility = View.VISIBLE
    }

    fun startAnimations() {
        if (released) return
        binding.splashBrandLottie.setFailureListener { Log.w(TAG, "启动页主动画加载失败", it) }
        binding.splashWordmarkLottie.setFailureListener { Log.w(TAG, "启动页字标动画加载失败", it) }

        binding.splashBrandLottie.setAnimation(palette.brandLottieRes)
        binding.splashWordmarkLottie.setAnimation(palette.wordmarkLottieRes)

        if (!ValueAnimator.areAnimatorsEnabled()) {
            showStaticFinalState()
            return
        }

        // ① 主动画两段式：0..36f 入场后无缝接 36..144f 循环
        introCanceled = false
        binding.splashBrandLottie.setMinAndMaxFrame(0, INTRO_END_FRAME)
        binding.splashBrandLottie.repeatCount = 0
        binding.splashBrandLottie.addAnimatorListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                introCanceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (released || introCanceled) return
                binding.splashBrandLottie.removeAllAnimatorListeners()
                binding.splashBrandLottie.setMinAndMaxFrame(INTRO_END_FRAME, LOOP_END_FRAME)
                binding.splashBrandLottie.repeatCount = LottieDrawable.INFINITE
                binding.splashBrandLottie.playAnimation()
            }
        })
        binding.splashBrandLottie.playAnimation()

        // ② 书法轨迹手写字标（0.8s 绘制，延迟 288ms 起笔）
        binding.splashWordmarkLottie.repeatCount = 0
        binding.splashWordmarkLottie.progress = 0f
        postDelayedTask(WORDMARK_START_DELAY_MS) {
            binding.splashWordmarkLottie.playAnimation()
        }

        // ③ Slogan 与底部无蓝点标识行同步揭示
        binding.splashSloganDashStart.scaleX = 0f
        binding.splashSloganDashEnd.scaleX = 0f
        binding.splashSloganContainer.alpha = 0f
        binding.splashSloganContainer.translationY = 5f * density
        binding.splashFooterBrandText.alpha = 0f
        postDelayedTask(SLOGAN_START_DELAY_MS) {
            animateSloganAndFooter()
        }

        // ④ 已登录欢迎胶囊错拍温润浮现
        if (session.loggedIn) {
            binding.splashUserCapsule.alpha = 0f
            binding.splashUserCapsule.translationY = 10f * density
            binding.splashUserCapsule.scaleX = 0.97f
            binding.splashUserCapsule.scaleY = 0.97f
            postDelayedTask(CAPSULE_START_DELAY_MS) {
                binding.splashUserCapsule.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(CAPSULE_REVEAL_DURATION_MS)
                    .setInterpolator(easeOutCubic)
                    .start()
            }
        }
    }

    private fun showStaticFinalState() {
        binding.splashBrandLottie.frame = INTRO_END_FRAME
        binding.splashWordmarkLottie.progress = 1f
        binding.splashSloganDashStart.scaleX = 1f
        binding.splashSloganDashEnd.scaleX = 1f
        binding.splashSloganContainer.alpha = 1f
        binding.splashSloganContainer.translationY = 0f
        binding.splashSloganText.clipBounds = null
        binding.splashFooterBrandText.alpha = 1f
        if (session.loggedIn) {
            binding.splashUserCapsule.alpha = 1f
            binding.splashUserCapsule.translationY = 0f
            binding.splashUserCapsule.scaleX = 1f
            binding.splashUserCapsule.scaleY = 1f
        }
    }

    private fun animateSloganAndFooter() {
        if (released) return
        binding.splashSloganContainer.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(450L)
            .setInterpolator(easeOutCubic)
            .start()
        binding.splashSloganDashStart.animate()
            .scaleX(1f)
            .setDuration(420L)
            .setInterpolator(easeOutCubic)
            .start()
        binding.splashSloganDashEnd.animate()
            .scaleX(1f)
            .setDuration(420L)
            .setInterpolator(easeOutCubic)
            .start()
        binding.splashFooterBrandText.animate()
            .alpha(1f)
            .setDuration(550L)
            .start()

        val sloganText = binding.splashSloganText
        val w = sloganText.width
        val h = sloganText.height
        if (w > 0 && h > 0) {
            val clipRect = Rect(0, 0, 0, h)
            sloganText.clipBounds = clipRect
            sloganRevealAnimator?.cancel()
            sloganRevealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SLOGAN_TYPE_DURATION_MS
                interpolator = easeOutCubic
                addUpdateListener { anim ->
                    if (released) return@addUpdateListener
                    val p = anim.animatedValue as Float
                    clipRect.right = (w * p).toInt()
                    sloganText.clipBounds = clipRect
                    sloganText.invalidate()
                }
                doOnEnd {
                    if (!released) sloganText.clipBounds = null
                }
                start()
            }
        }
    }

    fun showLocalModeBox(show: Boolean) {
        if (released) return
        val box = binding.splashLocalModeBox
        box.animate().cancel()
        if (!show) {
            box.visibility = View.GONE
            box.alpha = 0f
            return
        }
        box.visibility = View.VISIBLE
        if (!ValueAnimator.areAnimatorsEnabled()) {
            box.alpha = 1f
            box.translationY = 0f
            return
        }
        box.alpha = 0f
        box.translationY = 6f * density
        box.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(350L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun release() {
        released = true
        introCanceled = true
        scheduledRunnables.forEach { binding.root.removeCallbacks(it) }
        scheduledRunnables.clear()
        sloganRevealAnimator?.cancel()
        sloganRevealAnimator = null
        binding.splashBrandLottie.removeAllAnimatorListeners()
        binding.splashBrandLottie.cancelAnimation()
        binding.splashWordmarkLottie.cancelAnimation()
        binding.splashSloganContainer.animate().cancel()
        binding.splashSloganDashStart.animate().cancel()
        binding.splashSloganDashEnd.animate().cancel()
        binding.splashFooterBrandText.animate().cancel()
        binding.splashUserCapsule.animate().cancel()
        binding.splashLocalModeBox.animate().cancel()
    }

    private fun postDelayedTask(delayMs: Long, action: () -> Unit) {
        val runnable = Runnable {
            if (!released) action()
        }
        scheduledRunnables.add(runnable)
        binding.root.postDelayed(runnable, delayMs)
    }

    companion object {
        private const val TAG = "RefreshedSplash"
        private const val INTRO_END_FRAME = 36
        private const val LOOP_END_FRAME = 144
        private const val WORDMARK_START_DELAY_MS = 288L
        private const val SLOGAN_START_DELAY_MS = 736L
        private const val SLOGAN_TYPE_DURATION_MS = 520L
        private const val CAPSULE_START_DELAY_MS = 832L
        private const val CAPSULE_REVEAL_DURATION_MS = 520L
        private const val FOOTER_BASE_BOTTOM_DP = 24f
        private const val COMPACT_HEIGHT_THRESHOLD_DP = 520
    }
}
