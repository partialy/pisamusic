package cn.partialy.pm.ui.player.controller

import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.ui.player.queue.QueuePanelController
import com.google.android.material.bottomsheet.BottomSheetBehavior

/** Keeps the original embedded sheet host/animation, delegates contents to the common panel. */
internal class PlayerQueueSheetController(
    private val activity: ComponentActivity,
    private val binding: ActivityPlayerBinding,
    private val musicController: MusicController,
    private val loveManager: LoveManager,
    private val listenTogetherManager: ListenTogetherManager,
) {
    private lateinit var behavior: BottomSheetBehavior<FrameLayout>
    private lateinit var panel: QueuePanelController

    fun setup() {
        val sheet = binding.standardBottomSheet
        val screenHeight = activity.resources.displayMetrics.heightPixels
        val height = (screenHeight * .7f).toInt()
        (sheet.layoutParams as CoordinatorLayout.LayoutParams).height = height
        behavior = BottomSheetBehavior.from(sheet).apply {
            maxHeight = height
            isFitToContents = true
            isHideable = true
            state = BottomSheetBehavior.STATE_HIDDEN
            peekHeight = (screenHeight * .4f).toInt()
        }
        panel = QueuePanelController(activity, binding.playlistBottomSheet, musicController, listenTogetherManager, loveManager,
            close = { behavior.state = BottomSheetBehavior.STATE_HIDDEN },
            onDragging = { behavior.isDraggable = !it })
        panel.setup()
        binding.dimOverlay.setOnClickListener { behavior.state = BottomSheetBehavior.STATE_HIDDEN }
        binding.playlistBottomSheet.root.setOnClickListener { }
        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                    panel.hidden()
                    binding.dimOverlay.animate().alpha(0f).setDuration(200)
                        .withEndAction { binding.dimOverlay.visibility = View.GONE }
                } else if (binding.dimOverlay.visibility == View.GONE) {
                    binding.dimOverlay.alpha = 0f
                    binding.dimOverlay.visibility = View.VISIBLE
                    binding.dimOverlay.animate().alpha(1f).setDuration(200)
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                if (slideOffset >= 0) {
                    binding.dimOverlay.visibility = View.VISIBLE
                    binding.dimOverlay.alpha = slideOffset
                } else binding.dimOverlay.visibility = View.GONE
            }
        })
    }

    fun open() {
        if (!::panel.isInitialized) return
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        panel.open()
    }

    fun refreshQueue() { if (::panel.isInitialized) panel.refresh() }
    fun setCurrentPlayingSong(song: SongInfo?) { if (::panel.isInitialized) panel.setCurrent(song) }

    fun handleBackPressed(): Boolean {
        if (!::behavior.isInitialized || behavior.state == BottomSheetBehavior.STATE_HIDDEN) return false
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
        return true
    }

    fun release() { if (::panel.isInitialized) panel.dispose() }
}
