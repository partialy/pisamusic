package cn.partialy.pm.ui.player.queue

import android.app.Dialog
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.setViewTreeLifecycleOwner
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetQueueHistoryDetailBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueHistorySummary
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.controller.PlayerQueueAdapter
import cn.partialy.pm.ui.widget.PmStateKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object QueueHistoryDetailSheet {
    private const val PAGE_SIZE = 100

    fun show(
        activity: ComponentActivity,
        music: MusicController,
        item: QueueHistorySummary,
        canRestore: () -> Boolean,
        restore: (Dialog) -> Unit,
    ): Dialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetQueueHistoryDetailBinding.inflate(dialog.layoutInflater)
        binding.root.setViewTreeLifecycleOwner(activity)
        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        binding.historyTitle.text = item.origin.title ?: activity.getString(R.string.queue_history_title_default)
        binding.historySummary.text = activity.getString(R.string.queue_history_count_time, item.songCount,
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(item.updatedAt)))
        binding.historyPosition.text = activity.getString(R.string.queue_history_last_song,
            item.currentSongName.orEmpty(), formatQueuePosition(item.positionMs))
        val adapter = PlayerQueueAdapter(emptyList(), item.currentSongKey, {}, {}, readOnly = true)
        val layoutManager = LinearLayoutManager(activity)
        binding.historySongs.layoutManager = layoutManager
        binding.historySongs.adapter = adapter
        val songs = mutableListOf<SongInfo>()
        var offset = 0
        var pageJob: Job? = null
        var closed = false
        fun loadPage() {
            if (closed || pageJob?.isActive == true || offset >= item.songCount) return
            pageJob = activity.lifecycleScope.launch {
                val loading = PmMessage.loading(activity, dialog = dialog)
                try {
                    val page = music.getQueueHistoryPage(item.id, offset, PAGE_SIZE)
                    if (closed) return@launch
                    offset += PAGE_SIZE
                    songs.addAll(page)
                    adapter.updateSongs(songs.toList())
                    binding.historyEmpty.isVisible = songs.isEmpty()
                    binding.historySongs.isVisible = songs.isNotEmpty()
                    if (songs.isEmpty()) binding.historyEmpty.setText(R.string.queue_history_empty)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (!closed) {
                        if (songs.isEmpty()) {
                            binding.historyEmpty.stateKind = PmStateKind.ERROR
                            binding.historyEmpty.setText(R.string.queue_history_failed)
                            binding.historyEmpty.isVisible = true
                        } else PmMessage.warning(activity, R.string.queue_history_failed, dialog = dialog)
                    }
                } finally {
                    loading.dismiss()
                }
            }
        }
        binding.historySongs.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && layoutManager.findLastVisibleItemPosition() >= adapter.itemCount - 8) loadPage()
            }
        })
        val button = PmBottomSheet.createActionButton(activity, activity.getString(R.string.queue_history_restore),
            PmBottomSheet.ButtonStyle.PRIMARY, enabled = canRestore()) {
            if (canRestore()) restore(dialog)
            else PmMessage.warning(activity, R.string.queue_history_room_blocked, dialog = dialog)
        }
        binding.historyActions.addView(button, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (44 * activity.resources.displayMetrics.density).toInt()))
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, fixedHeightFraction = .72f)
            PmMessage.register(dialog)
            loadPage()
        }
        dialog.setOnDismissListener { closed = true; pageJob?.cancel(); binding.historySongs.adapter = null }
        dialog.show()
        return dialog
    }
}
