package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityCacheManagementBinding
import cn.partialy.pm.databinding.ActivityCacheManagementRefreshedBinding
import cn.partialy.pm.databinding.IncludeCacheCategoryCardBinding
import cn.partialy.pm.databinding.IncludeCacheCategoryFlatBinding
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.StorageRingMath
import cn.partialy.pm.utils.AppStorageInspector
import cn.partialy.pm.utils.AppStorageInspector.AppCacheBreakdown
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.textfield.TextInputEditText
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class CacheManagementActivity : BaseActivity() {

    @Inject lateinit var playbackMediaCache: PlaybackMediaCache
    @Inject lateinit var requestCache: cn.partialy.pm.network.cache.RequestCacheManager
    @Inject lateinit var downloadTasks: DownloadTaskRepository
    @Inject lateinit var downloadDeletion: DeleteDownloadTasksUseCase
    @Inject lateinit var localMediaMaintenance: cn.partialy.pm.localmedia.LocalMediaMaintenance

    private var localMediaCleaning = false
    private var statsJob: Job? = null
    private var lastRuntimeCleanableBytes: Long = 0L
    private var hasRenderedRing = false

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var band: SettingsBandController? = null
    private var classicBinding: ActivityCacheManagementBinding? = null
    private var refreshedBinding: ActivityCacheManagementRefreshedBinding? = null

    private lateinit var songRow: CategoryRowViews
    private lateinit var lyricRow: CategoryRowViews
    private lateinit var localMediaRow: CategoryRowViews
    private lateinit var requestRow: CategoryRowViews
    private lateinit var downloadedRow: CategoryRowViews

    private class CategoryRowViews(
        val title: TextView,
        val size: TextView,
        val extra: TextView,
        val desc: TextView,
        val btnClean: TextView,
        val btnManage: TextView,
        val iconContainer: View? = null,
        val iconView: ImageView? = null,
    ) {
        companion object {
            fun fromCard(b: IncludeCacheCategoryCardBinding) = CategoryRowViews(
                title = b.categoryTitle,
                size = b.categorySizeText,
                extra = b.categoryExtraText,
                desc = b.categoryDescText,
                btnClean = b.btnClean,
                btnManage = b.btnManage,
            )

            fun fromFlat(b: IncludeCacheCategoryFlatBinding) = CategoryRowViews(
                title = b.categoryTitle,
                size = b.categorySizeText,
                extra = b.categoryExtraText,
                desc = b.categoryDescText,
                btnClean = b.btnClean,
                btnManage = b.btnManage,
                iconContainer = b.categoryIconContainer,
                iconView = b.categoryIconView,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val rb = ActivityCacheManagementRefreshedBinding.inflate(layoutInflater)
            refreshedBinding = rb
            setDrawerContentView(rb.root, savedInstanceState)
            songRow = CategoryRowViews.fromFlat(rb.cardSongCache)
            lyricRow = CategoryRowViews.fromFlat(rb.cardLyricCache)
            localMediaRow = CategoryRowViews.fromFlat(rb.cardLocalMedia)
            requestRow = CategoryRowViews.fromFlat(rb.cardRequestCache)
            downloadedRow = CategoryRowViews.fromFlat(rb.cardDownloaded)
        } else {
            val cb = ActivityCacheManagementBinding.inflate(layoutInflater)
            classicBinding = cb
            setDrawerContentView(cb.root, savedInstanceState)
            songRow = CategoryRowViews.fromCard(cb.cardSongCache)
            lyricRow = CategoryRowViews.fromCard(cb.cardLyricCache)
            localMediaRow = CategoryRowViews.fromCard(cb.cardLocalMedia)
            requestRow = CategoryRowViews.fromCard(cb.cardRequestCache)
            downloadedRow = CategoryRowViews.fromCard(cb.cardDownloaded)
        }
        super.onCreate(savedInstanceState)

        refreshedBinding?.let { rb ->
            band = SettingsBandController(this, rb.root, rb.cacheScrollView, rb.cacheStatusBarSpacer)
            rb.toolbar.setTitle(R.string.settings_storage_title)
            rb.toolbar.setNavigationOnClickListener { finish() }
            rb.btnCleanAll.setOnClickListener { confirmCleanAllRuntimeCaches() }

            bindRowIcon(songRow, R.drawable.ic_audio_quality_24, SettingsTone.SKY)
            bindRowIcon(lyricRow, R.drawable.ic_lyric_setting, SettingsTone.VIOLET)
            bindRowIcon(requestRow, R.drawable.ic_lighting_24, SettingsTone.AMBER)
            bindRowIcon(localMediaRow, R.drawable.ic_image_24, SettingsTone.ROSE)
            bindRowIcon(downloadedRow, R.drawable.ic_download_24, SettingsTone.EMERALD)

            rb.legendSongRow.setOnClickListener { band?.locate(R.id.cardSongCache) }
            rb.legendDownloadedRow.setOnClickListener { band?.locate(R.id.cardDownloaded) }
            rb.legendRequestRow.setOnClickListener { band?.locate(R.id.cardRequestCache) }
            rb.legendLyricRow.setOnClickListener { band?.locate(R.id.cardLyricCache) }
            rb.legendLocalMediaRow.setOnClickListener { band?.locate(R.id.cardLocalMedia) }
        }

        classicBinding?.let { cb ->
            val isNight =
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            enableEdgeToEdgeSystemBars(
                lightStatusBarIcons = !isNight,
                lightNavigationBarIcons = !isNight,
            )
            cb.cacheManagementRoot.applySystemBarsInsets { insets ->
                val lp = cb.cacheStatusBarSpacer.layoutParams
                lp.height = insets.top
                cb.cacheStatusBarSpacer.layoutParams = lp
                cb.cacheScrollView.setPadding(0, 0, 0, insets.bottom)
            }
            setSupportActionBar(cb.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            cb.toolbar.setTitle(R.string.settings_storage_title)
            cb.toolbar.setNavigationOnClickListener { finish() }
        }

        setupCategoryRows()
    }

    private fun bindRowIcon(row: CategoryRowViews, @DrawableRes iconRes: Int, tone: SettingsTone) {
        row.iconContainer?.setBackgroundResource(tone.iconPillBgRes)
        row.iconView?.apply {
            setImageResource(iconRes)
            ImageViewCompat.setImageTintList(
                this,
                ColorStateList.valueOf(ContextCompat.getColor(context, tone.iconTintColorRes)),
            )
        }
    }

    private fun setupCategoryRows() {
        localMediaRow.apply {
            title.text = getString(R.string.cache_category_local_media)
            desc.text = "持久化的匹配歌词与封面，不属于普通缓存；清理仅删除所选自动资源，保留手动匹配及原音乐文件。"
            btnManage.visibility = if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) View.VISIBLE else View.GONE
            btnManage.text = "任务"
            btnManage.setOnClickListener { LocalMediaMatchActivity.open(this@CacheManagementActivity) }
            btnClean.setOnClickListener { chooseLocalMediaCleanup() }
        }

        requestRow.apply {
            title.text = getString(R.string.cache_category_request)
            desc.text = getString(R.string.cache_desc_request)
            btnManage.visibility = View.VISIBLE
            btnClean.setOnClickListener {
                lifecycleScope.launch {
                    val categories = listOf(
                        PublicCacheOperation.SONG_SEARCH to "歌曲搜索",
                        PublicCacheOperation.PLAYLIST_SEARCH to "歌单搜索",
                        PublicCacheOperation.CATEGORIES to "歌单分类",
                        PublicCacheOperation.CATEGORY_LIST to "分类歌单",
                        PublicCacheOperation.RECOMMENDED to "推荐歌单",
                        PublicCacheOperation.DAILY to "每日推荐",
                        PublicCacheOperation.HOT_SEARCH to "热搜",
                        PublicCacheOperation.NEW_SONGS to "热门新歌",
                        PublicCacheOperation.SUGGEST to "搜索联想",
                        PublicCacheOperation.LYRICS to "网络歌词",
                        PublicCacheOperation.COMMENTS to "歌曲评论",
                        PublicCacheOperation.COMMENT_REPLIES to "评论楼中楼",
                        PublicCacheOperation.METADATA to "元数据",
                        PublicCacheOperation.PLAYLIST_DETAIL to "歌单详情",
                        PublicCacheOperation.PLAYLIST_TRACKS to "歌单曲目",
                    )
                    val picked = showSettingsOptionPicker(
                        context = this@CacheManagementActivity,
                        title = "选择清理范围",
                        options = listOf(SettingsOption("all", "全部请求缓存")) +
                            categories.map { SettingsOption(it.first.name, it.second) },
                        selectedIndex = 0,
                    ) ?: return@launch
                    val operation = categories.firstOrNull { it.first.name == picked.id }?.first
                    PmMinimalDialog.show(
                        context = this@CacheManagementActivity,
                        title = getString(R.string.cache_confirm_title),
                        message = getString(R.string.cache_confirm_request),
                        cancelText = getString(R.string.cancel),
                        confirmText = getString(R.string.dialog_ok),
                        onConfirm = {
                            lifecycleScope.launch {
                                try {
                                    requestCache.clear(operation)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    PmMessage.warning(this@CacheManagementActivity, R.string.cache_request_failed)
                                }
                                loadStats()
                            }
                        },
                    )
                }
            }
            btnManage.setOnClickListener {
                lifecycleScope.launch {
                    requestCache.setEnabled(!requestCache.status().localEnabled)
                    loadStats()
                }
            }
        }

        songRow.btnManage.visibility = View.VISIBLE
        lyricRow.btnManage.visibility = View.GONE
        downloadedRow.btnManage.visibility = View.VISIBLE
        songRow.btnManage.text = getString(R.string.cache_action_set_limit)

        songRow.title.text = getString(R.string.cache_category_song)
        songRow.desc.text = getString(R.string.cache_desc_song)
        lyricRow.title.text = getString(R.string.cache_category_lyric)
        lyricRow.desc.text = getString(R.string.cache_desc_lyric)
        downloadedRow.title.text = getString(R.string.cache_category_downloaded)
        downloadedRow.desc.text = getString(R.string.cache_desc_downloaded)

        songRow.btnClean.setOnClickListener { confirmCleanSongCache() }
        songRow.btnManage.setOnClickListener { showSongCacheLimitDialog() }
        (songRow.btnManage.parent as? LinearLayout)?.let { parent ->
            val button = TextView(this).apply {
                text = "查看缓存"
                setTextColor(songRow.btnManage.textColors)
                textSize = 12f
                gravity = android.view.Gravity.CENTER
                setPadding(songRow.btnManage.paddingLeft, 0, songRow.btnManage.paddingRight, 0)
                background = songRow.btnManage.background?.constantState?.newDrawable()?.mutate()
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppActivityTransitions.startDrawerPage(
                        this@CacheManagementActivity,
                        Intent(this@CacheManagementActivity, PlaybackCacheSongsActivity::class.java),
                    )
                }
            }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, songRow.btnManage.layoutParams.height)
            params.marginStart = (8 * resources.displayMetrics.density).toInt()
            parent.addView(button, params)
        }
        lyricRow.btnClean.setOnClickListener { confirmCleanLyricCache() }
        downloadedRow.btnClean.setOnClickListener { confirmCleanDownloaded() }
        downloadedRow.btnClean.visibility = View.VISIBLE
        downloadedRow.btnManage.setOnClickListener {
            DownloadManagementActivity.start(this, showCompleted = true)
        }
    }

    override fun onDestroy() {
        statsJob?.cancel()
        band?.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        band?.refresh()
        if (intent.hasExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)) {
            val viewId = intent.getIntExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW, 0)
            intent.removeExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)
            band?.locate(viewId)
        }
        loadStats()
    }

    private fun loadStats() {
        statsJob?.cancel()
        statsJob = lifecycleScope.launch {
            val local = try {
                localMediaMaintenance.stats()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val data = withContext(Dispatchers.IO) {
                val songCacheBytes = playbackMediaCache.snapshot().usedBytes
                AppStorageInspector.compute(
                    this@CacheManagementActivity,
                    songCacheBytes,
                    downloadTasks.tasks.value,
                    local?.totalBytes ?: 0L,
                )
            }
            val requestStatus = requestCache.status()

            applyBreakdown(data, requestStatus.bytes)

            localMediaRow.apply {
                size.text = local?.let { AppStorageInspector.formatSize(it.totalBytes) } ?: "读取失败"
                extra.visibility = View.VISIBLE
                extra.text = local?.let {
                    "歌词 ${it.lyricCount} 首 · ${AppStorageInspector.formatSize(it.lyricBytes)}（自动 ${it.automaticLyrics} / 手动 ${it.manualLyrics}）\n" +
                        "封面 ${it.coverCount} 首 · ${AppStorageInspector.formatSize(it.coverBytes)}（自动 ${it.automaticCovers} / 手动 ${it.manualCovers}）\n" +
                        "孤儿文件 ${it.orphanCount} 个 · ${AppStorageInspector.formatSize(it.orphanBytes)} · 任务记录 ${it.historyCount} 条" +
                        if (it.hasActiveJob) "\n存在活动任务，结束后才能清理自动词图" else ""
                } ?: "请稍后重试"
                btnClean.isEnabled = !localMediaCleaning
            }

            requestRow.apply {
                size.text = AppStorageInspector.formatSize(requestStatus.bytes)
                extra.visibility = View.VISIBLE
                extra.text = getString(
                    R.string.cache_request_status,
                    requestStatus.entries,
                    requestStatus.hits,
                    requestStatus.coalesced,
                    requestStatus.staleHits,
                )
                btnManage.text = getString(
                    if (requestStatus.localEnabled) R.string.cache_request_disable else R.string.cache_request_enable,
                )
            }
        }
    }

    private fun applyBreakdown(b: AppCacheBreakdown, requestCacheBytes: Long) {
        val total = b.phone.totalBytes
        val combinedAppBytes = b.appUsageBytes + requestCacheBytes.coerceAtLeast(0L)
        val cleanableBytes = b.songCacheBytes + b.lyricCacheBytes + requestCacheBytes.coerceAtLeast(0L)
        lastRuntimeCleanableBytes = cleanableBytes

        refreshedBinding?.let { rb ->
            val appSharePct = percentOf(combinedAppBytes, total)
            val segments = listOf(
                StorageRingMath.SegmentInput(
                    id = "song",
                    bytes = b.songCacheBytes,
                    color = ContextCompat.getColor(this, R.color.settings_storage_seg_song),
                ),
                StorageRingMath.SegmentInput(
                    id = "download",
                    bytes = b.downloadedBytes + b.stagingBytes + b.repairBytes,
                    color = ContextCompat.getColor(this, R.color.settings_storage_seg_download),
                ),
                StorageRingMath.SegmentInput(
                    id = "request",
                    bytes = requestCacheBytes.coerceAtLeast(0L),
                    color = ContextCompat.getColor(this, R.color.settings_storage_seg_request),
                ),
                StorageRingMath.SegmentInput(
                    id = "lyric",
                    bytes = b.lyricCacheBytes,
                    color = ContextCompat.getColor(this, R.color.settings_storage_seg_lyric),
                ),
                StorageRingMath.SegmentInput(
                    id = "local_media",
                    bytes = b.localMediaBytes,
                    color = ContextCompat.getColor(this, R.color.settings_storage_seg_local_media),
                ),
            )
            rb.storageRingChart.setData(
                segments = segments,
                formattedTotal = AppStorageInspector.formatSize(combinedAppBytes),
                subtitle = getString(R.string.settings_storage_ring_percent, appSharePct),
                animate = !hasRenderedRing,
            )
            hasRenderedRing = true

            rb.phoneMetaText.text = getString(
                R.string.settings_storage_phone_meta,
                AppStorageInspector.formatSize(total),
                AppStorageInspector.formatSize(b.phone.availableBytes),
            )
            if (cleanableBytes > 0L) {
                rb.reclaimBadgeText.text = getString(
                    R.string.settings_storage_reclaimable,
                    AppStorageInspector.formatSize(cleanableBytes),
                )
                rb.reclaimBadgeText.setBackgroundResource(R.drawable.bg_settings_pill_btn_brand_soft)
                rb.reclaimBadgeText.setTextColor(ContextCompat.getColor(this, R.color.search_brand))
            } else {
                rb.reclaimBadgeText.setText(R.string.settings_storage_reclaim_empty)
                rb.reclaimBadgeText.setBackgroundResource(R.drawable.bg_settings_pill_emerald_soft)
                rb.reclaimBadgeText.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_emerald_fg))
            }
            rb.legendSongSize.text = AppStorageInspector.formatSize(b.songCacheBytes)
            rb.legendDownloadedSize.text = AppStorageInspector.formatSize(b.downloadedBytes)
            rb.legendRequestSize.text = AppStorageInspector.formatSize(requestCacheBytes.coerceAtLeast(0L))
            rb.legendLyricSize.text = AppStorageInspector.formatSize(b.lyricCacheBytes)
            rb.legendLocalMediaSize.text = AppStorageInspector.formatSize(b.localMediaBytes)
            rb.legendLocalMediaRow.visibility = if (b.localMediaBytes > 0L) View.VISIBLE else View.GONE
        }

        classicBinding?.let { cb ->
            cb.usageTotalText.text = AppStorageInspector.formatSize(b.appUsageBytes)
            cb.phoneTotalStorageText.text = getString(
                R.string.cache_phone_total_capacity,
                AppStorageInspector.formatSize(total),
            )
            val appSharePct = percentOf(b.appUsageBytes, total)
            cb.usagePercentText.text = getString(R.string.cache_percent_line, appSharePct)

            val app = b.appUsageBytes.toFloat()
            val otherUsed = (b.phone.usedBytes - b.appUsageBytes).coerceAtLeast(0L).toFloat()
            val free = b.phone.availableBytes.toFloat()
            val sum = app + otherUsed + free
            if (sum <= 0f) {
                setBarWeight(cb.usageBarApp, 1f)
                setBarWeight(cb.usageBarPhoneUsed, 1f)
                setBarWeight(cb.usageBarFree, 1f)
            } else {
                fun w(v: Float, nonZero: Boolean) =
                    (v / sum * 1000f).coerceAtLeast(if (nonZero) 1.5f else 0f)
                setBarWeight(cb.usageBarApp, w(app, app > 0f))
                setBarWeight(cb.usageBarPhoneUsed, w(otherUsed, otherUsed > 0f))
                setBarWeight(cb.usageBarFree, w(free, free > 0f))
            }
            cb.usageBar.requestLayout()

            val otherUsedBytes = (b.phone.usedBytes - b.appUsageBytes).coerceAtLeast(0L)
            cb.legendAppText.text = getString(R.string.cache_legend_app, appSharePct)
            cb.legendPhoneUsedText.text =
                getString(R.string.cache_legend_phone_used, percentOf(otherUsedBytes, total))
            cb.legendFreeText.text =
                getString(R.string.cache_legend_free, percentOf(b.phone.availableBytes, total))
        }

        songRow.size.text = AppStorageInspector.formatSize(b.songCacheBytes)
        songRow.extra.visibility = View.VISIBLE
        val currentLimitMb = SettingsPrefs.getAudioCacheMaxMb(this)
        songRow.extra.text = if (SettingsPrefs.getAudioCacheMode(this) == SettingsPrefs.AudioCacheMode.Auto) {
            getString(R.string.cache_limit_auto_current, currentLimitMb)
        } else {
            getString(R.string.cache_limit_current, currentLimitMb)
        }
        lyricRow.size.text = AppStorageInspector.formatSize(b.lyricCacheBytes)
        downloadedRow.size.text = AppStorageInspector.formatSize(b.downloadedBytes)
        downloadedRow.extra.visibility = View.VISIBLE
        downloadedRow.extra.text = getString(
            R.string.cache_downloaded_storage_detail,
            b.downloadedAudioCount,
            AppStorageInspector.formatSize(b.stagingBytes),
            AppStorageInspector.formatSize(b.repairBytes),
            b.inaccessibleCount,
        )
    }

    private fun confirmCleanAllRuntimeCaches() {
        val cleanable = lastRuntimeCleanableBytes
        if (cleanable <= 0L) {
            PmMessage.info(this, R.string.settings_storage_clean_all_empty)
            return
        }
        val formatted = AppStorageInspector.formatSize(cleanable)
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.settings_storage_clean_all_title),
            message = getString(R.string.settings_storage_clean_all_msg, formatted),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.red),
            onConfirm = {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        playbackMediaCache.clear()
                        AppStorageInspector.clearLyricCache(this@CacheManagementActivity)
                    }
                    runCatching { requestCache.clear(null) }
                    hasRenderedRing = false
                    loadStats()
                    PmMessage.success(
                        this@CacheManagementActivity,
                        getString(R.string.settings_storage_clean_all_done, formatted),
                    )
                }
            },
        )
    }

    /** 占手机总存储的百分比，保留两位小数（0.00～100.00）。 */
    private fun percentOf(part: Long, totalBytes: Long): Double {
        if (totalBytes <= 0L) return 0.0
        val raw = part.toDouble() * 100.0 / totalBytes.toDouble()
        return raw.coerceIn(0.0, 100.0)
    }

    private fun setBarWeight(view: View, weight: Float) {
        val lp = view.layoutParams as LinearLayout.LayoutParams
        lp.weight = weight
        view.layoutParams = lp
    }

    private fun chooseLocalMediaCleanup() {
        if (localMediaCleaning) return
        lifecycleScope.launch {
            val options = listOf(
                SettingsOption("both", "自动歌词和封面"),
                SettingsOption("lyrics", "仅自动歌词"),
                SettingsOption("covers", "仅自动封面"),
                SettingsOption("orphans", "仅孤儿图片与临时文件"),
                SettingsOption("history", "已结束的任务历史"),
            )
            val selected = showSettingsOptionPicker(this@CacheManagementActivity, "清理本地词图", options, 0)
                ?: return@launch
            val message = when (selected.id) {
                "history" -> "删除已结束且没有待确认候选的任务记录及重试入口，保留活动任务、待确认任务和已保存词图。"
                "orphans" -> "仅删除未被任何封面映射引用的私有图片及临时文件，不删除有效词图或原始音频。"
                else -> "删除所选自动匹配资源，保留手动匹配、内嵌图、原歌词文件及原始音频。请先结束当前词图任务；以后可重新匹配。"
            }
            PmMinimalDialog.show(
                context = this@CacheManagementActivity,
                title = "清理本地词图",
                message = message,
                confirmText = "清理",
                onConfirm = { executeLocalMediaCleanup(selected.id) },
            )
        }
    }

    private fun executeLocalMediaCleanup(id: String) {
        if (localMediaCleaning) return
        localMediaCleaning = true
        localMediaRow.btnClean.isEnabled = false
        lifecycleScope.launch {
            try {
                val result = when (id) {
                    "history" -> localMediaMaintenance.clearHistory()
                    "orphans" -> localMediaMaintenance.collectOrphans()
                    else -> localMediaMaintenance.clearAutomatic(id != "covers", id != "lyrics")
                }
                val message = when (id) {
                    "history" -> "已清理 ${result.histories} 条任务历史"
                    "orphans" -> "已回收 ${result.files} 个文件"
                    else -> "已清理 ${result.lyrics} 份歌词、${result.covers} 张封面映射"
                }
                if (result.failedFiles > 0) {
                    PmMessage.warning(this@CacheManagementActivity, "$message，${result.failedFiles} 个文件未删除")
                } else {
                    PmMessage.success(this@CacheManagementActivity, message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: cn.partialy.pm.localmedia.LocalMediaTaskActiveException) {
                PmMessage.warning(this@CacheManagementActivity, "请先结束或取消当前词图任务")
            } catch (_: Exception) {
                PmMessage.warning(this@CacheManagementActivity, "清理未完成，请刷新后重试")
            } finally {
                localMediaCleaning = false
                localMediaRow.btnClean.isEnabled = true
                loadStats()
            }
        }
    }

    private fun confirmCleanSongCache() {
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.cache_confirm_title),
            message = getString(R.string.cache_confirm_song),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        playbackMediaCache.clear()
                    }
                    hasRenderedRing = false
                    loadStats()
                }
            },
        )
    }

    private fun confirmCleanLyricCache() {
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.cache_confirm_title),
            message = getString(R.string.cache_confirm_lyric),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppStorageInspector.clearLyricCache(this@CacheManagementActivity)
                    }
                    hasRenderedRing = false
                    loadStats()
                }
            },
        )
    }

    private fun confirmCleanDownloaded() {
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.cache_confirm_title),
            message = getString(R.string.cache_confirm_downloaded),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = {
                lifecycleScope.launch {
                    val ids = downloadTasks.tasks.value
                        .filter { it.status == DownloadTaskStatus.COMPLETED }
                        .map { it.id }
                        .toSet()
                    val result = downloadDeletion.execute(ids, deleteFiles = true)
                    if (result.failedCount > 0 || result.skippedInUseCount > 0) {
                        PmMessage.warning(this@CacheManagementActivity, R.string.cache_downloaded_cleanup_partial)
                    } else {
                        PmMessage.success(this@CacheManagementActivity, R.string.cache_downloaded_cleanup_done)
                    }
                    hasRenderedRing = false
                    loadStats()
                }
            },
        )
    }

    private fun showSongCacheLimitDialog() {
        lifecycleScope.launch {
            val options = listOf(
                SettingsOption("mb_500", "500 MB"),
                SettingsOption("mb_1024", "1 GB"),
                SettingsOption("mb_2048", "2 GB"),
                SettingsOption("mb_4096", "4 GB"),
                SettingsOption("mb_8192", "8 GB"),
                SettingsOption("mb_16384", "16 GB"),
                SettingsOption("custom", getString(R.string.cache_limit_custom_mb)),
                SettingsOption("auto", getString(R.string.cache_limit_auto_percent)),
            )
            val manualPresetIdsByMb = mapOf(
                500L to "mb_500",
                1024L to "mb_1024",
                2048L to "mb_2048",
                4096L to "mb_4096",
                8192L to "mb_8192",
                16384L to "mb_16384",
            )
            val currentMode = SettingsPrefs.getAudioCacheMode(this@CacheManagementActivity)
            val currentMb = SettingsPrefs.getAudioCacheMaxMb(this@CacheManagementActivity)
            val selectedId = if (currentMode == SettingsPrefs.AudioCacheMode.Auto) {
                "auto"
            } else {
                manualPresetIdsByMb[currentMb] ?: "custom"
            }
            val selectedIndex = options.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
            val picked = showSettingsOptionPicker(
                context = this@CacheManagementActivity,
                title = getString(R.string.cache_limit_dialog_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch

            when (picked.id) {
                "auto" -> {
                    SettingsPrefs.setAudioCacheMode(this@CacheManagementActivity, SettingsPrefs.AudioCacheMode.Auto)
                    SettingsPrefs.setAudioCacheMaxMb(
                        this@CacheManagementActivity,
                        SettingsPrefs.computeAutoAudioCacheMb(),
                    )
                    loadStats()
                    showCacheLimitSavedDialog()
                }

                "custom" -> showCustomSongCacheLimitDialog()

                else -> {
                    val parsed = picked.id.removePrefix("mb_").toLongOrNull() ?: return@launch
                    SettingsPrefs.setAudioCacheMode(this@CacheManagementActivity, SettingsPrefs.AudioCacheMode.Manual)
                    SettingsPrefs.setAudioCacheMaxMb(this@CacheManagementActivity, parsed)
                    loadStats()
                    showCacheLimitSavedDialog()
                }
            }
        }
    }

    private fun showCustomSongCacheLimitDialog() {
        val min = SettingsPrefs.getAudioCacheMinMb()
        val max = SettingsPrefs.getAudioCacheMaxMbLimit()
        val contentView = layoutInflater.inflate(R.layout.dialog_cache_limit_custom, null, false)
        contentView.findViewById<TextView>(R.id.cacheLimitMessageText).text =
            getString(R.string.cache_limit_dialog_message, min, max)
        val input = contentView.findViewById<TextInputEditText>(R.id.cacheLimitInput).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(SettingsPrefs.getAudioCacheMaxMb(this@CacheManagementActivity).toString())
            setSelection(text?.length ?: 0)
        }

        PmSlotDialog.Builder(this)
            .setContentView(contentView)
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(
                text = getString(R.string.dialog_ok),
                dismissOnConfirm = false,
            ) { dialog ->
                val raw = input.text?.toString()?.trim().orEmpty()
                val parsed = raw.toLongOrNull()
                if (parsed == null || parsed !in min..max) {
                    PmMinimalDialog.show(
                        context = this,
                        title = getString(R.string.cache_limit_invalid_title),
                        message = getString(R.string.cache_limit_invalid_message, min, max),
                        confirmText = getString(R.string.dialog_ok),
                        singleButton = true,
                    )
                    return@setConfirmButton
                }
                SettingsPrefs.setAudioCacheMode(this, SettingsPrefs.AudioCacheMode.Manual)
                SettingsPrefs.setAudioCacheMaxMb(this, parsed)
                loadStats()
                showCacheLimitSavedDialog()
                dialog.dismiss()
            }
            .show()
    }

    private fun showCacheLimitSavedDialog() {
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.cache_limit_saved_title),
            message = getString(R.string.cache_limit_saved_message),
            confirmText = getString(R.string.dialog_ok),
            singleButton = true,
        )
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, CacheManagementActivity::class.java),
            )
        }
    }
}
