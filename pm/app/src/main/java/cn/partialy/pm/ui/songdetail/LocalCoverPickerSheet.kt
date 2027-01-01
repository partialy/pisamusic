package cn.partialy.pm.ui.songdetail

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLocalCoverPickerBinding
import cn.partialy.pm.databinding.ItemLocalCoverCandidateBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmSheetImeConfig
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.LocalLibraryTrack
import coil.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 本地歌曲「更换封面」Sheet：
 * - 顶栏左「更换封面」、右「本地选择」；
 * - 顶部 KG / WY / QQ 音源分段器（按 PM info 自动选中原源并将原曲封面置顶）；
 * - 轻量搜索框 + 清晰度分段（256 / 512 / 1024 / 1600，默认 1024）；
 * - 下方 3 列卡片网格展示封面与简要歌名/歌手。
 */
internal object LocalCoverPickerSheet {
    fun show(
        activity: FragmentActivity,
        track: LocalLibraryTrack,
        initialTitle: String,
        initialArtist: String,
        searchService: LocalSongCoverSearchService,
        onSelectRemote: (sourceSong: SongInfo, resolution: CoverResolution) -> Unit,
        onPickLocal: (resolution: CoverResolution) -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = PmBottomSheet.createDialog(
            context = activity,
            imeConfig = PmSheetImeConfig(
                mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
                maxHeightFraction = 0.88f,
                alwaysHiddenOnShow = true,
            ),
        )
        val b = BottomSheetLocalCoverPickerBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(b.root)

        PmBottomSheet.bindIme(
            dialog = dialog,
            contentRoot = b.root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            maxHeightFraction = 0.88f,
            alwaysHiddenOnShow = true,
        )

        b.btnPickLocalImage.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(ContextCompat.getColor(activity, R.color.search_brand_soft))
        }

        val sources = searchService.availableSources()
        var selectedSource: SongType? = sources.firstOrNull()
        var selectedResolution: CoverResolution = CoverResolution.DEFAULT
        var initialInfo: LocalCoverInitialInfo? = null
        var activeQuery = listOf(initialTitle.trim(), initialArtist.trim())
            .filter(String::isNotBlank)
            .joinToString(" ")
        val cacheBySource = mutableMapOf<SongType, List<LocalCoverPickerCandidate>>()
        var loadJob: Job? = null
        var closed = false

        b.coverSearchInput.setText(activeQuery)

        b.coverResolutionSegment.setStyle(PmSegmentStyle.Compact.copy(heightDp = 30f, equalWidth = true))
        b.coverResolutionSegment.submitItems(
            CoverResolution.entries.map { PmSegmentItem(it.name, it.label) },
            selectedResolution.name,
            animate = false,
        )
        b.coverResolutionSegment.onItemSelected = { item ->
            CoverResolution.entries.firstOrNull { it.name == item.id }?.let {
                selectedResolution = it
            }
        }

        val adapter = CandidateAdapter { candidate ->
            PmImeActions.hide(b.coverSearchInput, clearFocus = true)
            dialog.dismiss()
            onSelectRemote(candidate.song, selectedResolution)
        }
        b.coverCandidateGrid.layoutManager = GridLayoutManager(activity, 3)
        b.coverCandidateGrid.adapter = adapter
        b.coverCandidateGrid.itemAnimator = null

        fun showState(loading: Boolean, items: List<LocalCoverPickerCandidate>, emptyText: String? = null) {
            if (closed) return
            b.coverLoadingView.isVisible = loading
            b.coverCandidateGrid.isVisible = !loading && items.isNotEmpty()
            b.coverEmptyView.isVisible = !loading && items.isEmpty()
            if (emptyText != null) b.coverEmptyView.text = emptyText
            adapter.submitList(items)
        }

