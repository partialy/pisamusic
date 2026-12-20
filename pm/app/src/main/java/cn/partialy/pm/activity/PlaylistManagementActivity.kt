package cn.partialy.pm.activity

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.dialog.PlaylistDeleteConfirmation
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.mine.PlaylistManagementState
import cn.partialy.pm.ui.mine.PlaylistManagementViewModel
import cn.partialy.pm.ui.mine.PlaylistSourceFilterPopup
import cn.partialy.pm.ui.mine.ThirdPartySourceFilter
import cn.partialy.pm.ui.mine.managementKey
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.batchselection.PmBatchDirectActionStyle
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.SongCoverUrl
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PlaylistManagementActivity : BaseActivity() {
    private val model: PlaylistManagementViewModel by viewModels()
    private lateinit var binding: LayoutPmBatchSelectionBinding
    private lateinit var batchController: PmBatchSelectionController
    private lateinit var adapter: PmBatchPlaylistAdapter
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var deleteDialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutPmBatchSelectionBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        batchController = PmBatchSelectionController(
            binding = binding,
            config = PmBatchSelectionConfig(
                title = getString(R.string.playlist_management_title),
                searchHint = getString(R.string.third_party_import_search_hint),
                showSourceFilter = true,
                thirdActionMode = PmBatchThirdActionMode.DirectAction(
                    iconRes = R.drawable.ic_delete_24,
                    baseLabel = getString(R.string.pm_batch_action_delete),
                    countLabelFormatRes = R.string.pm_batch_action_delete_count,
                    style = PmBatchDirectActionStyle.DANGER,
                ),
            ),
        )
        batchController.attachSystemBars(this)
        batchController.setBackListener { finish() }
        onBackPressedDispatcher.addCallback(this) { finish() }

        batchController.setSearchTextSilently(model.state.value.query)
        batchController.bindSearch(scope = lifecycleScope, debounceMs = 0L) { query ->
            model.setQuery(query)
        }
        batchController.setSourceFilterListener {
            if (!model.state.value.deleting) showSources()
        }

        adapter = PmBatchPlaylistAdapter { item ->
            val target = model.state.value.filtered.firstOrNull { it.managementKey() == item.stableKey }
                ?: return@PmBatchPlaylistAdapter
            model.toggle(target)
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@PlaylistManagementActivity)
            adapter = this@PlaylistManagementActivity.adapter
            itemAnimator = null
        }

        batchController.setBottomActionListeners(
            onSelectAll = { model.selectAll() },
            onInvert = { model.invert() },
            onThirdAction = {
                if (model.state.value.deleting || deleteDialog?.isShowing == true) return@setBottomActionListeners
                val generation = AccountSessionStore.libraryGeneration
                val targets = model.selectedPlaylists()
                if (targets.isEmpty()) return@setBottomActionListeners
                deleteDialog = PlaylistDeleteConfirmation.showBatch(this, targets) {
                    model.delete(targets, generation)
                }
            },
        )

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.state.collect(::render) }
        }
    }

    override fun onResume() {
        super.onResume()
        batchController.onResume()
    }

    override fun onDestroy() {
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        deleteDialog?.dismiss()
        batchController.dispose()
        super.onDestroy()
    }

    private fun render(state: PlaylistManagementState) {
        val fallbackCover = MinePlaylistCoverResolver.fallbackCoverRes
        val rowEnabled = !state.deleting && !state.filtering
        val items = state.filtered.map { playlist ->
            val source = playlist.type.toCanonicalSource()
            val key = playlist.managementKey()
            val countText = getString(R.string.mine_playlist_track_count, playlist.count.coerceAtLeast(0))
            val intro = playlist.intro.trim()
            PmBatchPlaylistItem(
                stableKey = key,
                title = playlist.name,
                metaText = if (intro.isNotEmpty()) "$countText · $intro" else countText,
                sourceType = if (source == "kg") SongType.KG else SongType.WY,
                coverUrl = SongCoverUrl.getRemoteCover(source, playlist.cover, SongCoverUrl.SIZE_MEDIUM),
                fallbackCoverRes = fallbackCover,
                selected = key in state.selected,
                enabled = rowEnabled,
            )
        }

        adapter.submitList(items) {
            state.initialTarget?.let { key ->
                // ListAdapter 的旧提交可能被后续状态取代，只在目标实际出现在当前列表时消费。
                val index = adapter.currentList.indexOfFirst { it.stableKey == key }
                if (index >= 0 && model.state.value.initialTarget == key) {
                    (binding.batchRecyclerView.layoutManager as LinearLayoutManager)
                        .scrollToPositionWithOffset(index, 0)
                    model.consumeInitialTarget()
                }
            }
        }

        batchController.renderSourceFilter(
            label = getString(PlaylistSourceFilterPopup.labelRes(state.source)),
            filtered = state.source != ThirdPartySourceFilter.ALL,
            enabled = !state.deleting,
        )
        batchController.setSearchEnabled(!state.deleting)

        val isFiltering = state.query.isNotBlank() || state.source != ThirdPartySourceFilter.ALL
        batchController.renderEmpty(
            visible = state.loaded && items.isEmpty(),
            kind = if (isFiltering) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY,
            message = getString(
                if (isFiltering) R.string.third_party_import_empty_search else R.string.playlist_management_empty,
            ),
        )
        batchController.renderSelection(
            selectedCount = state.selected.size,
            totalSelectable = state.playlists.size,
            unitText = getString(R.string.pm_batch_unit_playlist),
            hasVisibleSelectable = items.isNotEmpty(),
            busy = state.deleting,
            canBatchSelect = !state.filtering,
        )

        state.deleteResult?.let { (deleted, failed) ->
            model.consumeDeleteResult()
            val message = getString(R.string.playlist_management_delete_result, deleted, failed)
            if (failed > 0) PmMessage.warning(this, message) else PmMessage.success(this, message)
        }
    }

    private fun showSources() {
        val state = model.state.value
        val counts = ThirdPartySourceFilter.values().associateWith { filter ->
            state.playlists.count { filter.sourceKey == null || it.type.toCanonicalSource() == filter.sourceKey }
        }
        sourcePopup = PlaylistSourceFilterPopup.show(
            anchor = binding.sourceFilterPill,
            arrowView = binding.sourceFilterArrow,
            selected = state.source,
            counts = counts,
            onSelected = model::setSource,
        )
    }

    companion object {
        fun start(context: Context, initialSource: String? = null, initialId: String? = null) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, PlaylistManagementActivity::class.java).apply {
                    putExtra("initialSource", initialSource)
                    putExtra("initialId", initialId)
                },
            )
        }
    }
}
