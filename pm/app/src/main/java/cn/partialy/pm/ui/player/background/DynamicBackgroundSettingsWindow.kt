package cn.partialy.pm.ui.player.background

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import cn.partialy.pm.databinding.BottomSheetDynamicBackgroundSettingsBinding
import cn.partialy.pm.ui.insets.PmImeAnimationController
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeSubscription
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/** 与歌词样式 Sheet 一致：固定标题/预览，先保留底部操作区，余量交给设置列表。 */
internal class DynamicBackgroundSettingsWindow(
    private val activity: ComponentActivity,
    private val dialog: BottomSheetDialog,
    private val binding: BottomSheetDynamicBackgroundSettingsBinding,
    private val preview: PlayerBackgroundController,
    private val onDismiss: (() -> Unit)? = null,
) : DefaultLifecycleObserver {
    private var disposed = false
    private var hostVisible = false
    private var previewRunning = false
    private var imeVisible = false
    private var navigationBottom = 0
    private var sheet: FrameLayout? = null
    private val baseBottomPadding = binding.root.paddingBottom
    private var imeHandle: PmImeBindingHandle? = null
    private var imeSubscription: PmImeSubscription? = null
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateSize() }

    fun show() {
        activity.lifecycle.addObserver(this)
        dialog.setOnShowListener {
            sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.let {
                it.layoutParams = it.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
                BottomSheetBehavior.from(it).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
            hostVisible = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            binding.root.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            val handle = PmImeAnimationController.bind(
                root = binding.root,
                windowMode = PmImeWindowMode.OBSERVE_ONLY,
                paddingMode = PmImePaddingMode.NONE,
                strategy = PmImeAnimationStrategy.NONE,
            )
            imeHandle = handle
            imeSubscription = handle.addStateListener { state ->
                navigationBottom = state.navBottomPx
                imeVisible = state.imeVisible
                updateSize()
            }
            updateSize()
        }
        dialog.setOnDismissListener {
            dispose()
            onDismiss?.invoke()
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    override fun onStart(owner: LifecycleOwner) { hostVisible = true; updateSize() }
    override fun onStop(owner: LifecycleOwner) { hostVisible = false; setPreviewRunning(false) }
    override fun onDestroy(owner: LifecycleOwner) { dialog.dismiss(); dispose() }

    private fun updateSize() {
        val root = binding.root
        if (disposed || !dialog.isShowing || root.width == 0) return
        val decor = dialog.window?.decorView ?: return
        val frame = Rect()
        decor.getWindowVisibleDisplayFrame(frame)
        val screenHeight = decor.rootView.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        val available = minOf((screenHeight * .8f).roundToInt(), frame.height()).coerceAtLeast(1)
        val safeBottom = baseBottomPadding + (navigationBottom - (sheet?.paddingBottom ?: 0)).coerceAtLeast(0)
        if (root.paddingBottom != safeBottom) {
            root.updatePadding(bottom = safeBottom)
        }
        val density = activity.resources.displayMetrics.density
        val header = binding.backgroundSettingsHeader.height.takeIf { it > 0 } ?: (76 * density).roundToInt()
        val footer = binding.backgroundSettingsFooter.height.takeIf { it > 0 } ?: (68 * density).roundToInt()
        val fixed = root.paddingTop + root.paddingBottom + header + footer +
            (sheet?.paddingTop ?: 0) + (sheet?.paddingBottom ?: 0)
        val previewHeight = (96 * density).roundToInt()
        val showPreview = !imeVisible && available - fixed >= previewHeight + (64 * density).roundToInt()
        binding.backgroundPreview.visibility = if (showPreview) View.VISIBLE else View.GONE
        sheet?.let {
            val behavior = BottomSheetBehavior.from(it)
            if (behavior.maxHeight != available) {
                behavior.maxHeight = available
                it.requestLayout()
            }
        }
        setPreviewRunning(hostVisible && showPreview)
    }

    private fun setPreviewRunning(running: Boolean) {
        if (previewRunning == running) return
        previewRunning = running
        if (running) preview.onStart() else preview.onStop()
    }

    private fun dispose() {
        if (disposed) return
        disposed = true
        activity.lifecycle.removeObserver(this)
        if (binding.root.viewTreeObserver.isAlive) binding.root.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        imeSubscription?.dispose()
        imeSubscription = null
        imeHandle?.dispose()
        imeHandle = null
        preview.release()
        sheet = null
    }
}
