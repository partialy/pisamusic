package cn.partialy.pm.ui.localmain

import cn.partialy.pm.activity.SettingsActivity
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.AppearanceSettingsFragment
import cn.partialy.pm.activity.AudioAnalysisFragment
import cn.partialy.pm.activity.AudioEffectsFragment
import cn.partialy.pm.activity.CacheManagementFragment
import cn.partialy.pm.activity.DataManagementFragment
import cn.partialy.pm.activity.DiagnosticsSettingsFragment
import cn.partialy.pm.activity.LanLinkActivity
import cn.partialy.pm.activity.LocalMusicScanActivity
import cn.partialy.pm.activity.LyricSettingsFragment
import cn.partialy.pm.activity.PermissionSettingsFragment
import cn.partialy.pm.activity.PlaybackSettingsFragment
import cn.partialy.pm.activity.PlayerSettingsFragment
import cn.partialy.pm.activity.setting.SettingAboutFragment
import cn.partialy.pm.databinding.FragmentLocalToolsBinding
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.SleepTimerRules
import cn.partialy.pm.player.SleepTimerState
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.MineRefreshedChromePolicy
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.utils.AppStorageInspector
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.imagecache.PmImageCache
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.ceil

/**
 * 曲库更多菜单的「设置」打开的离线工具页：
 * - 严格范式一顶栏（淡蓝白氛围 + 滚动 >4dp 触发清透磨砂与底部 16dp 羽化）；
 * - 顶部单层晴空蓝离线 Hero 卡 + 一键重连；
 * - 2×2 单层语义功能卡（内网组播 / 定时关闭 / 音频分析 / 扫描与导入）；
 * - 无框平铺「本地设置」（对齐 SettingsActivity 焕新 L1 样式与 22dp 语义单色图标）。
 */
@AndroidEntryPoint
class LocalToolsFragment : Fragment() {

    @Inject lateinit var sleepTimerManager: SleepTimerManager
    @Inject lateinit var playbackMediaCache: PlaybackMediaCache
    @Inject lateinit var downloadTasks: DownloadTaskRepository
    @Inject lateinit var localMediaMaintenance: cn.partialy.pm.localmedia.LocalMediaMaintenance

    private var _binding: FragmentLocalToolsBinding? = null
    private val binding get() = checkNotNull(_binding)

    private val host: LocalMainHost
        get() = requireActivity() as LocalMainHost

