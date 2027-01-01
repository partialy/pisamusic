package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlaybackCacheSongsBinding
import cn.partialy.pm.databinding.ItemPlaybackCacheSongBinding
import cn.partialy.pm.player.cache.PlaybackCacheCatalogCandidate
import cn.partialy.pm.player.cache.PlaybackCacheSnapshot
import cn.partialy.pm.player.cache.PlaybackCacheStatus
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.download.DownloadQualityLabelFormatter
import cn.partialy.pm.ui.download.DownloadStatusTagBinder
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.AppStorageInspector
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class PlaybackCacheSongsFragment : SettingsPageFragment() {
    @Inject lateinit var mediaCache: PlaybackMediaCache
    private lateinit var binding: ActivityPlaybackCacheSongsBinding
    private val adapter = CacheAdapter(::showRowActions)
    private var job: Job? = null
    private var generation = 0L
    private var offset = 0
    private var more = true
    private var filter: PlaybackCacheStatus? = null
    private var query = ""

    override fun createPage(savedInstanceState: Bundle?) {
        super.createPage(savedInstanceState)
        binding = ActivityPlaybackCacheSongsBinding.inflate(layoutInflater)
        setPageContentView(binding.root)
        val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        settingsHost.enableEdgeToEdgeSystemBars(light, light)
        binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.cacheFooter)),
            onSystemBarsChanged = { insets ->
                binding.cacheStatusSpacer.updateLayoutParams { height = insets.top }
                binding.cacheFooter.updatePadding(bottom = insets.bottom + (8 * resources.displayMetrics.density).toInt())
            },
        )
        binding.cacheToolbar.setNavigationOnClickListener { closePage() }
        binding.cacheList.layoutManager = LinearLayoutManager(settingsHost)
        binding.cacheList.adapter = adapter
        binding.cacheFilter.setStyle(PmSegmentStyle.Standard)
        binding.cacheFilter.submitItems(
            listOf(
                PmSegmentItem("all", "全部"),
                PmSegmentItem("ready", "完整"),
                PmSegmentItem("partial", "部分"),
            ),
            "all",
        )
        binding.cacheFilter.onItemSelected = {
            filter = when (it.id) {
                "ready" -> PlaybackCacheStatus.READY
                "partial" -> PlaybackCacheStatus.PARTIAL
                else -> null
            }
            reload()
        }
        binding.cacheKeyword.doAfterTextChanged { reload(debounce = true) }
        binding.cacheKeyword.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                reload()
                true
            } else {
                false
            }
        }
        binding.cacheRefresh.setOnClickListener { reload() }
        binding.cacheMore.setOnClickListener { load(false) }
        reload()
    }

    override fun onResume() {
        super.onResume()
        binding.cacheBackdrop.isVisible = true
        binding.root.setBackgroundColor(ContextCompat.getColor(settingsHost, R.color.pm_glass_fallback_surface))
    }

    private fun reload(debounce: Boolean = false) {
        query = binding.cacheKeyword.text?.toString().orEmpty()
        load(reset = true, debounce = debounce)
    }

    private fun renderSummary(snap: PlaybackCacheSnapshot) {
        binding.cacheSummary.text =
            "共 ${snap.entryCount} 条缓存记录 · 占用 ${AppStorageInspector.formatSize(snap.usedBytes)}（完整 ${snap.readyCount} · 部分 ${snap.partialCount}）"
    }

    private fun load(reset: Boolean, debounce: Boolean = false) {
        if (!reset && (job?.isActive == true || !more)) return
        val token = ++generation
        job?.cancel()
        if (reset) {
            offset = 0
            more = true
            adapter.replace(emptyList())
            binding.cacheList.scrollToPosition(0)
        }
        val q = query
        val state = filter
        val start = offset
        binding.cacheLoading.isVisible = reset
        binding.cacheEmpty.isVisible = false
        binding.cacheMore.isEnabled = false
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (debounce) delay(220)
                val result = withContext(Dispatchers.IO) {
                    mediaCache.queryCachedSongs(q, start, 30, state) to mediaCache.snapshot()
                }
                if (token != generation) return@launch
                offset = result.first.nextOffset
                more = result.first.hasMore
                adapter.append(result.first.rows)
                renderSummary(result.second)
                val isEmpty = adapter.itemCount == 0 && !more
                if (isEmpty) {
                    val hasFilter = q.isNotBlank() || state != null
                    binding.cacheEmpty.stateKind = if (hasFilter) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
                    binding.cacheEmpty.text = if (hasFilter) "没有符合条件的缓存记录" else "暂无本地播放缓存"
                }
                binding.cacheEmpty.isVisible = isEmpty
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token == generation) {
                    binding.cacheEmpty.stateKind = PmStateKind.ERROR
                    binding.cacheEmpty.text = "读取缓存失败，请刷新重试"
                    binding.cacheEmpty.isVisible = adapter.itemCount == 0
                }
            } finally {
                if (token == generation) {
                    binding.cacheLoading.isVisible = false
                    binding.cacheMore.isEnabled = more
                    binding.cacheMore.isVisible = more
                }
            }
        }
    }

    private fun showRowActions(row: PlaybackCacheCatalogCandidate) {
        val quality = DownloadQualityLabelFormatter.format(settingsHost, row.identity.qualityKey.substringBefore("|ms="))
        val statusLabel = if (row.status == PlaybackCacheStatus.READY) "完整" else "部分"
        ActionMenuBottomSheet.show(
            activity = settingsHost,
            items = listOf(
                ActionMenuItem(
                    iconRes = R.drawable.ic_play_24,
                    text = "播放此曲",
                ) { playCachedSong(row) },
                ActionMenuItem(
                    iconRes = R.drawable.ic_detail_24,
                    text = "查看详情",
                ) { showDetails(row) },
                ActionMenuItem(
                    iconRes = R.drawable.ic_copy_24,
                    text = "复制缓存键",
                ) { copyCacheKey(row.identity.cacheKey) },
                ActionMenuItem(
                    iconRes = R.drawable.ic_delete_24,
                    text = "删除缓存",
                    colorRes = R.color.pm_dialog_danger,
                ) { confirmDeleteCachedSong(row) },
            ),
            bindHeader = { root ->
                val cover = root.findViewById<ImageView>(R.id.songInfoCoverView)
                val title = root.findViewById<TextView>(R.id.songInfoTitleView)
                val artist = root.findViewById<TextView>(R.id.songInfoArtistView)
                title.text = row.song.name.ifBlank { row.identity.songId }
                val artistText = row.song.artist.ifBlank { "未知歌手" }
                artist.text = "$artistText · $quality · $statusLabel · 命中 ${row.hitCount} 次"
                val coverData = SongCoverUrl.getSongCoverData(row.song, SongCoverUrl.SIZE_MEDIUM)
                cover.load(coverData) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
            },
        )
    }

    private fun playCachedSong(row: PlaybackCacheCatalogCandidate) {
        settingsHost.musicController.play(row.song, autoPlay = true)
        PmMessage.success(settingsHost, "开始播放：${row.song.name.ifBlank { row.identity.songId }}")
        viewLifecycleOwner.lifecycleScope.launch {
            delay(1_200L)
            if (!settingsHost.isFinishing && !settingsHost.isDestroyed) {
                reload()
            }
        }
    }

    private fun copyCacheKey(cacheKey: String) {
        val clipboard = settingsHost.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("cache_key", cacheKey))
        if (Build.VERSION.SDK_INT < 33) {
            PmMessage.success(settingsHost, "已复制缓存键")
        }
    }

    private fun confirmDeleteCachedSong(row: PlaybackCacheCatalogCandidate) {
        val title = row.song.name.ifBlank { row.identity.songId }
        PmMinimalDialog.show(
            context = settingsHost,
            title = "删除该条缓存",
            message = "确定删除「$title」的本地播放缓存（${AppStorageInspector.formatSize(row.cachedBytes)}）？下次播放将重新联网获取。",
            cancelText = "取消",
            confirmText = "删除",
            confirmColor = ContextCompat.getColor(settingsHost, R.color.pm_dialog_danger),
            onConfirm = {
                viewLifecycleOwner.lifecycleScope.launch {
                    val snap = withContext(Dispatchers.IO) {
                        mediaCache.removeCachedSong(row.identity.cacheKey)
                    }
                    adapter.removeByCacheKey(row.identity.cacheKey)
                    renderSummary(snap)
                    if (adapter.itemCount == 0 && !more) {
                        val hasFilter = query.isNotBlank() || filter != null
                        binding.cacheEmpty.stateKind = if (hasFilter) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
                        binding.cacheEmpty.text = if (hasFilter) "没有符合条件的缓存记录" else "暂无本地播放缓存"
                        binding.cacheEmpty.isVisible = true
                    }
                    PmMessage.success(settingsHost, "已删除缓存")
                }
            },
        )
    }

    private fun showDetails(row: PlaybackCacheCatalogCandidate) {
        val quality = DownloadQualityLabelFormatter.format(settingsHost, row.identity.qualityKey.substringBefore("|ms="))
        val accessedText = formatAccessTime(row.lastAccessedAt)
        PmMinimalDialog.show(
            context = settingsHost,
            title = row.song.name.ifBlank { row.identity.songId },
            message = buildString {
                append("歌手：").append(row.song.artist.ifBlank { "未知" })
                append("\n专辑：").append(row.song.album.orEmpty().ifBlank { "未知" })
                append("\n音源：").append(row.identity.source.uppercase(Locale.ROOT))
                append("\n音质：").append(quality)
                append("\n状态：").append(if (row.status == PlaybackCacheStatus.READY) "完整" else "部分")
                append("\n大小：").append(AppStorageInspector.formatSize(row.cachedBytes))
                append(" / ").append(if (row.totalBytes > 0) AppStorageInspector.formatSize(row.totalBytes) else "未知")
                append("\n命中次数：").append(row.hitCount).append(" 次")
                append("\n最近访问：").append(accessedText)
                append("\n歌曲 ID：").append(row.identity.songId)
                append("\n缓存键：").append(row.identity.cacheKey)
            },
            cancelText = "关闭",
            confirmText = "复制缓存键",
            messageGravity = Gravity.START,
            messageSelectable = true,
            messageMaxHeightDp = 340,
            onConfirm = { copyCacheKey(row.identity.cacheKey) },
        )
    }

    private class CacheAdapter(
        private val click: (PlaybackCacheCatalogCandidate) -> Unit,
    ) : RecyclerView.Adapter<CacheAdapter.Holder>() {
        private val rows = mutableListOf<PlaybackCacheCatalogCandidate>()

        fun replace(value: List<PlaybackCacheCatalogCandidate>) {
            rows.clear()
            rows.addAll(value)
            notifyDataSetChanged()
        }

        fun append(value: List<PlaybackCacheCatalogCandidate>) {
            val keys = rows.mapTo(mutableSetOf()) { it.identity.cacheKey }
            val new = value.filter { keys.add(it.identity.cacheKey) }
            val start = rows.size
            rows.addAll(new)
            if (new.isNotEmpty()) notifyItemRangeInserted(start, new.size)
        }

        fun removeByCacheKey(cacheKey: String) {
            val idx = rows.indexOfFirst { it.identity.cacheKey == cacheKey }
            if (idx >= 0) {
                rows.removeAt(idx)
                notifyItemRemoved(idx)
            }
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemPlaybackCacheSongBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            val b = holder.binding
            val context = b.root.context
            b.cacheSongTitle.text = row.song.name.ifBlank { row.identity.songId }
            b.cacheSongArtist.text = listOfNotNull(row.song.artist, row.song.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "未知歌手" }
            SongSourceTagBinder.bind(b.cacheSongSource, row.song.type)
            DownloadStatusTagBinder.bindQuality(b.cacheSongQuality, row.identity.qualityKey.substringBefore("|ms="))
            val ready = row.status == PlaybackCacheStatus.READY
            b.cacheSongStatus.text = if (ready) "完整" else "部分"
            b.cacheSongStatus.setTextColor(
                ContextCompat.getColor(context, if (ready) R.color.search_brand else R.color.download_status_warn),
            )
            val cachedStr = AppStorageInspector.formatSize(row.cachedBytes)
            val totalStr = if (row.totalBytes > 0) AppStorageInspector.formatSize(row.totalBytes) else cachedStr
            b.cacheSongSizeHit.text = "$cachedStr / $totalStr · 命中 ${row.hitCount} 次"
            val shortKey = row.identity.cacheKey.take(14)
            b.cacheSongMeta.text = "ID: ${row.identity.songId} · 键 $shortKey"
            b.cacheSongAccessedAt.text = formatAccessTime(row.lastAccessedAt)
            b.root.setOnClickListener { click(row) }
        }

        class Holder(val binding: ItemPlaybackCacheSongBinding) : RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        private val ACCESS_TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.CHINA)
        }

        private fun formatAccessTime(timestampMs: Long): String {
            if (timestampMs <= 0L) return "未知"
            return ACCESS_TIME_FORMAT.get()?.format(Date(timestampMs)).orEmpty()
        }

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, PlaybackCacheSongsFragment::class.java),
            )
        }
    }
}
