package cn.partialy.pm.activity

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

@AndroidEntryPoint
class SettingsActivity : BaseActivity() {
    private lateinit var binding: SettingsHomeViews
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private var searchInput: EditText? = null
    private var pendingSearch: String = ""
    private var pendingScroll: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        // 先创建绑定
        layoutMode = SettingsPrefs.getLayoutMode(this)
        val layout = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed)
            R.layout.activity_settings_refreshed else R.layout.activity_settings
        binding = SettingsHomeViews(layoutInflater.inflate(layout, null) as ViewGroup)
        // 在调用 super.onCreate 之前设置 contentView，这样父类就能找到根视图
        setContentView(binding.root)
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
        startActivity(Intent(this, page))
        AppActivityTransitions.applyForward(this)
    }

    private fun buildHomeRows() {
        val container = findViewById<LinearLayout>(R.id.settingsDynamicGroups)
        container.removeAllViews()
        val classic = layoutMode == SettingsPrefs.LayoutMode.Classic
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        SettingsRegistry.visibleHome().groupBy { it.group }.forEach { (group, entries) ->
            container.addView(TextView(this).apply {
                text = getString(group)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.colorOnBgSecond))
                setPadding(dp(18), dp(8), dp(18), dp(6))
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
                container.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            } else container.addView(rows, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            entries.forEachIndexed { i, entry ->
                if (i > 0) rows.addView(View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(this@SettingsActivity, R.color.settings_card_inset_divider))
                }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(54); marginEnd = dp(18) })
                val row = layoutInflater.inflate(if (classic) R.layout.item_settings_row else R.layout.item_settings_flat_row, rows, false)
                row.id = entry.row
                rows.addView(row)
            }
        }
    }

    private fun bindSettingsItems() {
        buildHomeRows()
        SettingsRegistry.visibleHome().forEach { entry ->
            val row = findViewById<View>(entry.row)
            bindNavRow(row, if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) entry.icon else entry.classicIcon,
                getString(entry.title), null)
            if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
                row.findViewById<ImageView>(R.id.iconImageView).setColorFilter(ContextCompat.getColor(this, entry.tint))
            }
            row.setOnClickListener {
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
        renderSearch(searchInput?.text?.toString().orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("settings_query", searchInput?.text?.toString().orEmpty())
        outState.putInt("settings_scroll", findViewById<NestedScrollView>(R.id.settingsScroll)?.scrollY ?: 0)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    private fun bindRefreshed() {
        val scroll = findViewById<NestedScrollView>(R.id.settingsScroll)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(this, binding.root, scroll, protectIme = true)
        }
        val inlineSearch = IncludePmInlineSearchBinding.bind(findViewById(R.id.inlineSearch))
        searchInput = inlineSearch.searchInput.apply {
            setHint(R.string.settings_search_hint)
            doAfterTextChanged { renderSearch(it?.toString().orEmpty()) }
            setText(pendingSearch)
            setOnEditorActionListener { v, _, _ ->
                (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(v.windowToken, 0)
                v.clearFocus()
                true
            }
        }
        inlineSearch.clearSearchButton.setOnClickListener { searchInput?.text?.clear() }
        scroll.post { scroll.scrollTo(0, pendingScroll) }
        bindAccount()
        renderSearch(pendingSearch)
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
            if (AccountSessionStore.read(this).loggedIn) AccountProfileActivity.start(this)
            else LoginActivity.start(this)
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
                (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                input.clearFocus()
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
        fun start(context: Context) {
            val intent = Intent(context, SettingsActivity::class.java)
            context.startActivity(intent)
            // 设置启动动画
            AppActivityTransitions.applyForward(context)
        }
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }
} 
