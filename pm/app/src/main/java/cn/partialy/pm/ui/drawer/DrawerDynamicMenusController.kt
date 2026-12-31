package cn.partialy.pm.ui.drawer

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionDispatcher
import cn.partialy.pm.im.ImUnreadSnapshot
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.databinding.ItemDrawerDynamicRowBinding
import cn.partialy.pm.databinding.ItemDrawerGridEntryBinding
import cn.partialy.pm.databinding.MainDrawerContentBinding
import cn.partialy.pm.model.SIDEBAR_GRID_COLUMNS
import cn.partialy.pm.model.SidebarBuiltinItemDto
import cn.partialy.pm.model.SidebarMenuItemDto

/**
 * 渲染侧栏内置固定项、多区块动态横栏及宫格入口，并处理网页与 App 原生页面跳转。
 */
class DrawerDynamicMenusController(
    private val activity: FragmentActivity,
    private val binding: MainDrawerContentBinding,
    private val repository: SidebarMenuRepository,
    private val closeDrawerImmediately: () -> Unit,
    private val openScan: () -> Unit,
    private val openDiscover: () -> Unit,
) {
    private var destroyed = false
    private var latestState: SidebarMenuUiState = SidebarMenuUiState()
    private var latestImState: ImUnreadSnapshot = ImUnreadSnapshot()
    private var latestLoggedIn: Boolean = false

    fun render(state: SidebarMenuUiState) {
        if (destroyed) return
        latestState = state
        renderBuiltinItems(state)
        renderContactAuthorRow()
        renderListSections(state)
        renderGridSection(state)
    }

    fun renderImEntry(imState: ImUnreadSnapshot, loggedIn: Boolean) {
        if (destroyed) return
        latestImState = imState
        latestLoggedIn = loggedIn
        renderContactAuthorRow()
    }

    private fun renderContactAuthorRow() {
        val item = latestState.findBuiltin(SidebarBuiltinKeys.CONTACT_AUTHOR)
        val builtinEnabled = item.enabled ?: SidebarBuiltinKeys.defaultEnabled(item.key)
        val visible = !latestState.isLocalMode &&
            cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("contact_author") &&
            latestImState.isEffectiveEntryVisible(
                loggedIn = latestLoggedIn,
                sidebarBuiltinEnabled = builtinEnabled,
            )
        binding.drawerContactAuthorRow.isVisible = visible
        if (!visible) {
            binding.drawerContactAuthorBadge.isVisible = false
            return
        }
        val displayName = item.name.trim().ifEmpty { activity.getString(R.string.drawer_contact_author) }
        binding.drawerContactAuthorTitle.text = displayName
        binding.drawerContactAuthorRow.contentDescription = displayName
        SidebarIconBinder.bindBuiltinIcon(binding.drawerContactAuthorIcon, item, R.drawable.ic_sider_feedback_24)

        val showBubble = latestImState.showEntryBubble
        val badgeText = if (showBubble) ImFormatters.formatBadgeCount(latestImState.unreadCount) else ""
        binding.drawerContactAuthorBadge.isVisible = badgeText.isNotEmpty()
        binding.drawerContactAuthorBadge.text = badgeText
    }

    private fun renderBuiltinItems(state: SidebarMenuUiState) {
        binding.drawerSongRecognitionRow.isVisible =
            !state.isLocalMode && cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("song_recognition")
        applyBuiltinRow(
            rowView = binding.drawerImportPlaylistsRow,
            iconView = binding.drawerImportPlaylistsIcon,
            titleView = binding.drawerImportPlaylistsTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.IMPORT_PLAYLISTS),
            defaultTitleResId = R.string.drawer_import_playlists,
            defaultIconResId = R.drawable.ic_import_playlist_24,
        )
        applyBuiltinRow(
            rowView = binding.drawerContributionRow,
            iconView = binding.drawerContributionIcon,
            titleView = binding.drawerContributionTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.FIREFLY),
            defaultTitleResId = R.string.contribution_title,
            defaultIconResId = R.drawable.ic_share_24,
        )
        if (!cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("firefly")) {
            binding.drawerContributionRow.isVisible = false
        }
        applyBuiltinRow(
            rowView = binding.drawerConceptVipRow,
            iconView = binding.drawerConceptVipIcon,
            titleView = binding.drawerConceptVipTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.KL_AUTO),
            defaultTitleResId = R.string.drawer_kl_auto,
            defaultIconResId = R.drawable.ic_firefly_crown,
        )
        if (!cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("kl_auto")) {
            binding.drawerConceptVipRow.isVisible = false
        }
        applyBuiltinRow(
            rowView = binding.drawerLinkImportRow,
            iconView = binding.drawerLinkImportIcon,
            titleView = binding.drawerLinkImportTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.LINK_IMPORT),
            defaultTitleResId = R.string.drawer_link_import,
            defaultIconResId = R.drawable.ic_link_24,
        )
        applyBuiltinRow(
            rowView = binding.drawerSleepTimerRow,
            iconView = binding.drawerSleepTimerIcon,
            titleView = binding.drawerSleepTimerTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.SLEEP_TIMER),
            defaultTitleResId = R.string.drawer_sleep_timer,
            defaultIconResId = R.drawable.ic_alarm_24,
        )
        applyBuiltinRow(
            rowView = binding.drawerThemeRow,
            iconView = binding.drawerThemeIcon,
            titleView = binding.drawerThemeTitle,
            item = state.findBuiltin(SidebarBuiltinKeys.THEME),
            defaultTitleResId = R.string.drawer_theme_appearance,
            defaultIconResId = R.drawable.ic_sider_theme_24,
        )
    }

    private fun applyBuiltinRow(
        rowView: View,
        iconView: ImageView,
        titleView: TextView,
        item: SidebarBuiltinItemDto,
        @StringRes defaultTitleResId: Int,
        @DrawableRes defaultIconResId: Int,
    ) {
        val enabled = item.enabled ?: SidebarBuiltinKeys.defaultEnabled(item.key)
        rowView.isVisible = enabled
        if (!enabled) return
        val displayName = item.name.trim().ifEmpty { activity.getString(defaultTitleResId) }
        titleView.text = displayName
        if (rowView !== binding.drawerThemeRow) {
            rowView.contentDescription = displayName
        }
        SidebarIconBinder.bindBuiltinIcon(iconView, item, defaultIconResId)
    }

    // 横栏与宫格红点统一由 state 按后台定时规则判定，入口承载的业务不参与判断。

    private fun renderListSections(state: SidebarMenuUiState) {
        val container = binding.drawerDynamicListSectionContainer
        container.removeAllViews()
        if (!state.hasListSections) {
            container.isVisible = false
            return
        }
        container.isVisible = true

        state.listSections.forEach { section ->
            if (!section.enabled || section.items.isEmpty()) return@forEach
            val sectionTitle = section.title.trim()
            if (sectionTitle.isNotEmpty()) {
                val header = TextView(activity).apply {
                    text = sectionTitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                    setPadding(dp(16), dp(4), dp(16), dp(4))
                }
                container.addView(header)
            } else {
                container.addView(createInsetDivider())
            }

            section.items.forEach { item ->
                val row = ItemDrawerDynamicRowBinding.inflate(activity.layoutInflater, container, false)
                SidebarIconBinder.bindListIcon(row.itemIcon, item)
                row.itemTitle.text = item.name

                val showRedDot = state.shouldShowRedDot(item)
                val showSubtitleText =
                    item.badgeType == SidebarMenuUiState.BADGE_TEXT && item.subtitleText.isNotBlank()
                row.itemSubtitleText.isVisible = showSubtitleText && !showRedDot
                if (showSubtitleText) {
                    row.itemSubtitleText.text = item.subtitleText
                }
                row.itemRedDot.isVisible = showRedDot

                row.root.setOnClickListener { onItemClick(item) }
                container.addView(row.root)
            }
        }
    }

    private fun renderGridSection(state: SidebarMenuUiState) {
        val topContainer = binding.drawerGridTopContainer
        val bottomContainer = binding.drawerGridBottomContainer

        topContainer.removeAllViews()
        bottomContainer.removeAllViews()
        topContainer.isVisible = false
        bottomContainer.isVisible = false

        if (!state.hasGridItems) return

        val targetContainer = if (state.gridSection.position == "bottom") bottomContainer else topContainer
        targetContainer.isVisible = true

        state.gridSection.items.chunked(SIDEBAR_GRID_COLUMNS).forEach { rowItems ->
            val rowLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            rowItems.forEach { item ->
                val cell = ItemDrawerGridEntryBinding.inflate(activity.layoutInflater, rowLayout, false)
                SidebarIconBinder.bindGridIcon(cell.gridIcon, item)
                cell.gridTitle.text = item.name
                cell.gridRedDot.isVisible = state.shouldShowRedDot(item)
                cell.root.setOnClickListener { onItemClick(item) }
                rowLayout.addView(cell.root)
            }
            repeat(SIDEBAR_GRID_COLUMNS - rowItems.size) {
                val spacer = Space(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                }
                rowLayout.addView(spacer)
            }
            targetContainer.addView(rowLayout)
        }
    }

    private fun onItemClick(item: SidebarMenuItemDto) {
        if (destroyed || activity.isFinishing || activity.isDestroyed ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            return
        }
        closeDrawerImmediately()
        repository.markItemClicked(item)
        executeAction(item)
    }

    private fun executeAction(item: SidebarMenuItemDto) {
        val result = runCatching {
            val uri = item.action?.select("android") ?: error("Missing action")
            PmActionDispatcher.execute(uri, PmActionDispatcher.Context(activity, openScan, openDiscover, preferDrawer = true))
        }.getOrNull()
        if (result?.success != true) PmMessage.error(activity, R.string.common_operation_failed)
    }

    fun destroy() {
        destroyed = true
        binding.drawerDynamicListSectionContainer.removeAllViews()
        binding.drawerGridTopContainer.removeAllViews()
        binding.drawerGridBottomContainer.removeAllViews()
    }

    private fun createInsetDivider(): View {
        return View(activity).apply {
            setBackgroundColor(ContextCompat.getColor(activity, R.color.settings_card_inset_divider))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
        }
    }

    private fun dp(value: Int): Int = (activity.resources.displayMetrics.density * value).toInt()
}
