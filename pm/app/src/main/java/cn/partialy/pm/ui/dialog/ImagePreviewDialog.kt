package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
import cn.partialy.pm.ui.imageupload.PmImageExportHelper
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.ui.widget.ZoomableImageView
import coil.Coil
import coil.ImageLoader
import coil.dispose
import coil.load
import cn.partialy.pm.utils.imagecache.disableSharedImageCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

data class PreviewImageItem(
    val data: Any,
    val width: Int? = null,
    val height: Int? = null,
    val caption: String? = null,
)

/**
 * 通用全屏可缩放多图预览弹窗（支持双指缩放、双击放大/还原、左右滑动切换、单击关闭、下拉关闭及可选保存相册/分享）。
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
        allowSaveToGallery: Boolean = false,
        allowShare: Boolean = false,
        allowPullToDismiss: Boolean = true,
        caption: String? = null,
    ): Dialog = show(
        context = context,
        items = listOf(PreviewImageItem(data, caption = caption)),
        initialIndex = 0,
        title = title,
        imageLoader = imageLoader,
        placeholderRes = placeholderRes,
        errorRes = errorRes,
        fallbackRes = fallbackRes,
        maxSizePx = maxSizePx,
        disableDiskCache = disableDiskCache,
        allowSaveToGallery = allowSaveToGallery,
        allowShare = allowShare,
        allowPullToDismiss = allowPullToDismiss,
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
        allowSaveToGallery: Boolean = false,
        allowShare: Boolean = false,
        allowPullToDismiss: Boolean = true,
    ): Dialog {
        val safeItems = items.ifEmpty { emptyList() }
        val startIndex = initialIndex.coerceIn(0, (safeItems.size - 1).coerceAtLeast(0))
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar)
        val binding = DialogImagePreviewBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var saving = false
        var sharing = false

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
        val baseCaptionBottomMargin = (binding.dialogPreviewCaptionText.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin ?: 0

        fun applySafePadding(left: Int, top: Int, right: Int, bottom: Int) {
            binding.dialogPreviewTopBar.updatePadding(
                left = baseLeftPad + left,
                top = baseTopPad + top,
                right = baseRightPad + right,
                bottom = baseBottomPad,
            )
            (binding.dialogPreviewCaptionText.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = baseCaptionBottomMargin + bottom
                binding.dialogPreviewCaptionText.layoutParams = lp
            }
        }

        val hostInsets = findActivity(context)?.window?.decorView?.let { decor ->
            ViewCompat.getRootWindowInsets(decor)
                ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        }
        if (hostInsets != null) {
            applySafePadding(hostInsets.left, hostInsets.top, hostInsets.right, hostInsets.bottom)
        } else {
            applySafePadding(0, fallbackStatusBarHeight(context), 0, 0)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            applySafePadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        binding.dialogPreviewTitleText.text = title
        val showIndex = safeItems.size > 1
        binding.dialogPreviewIndexText.isVisible = showIndex
        if (showIndex) {
            binding.dialogPreviewIndexText.text = "${startIndex + 1} / ${safeItems.size}"
        }
        binding.dialogPreviewShareButton.isVisible = allowShare && safeItems.isNotEmpty()
        binding.dialogPreviewSaveButton.isVisible = allowSaveToGallery && safeItems.isNotEmpty()

        fun renderCaption(position: Int) {
            val caption = safeItems.getOrNull(position)?.caption?.trim().orEmpty()
            binding.dialogPreviewCaptionText.isVisible = caption.isNotEmpty()
            binding.dialogPreviewCaptionText.text = caption
        }
        renderCaption(startIndex)

        val density = context.resources.displayMetrics.density
        val dismissOffsetPx = 110f * density
        val dismissVelocityPx = 600f * density
        val pullFadeRangePx = 280f * density
        val rootBackground = ColorDrawable(Color.argb(242, 0, 0, 0))
        binding.dialogImagePreviewRoot.background = rootBackground

        fun applyPullProgress(offsetY: Float) {
            binding.dialogPreviewPager.animate().cancel()
            binding.dialogPreviewTopBar.animate().cancel()
            binding.dialogPreviewCaptionText.animate().cancel()
            val clamped = offsetY.coerceAtLeast(0f)
            val progress = (clamped / pullFadeRangePx).coerceIn(0f, 1f)
            binding.dialogPreviewPager.translationY = clamped
            val scale = 1f - progress * 0.14f
            binding.dialogPreviewPager.scaleX = scale
            binding.dialogPreviewPager.scaleY = scale
            rootBackground.alpha = ((1f - progress * 0.65f) * 242f).toInt().coerceIn(0, 255)
            val chromeAlpha = (1f - progress * 1.4f).coerceIn(0f, 1f)
            binding.dialogPreviewTopBar.alpha = chromeAlpha
            binding.dialogPreviewCaptionText.alpha = (1f - progress).coerceIn(0f, 1f)
        }

        fun resetPullAnimated() {
            binding.dialogPreviewPager.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .start()
            binding.dialogPreviewTopBar.animate().alpha(1f).setDuration(200L).start()
            binding.dialogPreviewCaptionText.animate().alpha(1f).setDuration(200L).start()
            rootBackground.alpha = 242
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
            allowPullToDismiss = allowPullToDismiss,
            onSingleTap = { if (dialog.isShowing) dialog.dismiss() },
            onPullChanged = { offsetY -> applyPullProgress(offsetY) },
            onPullEnded = { offsetY, velocityY ->
                if (offsetY > dismissOffsetPx || velocityY > dismissVelocityPx) {
                    if (dialog.isShowing) dialog.dismiss()
                } else {
                    resetPullAnimated()
                }
            },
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
                renderCaption(position)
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

        fun currentLoadedSource(): (() -> Bitmap?)? {
            val pos = binding.dialogPreviewPager.currentItem
            val holder = activeHolders.firstOrNull { it.bindingAdapterPosition == pos } ?: return null
            if (!holder.isLoaded) return null
            val drawable = holder.imageView.drawable ?: return null
            return PmImageExportHelper.captureSource(drawable)
        }

        val appContext = context.applicationContext
        val hostActivity = findActivity(context)
        fun showWarning(resId: Int) {
            if (hostActivity != null) PmMessage.warning(hostActivity, resId, dialog = dialog)
            else PmMessage.warning(resId)
        }
        fun showSuccess(resId: Int) {
            if (hostActivity != null) PmMessage.success(hostActivity, resId, dialog = dialog)
            else PmMessage.success(resId)
        }
        fun showError(resId: Int) {
            if (hostActivity != null) PmMessage.error(hostActivity, resId, dialog = dialog)
            else PmMessage.error(resId)
        }

        binding.dialogPreviewSaveButton.setOnClickListener {
            if (saving || sharing) return@setOnClickListener
            val source = currentLoadedSource()
            if (source == null) {
                showWarning(R.string.pm_image_preview_not_ready)
                return@setOnClickListener
            }
            saving = true
            binding.dialogPreviewSaveButton.isEnabled = false
            scope.launch {
                val ok = try {
                    runInterruptible(Dispatchers.IO) {
                        val bitmap = source() ?: return@runInterruptible false
                        try {
                            PmImageExportHelper.saveBitmapToGallery(appContext, bitmap)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                } finally {
                    saving = false
                    binding.dialogPreviewSaveButton.isEnabled = true
                }
                if (dialog.isShowing) {
                    if (ok) showSuccess(R.string.pm_image_preview_saved)
                    else showError(R.string.pm_image_preview_save_failed)
                }
            }
        }

        binding.dialogPreviewShareButton.setOnClickListener {
            if (sharing || saving) return@setOnClickListener
            val source = currentLoadedSource()
            if (source == null) {
                showWarning(R.string.pm_image_preview_not_ready)
                return@setOnClickListener
            }
            sharing = true
            binding.dialogPreviewShareButton.isEnabled = false
            scope.launch {
                var pending: PmImageExportHelper.ShareImage? = null
                var handedOff = false
                try {
                    runInterruptible(Dispatchers.IO) {
                        val bitmap = source() ?: error("无法读取图片")
                        try {
                            pending = PmImageExportHelper.buildShareImageIntent(appContext, bitmap)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    if (!dialog.isShowing) return@launch
                    val result = checkNotNull(pending)
                    context.startActivity(Intent.createChooser(result.intent, context.getString(R.string.pm_image_preview_share)))
                    handedOff = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (dialog.isShowing) showError(R.string.pm_image_preview_share_failed)
                } finally {
                    if (!handedOff) withContext(NonCancellable + Dispatchers.IO) { pending?.discard() }
                    sharing = false
                    binding.dialogPreviewShareButton.isEnabled = true
                }
            }
        }

        binding.dialogPreviewCloseButton.setOnClickListener {
            if (dialog.isShowing) dialog.dismiss()
        }
        binding.dialogImagePreviewRoot.setOnClickListener {
            if (dialog.isShowing) dialog.dismiss()
        }
        dialog.setOnDismissListener {
            binding.dialogPreviewPager.animate().cancel()
            binding.dialogPreviewTopBar.animate().cancel()
            binding.dialogPreviewCaptionText.animate().cancel()
            scope.cancel()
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
        private val allowPullToDismiss: Boolean,
        private val onSingleTap: () -> Unit,
        private val onPullChanged: (Float) -> Unit,
        private val onPullEnded: (Float, Float) -> Unit,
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
                this.onSingleTap = this@PreviewPagerAdapter.onSingleTap
                this.allowPullToDismiss = this@PreviewPagerAdapter.allowPullToDismiss
                this.onPullChanged = this@PreviewPagerAdapter.onPullChanged
                this.onPullEnded = this@PreviewPagerAdapter.onPullEnded
            }
            val progressSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 28f, ctx.resources.displayMetrics,
            ).toInt()
            val progress = PmLoadingAnimationView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(progressSize, progressSize, Gravity.CENTER)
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
        private val progress: PmLoadingAnimationView,
    ) : RecyclerView.ViewHolder(container) {
        var isLoaded: Boolean = false
            private set
        private var bindGeneration = 0

        fun bind(
            item: PreviewImageItem,
            imageLoader: ImageLoader,
            placeholderRes: Int?,
            errorRes: Int?,
            fallbackRes: Int?,
            maxSizePx: Int?,
            disableDiskCache: Boolean,
        ) {
            val generation = ++bindGeneration
            isLoaded = false
            imageView.dispose()
            imageView.setImageDrawable(null)
            imageView.resetZoom()
            progress.isVisible = true
            imageView.load(item.data, imageLoader) {
                crossfade(true)
                if (maxSizePx != null && maxSizePx > 0) size(maxSizePx)
                if (disableDiskCache) disableSharedImageCache()
                if (placeholderRes != null) placeholder(placeholderRes)
                if (errorRes != null) error(errorRes)
                if (fallbackRes != null) fallback(fallbackRes)
                listener(
                    onSuccess = { _, _ ->
                        if (bindGeneration == generation) {
                            isLoaded = true
                            progress.isVisible = false
                        }
                    },
                    onError = { _, _ ->
                        if (bindGeneration == generation) {
                            isLoaded = false
                            progress.isVisible = false
                        }
                    },
                    onCancel = {
                        if (bindGeneration == generation) {
                            isLoaded = false
                            progress.isVisible = false
                        }
                    },
                )
            }
        }

        fun recycle() {
            bindGeneration++
            isLoaded = false
            imageView.dispose()
            imageView.setImageDrawable(null)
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
