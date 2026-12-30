package cn.partialy.pm.ui.widget.batchselection

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.View
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredVerticalPlacement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 统一多选 / 批量管理页面骨架控制器（范式二：淡蓝白顶底 + 固定透明顶栏/搜索区 + 顶部羽化列表 + 底部 3 键栏）。
 * Activity 和 Fragment 共用搜索、选择与底部操作栏。
 */
class PmBatchSelectionController(
    val binding: LayoutPmBatchSelectionBinding,
    private var config: PmBatchSelectionConfig,
) {
    private val context get() = binding.root.context
    private val baseBottomBarPaddingBottom = binding.bottomActionSurface.paddingBottom
    private var operationsPopup: PmAnchoredPopupHandle? = null
    private var searchDebounceJob: Job? = null
    private var imeBinding: PmImeBindingHandle? = null
    private var suppressSearchCallback = false
    private var lastSelectedCount = 0

    init {
        applyConfig(config)
        binding.clearSearchButton.setOnClickListener {
            binding.searchInput.text?.clear()
        }
    }

    fun applyConfig(next: PmBatchSelectionConfig) {
        config = next
        binding.titleTextView.text = next.title
        binding.searchInput.hint = next.searchHint
        binding.headerActionButton.isVisible = next.showHeaderRefresh
        binding.sourceFilterPill.isVisible = next.showSourceFilter
        renderThirdActionStyle(selectedCount = lastSelectedCount, menuOpen = operationsPopup?.isShowing == true)
    }

    fun setTitle(title: CharSequence) {
        binding.titleTextView.text = title
    }

    fun applyWindowAppearance(activity: ComponentActivity) {
        val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        activity.enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
    }

    fun attachSystemBars(activity: ComponentActivity, applyAppearance: Boolean = true) {
        if (applyAppearance) applyWindowAppearance(activity)
        imeBinding?.dispose()
        imeBinding = binding.batchRoot.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.bottomActionSurface)),
            onSystemBarsChanged = { insets ->
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                binding.bottomActionSurface.updatePadding(bottom = baseBottomBarPaddingBottom + insets.bottom)
            },
        )
    }

    fun closeKeyboardIfOpen(): Boolean {
        val input = binding.searchInput
        if (!input.hasFocus() || imeBinding?.currentState?.imeVisible != true) return false
        PmImeActions.hide(input, clearFocus = true)
        return true
    }

    fun onResume() {
        binding.batchRecyclerView.applyAppearanceFromPrefs()
    }

    fun setBackListener(onBack: () -> Unit) {
        binding.backButton.setOnClickListener { onBack() }
    }

    fun setHeaderActionListener(onAction: () -> Unit) {
        binding.headerActionButton.setOnClickListener { onAction() }
    }

    fun setSourceFilterListener(onClick: () -> Unit) {
        binding.sourceFilterPill.setOnClickListener { onClick() }
    }

    fun setStatusStripClickListener(onClick: () -> Unit) {
        binding.statusStrip.setOnClickListener { onClick() }
    }

    fun setBottomActionListeners(
        onSelectAll: () -> Unit,
        onInvert: () -> Unit,
        onThirdAction: () -> Unit,
    ) {
        binding.selectAllAction.setOnClickListener {
            dismissOperationsMenu()
            onSelectAll()
        }
        binding.invertAction.setOnClickListener {
            dismissOperationsMenu()
            onInvert()
        }
        binding.thirdAction.setOnClickListener { onThirdAction() }
    }

    fun setSearchTextSilently(query: String) {
        if (binding.searchInput.text?.toString() == query) {
            binding.clearSearchButton.isVisible = query.isNotEmpty()
            return
        }
        suppressSearchCallback = true
        binding.searchInput.setText(query)
        binding.searchInput.setSelection(query.length)
        binding.clearSearchButton.isVisible = query.isNotEmpty()
        suppressSearchCallback = false
    }

    fun currentQuery(): String = binding.searchInput.text?.toString().orEmpty()

    fun bindSearch(
        scope: CoroutineScope,
        debounceMs: Long = 150L,
        onQueryChanged: (String) -> Unit,
    ) {
        binding.clearSearchButton.isVisible = !binding.searchInput.text.isNullOrEmpty()
        binding.searchInput.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            binding.clearSearchButton.isVisible = text.isNotEmpty()
            if (suppressSearchCallback) return@doAfterTextChanged
            searchDebounceJob?.cancel()
            if (debounceMs <= 0L) {
                onQueryChanged(text)
            } else {
                searchDebounceJob = scope.launch {
                    delay(debounceMs)
                    onQueryChanged(text)
                }
            }
        }
    }

    fun renderSourceFilter(label: CharSequence, filtered: Boolean, enabled: Boolean = true) {
        binding.sourceFilterLabel.text = label
        binding.sourceFilterPill.isEnabled = enabled
        binding.sourceFilterPill.alpha = if (enabled) 1f else DISABLED_ALPHA
        binding.sourceFilterPill.setBackgroundResource(
            if (filtered) R.drawable.bg_pm_batch_source_pill_active else R.drawable.bg_pm_search_inline,
        )
        val textColor = ContextCompat.getColor(
            context,
            if (filtered) R.color.search_brand else R.color.search_text_primary,
        )
        val arrowColor = ContextCompat.getColor(
            context,
            if (filtered) R.color.search_brand else R.color.search_text_secondary,
        )
        binding.sourceFilterLabel.setTextColor(textColor)
        binding.sourceFilterArrow.imageTintList = ColorStateList.valueOf(arrowColor)
    }

    fun renderHeaderAction(enabled: Boolean) {
        binding.headerActionButton.isEnabled = enabled
        binding.headerActionButton.alpha = if (enabled) 1f else DISABLED_ALPHA
    }

    fun setSearchEnabled(enabled: Boolean) {
        binding.searchInput.isEnabled = enabled
        binding.clearSearchButton.isEnabled = enabled
    }

    fun renderStatusStrip(state: PmBatchStatusStripState?) = with(binding) {
        statusStripWrap.isVisible = state != null
        if (state == null) return@with
        statusStrip.setBackgroundResource(
            if (state.isError) R.drawable.bg_pm_batch_status_strip_error else R.drawable.bg_pm_batch_status_strip,
        )
        statusStrip.isClickable = state.clickable
        statusStrip.isFocusable = state.clickable
        statusStripProgress.isVisible = state.loading
        val showIcon = !state.loading && state.iconRes != null
        statusStripIcon.isVisible = showIcon
        if (showIcon) {
            statusStripIcon.setImageResource(requireNotNull(state.iconRes))
            val iconColor = ContextCompat.getColor(
                context,
                if (state.isError) R.color.pm_batch_danger else R.color.search_brand,
            )
            statusStripIcon.imageTintList = ColorStateList.valueOf(iconColor)
        }
        statusStripText.text = state.text
        statusStripText.setTextColor(
            ContextCompat.getColor(
                context,
                if (state.isError) R.color.pm_batch_danger else R.color.search_text_secondary,
            ),
        )
        val hasAction = !state.actionText.isNullOrBlank()
        statusStripActionText.isVisible = hasAction
        if (hasAction) {
            statusStripActionText.text = state.actionText
            statusStripActionText.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (state.isError) R.color.pm_batch_danger else R.color.search_brand,
                ),
            )
        }
    }

    fun renderSelection(
        selectedCount: Int,
        totalSelectable: Int,
        unitText: String,
        hasVisibleSelectable: Boolean,
        busy: Boolean = false,
        canBatchSelect: Boolean = true,
    ) = with(binding) {
        lastSelectedCount = selectedCount
        selectionCounterTextView.text = context.getString(
            R.string.pm_batch_selected_count_format,
            selectedCount,
            totalSelectable,
            unitText,
        )
        val hasSelected = selectedCount > 0
        if (hasSelected) {
            selectionCounterTextView.setBackgroundResource(R.drawable.bg_pm_batch_counter_active)
            selectionCounterTextView.setTextColor(ContextCompat.getColor(context, R.color.search_brand))
        } else {
            selectionCounterTextView.background = null
            selectionCounterTextView.setTextColor(ContextCompat.getColor(context, R.color.search_text_secondary))
        }

        val batchEnabled = !busy && canBatchSelect && hasVisibleSelectable
        setActionEnabled(selectAllAction, batchEnabled)
        setActionEnabled(invertAction, batchEnabled)

        val thirdEnabled = !busy && hasSelected
        setActionEnabled(thirdAction, thirdEnabled)
        if (!thirdEnabled) dismissOperationsMenu()
        renderThirdActionStyle(selectedCount = selectedCount, menuOpen = operationsPopup?.isShowing == true)
    }

    fun renderEmpty(
        visible: Boolean,
        kind: PmStateKind = PmStateKind.LIST_EMPTY,
        message: CharSequence = "",
        loading: Boolean = false,
        showIllustration: Boolean = !loading,
    ) = with(binding) {
        batchRecyclerView.isVisible = !visible
        emptyContainer.isVisible = visible
        if (visible) {
            emptyLoadingBar.isVisible = loading
            emptyStateView.showIllustration = showIllustration
            emptyStateView.stateKind = kind
            emptyStateView.text = message
        }
    }

    /** 向上弹出复用 PmAnchoredMenu；菜单收起后自动撤销「操作」按钮高亮态。 */
    fun showOperationsMenu(items: List<PmAnchoredMenuItem>) {
        if (items.isEmpty()) return
        val existing = operationsPopup
        if (existing != null && existing.isShowing) {
            existing.dismiss()
            return
        }
        renderThirdActionStyle(selectedCount = lastSelectedCount, menuOpen = true)
        operationsPopup = PmAnchoredMenu.show(
            anchor = binding.thirdAction,
            items = items,
            minWidthDp = 148,
            maxWidthDp = 228,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            verticalPlacement = PmAnchoredVerticalPlacement.ABOVE,
            aboveGapDp = 10,
            onDismiss = {
                operationsPopup = null
                renderThirdActionStyle(selectedCount = lastSelectedCount, menuOpen = false)
            },
        )
    }

    fun dismissOperationsMenu() {
        operationsPopup?.dismiss()
    }

    fun dispose() {
        imeBinding?.dispose()
        imeBinding = null
        searchDebounceJob?.cancel()
        searchDebounceJob = null
        operationsPopup?.dismissImmediate()
        operationsPopup = null
    }

    private fun renderThirdActionStyle(selectedCount: Int, menuOpen: Boolean) = with(binding) {
        when (val mode = config.thirdActionMode) {
            is PmBatchThirdActionMode.OperationsMenu -> {
                thirdAction.setBackgroundResource(
                    if (menuOpen) R.drawable.bg_pm_batch_bottom_action_open
                    else R.drawable.bg_pm_batch_bottom_action,
                )
                val tintColor = ContextCompat.getColor(
                    context,
                    if (menuOpen) R.color.search_brand else R.color.search_text_primary,
                )
                thirdActionIcon.setImageResource(R.drawable.ic_batch_operations_24)
                thirdActionIcon.imageTintList = ColorStateList.valueOf(tintColor)
                thirdActionLabel.text = context.getString(R.string.pm_batch_action_operations)
                thirdActionLabel.setTextColor(tintColor)
                thirdActionBadge.isVisible = selectedCount > 0
                if (selectedCount > 0) {
                    thirdActionBadge.text = selectedCount.toString()
                }
            }
            is PmBatchThirdActionMode.DirectAction -> {
                thirdAction.setBackgroundResource(R.drawable.bg_pm_batch_bottom_action)
                val colorRes = when (mode.style) {
                    PmBatchDirectActionStyle.PRIMARY -> R.color.search_brand
                    PmBatchDirectActionStyle.DANGER -> R.color.pm_batch_danger
                }
                val tintColor = ContextCompat.getColor(context, colorRes)
                thirdActionIcon.setImageResource(mode.iconRes)
                thirdActionIcon.imageTintList = ColorStateList.valueOf(tintColor)
                thirdActionLabel.setTextColor(tintColor)
                thirdActionLabel.text = if (selectedCount > 0 && mode.countLabelFormatRes != null) {
                    context.getString(mode.countLabelFormatRes, selectedCount)
                } else {
                    mode.baseLabel
                }
                thirdActionBadge.isVisible = false
            }
        }
    }

    private fun setActionEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else DISABLED_ALPHA
    }

    companion object {
        private const val DISABLED_ALPHA = 0.38f

        /** 供外部扫描页等场景复用统一圆角复选框视觉态。 */
        fun bindCheckboxVisual(
            box: View,
            tick: ImageView,
            selected: Boolean,
            enabled: Boolean,
        ) {
            val ctx = box.context
            when {
                !enabled -> {
                    box.setBackgroundResource(R.drawable.bg_pm_batch_checkbox_disabled)
                    tick.isVisible = selected
                    tick.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(ctx, R.color.search_text_tertiary),
                    )
                }
                selected -> {
                    box.setBackgroundResource(R.drawable.bg_pm_batch_checkbox_checked)
                    tick.isVisible = true
                    tick.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(ctx, android.R.color.white),
                    )
                }
                else -> {
                    box.setBackgroundResource(R.drawable.bg_pm_batch_checkbox_unchecked)
                    tick.isVisible = false
                }
            }
        }
    }
}
