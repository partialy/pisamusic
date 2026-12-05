package cn.partialy.pm.ui.download

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.DownloadManagementActivity
import cn.partialy.pm.databinding.FragmentDownloadTaskPageBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.widget.PmStateKind
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadTaskPageFragment : Fragment(R.layout.fragment_download_task_page) {
    private val model: DownloadManagementViewModel by activityViewModels()
    private var binding: FragmentDownloadTaskPageBinding? = null
    private var taskAdapter: DownloadTaskAdapter? = null
    private val page get() = requireArguments().getInt("page")

    private val scrollDismissListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                (activity as? DownloadManagementActivity)?.dismissAnchoredMenus()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val views = FragmentDownloadTaskPageBinding.bind(view)
        binding = views
        val host = requireActivity() as DownloadManagementActivity
        val adapter = DownloadTaskAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            onTaskClick = { anchor, task ->
                if (model.state.value.editing) model.toggle(task.id)
                else host.onDownloadTaskClick(anchor, task.id)
            },
            onTaskLongClick = { model.edit(true, it) },
            onTrailingClick = { anchor, task -> host.onDownloadTaskTrailingClick(anchor, task.id) },
            onToggleSelection = model::toggle,
        )
        taskAdapter = adapter
        views.taskRecyclerView.layoutManager = LinearLayoutManager(requireContext())
        views.taskRecyclerView.adapter = adapter
        views.taskRecyclerView.itemAnimator = null
        views.taskRecyclerView.addOnScrollListener(scrollDismissListener)
        views.taskRecyclerView.applyAppearanceFromPrefs()
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.listBottomPaddingFlow.collect { bottomPadding ->
                        views.taskRecyclerView.updatePadding(bottom = bottomPadding)
                    }
                }
                launch {
                    combine(
                        model.state,
                        host.musicController.currentSong,
                        host.musicController.isPlaying,
                    ) { state, song, playing -> Triple(state, song, playing) }
                        .collect { (state, song, playing) ->
                            val tasks = state.visibleTasks(page)
                            adapter.submitTasks(tasks)
                            adapter.renderState(
                                editing = state.editing && state.page == page,
                                selected = state.selections[page],
                                currentLocalPath = song?.takeIf { it.type == SongType.LOCAL }?.id,
                                playing = playing,
                            )
                            adapter.setPageActive(isResumed && state.page == page)
                            views.emptyView.isVisible = tasks.isEmpty()
                            val isSearchEmpty = page == 1 && state.query.isNotBlank()
                            views.emptyView.stateKind = if (isSearchEmpty) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
                            views.emptyView.setText(
                                when {
                                    isSearchEmpty -> R.string.download_ui_search_empty
                                    page == 0 -> R.string.download_management_empty_downloading
                                    else -> R.string.download_management_empty_completed
                                },
                            )
                        }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding?.taskRecyclerView?.applyAppearanceFromPrefs()
        taskAdapter?.setPageActive(model.state.value.page == page)
        // 从文件管理器或下载设置返回时刷新派生文件可用性，不改写历史主状态。
        taskAdapter?.invalidateFileStatusCache()
    }

    override fun onPause() {
        taskAdapter?.setPageActive(false)
        super.onPause()
    }

    override fun onDestroyView() {
        binding?.taskRecyclerView?.removeOnScrollListener(scrollDismissListener)
        taskAdapter?.setPageActive(false)
        binding?.taskRecyclerView?.adapter = null
        taskAdapter = null
        binding = null
        super.onDestroyView()
    }

    companion object {
        fun create(page: Int) = DownloadTaskPageFragment().apply {
            arguments = Bundle().apply { putInt("page", page) }
        }
    }
}
