package cn.partialy.pm.ui.home.fm

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemFmKPosterBinding
import cn.partialy.pm.databinding.ItemFmKStationBinding
import cn.partialy.pm.network.fm.KgFmCategory
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import kotlin.math.roundToInt

internal class FmKgFeaturedAdapter(
    private val onStationClick: (KgFmStation) -> Unit,
) : ListAdapter<KgFmStation, FmKgFeaturedAdapter.Holder>(Diff) {
    private var cardWidth = 0
    private var activeId: String? = null

    fun updateCardWidth(width: Int) {
        if (width <= 0 || cardWidth == width) return
        cardWidth = width
        notifyDataSetChanged()
    }

    fun updateActiveStation(id: String?) {
        val previous = activeId
        if (previous == id) return
        activeId = id
        currentList.forEachIndexed { index, station ->
            if (station.fmId == previous || station.fmId == id) notifyItemChanged(index, SELECTION_PAYLOAD)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemFmKPosterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.layoutParams = RecyclerView.LayoutParams(
            cardWidth.takeIf { it > 0 } ?: binding.root.layoutParams.width,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val station = getItem(position)
        holder.bind(station, cardWidth, station.fmId == activeId, onStationClick)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) onBindViewHolder(holder, position)
        else holder.setSelected(getItem(position).fmId == activeId)
    }

    internal class Holder(private val binding: ItemFmKPosterBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(station: KgFmStation, width: Int, selected: Boolean, onStationClick: (KgFmStation) -> Unit) {
            if (width > 0) {
                binding.root.updateLayoutParams { this.width = width }
                (binding.fmPosterCover.parent as View).updateLayoutParams<LinearLayout.LayoutParams> {
                    height = (width - binding.root.paddingEnd).coerceAtLeast(1)
                    weight = 0f
                }
            }
            binding.fmPosterTitle.text = station.name
            setSelected(selected)
            binding.fmPosterCover.loadStationCover(station, SongCoverUrl.SIZE_MEDIUM)
            binding.root.setOnClickListener { onStationClick(station) }
        }

        fun setSelected(selected: Boolean) {
            binding.root.isSelected = selected
            binding.fmPosterTitle.setTextColor(ContextCompat.getColor(binding.root.context,
                if (selected) R.color.fm_k_primary else R.color.mine_refreshed_text_primary))
        }
    }

    private object Diff : DiffUtil.ItemCallback<KgFmStation>() {
        override fun areItemsTheSame(oldItem: KgFmStation, newItem: KgFmStation) =
            oldItem.fmId == newItem.fmId && oldItem.fmType == newItem.fmType

        override fun areContentsTheSame(oldItem: KgFmStation, newItem: KgFmStation) = oldItem == newItem
    }
}

/** ViewPager2 的每页承载一个完整分类，纵向滚动统一由 FM 整页承接。 */
internal class FmKgCategoryPagerAdapter(
    private val itemHeight: Int,
    private val onStationClick: (KgFmStation) -> Unit,
) : RecyclerView.Adapter<FmKgCategoryPagerAdapter.Holder>() {
    private var categories = emptyList<KgFmCategory>()
    private var columns = 2
    private var activeId: String? = null

    fun submitCategories(value: List<KgFmCategory>) {
        if (categories == value) return
        categories = value
        notifyDataSetChanged()
    }

    fun updateColumns(value: Int) {
        if (columns == value) return
        columns = value
        notifyDataSetChanged()
    }

    fun updateActiveStation(id: String?) {
        val previous = activeId
        if (previous == id) return
        activeId = id
        categories.forEachIndexed { index, category ->
            if (category.stations.any { it.fmId == previous || it.fmId == id }) {
                notifyItemChanged(index, SELECTION_PAYLOAD)
            }
        }
    }

    override fun getItemCount() = categories.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val recycler = RecyclerView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            val density = resources.displayMetrics.density
            setPadding((15 * density).roundToInt(), 0, (7 * density).roundToInt(), 0)
            clipToPadding = false
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutManager = object : GridLayoutManager(context, columns) {
                override fun canScrollVertically() = false
            }
            itemAnimator = null
        }
        return Holder(recycler, FmKgStationAdapter(itemHeight, onStationClick))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        (holder.recycler.layoutManager as GridLayoutManager).spanCount = columns
        holder.stations.submitStations(categories[position].stations, activeId)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) onBindViewHolder(holder, position)
        else holder.stations.updateActiveStation(activeId)
    }

    internal class Holder(
        val recycler: RecyclerView,
        val stations: FmKgStationAdapter,
    ) : RecyclerView.ViewHolder(recycler) {
        init { recycler.adapter = stations }
    }
}

internal class FmKgStationAdapter(
    private val itemHeight: Int,
    private val onStationClick: (KgFmStation) -> Unit,
) : RecyclerView.Adapter<FmKgStationAdapter.Holder>() {
    private var stations = emptyList<KgFmStation>()
    private var activeId: String? = null

    fun submitStations(value: List<KgFmStation>, selectedId: String?) {
        if (stations == value) {
            updateActiveStation(selectedId)
            return
        }
        stations = value
        activeId = selectedId
        notifyDataSetChanged()
    }

    fun updateActiveStation(id: String?) {
        val previous = activeId
        if (previous == id) return
        activeId = id
        stations.forEachIndexed { index, station ->
            if (station.fmId == previous || station.fmId == id) notifyItemChanged(index, SELECTION_PAYLOAD)
        }
    }

    override fun getItemCount() = stations.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemFmKStationBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, itemHeight)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val station = stations[position]
        holder.bind(station, station.fmId == activeId, onStationClick)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) onBindViewHolder(holder, position)
        else holder.setSelected(stations[position].fmId == activeId)
    }

    internal class Holder(private val binding: ItemFmKStationBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(station: KgFmStation, selected: Boolean, onStationClick: (KgFmStation) -> Unit) {
            binding.fmStationTitle.text = station.name
            binding.fmStationSub.text = station.previewSongName?.takeIf(String::isNotBlank) ?: station.className
            binding.fmStationCover.loadStationCover(station, SongCoverUrl.SIZE_SMALL)
            setSelected(selected)
            binding.root.setOnClickListener { onStationClick(station) }
        }

        fun setSelected(selected: Boolean) {
            val color = ContextCompat.getColor(binding.root.context,
                if (selected) R.color.fm_k_primary else R.color.mine_refreshed_text_primary)
            binding.root.isSelected = selected
            binding.fmStationTitle.setTextColor(color)
            binding.fmStationCover.strokeColor = android.content.res.ColorStateList.valueOf(color)
            binding.fmStationCover.strokeWidth = if (selected) binding.root.resources.displayMetrics.density * 1.5f else 0f
        }
    }
}

private fun android.widget.ImageView.loadStationCover(station: KgFmStation, size: Int) {
    val url = SongCoverUrl.getKgImageUrl(station.coverUrl, size)
    load(url.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
        placeholder(R.drawable.default_music_cover)
        error(R.drawable.default_music_cover)
        crossfade(true)
    }
}

private const val SELECTION_PAYLOAD = "selection"
