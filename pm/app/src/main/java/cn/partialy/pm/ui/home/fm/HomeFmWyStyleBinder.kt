package cn.partialy.pm.ui.home.fm

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutFmPaneYBinding
import cn.partialy.pm.network.fm.WyDailyStyleDimension
import cn.partialy.pm.network.fm.WyDailyStyleTag
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import kotlin.math.roundToInt

/** 每日风格使用文字维度 Tab 和等宽彩色标签卡片。 */
internal class HomeFmWyStyleBinder(
    private val binding: LayoutFmPaneYBinding,
    private val onDimensionClick: (Int) -> Unit,
    private val onTagClick: (WyDailyStyleTag) -> Unit,
) {
    private val context = binding.root.context
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density
    private var dimensions = emptyList<WyDailyStyleDimension>()
    private var selectedDimension = 0
    private var selectedTagId: Int? = null
    private var columns = 3
    private var isDark = isNightMode()
    private var tabs: PmAnimatedTextTabs? = null
    private var cards = emptyList<Pair<WyDailyStyleTag, TextView>>()
    private var disposed = false
    private var columnsPostScheduled = false
    private val pendingColumnsRunnable = Runnable {
        columnsPostScheduled = false
        if (!disposed) {
            applyColumns()
        }
    }

    private val layoutListener = View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) scheduleColumnsUpdate()
    }

    init {
        binding.fmYStyleTagGrid.addOnLayoutChangeListener(layoutListener)
        updateColumns()
    }

    fun render(state: HomeFmUiState) {
        val updatedDimensions = state.yStyleDimensions
        val newDimension = state.ySelectedDimIndex.coerceIn(0, updatedDimensions.lastIndex.coerceAtLeast(0))
        val dataChanged = updatedDimensions != dimensions
        val dimensionChanged = newDimension != selectedDimension
        val tagChanged = state.ySelectedTagId != selectedTagId
        val newDark = isNightMode()
        val themeChanged = newDark != isDark
        dimensions = updatedDimensions
        selectedDimension = newDimension
        selectedTagId = state.ySelectedTagId
        isDark = newDark

        if (dataChanged || themeChanged) {
            rebuildTabs()
        } else if (dimensionChanged) {
            tabs?.animateTo(selectedDimension)
            ensureSelectedTabVisible()
        }
        if (dataChanged || dimensionChanged || themeChanged) {
            rebuildTags()
        } else if (tagChanged) {
            updateTagSelection()
        }
    }

    fun dispose() {
        disposed = true
        columnsPostScheduled = false
        binding.fmYStyleTagGrid.removeCallbacks(pendingColumnsRunnable)
        binding.fmYStyleTagGrid.removeOnLayoutChangeListener(layoutListener)
        tabs?.dispose()
        tabs = null
    }

    private fun rebuildTabs() {
        val row = binding.fmYStyleDimsRow
        tabs?.dispose()
        tabs = null
        row.removeAllViews()
        if (dimensions.isEmpty()) return
        val labels = dimensions.mapIndexed { index, dimension ->
            TextView(context).apply {
                text = dimension.categoryName
                textSize = 13f
                gravity = Gravity.CENTER
                isSingleLine = true
                minimumWidth = dp(52)
                isClickable = true
                isFocusable = true
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { onDimensionClick(index) }
                row.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), 1f))
            }
        }
        tabs = PmAnimatedTextTabs(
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
                setColor(ContextCompat.getColor(context, R.color.fm_y_primary))
            },
            updateWeight = true,
        ).also { it.setProgress(selectedDimension.toFloat()) }
        ensureSelectedTabVisible()
    }

    private fun ensureSelectedTabVisible() {
        val scroll = binding.fmYStyleDimsScroll
        val tab = binding.fmYStyleDimsRow.getChildAt(selectedDimension) ?: return
        scroll.post {
            if (tab.parent == binding.fmYStyleDimsRow && binding.fmYStyleDimsRow.getChildAt(selectedDimension) == tab) {
                scroll.smoothScrollTo((tab.left + tab.width / 2 - scroll.width / 2).coerceAtLeast(0), 0)
            }
        }
    }

    private fun updateColumns() {
        if (disposed) return
        if (binding.fmYStyleTagGrid.isInLayout) {
            scheduleColumnsUpdate()
            return
        }
        applyColumns()
    }

    private fun scheduleColumnsUpdate() {
        if (disposed || columnsPostScheduled) return
        columnsPostScheduled = true
        binding.fmYStyleTagGrid.post(pendingColumnsRunnable)
    }

    private fun applyColumns() {
        val width = binding.fmYStyleTagGrid.width.takeIf { it > 0 } ?: return
        // Y 源的整页容器两侧各有 15dp 内边距，断点与 K 源场景卡保持一致。
        val newColumns = fmCompactCardColumns(width / density + 30)
        if (newColumns != columns) {
            columns = newColumns
            rebuildTags()
        }
    }

    private fun rebuildTags() {
        val tags = dimensions.getOrNull(selectedDimension)?.tags.orEmpty()
        val views = mutableListOf<Pair<WyDailyStyleTag, TextView>>()
        val height = dp(52f + 28f * (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f))
        binding.fmYStyleTagGrid.replaceFmCompactCards(tags.size, columns, height, dp(8)) { index, row ->
            val tag = tags[index]
            val card = inflater.inflate(R.layout.item_fm_y_style_tag, row, false) as TextView
            card.text = tag.tagName
            card.setOnClickListener { onTagClick(tag) }
            views.add(tag to card)
            card
        }
        cards = views
        updateTagSelection()
    }

    private fun updateTagSelection() {
        val nightSurface = ContextCompat.getColor(context, R.color.fm_hw_panel_bottom)
        val nightEnd = ContextCompat.getColor(context, R.color.fm_hw_panel_top)
        val primary = ContextCompat.getColor(context, R.color.fm_y_primary)
        cards.forEach { (tag, card) ->
            // 依据稳定的 tagId 分配色系，接口调序或切换维度不会改变标签颜色。
            val palette = PALETTES[Math.floorMod(tag.tagId, PALETTES.size)]
            val start = if (isDark) ColorUtils.blendARGB(nightSurface, palette.accent, .36f) else palette.light
            val end = if (isDark) ColorUtils.blendARGB(start, nightEnd, .25f)
                else ColorUtils.blendARGB(start, Color.WHITE, .15f)
            val selected = selectedTagId == tag.tagId
            card.isSelected = selected
            card.setTextColor(if (isDark) ColorUtils.blendARGB(palette.accent, Color.WHITE, .72f) else palette.accent)
            card.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)).apply {
                cornerRadius = dp(12).toFloat()
                if (selected) setStroke(dp(1.5f), primary)
            }
        }
    }

    private fun isNightMode() =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun dp(value: Number) = (value.toFloat() * density).roundToInt()

    private data class StylePalette(val light: Int, val accent: Int)

    companion object {
        private val PALETTES = listOf(
            StylePalette(0xFFF9E0E5.toInt(), 0xFFA43C60.toInt()),
            StylePalette(0xFFEDE7FB.toInt(), 0xFF6947A4.toInt()),
            StylePalette(0xFFFFE9D9.toInt(), 0xFFA75C20.toInt()),
            StylePalette(0xFFDCECFF.toInt(), 0xFF3268A9.toInt()),
            StylePalette(0xFFD9F1E8.toInt(), 0xFF277451.toInt()),
            StylePalette(0xFFE5E5FA.toInt(), 0xFF575CA3.toInt()),
            StylePalette(0xFFD9EDF8.toInt(), 0xFF28718B.toInt()),
            StylePalette(0xFFF9EDDA.toInt(), 0xFF8D672A.toInt()),
        )
    }
}
