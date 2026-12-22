package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PreviewImageItem
import coil.load
import com.google.android.material.card.MaterialCardView
import kotlin.math.roundToInt

/**
 * 通用横向滚动图片画廊组件（App Store 预览画廊风格）。
 * 点击任意图片默认拉起全站统一的 [ImagePreviewDialog] 放大与左右滑动查看。
 */
class PmImageGalleryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val recyclerView = RecyclerView(context)
    private val galleryAdapter = GalleryAdapter()
    private var itemWidthDp: Int = 124
    private var itemHeightDp: Int = 216
    private var itemCornerRadiusDp: Int = 16
    private var previewTitle: String = context.getString(R.string.startup_update_gallery_section)
    private var onImageClickListener: ((index: Int, urls: List<String>) -> Unit)? = null

    init {
        recyclerView.layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
        recyclerView.overScrollMode = View.OVER_SCROLL_NEVER
        recyclerView.clipToPadding = false
        recyclerView.isNestedScrollingEnabled = false
        recyclerView.adapter = galleryAdapter
        recyclerView.addItemDecoration(HorizontalGapDecoration(10.dp()))
        addView(
            recyclerView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
    }

    fun setItemSizeDp(widthDp: Int, heightDp: Int, cornerRadiusDp: Int = 16) {
        itemWidthDp = widthDp
        itemHeightDp = heightDp
        itemCornerRadiusDp = cornerRadiusDp
        galleryAdapter.notifyDataSetChanged()
    }

    fun setOnImageClickListener(listener: ((index: Int, urls: List<String>) -> Unit)?) {
        onImageClickListener = listener
    }

    fun setImages(urls: List<String>, title: String? = null) {
        val cleaned = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (!title.isNullOrBlank()) {
            previewTitle = title
        }
        galleryAdapter.submitList(cleaned)
        isVisible = cleaned.isNotEmpty()
    }

    private fun handleItemClick(index: Int) {
        val urls = galleryAdapter.currentItems
        if (urls.isEmpty() || index !in urls.indices) return
        val custom = onImageClickListener
        if (custom != null) {
            custom.invoke(index, urls)
            return
        }
        ImagePreviewDialog.show(
            context = context,
            items = urls.map { PreviewImageItem(it) },
            initialIndex = index,
            title = previewTitle,
            placeholderRes = R.drawable.default_music_cover,
            errorRes = R.drawable.ic_pm_icon,
        )
    }

    private inner class GalleryAdapter : RecyclerView.Adapter<GalleryAdapter.Holder>() {
        var currentItems: List<String> = emptyList()
            private set

        fun submitList(items: List<String>) {
            currentItems = items
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = MaterialCardView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(itemWidthDp.dp(), itemHeightDp.dp())
                radius = itemCornerRadiusDp.dp().toFloat()
                cardElevation = 0f
                strokeWidth = 1.dp()
                strokeColor = context.getColor(R.color.pm_dialog_divider)
                isClickable = true
                isFocusable = true
            }
            val image = ImageView(parent.context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = previewTitle
            }
            card.addView(image)
            return Holder(card, image)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val url = currentItems[position]
            val params = holder.card.layoutParams
            val targetW = itemWidthDp.dp()
            val targetH = itemHeightDp.dp()
            if (params.width != targetW || params.height != targetH) {
                params.width = targetW
                params.height = targetH
                holder.card.layoutParams = params
            }
            holder.card.radius = itemCornerRadiusDp.dp().toFloat()
            holder.image.load(url) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.ic_pm_icon)
            }
            holder.card.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos != RecyclerView.NO_POSITION) {
                    handleItemClick(adapterPos)
                }
            }
        }

        override fun getItemCount(): Int = currentItems.size

        inner class Holder(
            val card: MaterialCardView,
            val image: ImageView,
        ) : RecyclerView.ViewHolder(card)
    }

    private class HorizontalGapDecoration(private val gapPx: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val position = parent.getChildAdapterPosition(view)
            val total = parent.adapter?.itemCount ?: 0
            if (position in 0 until total - 1) {
                outRect.right = gapPx
            }
        }
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).roundToInt()
}
