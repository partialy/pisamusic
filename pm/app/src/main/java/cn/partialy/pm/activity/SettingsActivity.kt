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
import androidx.lifecycle.lifecycleScope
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
import androidx.appcompat.app.AppCompatDelegate
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.setting.SettingAboutActivity
import cn.partialy.pm.activity.setting.SettingAnnouncementsActivity
import cn.partialy.pm.ui.settings.ManualUpdateChecker
import cn.partialy.pm.databinding.IncludePmInlineSearchBinding
import cn.partialy.pm.ui.settings.SettingsHomeViews
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.AppShareBottomSheet
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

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
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            pendingSearch = savedInstanceState?.getString("settings_query").orEmpty()
            pendingScroll = savedInstanceState?.getInt("settings_scroll") ?: 0
            bindRefreshed()
        }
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

    private fun bindSettingsItems() {
        binding.downloadSettings.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_download_settings,
                getString(R.string.settings_download_title),
                null,
            )
            root.setOnClickListener {
                DownloadSettingsActivity.start(this@SettingsActivity)
            }
        }

        binding.lyricSettings.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_lyric_settings,
                getString(R.string.settings_lyrics_title),
                null,
            )
            root.setOnClickListener {
                LyricSettingsActivity.start(this@SettingsActivity)
            }
        }

        binding.playbackSettings.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_playback,
                getString(R.string.settings_playback_title),
                null,
            )
            root.setOnClickListener {
                PlaybackSettingsActivity.start(this@SettingsActivity)
            }
        }

        binding.moreSettings.apply {
            bindNavRow(root, R.drawable.settings_ic_more_settings, getString(R.string.settings_more), null)
            root.setOnClickListener { PmMessage.info(this@SettingsActivity, R.string.common_not_available_yet) }
        }

        binding.themeMode.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_theme,
                getString(R.string.settings_appearance_theme),
                themeModeSummary(SettingsPrefs.getThemeMode(this@SettingsActivity)),
            )
            root.setOnClickListener {
                lifecycleScope.launch {
                    val current = SettingsPrefs.getThemeMode(this@SettingsActivity)
                    val picked = showSettingsOptionPicker(
                        context = this@SettingsActivity,
                        title = getString(R.string.settings_appearance_theme),
                        options = listOf(
                            SettingsOption("dark", getString(R.string.settings_theme_dark)),
                            SettingsOption("light", getString(R.string.settings_theme_light)),
                            SettingsOption("system", getString(R.string.settings_theme_system)),
                        ),
                        selectedIndex = when (current) {
                            SettingsPrefs.ThemeMode.Dark -> 0
                            SettingsPrefs.ThemeMode.Light -> 1
                            SettingsPrefs.ThemeMode.System -> 2
                        },
                    )
                    val mode = when (picked?.id) {
                        "dark" -> SettingsPrefs.ThemeMode.Dark
                        "light" -> SettingsPrefs.ThemeMode.Light
                        "system" -> SettingsPrefs.ThemeMode.System
                        else -> return@launch
                    }
                    SettingsPrefs.setThemeMode(this@SettingsActivity, mode)
                    root.findViewById<TextView>(R.id.valueTextView).text = themeModeSummary(mode)
                    AppCompatDelegate.setDefaultNightMode(SettingsPrefs.toNightMode(mode))
                    recreate()
                }
            }
        }

        binding.appearanceSettings.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_theme,
                getString(R.string.settings_appearance_title),
                null,
            )
            root.setOnClickListener {
                AppearanceSettingsActivity.start(this@SettingsActivity)
            }
        }

        binding.dataManagement.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_data,
                getString(R.string.settings_data_management),
                null,
            )
            root.setOnClickListener {
                DataSettingsActivity.start(this@SettingsActivity)
            }
        }

        if (BuildConfig.DEBUG) {
            binding.devDebugEntry.apply {
                bindNavRow(
                    root,
                    R.drawable.settings_ic_developer,
                    getString(R.string.settings_dev_debug_title),
                    getString(R.string.settings_dev_debug_summary),
                )
                root.setOnClickListener {
                    startActivity(Intent(this@SettingsActivity, DevDebugActivity::class.java))
                    AppActivityTransitions.applyForward(this@SettingsActivity)
                }
            }
        } else {
            binding.devDebugDivider.visibility = View.GONE
            binding.devDebugEntry.root.visibility = View.GONE
        }

        binding.feedbackEntry.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_feedback,
                getString(R.string.feedback_title),
                null,
            )
            root.setOnClickListener {
                FeedbackActivity.start(this@SettingsActivity)
            }
        }

        binding.announcementEntry.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_announcement,
                getString(R.string.settings_announcements),
                null,
            )
            root.setOnClickListener {
                startActivity(Intent(this@SettingsActivity, SettingAnnouncementsActivity::class.java))
                AppActivityTransitions.applyForward(this@SettingsActivity)
            }
        }

        binding.checkUpdateEntry.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_update,
                getString(R.string.check_update),
                null,
            )
            root.setOnClickListener {
                ManualUpdateChecker.check(this@SettingsActivity)
            }
        }

        binding.aboutEntry.apply {
            bindNavRow(
                root,
                R.drawable.settings_ic_about,
                getString(R.string.about),
                null,
            )
            root.setOnClickListener {
                startActivity(Intent(this@SettingsActivity, SettingAboutActivity::class.java))
                AppActivityTransitions.applyForward(this@SettingsActivity)
            }
        }

        binding.appShareEntry.apply {
            bindNavRow(root, R.drawable.settings_ic_app_share, getString(R.string.app_share_title), null)
            root.setOnClickListener { AppShareBottomSheet.show(this@SettingsActivity) }
        }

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
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            bindAccount()
            renderSearch(searchInput?.text?.toString().orEmpty())
        }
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
        val icons = listOf(
            Triple(binding.playbackSettings.root, R.drawable.ic_play_24, R.color.settings_home_icon_playback),
            Triple(binding.lyricSettings.root, R.drawable.ic_settings_row_lyrics_24, R.color.settings_home_icon_lyrics),
            Triple(binding.downloadSettings.root, R.drawable.ic_download_24, R.color.settings_home_icon_download),
            Triple(binding.themeMode.root, R.drawable.ic_sider_theme_auto_24, R.color.settings_home_icon_theme),
            Triple(binding.appearanceSettings.root, R.drawable.ic_sider_theme_24, R.color.settings_home_icon_appearance),
            Triple(binding.dataManagement.root, R.drawable.ic_library_24, R.color.settings_home_icon_data),
            Triple(binding.moreSettings.root, R.drawable.ic_settings_24, R.color.settings_home_icon_more),
            Triple(binding.devDebugEntry.root, R.drawable.ic_equalizer_24, R.color.settings_home_icon_debug),
            Triple(binding.feedbackEntry.root, R.drawable.ic_sider_feedback_24, R.color.settings_home_icon_feedback),
            Triple(binding.announcementEntry.root, R.drawable.ic_sider_announcement_24, R.color.settings_home_icon_announcement),
            Triple(binding.checkUpdateEntry.root, R.drawable.ic_sider_update_24, R.color.settings_home_icon_update),
            Triple(binding.aboutEntry.root, R.drawable.ic_info_24, R.color.settings_home_icon_about),
            Triple(binding.appShareEntry.root, R.drawable.ic_share_24, R.color.settings_home_icon_share),
        )
        icons.forEach { (row, icon, color) ->
            row.findViewById<ImageView>(R.id.iconImageView).apply {
                setImageResource(icon)
                setColorFilter(ContextCompat.getColor(context, color))
            }
        }
        val scroll = findViewById<NestedScrollView>(R.id.settingsScroll)
        header = SettingsHeaderController(this, binding.root, scroll, protectIme = true)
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
                if (entry.homeRow != null) findViewById<View>(entry.homeRow)?.performClick()
                else if (entry.destination != null) {
                    val target = Intent(this, entry.destination).putExtra(SettingsSearchIndex.EXTRA_ITEM, entry.itemId)
                    entry.targetView?.let { target.putExtra(SettingsSearchIndex.EXTRA_VIEW, it) }
                    startActivity(target)
                    AppActivityTransitions.applyForward(this)
                }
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

    private fun themeModeSummary(mode: SettingsPrefs.ThemeMode): String = when (mode) {
        SettingsPrefs.ThemeMode.Dark -> getString(R.string.settings_theme_dark)
        SettingsPrefs.ThemeMode.Light -> getString(R.string.settings_theme_light)
        SettingsPrefs.ThemeMode.System -> getString(R.string.settings_theme_system_default)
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
