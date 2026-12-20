package cn.partialy.pm.activity

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityPlaybackCacheSongsBinding
import cn.partialy.pm.databinding.ItemPlaybackCacheSongBinding
import cn.partialy.pm.player.cache.PlaybackCacheCatalogCandidate
import cn.partialy.pm.player.cache.PlaybackCacheStatus
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.download.DownloadQualityLabelFormatter
import cn.partialy.pm.ui.download.DownloadStatusTagBinder
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.AppStorageInspector
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@AndroidEntryPoint
class PlaybackCacheSongsActivity : BaseActivity() {
    @Inject lateinit var mediaCache: PlaybackMediaCache
    private lateinit var binding: ActivityPlaybackCacheSongsBinding
    private val adapter = CacheAdapter(::showDetails)
    private var job: Job? = null
    private var generation = 0L
    private var offset = 0
    private var more = true
    private var filter: PlaybackCacheStatus? = null
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaybackCacheSongsBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(light,light)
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
        binding.cacheToolbar.setNavigationOnClickListener { finish() }
        binding.cacheList.layoutManager = LinearLayoutManager(this)
        binding.cacheList.adapter = adapter
        binding.cacheFilter.setStyle(PmSegmentStyle.Standard)
        binding.cacheFilter.submitItems(listOf(PmSegmentItem("all","全部"),PmSegmentItem("ready","完整"),PmSegmentItem("partial","部分")),"all")
        binding.cacheFilter.onItemSelected = {
            binding.cacheFilter.setSelectedId(it.id)
            filter = when(it.id) { "ready" -> PlaybackCacheStatus.READY; "partial" -> PlaybackCacheStatus.PARTIAL; else -> null }
            reload()
        }
        binding.cacheKeyword.doAfterTextChanged { reload(debounce = true) }
        binding.cacheKeyword.setOnEditorActionListener { _, action, _ ->
            if(action == EditorInfo.IME_ACTION_SEARCH){ reload(); true } else false
        }
        binding.cacheRefresh.setOnClickListener { reload() }
        binding.cacheMore.setOnClickListener { load(false) }
        reload()
    }

    override fun onResume() {
        super.onResume()
        val refreshed = SettingsPrefs.getLayoutMode(this) == SettingsPrefs.LayoutMode.Refreshed
        binding.cacheBackdrop.isVisible = refreshed
        binding.root.setBackgroundColor(ContextCompat.getColor(this, if(refreshed) R.color.pm_glass_fallback_surface else R.color.home_page_bg))
    }

    private fun reload(debounce: Boolean = false) {
        query = binding.cacheKeyword.text?.toString().orEmpty()
        load(reset = true, debounce = debounce)
    }

    private fun load(reset: Boolean, debounce: Boolean = false) {
        if (!reset && (job?.isActive == true || !more)) return
        val token = ++generation
        job?.cancel()
        if(reset) { offset=0; more=true; adapter.replace(emptyList()); binding.cacheList.scrollToPosition(0) }
        val q=query
        val state=filter
        val start=offset
        binding.cacheLoading.isVisible = reset
        binding.cacheEmpty.isVisible = false
        binding.cacheMore.isEnabled = false
        job=lifecycleScope.launch {
            try {
                if(debounce) delay(220)
                val result=withContext(Dispatchers.IO) {
                    mediaCache.queryCachedSongs(q,start,30,state) to mediaCache.snapshot()
                }
                if(token!=generation) return@launch
                offset=result.first.nextOffset
                more=result.first.hasMore
                adapter.append(result.first.rows)
                val snap=result.second
                binding.cacheSummary.text="占用 ${AppStorageInspector.formatSize(snap.usedBytes)} · 完整 ${snap.readyCount} · 部分 ${snap.partialCount}"
                binding.cacheEmpty.text="没有符合条件的缓存记录"
                binding.cacheEmpty.isVisible=adapter.itemCount==0 && !more
            } catch(cancelled: CancellationException) { throw cancelled }
            catch(_: Exception) {
                if(token==generation) {
                    binding.cacheEmpty.text="读取缓存失败，请刷新重试"
                    binding.cacheEmpty.isVisible=adapter.itemCount==0
                }
            } finally {
                if(token==generation) {
                    binding.cacheLoading.isVisible=false
                    binding.cacheMore.isEnabled=more
                    binding.cacheMore.isVisible=more
                }
            }
        }
    }

    private fun showDetails(row: PlaybackCacheCatalogCandidate) {
        val quality=DownloadQualityLabelFormatter.format(this,row.identity.qualityKey.substringBefore("|ms="))
        PmMinimalDialog.show(
            context=this,title=row.song.name,
            message=buildString {
                append("歌手：").append(row.song.artist.ifBlank { "未知" })
                append("\n专辑：").append(row.song.album.orEmpty().ifBlank { "未知" })
                append("\n音源：").append(row.identity.source.uppercase())
                append("\n音质：").append(quality)
                append("\n状态：").append(if(row.status==PlaybackCacheStatus.READY) "完整" else "部分")
                append("\n大小：").append(AppStorageInspector.formatSize(row.cachedBytes))
                append(" / ").append(if(row.totalBytes>0) AppStorageInspector.formatSize(row.totalBytes) else "未知")
                append("\n最近访问：").append(DateFormat.getDateTimeInstance().format(Date(row.lastAccessedAt)))
                append("\n歌曲 ID：").append(row.identity.songId)
                append("\n缓存键：").append(row.identity.cacheKey)
            },
            cancelText="关闭",confirmText="复制缓存键",messageGravity=android.view.Gravity.START,messageSelectable=true,messageMaxHeightDp=320,
            onConfirm={
                val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("cache_key",row.identity.cacheKey))
                if(android.os.Build.VERSION.SDK_INT<33) cn.partialy.pm.ui.message.PmMessage.success(this,"已复制")
            },
        )
    }

    private class CacheAdapter(private val click: (PlaybackCacheCatalogCandidate)->Unit) :
        RecyclerView.Adapter<CacheAdapter.Holder>() {
        private val rows=mutableListOf<PlaybackCacheCatalogCandidate>()
        fun replace(value: List<PlaybackCacheCatalogCandidate>) {
            rows.clear(); rows.addAll(value); notifyDataSetChanged()
        }
        fun append(value: List<PlaybackCacheCatalogCandidate>) {
            val keys=rows.mapTo(mutableSetOf()){it.identity.cacheKey}
            val new=value.filter{keys.add(it.identity.cacheKey)}
            val start=rows.size; rows.addAll(new)
            if(new.isNotEmpty()) notifyItemRangeInserted(start,new.size)
        }
        override fun getItemCount()=rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int)=Holder(ItemPlaybackCacheSongBinding.inflate(LayoutInflater.from(parent.context),parent,false))
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row=rows[position]
            val b=holder.binding
            val context=b.root.context
            b.cacheSongTitle.text=row.song.name.ifBlank { row.identity.songId }
            b.cacheSongArtist.text=listOfNotNull(row.song.artist,row.song.album).filter{it.isNotBlank()}.joinToString(" · ")
            SongSourceTagBinder.bind(b.cacheSongSource,row.song.type)
            DownloadStatusTagBinder.bindQuality(b.cacheSongQuality,row.identity.qualityKey.substringBefore("|ms="))
            val ready=row.status==PlaybackCacheStatus.READY
            b.cacheSongStatus.text=if(ready) "完整" else "部分"
            b.cacheSongStatus.setTextColor(ContextCompat.getColor(context,if(ready) R.color.search_brand else R.color.download_status_warn))
            b.cacheSongSize.text=AppStorageInspector.formatSize(row.cachedBytes)+
                if(!ready && row.totalBytes>0) " / "+AppStorageInspector.formatSize(row.totalBytes) else ""
            b.root.setOnClickListener { click(row) }
        }
        class Holder(val binding: ItemPlaybackCacheSongBinding):RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                android.content.Intent(context, PlaybackCacheSongsActivity::class.java),
            )
        }
    }
}