        fun loadForSource(source: SongType, forceRefresh: Boolean = false) {
            if (closed) return
            if (!forceRefresh) {
                cacheBySource[source]?.let { cached ->
                    showState(false, cached)
                    return
                }
            }
            loadJob?.cancel()
            showState(true, emptyList())
            val query = activeQuery
            loadJob = activity.lifecycleScope.launch {
                try {
                    val info = initialInfo ?: searchService.resolveInitial(track).also { initialInfo = it }
                    val list = searchService.searchCandidates(source, query, info.exactSong)
                    cacheBySource[source] = list
                    if (selectedSource == source) {
                        showState(false, list, activity.getString(R.string.local_song_detail_cover_empty))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (selectedSource == source) {
                        showState(false, emptyList(), activity.getString(R.string.local_song_detail_cover_empty))
                    }
                }
            }
        }

        if (sources.isEmpty()) {
            b.coverSourceSegment.isVisible = false
            b.coverSearchBar.isVisible = false
            showState(false, emptyList(), activity.getString(R.string.local_song_detail_cover_no_source))
        } else {
            b.coverSourceSegment.setStyle(PmSegmentStyle.Standard.copy(heightDp = 34f, equalWidth = true))
            b.coverSourceSegment.submitItems(
                sources.map { PmSegmentItem(it.name, SongSourceTagBinder.fullLabel(it)) },
                selectedSource?.name,
                animate = false,
            )
            b.coverSourceSegment.onItemSelected = { item ->
                val target = sources.firstOrNull { it.name == item.id }
                if (target != null && target != selectedSource) {
                    selectedSource = target
                    loadForSource(target)
                }
            }

            showState(true, emptyList())
            loadJob = activity.lifecycleScope.launch {
                try {
                    val info = searchService.resolveInitial(track)
                    initialInfo = info
                    val preferred = info.preferredSource?.takeIf { it in sources } ?: sources.first()
                    selectedSource = preferred
                    b.coverSourceSegment.setSelectedId(preferred.name, animate = false)
                    val list = searchService.searchCandidates(preferred, activeQuery, info.exactSong)
                    cacheBySource[preferred] = list
                    showState(false, list, activity.getString(R.string.local_song_detail_cover_empty))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    showState(false, emptyList(), activity.getString(R.string.local_song_detail_cover_empty))
                }
            }
        }

        fun triggerSearch() {
            PmImeActions.hide(b.coverSearchInput, clearFocus = true)
            activeQuery = b.coverSearchInput.text?.toString()?.trim().orEmpty()
            cacheBySource.clear()
            selectedSource?.let { loadForSource(it, forceRefresh = true) }
        }

        b.btnCoverSearch.setOnClickListener { triggerSearch() }
        b.coverSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                triggerSearch()
                true
            } else false
        }

        b.btnPickLocalImage.setOnClickListener {
            PmImeActions.hide(b.coverSearchInput, clearFocus = true)
            dialog.dismiss()
            onPickLocal(selectedResolution)
        }

        val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)

        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.88f)
            PmMessage.register(dialog)
        }
        dialog.setOnDismissListener {
            closed = true
            loadJob?.cancel()
            loadJob = null
            PmMessage.unregister(dialog)
            activity.lifecycle.removeObserver(lifecycleObserver)
        }

        b.root.requestFocus()
        dialog.show()
    }

    private class CandidateAdapter(
        private val onClick: (LocalCoverPickerCandidate) -> Unit,
    ) : ListAdapter<LocalCoverPickerCandidate, CandidateAdapter.Holder>(DIFF_CALLBACK) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemLocalCoverCandidateBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class Holder(
            private val b: ItemLocalCoverCandidateBinding,
        ) : RecyclerView.ViewHolder(b.root) {
            init {
                val density = b.root.resources.displayMetrics.density
                b.candidateOriginalTag.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 5f * density
                    setColor(ContextCompat.getColor(b.root.context, R.color.search_brand))
                }
                b.root.setOnClickListener {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos))
                }
            }

            fun bind(item: LocalCoverPickerCandidate) {
                b.candidateTitle.text = item.title
                b.candidateArtist.text = item.artist
                b.candidateOriginalTag.isVisible = item.isOriginalSource
                b.candidateCover.load(item.previewUrl) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    crossfade(true)
                }
            }
        }

        private companion object {
            val DIFF_CALLBACK = object : DiffUtil.ItemCallback<LocalCoverPickerCandidate>() {
                override fun areItemsTheSame(
                    oldItem: LocalCoverPickerCandidate,
                    newItem: LocalCoverPickerCandidate,
                ): Boolean = oldItem.song.type == newItem.song.type &&
                    oldItem.previewUrl == newItem.previewUrl &&
                    oldItem.isOriginalSource == newItem.isOriginalSource

                override fun areContentsTheSame(
                    oldItem: LocalCoverPickerCandidate,
                    newItem: LocalCoverPickerCandidate,
                ): Boolean = oldItem == newItem
            }
        }
    }
}
