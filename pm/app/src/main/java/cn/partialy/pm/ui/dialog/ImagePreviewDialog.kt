package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.databinding.DialogImagePreviewBinding
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.ZoomableImageView
import coil.Coil
import coil.ImageLoader
import coil.dispose
import coil.load
import coil.request.CachePolicy
import com.google.android.material.progressindicator.CircularProgressIndicator

data class PreviewImageItem(
    val data: Any,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * 通用全屏可缩放多图预览弹窗（支持双指缩放、双击放大/还原、左右滑动切换及单击关闭）。
 */
object ImagePreviewDialog {

    fun showSingle(
        context: Context,
        data: Any,
        title: String,
        imageLoader: ImageLoader? = null,
        placeholderRes: Int? = null,
        errorRes: Int? = R.drawable.ic_pm_icon,
        fallbackRes: Int? = null,
        maxSizePx: Int? = null,
        disableDiskCache: Boolean = false,
    ): Dialog = show(
        context = context,
        items = listOf(PreviewImageItem(data)),
        initialIndex = 0,
        title = title,
        imageLoader = imageLoader,
        placeholderRes = placeholderRes,
        errorRes = errorRes,
        fallbackRes = fallbackRes,
        maxSizePx = maxSizePx,
        disableDiskCache = disableDiskCache,
    )

    fun show(
        context: Context,
        items: List<PreviewImageItem>,
        initialIndex: Int = 0,
        title: String,
        imageLoader: ImageLoader? = null,
        placeholderRes: Int? = null,
        errorRes: Int? = R.drawable.ic_pm_icon,
        fallbackRes: Int? = null,
        maxSizePx: Int? = null,
        disableDiskCache: Boolean = false,
    ): Dialog {
        val safeItems = items.ifEmpty { emptyList() }
        val startIndex = initialIndex.coerceIn(0, (safeItems.size - 1).coerceAtLeast(0))
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar)
        val binding = DialogImagePreviewBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        dialog.window?.let { window ->
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            WindowCompat.getInsetsController(window, binding.root).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }

        val baseLeftPad = binding.dialogPreviewTopBar.paddingLeft
        val baseTopPad = binding.dialogPreviewTopBar.paddingTop
        val baseRightPad = binding.dialogPreviewTopBar.paddingRight
        val baseBottomPad = binding.dialogPreviewTopBar.paddingBottom

        fun applyTopBarSafePadding(left: Int, top: Int, right: Int) {
            binding.dialogPreviewTopBar.updatePadding(
                left = baseLeftPad + left,
                top = baseTopPad + top,
                right = baseRightPad + right,
                bottom = baseBottomPad,
            )
        }

        val hostInsets = findActivity(context)?.window?.decorView?.let { decor ->
            ViewCompat.getRootWindowInsets(decor)
                ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        }
        if (hostInsets != null) {
            applyTopBarSafePadding(hostInsets.left, hostInsets.top, hostInsets.right)
        } else {
            applyTopBarSafePadding(0, fallbackStatusBarHeight(context), 0)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            applyTopBarSafePadding(safe.left, safe.top, safe.right)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        binding.dialogPreviewTitleText.text = title
        val showIndex = safeItems.size > 1
        binding.dialogPreviewIndexText.isVisible = showIndex
        if (showIndex) {
            binding.dialogPreviewIndexText.text = "${startIndex + 1} / ${safeItems.size}"
        }

        val loader = imageLoader ?: Coil.imageLoader(context)
        val activeHolders = mutableSetOf<PageHolder>()
        val adapter = PreviewPagerAdapter(
            items = safeItems,
            imageLoader = loader,
            placeholderRes = placeholderRes,
            errorRes = errorRes,
            fallbackRes = fallbackRes,
            maxSizePx = maxSizePx,
            disableDiskCache = disableDiskCache,
            onSingleTap = { if (dialog.isShowing) dialog.dismiss() },
            activeHolders = activeHolders,
        )

        binding.dialogPreviewPager.adapter = adapter
        binding.dialogPreviewPager.offscreenPageLimit = 1
        if (startIndex > 0) {
            binding.dialogPreviewPager.setCurrentItem(startIndex, false)
        }

        var lastPage = startIndex
        val pageCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (showIndex) {
                    binding.dialogPreviewIndexText.text = "${position + 1} / ${safeItems.size}"
                }
                if (position != lastPage) {
                    activeHolders.forEach { holder ->
                        if (holder.bindingAdapterPosition == lastPage) {
                            holder.imageView.resetZoom()
                        }
                    }
                    lastPage = position
                }
            }
        }
        binding.dialogPreviewPager.registerOnPageChangeCallback(pageCallback)

        binding.dialogPreviewCloseButton.setOnClickListener {
            if (dialog.isShowing) dialog.dismiss()
        }
        binding.dialogImagePreviewRoot.setOnClickListener {
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener {
            binding.dialogPreviewPager.unregisterOnPageChangeCallback(pageCallback)
            activeHolders.toList().forEach { it.recycle() }
            activeHolders.clear()
        }

        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }

    private class PreviewPagerAdapter(
        private val items: List<PreviewImageItem>,
        private val imageLoader: ImageLoader,
        private val placeholderRes: Int?,
        private val errorRes: Int?,
        private val fallbackRes: Int?,
        private val maxSizePx: Int?,
        private val disableDiskCache: Boolean,
        private val onSingleTap: () -> Unit,
        private val activeHolders: MutableSet<PageHolder>,
    ) : RecyclerView.Adapter<PageHolder>() {

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val ctx = parent.context
            val container = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            val imageView = ZoomableImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                onSingleTap = this@PreviewPagerAdapter.onSingleTap
            }
            val progressSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 28f, ctx.resources.displayMetrics,
            ).toInt()
            val progress = CircularProgressIndicator(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(progressSize, progressSize, Gravity.CENTER)
                isIndeterminate = true
                setIndicatorColor(Color.WHITE)
                trackColor = Color.TRANSPARENT
            }
            container.addView(imageView)
            container.addView(progress)
            return PageHolder(container, imageView, progress)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            activeHolders.add(holder)
            holder.bind(
                item = items[position],
                imageLoader = imageLoader,
                placeholderRes = placeholderRes,
                errorRes = errorRes,
                fallbackRes = fallbackRes,
                maxSizePx = maxSizePx,
                disableDiskCache = disableDiskCache,
            )
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.recycle()
            activeHolders.remove(holder)
            super.onViewRecycled(holder)
        }
    }

    private class PageHolder(
        container: FrameLayout,
        val imageView: ZoomableImageView,
        private val progress: CircularProgressIndicator,
    ) : RecyclerView.ViewHolder(container) {

        fun bind(
            item: PreviewImageItem,
            imageLoader: ImageLoader,
            placeholderRes: Int?,
            errorRes: Int?,
            fallbackRes: Int?,
            maxSizePx: Int?,
            disableDiskCache: Boolean,
        ) {
            imageView.resetZoom()
            progress.isVisible = true
            imageView.load(item.data, imageLoader) {
                crossfade(true)
                if (maxSizePx != null && maxSizePx > 0) size(maxSizePx)
                if (disableDiskCache) diskCachePolicy(CachePolicy.DISABLED)
                if (placeholderRes != null) placeholder(placeholderRes)
                if (errorRes != null) error(errorRes)
                if (fallbackRes != null) fallback(fallbackRes)
                listener(
                    onSuccess = { _, _ -> progress.isVisible = false },
                    onError = { _, _ -> progress.isVisible = false },
                    onCancel = { progress.isVisible = false },
                )
            }
        }

        fun recycle() {
            imageView.dispose()
            imageView.resetZoom()
            progress.isVisible = false
        }
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    private fun fallbackStatusBarHeight(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }
}
