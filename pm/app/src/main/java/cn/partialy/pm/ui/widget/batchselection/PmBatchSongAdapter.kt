package cn.partialy.pm.ui.widget.batchselection

import android.view.LayoutInflater
import android.view.View
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPmBatchSongBinding
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.widget.PmLocalBadgeBinder
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import coil.load
import kotlinx.coroutines.Job

/**
 * 统一歌曲多选行 Adapter：
 * - 圆角复选框 + 46dp 封面 + 歌名 + 第二行 [音源/音频等级/词] + 歌手（含可选副标题后缀与可选「已导入」标）
 * - 通过 DiffUtil + PAYLOAD_SELECTION 局部刷新勾选态，彻底避免单行勾选触发封面重载闪屏。
 */
internal class PmBatchSongAdapter(
    private val localCoverLoader: LocalCoverLoader? = null,
    private val onToggle: (PmBatchSongItem) -> Unit,
) : ListAdapter<PmBatchSongItem, PmBatchSongAdapter.ViewHolder>(Diff) {

    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    // 排序页拖动时按同步可变快照展示，避免 ListAdapter 异步差异与 notifyItemMoved 交叉。
    private var sortable: MutableList<PmBatchSongItem>? = null
    var onStartDrag: ((ViewHolder) -> Unit)? = null
    var dragging = false
    private var showHandles = false

    fun submitSortable(items: List<PmBatchSongItem>, handles: Boolean) {
        val previous = sortable.orEmpty()
        val oldSize = previous.size
        val oldHandles = showHandles
        sortable = items.toMutableList()
        showHandles = handles
        val overlap = minOf(items.size, oldSize)
        if (items.size > oldSize) notifyItemRangeInserted(oldSize, items.size - oldSize)
        if (items.size < oldSize) notifyItemRangeRemoved(items.size, oldSize - items.size)
        for (i in 0 until overlap) {
            if (oldHandles != handles || previous[i].stableKey != items[i].stableKey) notifyItemChanged(i)
            else if (previous[i] != items[i]) notifyItemChanged(i, Diff.getChangePayload(previous[i], items[i]))
        }
    }

    fun movePreview(from: Int, to: Int): Boolean {
        val rows = sortable ?: return false
        if (from !in rows.indices || to !in rows.indices || from == to) return false
        rows.add(to, rows.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }

    override fun getItemCount() = sortable?.size ?: super.getItemCount()
    private fun row(position: Int) = sortable?.get(position) ?: getItem(position)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemPmBatchSongBinding.inflate(LayoutInflater.from(parent.context), parent, false),
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bindFull(row(position))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_SELECTION }) {
            holder.bindSelectionOnly(row(position))
        } else {
            holder.bindFull(row(position))
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.recycle()
    }

    inner class ViewHolder(
        private val binding: ItemPmBatchSongBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var coverJob: Job? = null
        private var boundCoverKey: Any? = null

        fun bindFull(item: PmBatchSongItem) = with(binding) {
            titleTextView.text = item.title
            val artistBase = item.artist.ifBlank {
                root.context.getString(R.string.local_music_scan_unknown_artist)
            }
            subtitleTextView.text = if (item.subtitleExtra.isNullOrBlank()) {
                artistBase
            } else {
                "$artistBase · ${item.subtitleExtra}"
            }

            if (item.sourceType != null) {
                SongSourceTagBinder.bind(
                    sourceTagView,
                    item.sourceType,
                    active = item.sourcePlayable,
                    personalCloud = item.personalCloud,
                    linkedLocalSource = item.linkedLocalSource,
                )
            } else {
                SongSourceTagBinder.hide(sourceTagView)
            }
            PmLocalBadgeBinder.bindGrade(gradeTagView, item.localGrade)
            PmLocalBadgeBinder.bindLyric(lyricTagView, item.hasLyrics)

            trailingBadgeView.isVisible = !item.trailingBadgeText.isNullOrBlank()
            trailingBadgeView.text = item.trailingBadgeText.orEmpty()

            bindCover(item)
            bindSelectionOnly(item)
        }

        fun bindSelectionOnly(item: PmBatchSongItem) = with(binding) {
            dragHandle.isVisible = showHandles
            dragHandle.setOnTouchListener(if (!showHandles) null else View.OnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag?.invoke(this@ViewHolder)
                    true
                } else false
            })
            val disabled = !item.enabled
            val checked = item.selected && !disabled
            val showDisabledCheck = disabled && (item.selected || !item.trailingBadgeText.isNullOrBlank())
            PmBatchSelectionController.bindCheckboxVisual(
                box = checkboxBox,
                tick = checkboxTick,
                selected = checked || showDisabledCheck,
                enabled = !disabled,
            )
            batchRowRoot.setBackgroundResource(
                if (checked) R.drawable.bg_pm_batch_row_selected else R.drawable.bg_pm_batch_row_normal,
            )
            batchRowRoot.alpha = if (disabled) DISABLED_ROW_ALPHA else 1f
            batchRowRoot.isClickable = !disabled
            batchRowRoot.isFocusable = !disabled
            batchRowRoot.setOnClickListener(
                if (disabled) null else {
                    { if (!dragging) onToggle(item) }
                },
            )
        }

        private fun bindCover(item: PmBatchSongItem) {
            val nextKey: Any = item.localCoverReference ?: item.coverModel ?: DEFAULT_COVER_KEY
            if (boundCoverKey == nextKey && coverJob == null) return
            boundCoverKey = nextKey
            coverJob?.cancel()
            coverJob = null
            val localRef = item.localCoverReference
            if (!localRef.isNullOrBlank() && localCoverLoader != null) {
                coverJob = localCoverLoader.bind(binding.coverImageView, localRef)
                return
            }
            binding.coverImageView.load(item.coverModel) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
            }
        }

        fun recycle() {
            coverJob?.cancel()
            coverJob = null
            boundCoverKey = null
        }
    }

    private object Diff : DiffUtil.ItemCallback<PmBatchSongItem>() {
        override fun areItemsTheSame(oldItem: PmBatchSongItem, newItem: PmBatchSongItem): Boolean =
            oldItem.stableKey == newItem.stableKey

        override fun areContentsTheSame(oldItem: PmBatchSongItem, newItem: PmBatchSongItem): Boolean =
            oldItem == newItem

        override fun getChangePayload(oldItem: PmBatchSongItem, newItem: PmBatchSongItem): Any? {
            return if (oldItem.copy(selected = newItem.selected, enabled = newItem.enabled) == newItem) {
                PAYLOAD_SELECTION
            } else {
                null
            }
        }
    }

    private companion object {
        const val PAYLOAD_SELECTION = "selection"
        const val DISABLED_ROW_ALPHA = 0.56f
        val DEFAULT_COVER_KEY = Any()
    }
}
