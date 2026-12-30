package cn.partialy.pm.ui.download

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentDownloadTaskPageBinding
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.widget.PmStateKind
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 下载管理子页列表与宿主 [DownloadManagementFragment] 之间的契约。
 */
internal interface DownloadTaskPageHost {
    val musicController: MusicController
    val listBottomPaddingFlow: StateFlow<Int>
    fun dismissAnchoredMenus()
    fun onDownloadTaskClick(anchor: View, id: String)
    fun onDownloadTaskTrailingClick(anchor: View, id: String)
}

class DownloadTaskPageFragment : Fragment(R.layout.fragment_download_task_page) {
    private val model: DownloadManagementViewModel by viewModels({ requireParentFragment() })
    private var binding: FragmentDownloadTaskPageBinding? = null
    private var taskAdapter: DownloadTaskAdapter? = null
    private val page get() = requireArguments().getInt("page")

    private data class PageRows(
        val tasks: List<DownloadTask>,
        val selected: Set<String>,
        val editing: Boolean,
        val active: Boolean,
        val loading: Boolean,
        val query: String,
    )

    private val scrollDismissListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (dy <= 0 || page != 1 || !isResumed) return
            val last = (recyclerView.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
            model.loadMore(last)
        }

        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                (parentFragment as? DownloadTaskPageHost)?.dismissAnchoredMenus()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val views = FragmentDownloadTaskPageBinding.bind(view)
        binding = views
        val host = requireParentFragment() as DownloadTaskPageHost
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

        var submitted: List<DownloadTask>? = null
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.listBottomPaddingFlow.collect { bottomPadding ->
                        views.taskRecyclerView.updatePadding(bottom = bottomPadding)
                    }
                }
                launch {
                    combine(
                        model.state.map { state ->
                            PageRows(
                                state.displayedTasks(page),
                                state.selections[page],
                                state.editing && state.page == page,
                                state.page == page,
                                state.loadingPage(page),
                                state.query.takeIf { page == 1 }.orEmpty(),
                            )
                        }.distinctUntilChanged(),
                        host.musicController.currentSong,
                        host.musicController.isPlaying,
                    ) { state, song, playing -> Triple(state, song, playing) }
                        .collect { (state, song, playing) ->
                            if (submitted !== state.tasks) {
                                submitted = state.tasks
                                adapter.submitTasks(state.tasks)
                            }
                            adapter.renderState(
                                editing = state.editing,
                                selected = state.selected,
                                currentLocalPath = song?.takeIf { it.type == SongType.LOCAL }?.id,
                                playing = playing,
                            )
                            adapter.setPageActive(isResumed && state.active)
                            views.pageLoading.isVisible = state.loading && state.tasks.isEmpty()
                            views.emptyView.isVisible = !state.loading && state.tasks.isEmpty()
                            val isSearchEmpty = state.query.isNotBlank()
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
