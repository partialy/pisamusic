package cn.partialy.pm.ui.home.fm

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentHomeFmBinding
import cn.partialy.pm.databinding.ItemFmKSceneBinding
import cn.partialy.pm.databinding.LayoutFmPaneKBinding
import cn.partialy.pm.network.fm.KgConceptScene
import cn.partialy.pm.network.fm.KgFmCategory
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import coil.load
import kotlin.math.roundToInt

/** 酷狗 FM 的场景、精选及分类分页展示。 */
internal class HomeFmKgConsoleBinder(
    private val binding: FragmentHomeFmBinding,
    private val paneK: LayoutFmPaneKBinding,
    private val onSceneClick: (Int) -> Unit,
    private val onCategoryClick: (Int) -> Unit,
    private val onStationClick: (KgFmStation) -> Unit,
) {
    private val context = binding.root.context
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density
    private val rowHeight = dp(64) + dp(28 * (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f))
    private val featuredAdapter = FmKgFeaturedAdapter(onStationClick)
    private val featuredManager = GridLayoutManager(context, 2, RecyclerView.HORIZONTAL, false)
    private val categoryAdapter = FmKgCategoryPagerAdapter(rowHeight, onStationClick)
    private val pager = paneK.fmKStationPager
    private var categoryTabs: PmAnimatedTextTabs? = null
    private var scenes = emptyList<KgConceptScene>()
    private var categories = emptyList<KgFmCategory>()
    private var sceneCards = emptyList<ItemFmKSceneBinding>()
    private var sceneColumns = 3
    private var wideLayout = false
    private var categoryColumns = 2
    private var selectedSceneIndex = -1
    private var selectedCategoryIndex = 0
    private var activeStationId: String? = null
    private var isDark = isNightMode()
    private var updatingCatalog = false
    private var resetCategoryScroll = false
    private var lastGeometryWidth = -1
    private var lastGeometryHeight = -1
    private var lastGeometryWide = false
    private var disposed = false
    private var geometryPostScheduled = false
    private val pendingGeometryRunnable = Runnable {
        geometryPostScheduled = false
        if (!disposed) {
            applyGeometry()
        }
    }

    private val layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) {
            scheduleGeometryUpdate()
        }
    }
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            categoryTabs?.setProgress(position + positionOffset)
        }

        override fun onPageSelected(position: Int) {
            if (updatingCatalog || position !in categories.indices) return
            if (selectedCategoryIndex != position) {
                selectedCategoryIndex = position
                resetCategoryScroll = true
                onCategoryClick(position)
            }
            ensureTabVisible(position)
            if (pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) settleCategoryPage()
        }

        override fun onPageScrollStateChanged(state: Int) {
            if (state == ViewPager2.SCROLL_STATE_IDLE && !updatingCatalog) settleCategoryPage()
        }
    }

    init {
        paneK.fmKFeaturedRow.layoutManager = featuredManager
        paneK.fmKFeaturedRow.adapter = featuredAdapter
        paneK.fmKFeaturedRow.itemAnimator = null
        pager.adapter = categoryAdapter
        pager.registerOnPageChangeCallback(pageCallback)
        paneK.fmPaneK.addOnLayoutChangeListener(layoutListener)
        binding.root.addOnLayoutChangeListener(layoutListener)
        updateGeometry()
    }

    fun render(state: HomeFmUiState) {
        val newDark = isNightMode()
        val themeChanged = newDark != isDark
        isDark = newDark
        val stationId = state.kActiveStation?.fmId
        val selectionChanged = selectedSceneIndex != state.kSelectedSceneIndex || activeStationId != stationId
        selectedSceneIndex = state.kSelectedSceneIndex
        activeStationId = stationId

        if (scenes != state.kCatalog.scenes || themeChanged) {
            scenes = state.kCatalog.scenes
            rebuildScenes()
        } else if (selectionChanged) {
            updateSceneSelection()
        }

        featuredAdapter.submitList(state.kCatalog.recommended)
        featuredAdapter.updateActiveStation(stationId)

        val newCategories = state.kCatalog.categories
        val categoryIndex = state.kSelectedCategoryIndex.coerceIn(0, newCategories.lastIndex.coerceAtLeast(0))
        if (categories != newCategories) {
            updatingCatalog = true
            categories = newCategories
            selectedCategoryIndex = categoryIndex
            resetCategoryScroll = false
            categoryAdapter.submitCategories(categories)
            rebuildCategoryTabs()
            pager.setCurrentItem(categoryIndex, false)
            updatingCatalog = false
            settleCategoryPage()
        } else if (selectedCategoryIndex != categoryIndex) {
            selectedCategoryIndex = categoryIndex
            pager.setCurrentItem(categoryIndex, false)
            settleCategoryPage()
        } else if (themeChanged) {
            rebuildCategoryTabs()
        }
        categoryAdapter.updateActiveStation(stationId)
    }

    fun dispose() {
        disposed = true
        geometryPostScheduled = false
        paneK.fmPaneK.removeCallbacks(pendingGeometryRunnable)
        paneK.fmPaneK.removeOnLayoutChangeListener(layoutListener)
        binding.root.removeOnLayoutChangeListener(layoutListener)
        pager.unregisterOnPageChangeCallback(pageCallback)
        categoryTabs?.dispose()
        categoryTabs = null
        pager.adapter = null
        paneK.fmKFeaturedRow.adapter = null
    }

    fun setWideLayout(wide: Boolean) {
        if (wideLayout == wide) return
        wideLayout = wide
        updateGeometry()
    }

    private fun updateGeometry() {
        if (disposed) return
        if (paneK.fmPaneK.isInLayout || binding.root.isInLayout) {
            scheduleGeometryUpdate()
            return
        }
        applyGeometry()
    }

    private fun scheduleGeometryUpdate() {
        if (disposed || geometryPostScheduled) return
        geometryPostScheduled = true
        paneK.fmPaneK.post(pendingGeometryRunnable)
    }

    private fun applyGeometry() {
        val width = paneK.fmPaneK.width.takeIf { it > 0 }
            ?: binding.root.width.takeIf { it > 0 }
            ?: return
        val windowHeight = binding.root.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        if (width == lastGeometryWidth && windowHeight == lastGeometryHeight && wideLayout == lastGeometryWide) {
            return
        }
        lastGeometryWidth = width
        lastGeometryHeight = windowHeight
        lastGeometryWide = wideLayout

        val widthDp = width / density
        val newSceneColumns = if (wideLayout) 3 else fmCompactCardColumns(widthDp)
        if (sceneColumns != newSceneColumns) {
            sceneColumns = newSceneColumns
            rebuildScenes()
        }
        val newCategoryColumns = when {
            widthDp >= 720 -> 4
            widthDp >= 520 -> 3
            else -> 2
        }
        if (categoryColumns != newCategoryColumns) {
            categoryColumns = newCategoryColumns
            categoryAdapter.updateColumns(newCategoryColumns)
            updateCategoryHeight()
        }

        val landscape = PmAdaptiveMetrics.isLandscape(context)
        val tablet = PmAdaptiveMetrics.isTablet(context)
        val spanCount = PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount(
            windowHeightPx = windowHeight,
            isLandscape = landscape,
            density = density,
        )
        if (featuredManager.spanCount != spanCount) {
            featuredManager.spanCount = spanCount
            paneK.fmKFeaturedRow.recycledViewPool.clear()
        }
        val cardWidth = PmAdaptiveMetrics.computeHomeRecommendPlaylistCardWidthPx(width, landscape, tablet, density)
        featuredAdapter.updateCardWidth(cardWidth)
        val stripHeight = PmAdaptiveMetrics.computeHomeRecommendPlaylistStripHeightPx(cardWidth, spanCount, density)
        if (paneK.fmKFeaturedRow.layoutParams.height != stripHeight) {
            paneK.fmKFeaturedRow.updateLayoutParams { height = stripHeight }
        }
    }

    private fun rebuildScenes() {
        val cards = mutableListOf<ItemFmKSceneBinding>()
        paneK.fmKSceneRow.replaceFmCompactCards(scenes.size, sceneColumns, dp(64), dp(8)) { index, row ->
            val card = ItemFmKSceneBinding.inflate(inflater, row, false)
            bindSceneArt(card, scenes[index])
            card.root.setOnClickListener { onSceneClick(index) }
            cards.add(card)
            card.root
        }
        sceneCards = cards
        updateSceneSelection()
    }

    private fun bindSceneArt(card: ItemFmKSceneBinding, scene: KgConceptScene) {
        val palette = scenePalette(scene.sceneId)
        card.root.contentDescription = scene.name
        card.root.clipToOutline = true
        card.fmSceneTitle.text = scene.name
        card.fmSceneTitle.setTextColor(if (isDark) Color.WHITE else palette.accent)
        val fallback = ContextCompat.getDrawable(context, palette.fallbackIcon)
        card.fmSceneIcon.load(scene.iconUrl?.takeIf(String::isNotBlank) ?: palette.fallbackIcon) {
            placeholder(fallback)
            error(fallback)
        }

        val artUrl = if (isDark) scene.homeIconDarkUrl else scene.homeIconUrl
        if (artUrl.isNullOrBlank()) return
        // 首页素材是正方形，顶部标题与底部波纹分别裁切，保证小卡片中的字形等比。
        card.fmSceneHomeArt.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                updateSceneArtMatrix(card.fmSceneHomeArt, alignBottom = false)
            }
        }
        card.fmSceneWaveArt.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                updateSceneArtMatrix(card.fmSceneWaveArt, alignBottom = true)
            }
        }
        card.fmSceneHomeArt.load(artUrl) {
            size(dp(240))
            listener(
                onSuccess = { _, _ ->
                    updateSceneArtMatrix(card.fmSceneHomeArt, alignBottom = false)
                    card.fmSceneTitle.isVisible = false
                },
                onError = { _, _ -> card.fmSceneTitle.isVisible = true },
            )
        }
        card.fmSceneWaveArt.load(artUrl) {
            size(dp(240))
            listener(onSuccess = { _, _ -> updateSceneArtMatrix(card.fmSceneWaveArt, alignBottom = true) })
        }
    }

    private fun updateSceneArtMatrix(image: ImageView, alignBottom: Boolean) {
        val drawable = image.drawable ?: return
        if (image.width <= 0 || drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) return
        val width = minOf(image.width, dp(152))
        val factor = width.toFloat() / drawable.intrinsicWidth
        image.imageMatrix = Matrix().apply {
            setScale(factor, factor)
            if (alignBottom) postTranslate(0f, image.height - drawable.intrinsicHeight * factor)
        }
    }

    private fun updateSceneSelection() {
        sceneCards.forEachIndexed { index, card ->
            val palette = scenePalette(scenes[index].sceneId)
            val base = if (isDark) {
                ColorUtils.blendARGB(ContextCompat.getColor(context, R.color.fm_hw_panel_bottom), palette.accent, .24f)
            } else palette.light
            val end = if (isDark) ContextCompat.getColor(context, R.color.fm_hw_panel_top)
                else ColorUtils.blendARGB(base, Color.WHITE, .14f)
            val selected = activeStationId == null && selectedSceneIndex == index
            card.root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(base, end)).apply {
                cornerRadius = dp(12).toFloat()
            }
            card.root.isSelected = selected
            card.root.foreground = if (selected) GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(1.5), ContextCompat.getColor(context, R.color.fm_k_primary))
            } else null
        }
    }

    private fun rebuildCategoryTabs() {
        categoryTabs?.dispose()
        categoryTabs = null
        val row = paneK.fmKCategoryRow
        row.removeAllViews()
        if (categories.isEmpty()) return
        val labels = categories.mapIndexed { index, category ->
            TextView(context).apply {
                text = category.className
                textSize = 13f
                gravity = Gravity.CENTER
                isSingleLine = true
                isClickable = true
                isFocusable = true
                setPadding(dp(8), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                    if (index != categories.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener { pager.setCurrentItem(index, true) }
                row.addView(this)
            }
        }
        categoryTabs = PmAnimatedTextTabs(
            strip = row,
            items = labels,
            labels = labels,
            selectedColor = ContextCompat.getColor(context, R.color.mine_refreshed_text_primary),
            normalColor = ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary),
            normalScale = 1f,
            indicatorWidth = dp(18),
            indicatorHeight = dp(3),
            indicatorBottom = dp(3),
            indicator = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(ContextCompat.getColor(context, R.color.fm_k_primary))
            },
            updateWeight = true,
        ).also { it.setProgress(selectedCategoryIndex.toFloat()) }
        ensureTabVisible(selectedCategoryIndex)
    }

    private fun ensureTabVisible(index: Int) {
        val scroll = paneK.fmKCategoryScroll
        val tab = paneK.fmKCategoryRow.getChildAt(index) ?: return
        scroll.post {
            if (tab.parent == paneK.fmKCategoryRow && selectedCategoryIndex == index) {
                val center = tab.left + tab.width / 2 + scroll.paddingLeft
                scroll.smoothScrollTo((center - scroll.width / 2).coerceAtLeast(0), 0)
            }
        }
    }

    private fun settleCategoryPage() {
        categoryTabs?.setProgress(selectedCategoryIndex.toFloat())
        updateCategoryHeight()
        if (resetCategoryScroll) {
            resetCategoryScroll = false
            val scroll = binding.fmScrollView
            val rect = Rect()
            paneK.fmKCategoryScroll.getDrawingRect(rect)
            scroll.offsetDescendantRectToMyCoords(paneK.fmKCategoryScroll, rect)
            val categoryTop = (rect.top - scroll.paddingTop).coerceAtLeast(0)
            if (scroll.scrollY > categoryTop) scroll.scrollTo(0, categoryTop)
        }
    }

    private fun updateCategoryHeight() {
        val count = categories.getOrNull(selectedCategoryIndex)?.stations?.size ?: 0
        val rows = (count + categoryColumns - 1) / categoryColumns
        val expectedHeight = rows * rowHeight
        if (pager.layoutParams.height != expectedHeight) pager.updateLayoutParams { height = expectedHeight }
    }

    private fun isNightMode(): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun dp(value: Number): Int = (value.toFloat() * density).roundToInt()

    private data class ScenePalette(val light: Int, val accent: Int, val fallbackIcon: Int)

    private fun scenePalette(id: String): ScenePalette = when (id) {
        "red_heart_radio" -> palette("#F9E0E5", "#C85977", R.drawable.ic_mine_card_playlist_star_24)
        "niche_radio" -> palette("#EDE7FB", "#8A66C7", R.drawable.ic_firefly_star)
        "hot" -> palette("#FFE9D9", "#D97E39", R.drawable.ic_fm_bolt_24)
        "focus" -> palette("#DCECFF", "#4483CA", R.drawable.ic_fm_focus_24)
        "sport" -> palette("#D9F1E8", "#398F75", R.drawable.ic_fm_bolt_24)
        "sleep" -> palette("#E5E5FA", "#7375C1", R.drawable.ic_sider_moon_24)
        "travel" -> palette("#D9EDF8", "#4A98BF", R.drawable.ic_car_24)
        "home" -> palette("#F9EDDA", "#B58A49", R.drawable.ic_nav_home_24)
        "party" -> palette("#FCE4D8", "#D47750", R.drawable.ic_music_note_24)
        else -> palette("#DCECFF", "#4483CA", R.drawable.ic_roam_radio_24)
    }

    private fun palette(light: String, accent: String, icon: Int) = ScenePalette(Color.parseColor(light), Color.parseColor(accent), icon)

}
