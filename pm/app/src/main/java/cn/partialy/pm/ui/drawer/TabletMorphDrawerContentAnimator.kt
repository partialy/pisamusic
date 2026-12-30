package cn.partialy.pm.ui.drawer

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.databinding.MainDrawerContentBinding

/**
 * 大屏侧栏形变卡片的内容分段显现与快速退场编排器。
 * 严格按设计稿 4 段节奏驱动：头像+扫一扫 → 四宫格微波浪 → 横栏逐行 → 底部四键 1-2-3-4 弹性入场。
 */
internal class TabletMorphDrawerContentAnimator(
    private val density: Float,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val pendingRunnables = mutableListOf<Runnable>()
    private val activeViews = LinkedHashSet<View>()

    private val easeOutCubic = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val gridPopInterpolator = PathInterpolator(0.34f, 1.32f, 0.64f, 1f)
    private val footerPopInterpolator = PathInterpolator(0.34f, 1.45f, 0.64f, 1f)
    private val hideInterpolator = DecelerateInterpolator(1.2f)

    fun prepareHidden(binding: MainDrawerContentBinding) {
        cancelAll(binding)
        resetScrollTop(binding)

        val seg1 = binding.drawerHeader
        seg1.alpha = 0f
        seg1.translationY = dp(10f)
        seg1.scaleX = 1f
        seg1.scaleY = 1f

        val seg2 = binding.drawerGridTopContainer
        if (seg2.isVisible) {
            seg2.alpha = 1f
            seg2.translationY = 0f
            seg2.scaleX = 1f
            seg2.scaleY = 1f
            collectGridCells(seg2).forEach { cell ->
                cell.alpha = 0f
                cell.translationY = dp(10f)
                cell.scaleX = 0.86f
                cell.scaleY = 0.86f
            }
        }

        val seg3 = binding.drawerFeatureCard
        seg3.alpha = 0f
        seg3.translationY = dp(12f)
        seg3.scaleX = 1f
        seg3.scaleY = 1f
        collectListRows(binding).forEach { row ->
            row.alpha = 0f
            row.translationY = dp(10f)
            row.scaleX = 1f
            row.scaleY = 1f
        }

        val gridBottom = binding.drawerGridBottomContainer
        if (gridBottom.isVisible) {
            gridBottom.alpha = 1f
            gridBottom.translationY = 0f
            gridBottom.scaleX = 1f
            gridBottom.scaleY = 1f
            collectGridCells(gridBottom).forEach { cell ->
                cell.alpha = 0f
                cell.translationY = dp(10f)
                cell.scaleX = 0.86f
                cell.scaleY = 0.86f
            }
        }

        collectFooterButtons(binding).forEach { btn ->
            btn.alpha = 0f
            btn.translationY = dp(18f)
            btn.scaleX = 0.82f
            btn.scaleY = 0.82f
        }
    }

    fun playSegmentedReveal(binding: MainDrawerContentBinding) {
        cancelPendingCallbacks()

        // 第 1 段（0ms）：头像 + 扫一扫
        animateIn(binding.drawerHeader, durationMs = 240L, interpolator = easeOutCubic)

        // 第 2 段（+55ms）：四宫格内部 4 枚微波浪错峰（父容器保持不透明避免双重 alpha 叠乘）
        schedule(55L) {
            val seg2 = binding.drawerGridTopContainer
            if (seg2.isVisible) {
                collectGridCells(seg2).forEachIndexed { idx, cell ->
                    schedule(idx * 28L) {
                        animateIn(cell, durationMs = 280L, interpolator = gridPopInterpolator)
                    }
                }
            }
        }

        // 第 3 段（+115ms）：横栏列表区与逐行错峰
        schedule(115L) {
            val seg3 = binding.drawerFeatureCard
            animateIn(seg3, durationMs = 240L, interpolator = easeOutCubic)
            val rows = collectListRows(binding)
            rows.forEachIndexed { idx, row ->
                schedule(idx * 26L) {
                    animateIn(row, durationMs = 240L, interpolator = easeOutCubic)
                }
            }
            val gridBottom = binding.drawerGridBottomContainer
            if (gridBottom.isVisible) {
                val baseDelay = (rows.size.coerceAtMost(8) * 20L).coerceAtLeast(40L)
                schedule(baseDelay) {
                    collectGridCells(gridBottom).forEachIndexed { idx, cell ->
                        schedule(idx * 28L) {
                            animateIn(cell, durationMs = 280L, interpolator = gridPopInterpolator)
                        }
                    }
                }
            }
        }

        // 第 4 段（+205ms）：底部 4 个按钮严格 1 → 2 → 3 → 4 依次弹性入场
        schedule(205L) {
            collectFooterButtons(binding).forEachIndexed { idx, btn ->
                schedule(idx * 75L) {
                    animateIn(btn, durationMs = 340L, interpolator = footerPopInterpolator)
                }
            }
        }
    }

    fun playFastHide(binding: MainDrawerContentBinding) {
        cancelPendingCallbacks()
        val targets = collectAllHideTargets(binding)
        targets.forEach { view ->
            view.animate().cancel()
            activeViews.add(view)
            view.animate()
                .alpha(0f)
                .translationY(dp(6f))
                .scaleX(0.96f)
                .scaleY(0.96f)
                .setDuration(110L)
                .setInterpolator(hideInterpolator)
                .start()
        }
    }

    fun restoreAllImmediate(binding: MainDrawerContentBinding) {
        cancelAll(binding)
        collectAllResetTargets(binding).forEach { view ->
            view.animate().cancel()
            view.alpha = 1f
            view.translationY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    fun cancelAll(binding: MainDrawerContentBinding? = null) {
        cancelPendingCallbacks()
        activeViews.forEach { it.animate().cancel() }
        activeViews.clear()
        if (binding != null) {
            collectAllResetTargets(binding).forEach { it.animate().cancel() }
        }
    }

    private fun animateIn(view: View, durationMs: Long, interpolator: android.animation.TimeInterpolator) {
        view.animate().cancel()
        activeViews.add(view)
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(durationMs)
            .setInterpolator(interpolator)
            .start()
    }

    private fun schedule(delayMs: Long, block: () -> Unit) {
        val runnable = object : Runnable {
            override fun run() {
                pendingRunnables.remove(this)
                block()
            }
        }
        pendingRunnables.add(runnable)
        if (delayMs <= 0L) {
            handler.post(runnable)
        } else {
            handler.postDelayed(runnable, delayMs)
        }
    }

    private fun cancelPendingCallbacks() {
        pendingRunnables.forEach { handler.removeCallbacks(it) }
        pendingRunnables.clear()
    }

    private fun resetScrollTop(binding: MainDrawerContentBinding) {
        val root = binding.root as? ViewGroup ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is NestedScrollView) {
                child.scrollTo(0, 0)
                return
            }
        }
    }

    private fun collectFooterButtons(binding: MainDrawerContentBinding): List<View> =
        listOf(
            binding.drawerScanButton,
            binding.drawerFeedbackButton,
            binding.drawerSettingsButton,
            binding.drawerSwitchLocalButton,
        ).filter { it.isVisible }

    private fun collectGridCells(gridContainer: ViewGroup): List<View> {
        val result = mutableListOf<View>()
        for (i in 0 until gridContainer.childCount) {
            val row = gridContainer.getChildAt(i) as? ViewGroup ?: continue
            if (!row.isVisible) continue
            for (j in 0 until row.childCount) {
                val cell = row.getChildAt(j)
                if (cell.isVisible && cell.javaClass != android.widget.Space::class.java) {
                    result.add(cell)
                }
            }
        }
        return result
    }

    private fun collectListRows(binding: MainDrawerContentBinding): List<View> {
        val result = mutableListOf<View>()
        val fixed = binding.drawerFixedActionsContainer
        for (i in 0 until fixed.childCount) {
            val child = fixed.getChildAt(i)
            if (child.isVisible) result.add(child)
        }
        val dynamic = binding.drawerDynamicListSectionContainer
        if (dynamic.isVisible) {
            for (i in 0 until dynamic.childCount) {
                val child = dynamic.getChildAt(i)
                if (child.isVisible) result.add(child)
            }
        }
        return result
    }

    private fun collectAllHideTargets(binding: MainDrawerContentBinding): List<View> {
        val targets = mutableListOf<View>()
        targets.add(binding.drawerHeader)
        if (binding.drawerGridTopContainer.isVisible) {
            targets.addAll(collectGridCells(binding.drawerGridTopContainer))
        }
        targets.add(binding.drawerFeatureCard)
        targets.addAll(collectListRows(binding))
        if (binding.drawerGridBottomContainer.isVisible) {
            targets.addAll(collectGridCells(binding.drawerGridBottomContainer))
        }
        targets.addAll(collectFooterButtons(binding))
        return targets
    }

    private fun collectAllResetTargets(binding: MainDrawerContentBinding): List<View> {
        val targets = mutableListOf<View>()
        targets.add(binding.drawerHeader)
        targets.add(binding.drawerGridTopContainer)
        targets.addAll(collectGridCells(binding.drawerGridTopContainer))
        targets.add(binding.drawerFeatureCard)
        val fixed = binding.drawerFixedActionsContainer
        for (i in 0 until fixed.childCount) targets.add(fixed.getChildAt(i))
        val dynamic = binding.drawerDynamicListSectionContainer
        for (i in 0 until dynamic.childCount) targets.add(dynamic.getChildAt(i))
        targets.add(binding.drawerGridBottomContainer)
        targets.addAll(collectGridCells(binding.drawerGridBottomContainer))
        targets.add(binding.drawerScanButton)
        targets.add(binding.drawerFeedbackButton)
        targets.add(binding.drawerSettingsButton)
        targets.add(binding.drawerSwitchLocalButton)
        return targets
    }

    private fun dp(value: Float): Float = value * density
}