    private var storageValueView: TextView? = null
    private var storageJob: Job? = null
    private var statusBarTopPx: Int = 0
    private var latestBottomInsetPx: Int = 0

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        host.notifyLocalLibraryMutated()
        val imported = result.data?.getIntExtra(LocalMusicScanActivity.EXTRA_IMPORTED, 0) ?: 0
        val skipped = result.data?.getIntExtra(LocalMusicScanActivity.EXTRA_SKIPPED, 0) ?: 0
        val unavailable = result.data?.getIntExtra(LocalMusicScanActivity.EXTRA_UNAVAILABLE, 0) ?: 0
        if (unavailable > 0) {
            PmMessage.warning(this, getString(R.string.local_music_import_partial, imported, skipped, unavailable))
        } else {
            PmMessage.success(this, getString(R.string.local_music_import_done, imported, skipped))
        }
    }

    private data class SettingRowSpec(
        val titleRes: Int,
        val iconRes: Int,
        val tintRes: Int,
        val value: String? = null,
        val isStorageRow: Boolean = false,
        val onClick: () -> Unit,
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentLocalToolsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupHeaderGlass()
        buildLocalSettingsRows()
        bindClicks()

        binding.localToolsRoot.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            binding.toolsStatusBarSpacer.updateLayoutParams { height = insets.top }
            syncChromeGeometry()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.bottomContentInsetFlow.collect { bottomInset ->
                        latestBottomInsetPx = bottomInset
                        binding.toolsScroll.updatePadding(bottom = bottomInset)
                    }
                }
                launch {
                    sleepTimerManager.state.collect(::renderSleepTimerState)
                }
            }
        }
        loadStorageSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshFromHost()
    }

    override fun onDestroyView() {
        storageJob?.cancel()
        storageValueView = null
        _binding?.toolsGlass?.bindBackdropSource(null)
        _binding = null
        super.onDestroyView()
    }

    fun refreshFromHost() {
        val b = _binding ?: return
        b.toolsGlass.applyAppearanceFromPrefs()
        syncChromeGeometry()
        syncGlassProgress(b.toolsScroll.scrollY)
        loadStorageSummary()
    }

    private fun setupHeaderGlass() = with(binding) {
        toolsGlass.bindBackdropSource(toolsBackdrop)
        toolsGlass.applyAppearanceFromPrefs()
        toolsTopChrome.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncChromeGeometry() }
        toolsScroll.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                syncGlassProgress(scrollY)
            },
        )
    }

    private fun syncChromeGeometry() {
        val b = _binding ?: return
        val density = resources.displayMetrics.density
        val solidHeight = b.toolsTopChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(48))
        val featherPx = if (b.toolsGlass.edgeFeatherEnabled) {
            SettingsPrefs.getHeaderFeatherHeightDp(requireContext()) * density
        } else {
            0f
        }
        b.toolsGlass.activeSolidHeightPx = solidHeight.toFloat()
        val targetGlassHeight = ceil(solidHeight + featherPx).toInt()
        if (b.toolsGlass.layoutParams.height != targetGlassHeight) {
            b.toolsGlass.updateLayoutParams { height = targetGlassHeight }
        }
        if (b.toolsScroll.paddingTop != solidHeight) {
            b.toolsScroll.updatePadding(top = solidHeight, bottom = latestBottomInsetPx)
        }
    }

    private fun syncGlassProgress(scrollY: Int) {
        val b = _binding ?: return
        val progress = MineRefreshedChromePolicy.ambientGlassProgress(
            scrolledPx = scrollY.toFloat(),
            density = resources.displayMetrics.density,
        )
        b.toolsGlass.glassProgress = progress
        b.toolsGlass.notifyBackdropChanged()
    }

    private fun bindClicks() = with(binding) {
        AnchoredPressHelper.attach(toolsBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        toolsBackButton.setOnClickListener { host.setToolsOpen(false) }
        listOf(toolsReconnectPill, heroReconnectBtn).forEach { btn ->
            AnchoredPressHelper.attach(btn, pressedScale = 0.94f, pressedAlpha = 0.82f)
            btn.setOnClickListener { host.requestReconnect() }
        }
        listOf(cardLanLink, cardSleepTimer, cardAudioAnalysis, cardLocalScan).forEach { card ->
            AnchoredPressHelper.attach(card, pressedScale = 0.97f, pressedAlpha = 0.88f)
        }
        cardLanLink.setOnClickListener { LanLinkActivity.start(requireContext()) }
        cardSleepTimer.setOnClickListener {
            SleepTimerBottomSheet.show(requireActivity() as AppCompatActivity, sleepTimerManager)
        }
        cardAudioAnalysis.setOnClickListener { AudioAnalysisFragment.start(requireContext()) }
        cardLocalScan.setOnClickListener {
            AppActivityTransitions.launchDrawerPage(
                requireActivity(),
                scanLauncher,
                Intent(requireContext(), LocalMusicScanActivity::class.java),
            )
        }
    }

    private fun renderSleepTimerState(state: SleepTimerState) {
        val view = _binding?.sleepTimerSubText ?: return
        view.text = when {
            state.waitingForSongEnd -> getString(R.string.local_main_feature_sleep_waiting)
            state.active && state.enabled -> getString(
                R.string.local_main_feature_sleep_remaining,
                SleepTimerRules.formatRemaining(state.remainingSeconds),
            )
            else -> getString(R.string.local_main_feature_sleep_off)
        }
    }

    private fun buildLocalSettingsRows() {
        val container = binding.localSettingsContainer
        container.removeAllViews()
        val ctx = requireContext()

        val groups = listOf(
            R.string.local_main_group_audio to listOf(
                SettingRowSpec(R.string.settings_playback_title, R.drawable.ic_play_24, R.color.settings_home_icon_playback) {
                    PlaybackSettingsFragment.start(ctx)
                },
                SettingRowSpec(R.string.audio_effects_title, R.drawable.ic_equalizer_24, R.color.settings_home_icon_audio) {
                    AudioEffectsFragment.start(ctx)
                },
                SettingRowSpec(R.string.settings_lyrics_center, R.drawable.ic_status_bar_lyric_24, R.color.settings_home_icon_lyrics) {
                    AppActivityTransitions.startConfiguredPage(ctx, SettingsActivity.pageIntent(ctx, LyricSettingsFragment::class.java))
                },
            ),
            R.string.local_main_group_appearance to listOf(
                SettingRowSpec(R.string.settings_appearance_title, R.drawable.ic_sider_theme_24, R.color.settings_home_icon_appearance) {
                    AppearanceSettingsFragment.start(ctx)
                },
                SettingRowSpec(R.string.settings_player_title, R.drawable.ic_settings_player_v2, R.color.settings_home_icon_player) {
                    PlayerSettingsFragment.start(ctx)
                },
            ),
            R.string.local_main_group_storage to listOf(
                SettingRowSpec(
                    R.string.settings_storage_title,
                    R.drawable.ic_settings_storage_v2,
                    R.color.settings_home_icon_storage,
                    isStorageRow = true,
                ) {
                    CacheManagementFragment.start(ctx)
                },
                SettingRowSpec(R.string.local_main_setting_backup, R.drawable.ic_library_24, R.color.settings_home_icon_data) {
                    DataManagementFragment.start(ctx)
                },
                SettingRowSpec(R.string.permission_settings_title, R.drawable.ic_permission_24, R.color.settings_home_icon_playback) {
                    AppActivityTransitions.startConfiguredPage(ctx, SettingsActivity.pageIntent(ctx, PermissionSettingsFragment::class.java))
                },
                SettingRowSpec(R.string.local_main_setting_logs, R.drawable.ic_settings_diagnostics_v2, R.color.settings_home_icon_diagnostics) {
                    DiagnosticsSettingsFragment.start(ctx)
                },
                SettingRowSpec(
                    R.string.about,
                    R.drawable.ic_detail_24,
                    R.color.settings_home_icon_about,
                    value = "v${BuildConfig.VERSION_NAME}",
                ) {
                    AppActivityTransitions.startConfiguredPage(ctx, SettingsActivity.pageIntent(ctx, SettingAboutFragment::class.java))
                },
            ),
        )

        groups.forEach { (groupTitleRes, rows) ->
            container.addView(
                TextView(ctx).apply {
                    text = getString(groupTitleRes)
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.colorOnBgSecond))
                    setPadding(dp(18), dp(14), dp(18), dp(6))
                },
                LinearLayout.LayoutParams(-1, -2),
            )
            rows.forEachIndexed { index, spec ->
                if (index > 0) {
                    container.addView(
                        View(ctx).apply {
                            setBackgroundColor(ContextCompat.getColor(ctx, R.color.settings_card_inset_divider))
                        },
                        LinearLayout.LayoutParams(-1, dp(1)).apply {
                            marginStart = dp(54)
                            marginEnd = dp(18)
                        },
                    )
                }
                val row = layoutInflater.inflate(R.layout.item_settings_flat_row, container, false)
                row.findViewById<ImageView>(R.id.iconImageView).apply {
                    setImageResource(spec.iconRes)
                    setColorFilter(ContextCompat.getColor(ctx, spec.tintRes))
                }
                row.findViewById<TextView>(R.id.titleTextView).setText(spec.titleRes)
                val valueTv = row.findViewById<TextView>(R.id.valueTextView)
                if (spec.isStorageRow) {
                    storageValueView = valueTv
                    valueTv.isVisible = false
                } else if (!spec.value.isNullOrBlank()) {
                    valueTv.isVisible = true
                    valueTv.text = spec.value
                } else {
                    valueTv.isVisible = false
                }
                row.setOnClickListener { spec.onClick() }
                container.addView(row)
            }
        }
    }

    private fun loadStorageSummary() {
        val target = storageValueView ?: return
        val appCtx = context?.applicationContext ?: return
        storageJob?.cancel()
        storageJob = viewLifecycleOwner.lifecycleScope.launch {
            val formatted = withContext(Dispatchers.IO) {
                runCatching {
                    val songCacheBytes = playbackMediaCache.snapshot().usedBytes
                    val imageCacheBytes = PmImageCache.snapshot(appCtx).usedBytes
                    val localMediaBytes = runCatching { localMediaMaintenance.stats().totalBytes }.getOrDefault(0L)
                    val tasks = downloadTasks.tasks.value
                    val breakdown = AppStorageInspector.compute(
                        context = appCtx,
                        songCacheBytes = songCacheBytes,
                        tasks = tasks,
                        localMediaBytes = localMediaBytes,
                        imageCacheBytes = imageCacheBytes,
                    )
                    Formatter.formatShortFileSize(appCtx, breakdown.appUsageBytes)
                }.getOrNull()
            }
            if (_binding != null && !formatted.isNullOrBlank()) {
                target.isVisible = true
                target.text = formatted
            }
        }
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value + 0.5f).toInt()
}
