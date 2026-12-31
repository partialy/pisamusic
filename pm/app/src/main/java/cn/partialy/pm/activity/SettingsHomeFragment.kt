package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import cn.partialy.pm.activity.setting.SettingAboutFragment
import cn.partialy.pm.activity.setting.SettingAnnouncementsFragment
import cn.partialy.pm.ui.settings.ManualUpdateChecker
import cn.partialy.pm.databinding.IncludePmInlineSearchBinding
import cn.partialy.pm.ui.settings.SettingsHomeViews
import cn.partialy.pm.ui.settings.SettingsRegistry
import cn.partialy.pm.ui.dialog.AppShareBottomSheet
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class SettingsHomeFragment : SettingsPageFragment() {
    private lateinit var binding: SettingsHomeViews
    private var header: SettingsHeaderController? = null
    private var searchInput: EditText? = null
    private var pendingSearch: String = ""
    private var pendingScroll: Int = 0

    override fun createPage(savedInstanceState: Bundle?) {
        binding = SettingsHomeViews(layoutInflater.inflate(R.layout.activity_settings_refreshed, null) as ViewGroup)
        setPageContentView(binding.root)

        binding.toolbar.setTitle(R.string.settings)

        binding.toolbar.setNavigationOnClickListener {
            closePage()
        }

        bindSettingsItems()
        pendingSearch = savedInstanceState?.getString("settings_query").orEmpty()
        pendingScroll = savedInstanceState?.getInt("settings_scroll") ?: 0
        bindRefreshed()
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
        AppActivityTransitions.startConfiguredPage(settingsHost, SettingsActivity.pageIntent(settingsHost, page))
    }

    private fun buildHomeRows() {
        val container = findViewById<LinearLayout>(R.id.settingsDynamicGroups)
        container.removeAllViews()
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        SettingsRegistry.visibleHome().groupBy { it.group }.forEach { (group, entries) ->
            container.addView(TextView(settingsHost).apply {
                text = getString(group)
                textSize = 12f
                setTextColor(ContextCompat.getColor(settingsHost, R.color.colorOnBgSecond))
                setPadding(dp(18), dp(8), dp(18), dp(6))
            }, LinearLayout.LayoutParams(-1, -2))
            val rows = LinearLayout(settingsHost).apply { orientation = LinearLayout.VERTICAL }
            container.addView(rows, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            entries.forEachIndexed { i, entry ->
                if (i > 0) rows.addView(View(settingsHost).apply {
                    setBackgroundColor(ContextCompat.getColor(settingsHost, R.color.settings_card_inset_divider))
                }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(54); marginEnd = dp(18) })
                val row = layoutInflater.inflate(R.layout.item_settings_flat_row, rows, false)
                row.id = entry.row
                rows.addView(row)
            }
        }
    }

    private fun bindSettingsItems() {
        buildHomeRows()
        SettingsRegistry.visibleHome().forEach { entry ->
            val row = findViewById<View>(entry.row)
            bindNavRow(row, entry.icon, getString(entry.title), null)
            row.findViewById<ImageView>(R.id.iconImageView).setColorFilter(ContextCompat.getColor(settingsHost, entry.tint))
            row.setOnClickListener {
                when (entry.row) {
                R.id.playbackSettings -> PlaybackSettingsFragment.start(settingsHost)
                R.id.audioEffectsSettings -> AudioEffectsFragment.start(settingsHost)
                R.id.lyricSettings -> openPage(LyricSettingsFragment::class.java)
                R.id.downloadSettings -> DownloadSettingsFragment.start(settingsHost)
                R.id.appearanceSettings -> AppearanceSettingsFragment.start(settingsHost)
                R.id.playerSettings -> PlayerSettingsFragment.start(settingsHost)
                R.id.dataManagement -> DataManagementFragment.start(settingsHost)
                R.id.storageSettings -> CacheManagementFragment.start(settingsHost)
                R.id.diagnosticsSettings -> DiagnosticsSettingsFragment.start(settingsHost)
                R.id.moreSettings -> openPage(LabsSettingsFragment::class.java)
                R.id.feedbackEntry -> FeedbackFragment.start(settingsHost)
                R.id.announcementEntry -> openPage(SettingAnnouncementsFragment::class.java)
                R.id.checkUpdateEntry -> ManualUpdateChecker.check(settingsHost)
                R.id.appShareEntry -> AppShareBottomSheet.show(settingsHost)
                R.id.permissionEntry -> openPage(PermissionSettingsFragment::class.java)
                R.id.aboutEntry -> openPage(SettingAboutFragment::class.java)
                    R.id.devDebugEntry -> openPage(DevDebugFragment::class.java)
                }
            }
        }
        binding.root.findViewById<View>(R.id.devDebugEntry)?.isVisible = BuildConfig.DEBUG
        bindDeviceIdLabel()
    }

    override fun onResume() {
        super.onResume()
        bindDeviceIdLabel()
        header?.refresh()
        bindAccount()
        renderSearch(searchInput?.text?.toString().orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("settings_query", searchInput?.text?.toString().orEmpty())
        outState.putInt("settings_scroll", findViewById<NestedScrollView>(R.id.settingsScroll)?.scrollY ?: 0)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        header?.release()
        super.onDestroyView()
    }

    private fun bindRefreshed() {
        val scroll = findViewById<NestedScrollView>(R.id.settingsScroll)
        header = SettingsHeaderController(settingsHost, binding.root, scroll, protectIme = true)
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

    private fun bindAccount() {
        val session = AccountSessionStore.read(settingsHost)
        findViewById<TextView>(R.id.settingsAccountName).text = if (session.loggedIn)
            session.user.displayName.ifBlank { getString(R.string.account_default_user) }
        else getString(R.string.settings_account_guest)
        findViewById<TextView>(R.id.settingsAccountSummary).text = if (!session.loggedIn)
            getString(R.string.settings_account_login)
        else if (session.vipActive) getString(R.string.settings_account_vip)
        else getString(R.string.settings_account_profile)
        val avatar = if (session.loggedIn) settingsHost.runtimeConfigManager.resolveSystemUrl(
            session.user.avatarUrl.ifBlank { session.user.avatar }.trim()
        ) else null
        findViewById<ImageView>(R.id.settingsAccountAvatar).load(avatar ?: R.drawable.ic_pm_icon) {
            transformations(CircleCropTransformation())
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
        }
        findViewById<View>(R.id.settingsAccountRow).setOnClickListener {
            if (AccountSessionStore.read(settingsHost).loggedIn) AccountProfileActivity.start(settingsHost)
            else LoginActivity.start(settingsHost)
        }
    }

    private fun renderSearch(query: String) {
        val input = searchInput ?: return
        val results = findViewById<LinearLayout>(R.id.settingsSearchResults)
        val groups = findViewById<View>(R.id.settingsHomeGroups)
        val active = query.isNotBlank()
        findViewById<View>(R.id.clearSearchButton).isVisible = query.isNotEmpty()
        groups.isVisible = !active
        results.isVisible = active
        results.removeAllViews()
        if (!active) return
        val matches = SettingsSearchIndex.search(settingsHost, query)
        if (matches.isEmpty()) {
            results.addView(PmStateMessageView(settingsHost).apply {
                stateKind = PmStateKind.SEARCH_EMPTY
                text = getString(R.string.settings_search_empty)
                val pad = (24 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            })
            return
        }
        results.addView(TextView(settingsHost).apply {
            text = getString(R.string.settings_search_count, matches.size)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.colorOnBgSecond))
            val density = resources.displayMetrics.density
            setPadding((18 * density).toInt(), (8 * density).toInt(), (18 * density).toInt(), (8 * density).toInt())
        })
        matches.forEachIndexed { index, entry ->
            if (index > 0) results.addView(View(settingsHost).apply {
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
                    ContextCompat.getColor(settingsHost, R.color.search_brand)),
                    start, start + term.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            row.findViewById<TextView>(R.id.summaryTextView).apply {
                text = entry.path
                isVisible = entry.path.isNotEmpty()
            }
            results.addView(row)
            row.setOnClickListener {
                PmImeActions.hide(input, clearFocus = true)
                cn.partialy.pm.ui.settings.SettingsNavigator.open(settingsHost, entry, binding.root)
            }
        }
    }

    private fun bindDeviceIdLabel() {
        val deviceId = ServerDevicePrefs.getDeviceId(settingsHost).trim()
        val display = deviceId.ifEmpty { getString(R.string.settings_device_id_missing) }
        binding.deviceIdLabelTextView.apply {
            text = getString(R.string.settings_device_id_value, display)
            setOnClickListener {
                if (deviceId.isEmpty()) {
                    PmMessage.warning(settingsHost, R.string.settings_device_id_pending)
                    return@setOnClickListener
                }
                try {
                    val clipboard = settingsHost.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_device_id_clip_label), deviceId))
                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                        PmMessage.success(settingsHost, R.string.settings_device_id_copied)
                    }
                } catch (_: Exception) {
                    PmMessage.error(settingsHost, R.string.common_copy_failed)
                }
            }
        }
    }


}
