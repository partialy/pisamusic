package cn.partialy.pm.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.embedding.SplitController
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.PmStateMessageView
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.settings.SettingsSearchIndex
import cn.partialy.pm.network.auth.AccountSessionStore
import coil.load
import coil.transform.CircleCropTransformation
import androidx.annotation.DrawableRes
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.setting.SettingAboutActivity
import cn.partialy.pm.activity.setting.SettingAnnouncementsActivity
import cn.partialy.pm.ui.settings.ManualUpdateChecker
import cn.partialy.pm.databinding.IncludePmInlineSearchBinding
import cn.partialy.pm.ui.settings.SettingsHomeViews
import cn.partialy.pm.ui.settings.SettingsRegistry
import cn.partialy.pm.ui.dialog.AppShareBottomSheet
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
open class SettingsActivity : BaseActivity() {
    protected open val openAsDrawer = false
    private lateinit var binding: SettingsHomeViews
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private var searchInput: EditText? = null
    private var pendingSearch: String = ""
    private var pendingScroll: Int = 0
    private var homeTwoColumnActive: Boolean? = null
    private var lastMeasuredContentWidthPx: Int = -1
    private var isSplitActive: Boolean = false
    private var selectedRowId: Int = R.id.playbackSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        // 先创建绑定
        layoutMode = SettingsPrefs.getLayoutMode(this)
        val layout = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed)
            R.layout.activity_settings_refreshed else R.layout.activity_settings
        binding = SettingsHomeViews(layoutInflater.inflate(layout, null) as ViewGroup)
        // 在调用 super.onCreate 之前设置 contentView，这样父类就能找到根视图
        if (openAsDrawer) setDrawerContentView(binding.root, savedInstanceState) else setContentView(binding.root)
        // 调用父类的 onCreate，它会添加悬浮按钮
        super.onCreate(savedInstanceState)

        if (layoutMode == SettingsPrefs.LayoutMode.Classic) {
            setSupportActionBar(binding.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            supportActionBar?.setDisplayShowTitleEnabled(true)
        } else {
            binding.toolbar.setTitle(R.string.settings)
        }

        binding.toolbar.setNavigationOnClickListener {
            finish()
        }

        pendingSearch = savedInstanceState?.getString("settings_query").orEmpty()
        pendingScroll = savedInstanceState?.getInt("settings_scroll") ?: 0
        selectedRowId = savedInstanceState?.getInt("settings_selected_row", R.id.playbackSettings)
            ?: R.id.playbackSettings
        bindRefreshed()
        observeSplitState()
    }

    private fun bindNavRow(
        row: View,
        @DrawableRes iconRes: Int,
        title: CharSequence,
        value: CharSequence?,
    ) {
        row.findViewById<ImageView>(R.id.iconImageView).setImageResource(iconRes)
        row.findViewById<TextView>(R.id.titleTextView).text = title
        val valueTv = row.findViewById<TextView>(R.id.valueTextView)
        if (value.isNullOrEmpty()) {
            valueTv.visibility = View.GONE
            valueTv.text = ""
        } else {
            valueTv.visibility = View.VISIBLE
            valueTv.text = value
        }
    }

    private fun openPage(page: Class<*>) {
        AppActivityTransitions.startConfiguredPage(this, Intent(this, page), animate = !isSplitActive)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildHomeRows(twoColumn: Boolean) {
        val container = findViewById<LinearLayout>(R.id.settingsDynamicGroups)
        container.removeAllViews()
        val classic = layoutMode == SettingsPrefs.LayoutMode.Classic
        val grouped = SettingsRegistry.visibleHome().groupBy { it.group }

        fun addGroupBlock(
            parent: LinearLayout,
            group: Int,
            entries: List<SettingsRegistry.HomeEntry>,
            layeredSurface: Boolean,
        ) {
            parent.addView(TextView(this).apply {
                text = getString(group)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.colorOnBgSecond))
                if (layeredSurface) {
                    setPadding(dp(6), dp(2), dp(6), dp(6))
                } else {
                    setPadding(dp(18), dp(8), dp(18), dp(6))
                }
            }, LinearLayout.LayoutParams(-1, -2))
            val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (classic) {
                val card = com.google.android.material.card.MaterialCardView(this).apply {
                    radius = dp(12).toFloat()
                    cardElevation = 0f
                    setCardBackgroundColor(ContextCompat.getColor(this@SettingsActivity, R.color.home_mini_player_bg))
                    strokeColor = ContextCompat.getColor(this@SettingsActivity, R.color.settings_card_inset_divider)
                    strokeWidth = dp(1)
                }
                card.addView(rows, ViewGroup.LayoutParams(-1, -2))
                parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            } else if (layeredSurface) {
                rows.setBackgroundResource(R.drawable.bg_settings_pane_surface)
                rows.clipToOutline = true
                rows.setPadding(0, dp(4), 0, dp(4))
                parent.addView(rows, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            } else {
                parent.addView(rows, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            entries.forEachIndexed { i, entry ->
                if (i > 0) rows.addView(View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(this@SettingsActivity, R.color.settings_card_inset_divider))
                }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(54); marginEnd = dp(18) })
                val row = layoutInflater.inflate(
                    if (classic) R.layout.item_settings_row else R.layout.item_settings_flat_row,
                    rows,
                    false,
                )
                row.id = entry.row
                rows.addView(row)
            }
        }

        if (!classic && twoColumn) {
            container.orientation = LinearLayout.HORIZONTAL
            container.isBaselineAligned = false
            container.setPadding(dp(16), 0, dp(16), 0)

            val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            container.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
            container.addView(rightCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            })

            val leftGroups = setOf(
                R.string.settings_group_music,
                R.string.settings_group_personal,
                R.string.settings_dev_debug_title,
            )
            grouped.forEach { (group, entries) ->
                val targetCol = if (group in leftGroups) leftCol else rightCol
                addGroupBlock(targetCol, group, entries, layeredSurface = true)
            }
        } else {
            container.orientation = LinearLayout.VERTICAL
            container.setPadding(0, 0, 0, 0)
            grouped.forEach { (group, entries) ->
                addGroupBlock(container, group, entries, layeredSurface = false)
            }
        }
    }

    private fun bindSettingsItems(twoColumn: Boolean = false) {
        buildHomeRows(twoColumn)
        SettingsRegistry.visibleHome().forEach { entry ->
            val row = findViewById<View>(entry.row)
            bindNavRow(row, entry.iconFor(layoutMode), getString(entry.title), null)
            if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
                row.findViewById<ImageView>(R.id.iconImageView).setColorFilter(ContextCompat.getColor(this, entry.tint))
            }
            row.setOnClickListener {
                if (entry.row != R.id.checkUpdateEntry && entry.row != R.id.appShareEntry) {
                    selectedRowId = entry.row
                    updateSplitSelectionHighlight()
                }
                when (entry.row) {
                    R.id.playbackSettings -> PlaybackSettingsActivity.start(this)
                    R.id.audioEffectsSettings -> AudioEffectsActivity.start(this)
                    R.id.lyricSettings -> openPage(LyricSettingsActivity::class.java)
                    R.id.downloadSettings -> DownloadSettingsActivity.start(this)
                    R.id.appearanceSettings -> AppearanceSettingsActivity.start(this)
                    R.id.playerSettings -> PlayerSettingsActivity.start(this)
                    R.id.dataManagement -> DataManagementActivity.start(this)
                    R.id.storageSettings -> CacheManagementActivity.start(this)
                    R.id.diagnosticsSettings -> DiagnosticsSettingsActivity.start(this)
                    R.id.moreSettings -> openPage(LabsSettingsActivity::class.java)
                    R.id.feedbackEntry -> FeedbackActivity.start(this)
                    R.id.announcementEntry -> openPage(SettingAnnouncementsActivity::class.java)
                    R.id.checkUpdateEntry -> ManualUpdateChecker.check(this)
                    R.id.appShareEntry -> AppShareBottomSheet.show(this)
                    R.id.permissionEntry -> openPage(PermissionSettingsActivity::class.java)
                    R.id.aboutEntry -> openPage(SettingAboutActivity::class.java)
                    R.id.devDebugEntry -> openPage(DevDebugActivity::class.java)
                }
            }
        }
        findViewById<View>(R.id.devDebugEntry)?.isVisible = BuildConfig.DEBUG
        bindDeviceIdLabel()
        updateSplitSelectionHighlight()
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        bindDeviceIdLabel()
        header?.refresh()
        bindAccount()
        updateSplitSelectionHighlight()
        renderSearch(searchInput?.text?.toString().orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("settings_query", searchInput?.text?.toString().orEmpty())
        outState.putInt("settings_scroll", findViewById<NestedScrollView>(R.id.settingsScroll)?.scrollY ?: 0)
        outState.putInt("settings_selected_row", selectedRowId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    private fun bindRefreshed() {
        val scroll = findViewById<NestedScrollView>(R.id.settingsScroll)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(
                activity = this,
                root = binding.root,
                scroll = scroll,
                protectIme = true,
                contentMaxWidthDp = PmAdaptiveMetrics.SETTINGS_HOME_MAX_WIDTH_DP,
            )
            scroll.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val usableW = v.width - v.paddingLeft - v.paddingRight
                if (usableW > 0 && usableW != lastMeasuredContentWidthPx) {
                    lastMeasuredContentWidthPx = usableW
                    syncResponsiveHomeLayout(force = false)
                }
            }
            syncResponsiveHomeLayout(force = true)
        } else {
            bindSettingsItems(twoColumn = false)
        }
        val inlineSearch = IncludePmInlineSearchBinding.bind(findViewById(R.id.inlineSearch))
        searchInput = inlineSearch.searchInput.apply {
            setHint(R.string.settings_search_hint)
            doAfterTextChanged { renderSearch(it?.toString().orEmpty()) }
            setText(pendingSearch)
            setOnEditorActionListener { v, _, _ ->
                PmImeActions.hide(v, clearFocus = true)
                true
            }
        }
        inlineSearch.clearSearchButton.setOnClickListener { searchInput?.text?.clear() }
        scroll.post { scroll.scrollTo(0, pendingScroll) }
        bindAccount()
        renderSearch(pendingSearch)
    }

    private fun observeSplitState() {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed) return
        runCatching {
            val controller = SplitController.getInstance(this)
            if (controller.splitSupportStatus != SplitController.SplitSupportStatus.SPLIT_AVAILABLE) return
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    controller.splitInfoList(this@SettingsActivity).collectLatest { splits ->
                        val active = splits.isNotEmpty()
                        if (isSplitActive != active) {
                            isSplitActive = active
                            syncResponsiveHomeLayout(force = false)
                            updateSplitSelectionHighlight()
                        }
                    }
                }
            }
        }
    }

    private fun syncResponsiveHomeLayout(force: Boolean) {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed) return
        val scroll = findViewById<NestedScrollView>(R.id.settingsScroll)
        val dm = resources.displayMetrics
        val usableW = (scroll.width - scroll.paddingLeft - scroll.paddingRight)
            .takeIf { it > 0 } ?: dm.widthPixels
        val twoCol = !isSplitActive && PmAdaptiveMetrics.shouldUseSettingsHomeTwoColumn(
            containerWidthPx = usableW,
            isLandscape = PmAdaptiveMetrics.isLandscape(this),
            density = dm.density,
        )
        if (!force && homeTwoColumnActive == twoCol) return
        homeTwoColumnActive = twoCol
        applyTopBarLayout(twoCol)
        bindSettingsItems(twoColumn = twoCol)
        renderSearch(searchInput?.text?.toString() ?: pendingSearch)
    }

    private fun applyTopBarLayout(twoColumn: Boolean) {
        val topBar = findViewById<LinearLayout?>(R.id.settingsTopBar) ?: return
        val inlineSearch = findViewById<View?>(R.id.inlineSearch) ?: return
        val accountRow = findViewById<View?>(R.id.settingsAccountRow) ?: return
        val searching = !searchInput?.text?.toString().isNullOrBlank()

        if (twoColumn) {
            topBar.orientation = LinearLayout.HORIZONTAL
            topBar.gravity = Gravity.CENTER_VERTICAL
            topBar.setPadding(dp(16), dp(2), dp(16), dp(14))
            if (topBar.getChildAt(0) !== accountRow) {
                topBar.removeView(accountRow)
                topBar.addView(accountRow, 0)
            }
            accountRow.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.12f,
            )
            accountRow.minimumHeight = dp(64)
            accountRow.setPadding(dp(14), dp(10), dp(14), dp(10))
            accountRow.setBackgroundResource(R.drawable.bg_settings_pane_surface)
            accountRow.clipToOutline = true

            inlineSearch.layoutParams = LinearLayout.LayoutParams(
                0,
                dp(42),
                0.88f,
            ).apply {
                marginStart = if (searching) 0 else dp(16)
                marginEnd = 0
                topMargin = 0
                bottomMargin = 0
            }
        } else {
            topBar.orientation = LinearLayout.VERTICAL
            topBar.gravity = Gravity.NO_GRAVITY
            topBar.setPadding(0, 0, 0, 0)
            if (topBar.getChildAt(0) !== inlineSearch) {
                topBar.removeView(inlineSearch)
                topBar.addView(inlineSearch, 0)
            }
            inlineSearch.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(38),
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = 0
                bottomMargin = dp(12)
            }
            accountRow.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(8)
            }
            accountRow.minimumHeight = dp(78)
            accountRow.setPadding(dp(18), dp(15), dp(18), dp(15))
            accountRow.background = null
            accountRow.clipToOutline = false
        }
    }

    private fun updateSplitSelectionHighlight() {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed) return
        val showHighlight = isSplitActive
        SettingsRegistry.visibleHome().forEach { entry ->
            val row = findViewById<View?>(entry.row) ?: return@forEach
            if (showHighlight && entry.row == selectedRowId) {
                row.setBackgroundResource(R.drawable.bg_settings_row_selected)
            } else {
                row.background = null
            }
        }
        val accountRow = findViewById<View?>(R.id.settingsAccountRow)
        if (accountRow != null && homeTwoColumnActive != true) {
            if (showHighlight && selectedRowId == R.id.settingsAccountRow) {
                accountRow.setBackgroundResource(R.drawable.bg_settings_row_selected)
            } else {
                accountRow.background = null
            }
        }
    }

    private fun bindAccount() {
        val session = AccountSessionStore.read(this)
        findViewById<TextView>(R.id.settingsAccountName).text = if (session.loggedIn)
            session.user.displayName.ifBlank { getString(R.string.account_default_user) }
        else getString(R.string.settings_account_guest)
        findViewById<TextView>(R.id.settingsAccountSummary).text = if (!session.loggedIn)
            getString(R.string.settings_account_login)
        else if (session.vipActive) getString(R.string.settings_account_vip)
        else getString(R.string.settings_account_profile)
        val avatar = if (session.loggedIn) runtimeConfigManager.resolveSystemUrl(
            session.user.avatarUrl.ifBlank { session.user.avatar }.trim()
        ) else null
        findViewById<ImageView>(R.id.settingsAccountAvatar).load(avatar ?: R.drawable.ic_pm_icon) {
            transformations(CircleCropTransformation())
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
        }
        findViewById<View>(R.id.settingsAccountRow).setOnClickListener {
            if (AccountSessionStore.read(this).loggedIn) {
                selectedRowId = R.id.settingsAccountRow
                updateSplitSelectionHighlight()
                AccountProfileActivity.start(this)
            } else LoginActivity.start(this)
        }
    }

    private fun renderSearch(query: String) {
        val input = searchInput ?: return
        val results = findViewById<LinearLayout>(R.id.settingsSearchResults)
        val groups = findViewById<View>(R.id.settingsHomeGroups)
        val active = query.isNotBlank()
        findViewById<View>(R.id.clearSearchButton).isVisible = query.isNotEmpty()
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            findViewById<View?>(R.id.settingsAccountRow)?.isVisible = !active
            if (homeTwoColumnActive == true) {
                findViewById<View?>(R.id.inlineSearch)?.updateLayoutParams<LinearLayout.LayoutParams> {
                    marginStart = if (active) 0 else dp(16)
                }
            }
        }
        groups.isVisible = !active
        results.isVisible = active
        results.removeAllViews()
        if (!active) return
        val matches = SettingsSearchIndex.search(this, query)
        if (matches.isEmpty()) {
            results.addView(PmStateMessageView(this).apply {
                stateKind = PmStateKind.SEARCH_EMPTY
                text = getString(R.string.settings_search_empty)
                val pad = (24 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            })
            return
        }
        results.addView(TextView(this).apply {
            text = getString(R.string.settings_search_count, matches.size)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.colorOnBgSecond))
            val density = resources.displayMetrics.density
            setPadding((18 * density).toInt(), (8 * density).toInt(), (18 * density).toInt(), (8 * density).toInt())
        })
        matches.forEachIndexed { index, entry ->
            if (index > 0) results.addView(View(this).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.settings_card_inset_divider))
                layoutParams = LinearLayout.LayoutParams(-1, 1).apply {
                    marginStart = (18 * resources.displayMetrics.density).toInt()
                    marginEnd = marginStart
                }
            })
            val row = layoutInflater.inflate(R.layout.item_sub_settings_option, results, false)
            row.findViewById<TextView>(R.id.titleTextView).text = android.text.SpannableString(entry.title).apply {
                val term = query.trim()
                val start = entry.title.indexOf(term, ignoreCase = true)
                if (start >= 0) setSpan(android.text.style.ForegroundColorSpan(
                    ContextCompat.getColor(this@SettingsActivity, R.color.search_brand)),
                    start, start + term.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            row.findViewById<TextView>(R.id.summaryTextView).apply {
                text = entry.path
                isVisible = entry.path.isNotEmpty()
            }
            results.addView(row)
            row.setOnClickListener {
                PmImeActions.hide(input, clearFocus = true)
                cn.partialy.pm.ui.settings.SettingsNavigator.open(this, entry)
            }
        }
    }

    private fun bindDeviceIdLabel() {
        val deviceId = ServerDevicePrefs.getDeviceId(this).trim()
        val display = deviceId.ifEmpty { getString(R.string.settings_device_id_missing) }
        binding.deviceIdLabelTextView.apply {
            text = getString(R.string.settings_device_id_value, display)
            setOnClickListener {
                if (deviceId.isEmpty()) {
                    PmMessage.warning(this@SettingsActivity, R.string.settings_device_id_pending)
                    return@setOnClickListener
                }
                try {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_device_id_clip_label), deviceId))
                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                        PmMessage.success(this@SettingsActivity, R.string.settings_device_id_copied)
                    }
                } catch (_: Exception) {
                    PmMessage.error(this@SettingsActivity, R.string.common_copy_failed)
                }
            }
        }
    }


    companion object {
        fun start(context: Context, preferDrawer: Boolean = false) {
            if (preferDrawer && AppActivityTransitions.canOpenDrawer(context)) {
                AppActivityTransitions.startDrawerPage(context, Intent(context, SidebarSettingsActivity::class.java))
                return
            }
            val intent = Intent(context, SettingsActivity::class.java)
            context.startActivity(intent)
            // 设置启动动画
            AppActivityTransitions.applyForward(context)
        }
    }

} 
