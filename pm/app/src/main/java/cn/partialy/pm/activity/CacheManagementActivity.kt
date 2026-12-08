package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityCacheManagementBinding
import cn.partialy.pm.databinding.IncludeCacheCategoryCardBinding
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.utils.AppStorageInspector
import cn.partialy.pm.utils.AppStorageInspector.AppCacheBreakdown
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.textfield.TextInputEditText
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class CacheManagementActivity : BaseActivity() {

    @Inject
    lateinit var playbackMediaCache: PlaybackMediaCache
    @Inject lateinit var requestCache: cn.partialy.pm.network.cache.RequestCacheManager
    @Inject lateinit var downloadTasks: DownloadTaskRepository
    @Inject lateinit var downloadDeletion: DeleteDownloadTasksUseCase
    @Inject lateinit var localMediaMaintenance: cn.partialy.pm.localmedia.LocalMediaMaintenance
    private var localMediaCleaning = false
    private var statsJob: kotlinx.coroutines.Job? = null

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var band: SettingsBandController? = null
    private lateinit var binding: ActivityCacheManagementBinding
    private lateinit var songCard: IncludeCacheCategoryCardBinding
    private lateinit var lyricCard: IncludeCacheCategoryCardBinding
    private lateinit var downloadedCard: IncludeCacheCategoryCardBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val root = layoutInflater.inflate(R.layout.activity_cache_management_refreshed, null)
            binding = ActivityCacheManagementBinding.bind(root.findViewById(R.id.cacheManagementRoot))
            setContentView(root)
        } else {
            binding = ActivityCacheManagementBinding.inflate(layoutInflater)
            setContentView(binding.root)
        }
        super.onCreate(savedInstanceState)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            band = SettingsBandController(this, binding.root, binding.cacheScrollView, binding.cacheStatusBarSpacer)
        }

        if (layoutMode == SettingsPrefs.LayoutMode.Classic) {
            val isNight =
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            enableEdgeToEdgeSystemBars(
                lightStatusBarIcons = !isNight,
                lightNavigationBarIcons = !isNight,
            )
            binding.cacheManagementRoot.applySystemBarsInsets { insets ->
                val lp = binding.cacheStatusBarSpacer.layoutParams
                lp.height = insets.top
                binding.cacheStatusBarSpacer.layoutParams = lp
                binding.cacheScrollView.setPadding(0, 0, 0, insets.bottom)
            }
        }

        if (layoutMode == SettingsPrefs.LayoutMode.Classic) {
            setSupportActionBar(binding.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
        }
        binding.toolbar.setTitle(R.string.settings_storage_title)
        binding.toolbar.setNavigationOnClickListener { finish() }

        songCard = binding.cardSongCache
        lyricCard = binding.cardLyricCache
        downloadedCard = binding.cardDownloaded
        binding.cardLocalMedia.apply {
            categoryTitle.text = getString(R.string.cache_category_local_media)
            categoryDescText.text = "持久化的匹配歌词与封面，不属于普通缓存；清理仅删除所选自动资源，保留手动匹配及原音乐文件。"
            btnManage.visibility = View.VISIBLE
            btnManage.text = "任务"
            btnManage.setOnClickListener { LocalMediaMatchActivity.open(this@CacheManagementActivity) }
            btnClean.setOnClickListener { chooseLocalMediaCleanup() }
        }
        val request = binding.cardRequestCache
        request.categoryTitle.text = getString(R.string.cache_category_request)
        request.categoryDescText.text = getString(R.string.cache_desc_request)
        request.btnManage.visibility = View.VISIBLE
        request.btnClean.setOnClickListener {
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
                val picked = showSettingsOptionPicker(context = this@CacheManagementActivity,
                    title = "选择清理范围",
                    options = listOf(SettingsOption("all", "全部请求缓存")) +
                        categories.map { SettingsOption(it.first.name, it.second) },
                    selectedIndex = 0) ?: return@launch
                val operation = categories.firstOrNull { it.first.name == picked.id }?.first
                PmMinimalDialog.show(context = this@CacheManagementActivity, title = getString(R.string.cache_confirm_title),
                    message = getString(R.string.cache_confirm_request), cancelText = getString(R.string.cancel),
                    confirmText = getString(R.string.dialog_ok), onConfirm = {
                        lifecycleScope.launch {
                            try { requestCache.clear(operation) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { PmMessage.warning(this@CacheManagementActivity, R.string.cache_request_failed) }
                            loadStats()
                        }
                    })
            }
        }
        request.btnManage.setOnClickListener {
            lifecycleScope.launch {
                requestCache.setEnabled(!requestCache.status().localEnabled)
                loadStats()
            }
        }

        songCard.btnManage.visibility = View.VISIBLE
        lyricCard.btnManage.visibility = View.GONE
        downloadedCard.btnManage.visibility = View.VISIBLE
        songCard.btnManage.text = getString(R.string.cache_action_set_limit)

        songCard.categoryTitle.text = getString(R.string.cache_category_song)
        songCard.categoryDescText.text = getString(R.string.cache_desc_song)
        lyricCard.categoryTitle.text = getString(R.string.cache_category_lyric)
        lyricCard.categoryDescText.text = getString(R.string.cache_desc_lyric)
        downloadedCard.categoryTitle.text = getString(R.string.cache_category_downloaded)
        downloadedCard.categoryDescText.text = getString(R.string.cache_desc_downloaded)

        songCard.btnClean.setOnClickListener { confirmCleanSongCache() }
        songCard.btnManage.setOnClickListener { showSongCacheLimitDialog() }
        lyricCard.btnClean.setOnClickListener { confirmCleanLyricCache() }
        downloadedCard.btnClean.setOnClickListener { confirmCleanDownloaded() }
        downloadedCard.btnClean.visibility = View.VISIBLE
        downloadedCard.btnManage.setOnClickListener {
            DownloadManagementActivity.start(this, showCompleted = true)
        }
    }

    override fun onDestroy() {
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
            val local = try { localMediaMaintenance.stats() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
            val data = withContext(Dispatchers.IO) {
                val songCacheBytes = playbackMediaCache.snapshot().usedBytes
                AppStorageInspector.compute(this@CacheManagementActivity, songCacheBytes, downloadTasks.tasks.value,local?.totalBytes ?: 0L)
            }
            applyBreakdown(data)
            binding.cardLocalMedia.apply {
                categorySizeText.text = local?.let { AppStorageInspector.formatSize(it.totalBytes) } ?: "读取失败"
                categoryExtraText.visibility = View.VISIBLE
                categoryExtraText.text = local?.let {
                    "歌词 ${it.lyricCount} 首 · ${AppStorageInspector.formatSize(it.lyricBytes)}（自动 ${it.automaticLyrics} / 手动 ${it.manualLyrics}）\n" +
                        "封面 ${it.coverCount} 首 · ${AppStorageInspector.formatSize(it.coverBytes)}（自动 ${it.automaticCovers} / 手动 ${it.manualCovers}）\n" +
                        "孤儿文件 ${it.orphanCount} 个 · ${AppStorageInspector.formatSize(it.orphanBytes)} · 任务记录 ${it.historyCount} 条" +
                        if (it.hasActiveJob) "\n存在活动任务，结束后才能清理自动词图" else ""
                } ?: "请稍后重试"
                btnClean.isEnabled = !localMediaCleaning
            }
            val status = requestCache.status()
            binding.cardRequestCache.apply {
                categorySizeText.text = AppStorageInspector.formatSize(status.bytes)
                categoryExtraText.visibility = View.VISIBLE
                categoryExtraText.text = getString(R.string.cache_request_status, status.entries, status.hits, status.coalesced, status.staleHits)
                btnManage.text = getString(if (status.localEnabled) R.string.cache_request_disable else R.string.cache_request_enable)
            }
        }
    }

    private fun applyBreakdown(b: AppCacheBreakdown) {
        binding.usageTotalText.text = AppStorageInspector.formatSize(b.appUsageBytes)
        val total = b.phone.totalBytes
        binding.phoneTotalStorageText.text = getString(
            R.string.cache_phone_total_capacity,
            AppStorageInspector.formatSize(total),
        )

        val appSharePct = percentOf(b.appUsageBytes, total)
        binding.usagePercentText.text = getString(R.string.cache_percent_line, appSharePct)

        val app = b.appUsageBytes.toFloat()
        val otherUsed = (b.phone.usedBytes - b.appUsageBytes).coerceAtLeast(0L).toFloat()
        val free = b.phone.availableBytes.toFloat()
        val sum = app + otherUsed + free
        if (sum <= 0f) {
            setBarWeight(binding.usageBarApp, 1f)
            setBarWeight(binding.usageBarPhoneUsed, 1f)
            setBarWeight(binding.usageBarFree, 1f)
        } else {
            fun w(v: Float, nonZero: Boolean) =
                (v / sum * 1000f).coerceAtLeast(if (nonZero) 1.5f else 0f)
            setBarWeight(binding.usageBarApp, w(app, app > 0f))
            setBarWeight(binding.usageBarPhoneUsed, w(otherUsed, otherUsed > 0f))
            setBarWeight(binding.usageBarFree, w(free, free > 0f))
        }
        binding.usageBar.requestLayout()

        val otherUsedBytes = (b.phone.usedBytes - b.appUsageBytes).coerceAtLeast(0L)
        binding.legendAppText.text = getString(R.string.cache_legend_app, appSharePct)
        binding.legendPhoneUsedText.text =
            getString(R.string.cache_legend_phone_used, percentOf(otherUsedBytes, total))
        binding.legendFreeText.text =
            getString(R.string.cache_legend_free, percentOf(b.phone.availableBytes, total))

        songCard.categorySizeText.text = AppStorageInspector.formatSize(b.songCacheBytes)
        songCard.categoryExtraText.visibility = View.VISIBLE
        val currentLimitMb = SettingsPrefs.getAudioCacheMaxMb(this)
        songCard.categoryExtraText.text = if (SettingsPrefs.getAudioCacheMode(this) == SettingsPrefs.AudioCacheMode.Auto) {
            getString(R.string.cache_limit_auto_current, currentLimitMb)
        } else {
            getString(R.string.cache_limit_current, currentLimitMb)
        }
        lyricCard.categorySizeText.text = AppStorageInspector.formatSize(b.lyricCacheBytes)
        downloadedCard.categorySizeText.text = AppStorageInspector.formatSize(b.downloadedBytes)
        downloadedCard.categoryExtraText.visibility = View.VISIBLE
        downloadedCard.categoryExtraText.text = getString(R.string.cache_downloaded_storage_detail,
            b.downloadedAudioCount, AppStorageInspector.formatSize(b.stagingBytes),
            AppStorageInspector.formatSize(b.repairBytes), b.inaccessibleCount)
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
                SettingsOption("both","自动歌词和封面"),
                SettingsOption("lyrics","仅自动歌词"),
                SettingsOption("covers","仅自动封面"),
                SettingsOption("orphans","仅孤儿图片与临时文件"),
                SettingsOption("history","已结束的任务历史"),
            )
            val selected = showSettingsOptionPicker(this@CacheManagementActivity,"清理本地词图",options,0) ?: return@launch
            val message = when(selected.id) {
                "history" -> "删除已结束且没有待确认候选的任务记录及重试入口，保留活动任务、待确认任务和已保存词图。"
                "orphans" -> "仅删除未被任何封面映射引用的私有图片及临时文件，不删除有效词图或原始音频。"
                else -> "删除所选自动匹配资源，保留手动匹配、内嵌图、原歌词文件及原始音频。请先结束当前词图任务；以后可重新匹配。"
            }
            PmMinimalDialog.show(context=this@CacheManagementActivity,title="清理本地词图",message=message,
                confirmText="清理",onConfirm={ executeLocalMediaCleanup(selected.id) })
        }
    }

    private fun executeLocalMediaCleanup(id: String) {
        if(localMediaCleaning) return
        localMediaCleaning = true
        binding.cardLocalMedia.btnClean.isEnabled = false
        lifecycleScope.launch {
            try {
                val result = when(id) {
                    "history" -> localMediaMaintenance.clearHistory()
                    "orphans" -> localMediaMaintenance.collectOrphans()
                    else -> localMediaMaintenance.clearAutomatic(id != "covers",id != "lyrics")
                }
                val message = when(id) {
                    "history" -> "已清理 ${result.histories} 条任务历史"
                    "orphans" -> "已回收 ${result.files} 个文件"
                    else -> "已清理 ${result.lyrics} 份歌词、${result.covers} 张封面映射"
                }
                if(result.failedFiles>0) PmMessage.warning(this@CacheManagementActivity,"$message，${result.failedFiles} 个文件未删除")
                else PmMessage.success(this@CacheManagementActivity,message)
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:cn.partialy.pm.localmedia.LocalMediaTaskActiveException) {
                PmMessage.warning(this@CacheManagementActivity,"请先结束或取消当前词图任务")
            } catch(_:Exception) {
                PmMessage.warning(this@CacheManagementActivity,"清理未完成，请刷新后重试")
            } finally {
                localMediaCleaning=false
                binding.cardLocalMedia.btnClean.isEnabled=true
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
                    val ids = downloadTasks.tasks.value.filter { it.status == DownloadTaskStatus.COMPLETED }.map { it.id }.toSet()
                    val result = downloadDeletion.execute(ids, deleteFiles = true)
                    if (result.failedCount > 0 || result.skippedInUseCount > 0) {
                        PmMessage.warning(this@CacheManagementActivity, R.string.cache_downloaded_cleanup_partial)
                    } else PmMessage.success(this@CacheManagementActivity, R.string.cache_downloaded_cleanup_done)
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
            val intent = Intent(context, CacheManagementActivity::class.java)
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }
}
