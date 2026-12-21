package cn.partialy.pm.ui.settings

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.mine.MineRefreshedChromePolicy
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import kotlin.math.ceil

/** All refreshed settings pages use the same sampled glass and ambient scroll curve as Mine. */
internal class SettingsHeaderController(
    activity: ComponentActivity,
    private val root: ViewGroup,
    private val scroll: View,
    protectIme: Boolean = false,
    private val statusSpacer: View = root.findViewById(R.id.settingsStatusBarSpacer),
    private val enableScrollGlass: Boolean = true,
    private val applyContentInsets: ((topPx: Int, bottomPx: Int) -> Unit)? = null,
    imeStrategy: PmImeAnimationStrategy = PmImeAnimationStrategy.ANIMATED_PADDING,
    imeTargets: List<PmImeTarget> = emptyList(),
    private val contentMaxWidthDp: Float = PmAdaptiveMetrics.SETTINGS_CONTENT_MAX_WIDTH_DP,
) {
    private val glass = root.findViewById<PmFeatheredGlassView>(R.id.settingsGlass)
    private val backdrop = root.findViewById<View>(R.id.settingsBackdrop)
    private val chrome = root.findViewById<View>(R.id.appBarLayout)
    private val headerRow: View? = (chrome as? ViewGroup)?.getChildAt(1)
    private val density = root.resources.displayMetrics.density
    private val baseTop = scroll.paddingTop
    private val baseBottom = scroll.paddingBottom
    private val baseLeft = scroll.paddingLeft
    private val baseRight = scroll.paddingRight
    private val baseHeaderLeft = headerRow?.paddingLeft ?: 0
    private val baseHeaderRight = headerRow?.paddingRight ?: 0
    private var topInset = 0
    private var bottomInset = 0
    private var safeLeftInset = 0
    private var safeRightInset = 0
    private var released = false
    private var lastOffset = -1
    private var shortListAnchorRequested = false
    private var observedTree: ViewTreeObserver? = null
    private var imeBinding: PmImeBindingHandle? = null
    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        syncScroll()
        true
    }
    private val chromeLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
    private val recyclerListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = syncScroll()
    }

    init {
        val night = (root.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        activity.enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        if (enableScrollGlass) {
            glass.visibility = View.VISIBLE
            glass.bindBackdropSource(backdrop)
        } else {
            glass.visibility = View.GONE
            glass.glassProgress = 0f
            glass.bindBackdropSource(null)
        }
        // Header rows have a fixed height. Reserve their space before the first list layout,
        // rather than measuring a list at y=0 then changing its start edge after layout.
        applyGeometry()
        imeBinding = root.bindImeInsets(
            windowMode = if (protectIme) PmImeWindowMode.ROOT_IME_PADDING else PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = if (protectIme) PmImePaddingMode.EXTRA_OVER_NAV else PmImePaddingMode.NONE,
            strategy = if (protectIme) imeStrategy else PmImeAnimationStrategy.NONE,
            targets = if (protectIme) imeTargets else emptyList(),
            onInsetsApplied = { rawInsets, _ ->
                val sysBars = rawInsets.getInsets(WindowInsetsCompat.Type.systemBars())
                val safeHoriz = rawInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
                topInset = sysBars.top
                bottomInset = sysBars.bottom
                safeLeftInset = safeHoriz.left
                safeRightInset = safeHoriz.right
                if (statusSpacer.layoutParams.height != topInset) {
                    statusSpacer.updateLayoutParams<ViewGroup.LayoutParams> { height = topInset }
                }
                refresh()
            },
        )
        chrome.addOnLayoutChangeListener(chromeLayoutListener)
        if (enableScrollGlass) {
            when (scroll) {
                is RecyclerView -> scroll.addOnScrollListener(recyclerListener)
                is NestedScrollView -> scroll.setOnScrollChangeListener(
                    NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> syncScroll() },
                )
                else -> scroll.setOnScrollChangeListener { _, _, _, _, _ -> syncScroll() }
            }
            chrome.doOnLayout { refresh() }
            // Re-evaluate after adapter/layout/inset changes, including short non-scrollable lists.
            // Do not treat an intermediate RecyclerView scrollbar estimate as a real scroll.
            scroll.doOnLayout {
                if (!released) {
                    observedTree = scroll.viewTreeObserver.also { it.addOnPreDrawListener(preDrawListener) }
                    syncScroll()
                }
            }
        } else {
            chrome.doOnLayout { refresh() }
        }
    }

    fun refresh() {
        if (released) return
        if (enableScrollGlass) {
            glass.applyAppearanceFromPrefs()
        } else {
            glass.visibility = View.GONE
            glass.glassProgress = 0f
        }
        lastOffset = -1
        applyGeometry()
        syncScroll()
    }

    private fun applyGeometry() {
        // The measured chrome height may still reflect the previous status inset.
        val row = headerRow ?: (chrome as ViewGroup).getChildAt(1)
        val rowHeight = row.layoutParams.height.takeIf { it > 0 } ?: row.height
        val solid = rowHeight + topInset
        if (solid <= 0) return

        // 首次测量前 root.width == 0，不能回退用整屏宽度计算居中留白，避免 430dp 抽屉内首帧闪跳
        val containerWidth = root.width.coerceAtLeast(0)
        val isLandscape = PmAdaptiveMetrics.isLandscape(root.context)
        val effectiveMaxWidthDp = if (applyContentInsets == null) contentMaxWidthDp else 0f
        val (padLeft, padRight) = PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
            containerWidthPx = containerWidth,
            safeLeftPx = safeLeftInset,
            safeRightPx = safeRightInset,
            isLandscape = isLandscape,
            density = density,
            maxContentWidthDp = effectiveMaxWidthDp,
        )

        val targetHeaderLeft = baseHeaderLeft + padLeft
        val targetHeaderRight = baseHeaderRight + padRight
        if (row.paddingLeft != targetHeaderLeft || row.paddingRight != targetHeaderRight) {
            row.updatePadding(left = targetHeaderLeft, right = targetHeaderRight)
        }

        if (applyContentInsets != null) {
            applyContentInsets.invoke(solid, bottomInset)
        } else {
            val top = solid + baseTop
            val bottom = baseBottom + bottomInset
            val left = baseLeft + padLeft
            val right = baseRight + padRight
            if (scroll.paddingTop != top || scroll.paddingBottom != bottom ||
                scroll.paddingLeft != left || scroll.paddingRight != right
            ) {
                val topChanged = scroll.paddingTop != top
                val list = scroll as? RecyclerView
                val manager = list?.layoutManager as? LinearLayoutManager
                val first = manager?.findViewByPosition(0)
                val atTop = first != null && manager != null &&
                    decoratedStart(manager, first) >= list.paddingTop
                scroll.updatePadding(left = left, top = top, right = right, bottom = bottom)
                // Preserve the logical start during inset changes; don't reset a genuinely
                // scrolled list or a pending restored/deep-link position.
                if (atTop && topChanged) {
                    manager.scrollToPositionWithOffset(0, 0)
                }
            }
        }
        if (enableScrollGlass) {
            glass.activeSolidHeightPx = solid.toFloat()
            val height = solid + ceil(glass.effectiveFeatherHeightPx).toInt()
            if (glass.layoutParams.height != height) {
                glass.updateLayoutParams<ViewGroup.LayoutParams> { this.height = height }
            }
        }
    }

    private fun decoratedStart(manager: LinearLayoutManager, view: View): Int =
        manager.getDecoratedTop(view) - (view.layoutParams as RecyclerView.LayoutParams).topMargin

    private fun recyclerOffset(list: RecyclerView): Int? {
        if (list.isLayoutRequested || list.isComputingLayout || list.hasPendingAdapterUpdates()) return null
        val manager = list.layoutManager as? LinearLayoutManager ?: return 0
        val count = manager.itemCount
        if (count == 0) return 0
        val first = manager.findViewByPosition(0)
        if (first == null) {
            if (manager.childCount == 0) return 0
            // The first section has genuinely left the viewport.
            return list.computeVerticalScrollOffset().coerceAtLeast(0)
        }
        val start = decoratedStart(manager, first)
        val last = manager.findViewByPosition(count - 1)
        val contentHeight = last?.let {
            manager.getDecoratedBottom(it) + (it.layoutParams as RecyclerView.LayoutParams).bottomMargin - start
        }
        val available = (list.height - list.paddingTop - list.paddingBottom).coerceAtLeast(0)
        val fits = SettingsScrollPosition.fitsViewport(contentHeight, available)
        if (fits && start != list.paddingTop && !shortListAnchorRequested) {
            shortListAnchorRequested = true
            manager.scrollToPositionWithOffset(0, 0)
        } else if (!fits || start == list.paddingTop) {
            shortListAnchorRequested = false
        }
        return SettingsScrollPosition.offsetAtFirstItem(list.paddingTop, start, fits)
    }

    private fun syncScroll() {
        if (released || !enableScrollGlass) return
        val offset = when (scroll) {
            is RecyclerView -> recyclerOffset(scroll) ?: return
            else -> if (scroll.canScrollVertically(-1)) scroll.scrollY.coerceAtLeast(0) else 0
        }
        if (lastOffset == offset) return
        lastOffset = offset
        glass.glassProgress = MineRefreshedChromePolicy.ambientGlassProgress(offset.toFloat(), density)
        if (glass.glassProgress > 0.001f) glass.notifyBackdropChanged()
    }

    fun release() {
        released = true
        observedTree?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDrawListener)
        observedTree = null
        chrome.removeOnLayoutChangeListener(chromeLayoutListener)
        imeBinding?.dispose()
        imeBinding = null
        when (scroll) {
            is RecyclerView -> scroll.removeOnScrollListener(recyclerListener)
            is NestedScrollView -> scroll.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
            else -> scroll.setOnScrollChangeListener(null)
        }
        glass.bindBackdropSource(null)
    }
}
