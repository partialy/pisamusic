package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.addCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.ThirdPartyCandidateSnapshot
import cn.partialy.pm.network.cookie.ThirdPartyPlaylistCandidate
import cn.partialy.pm.network.cookie.ThirdPartyPlaylistImportRepository
import cn.partialy.pm.network.cookie.ThirdPartyPullOutcome
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.mine.PlaylistSourceFilterPopup
import cn.partialy.pm.ui.mine.ThirdPartyPlaylistImportRules
import cn.partialy.pm.ui.mine.ThirdPartySourceFilter
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.batchselection.PmBatchDirectActionStyle
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchPlaylistItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.ui.widget.batchselection.PmBatchStatusStripState
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 三方账号歌单候选缓存浏览、筛选、反选与增量导入页。
 */
@AndroidEntryPoint
class ThirdPartyPlaylistImportActivity : BaseActivity() {

    @Inject
    lateinit var importRepository: ThirdPartyPlaylistImportRepository

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: LayoutPmBatchSelectionBinding
    private lateinit var batchController: PmBatchSelectionController
    private lateinit var adapter: PmBatchPlaylistAdapter

    private var candidateItems: List<ThirdPartyPlaylistCandidate> = emptyList()
    private var filteredItems: List<ThirdPartyPlaylistCandidate> = emptyList()
    private var importedKeys: Set<String> = emptySet()
    private val selectedKeys = linkedSetOf<String>()
    private var activeSourceFilter = ThirdPartySourceFilter.ALL

    private var pulling = false
    private var importing = false
    private var initialLoaded = false
    private var qqSessionKey: String? = null
    private var filterJob: Job? = null
    private var pullJob: Job? = null
    private var sourcePopup: PmAnchoredPopupHandle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutPmBatchSelectionBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        batchController = PmBatchSelectionController(
            binding = binding,
            config = PmBatchSelectionConfig(
                title = getString(R.string.third_party_import_title),
                searchHint = getString(R.string.third_party_import_search_hint),
                showHeaderRefresh = true,
                showSourceFilter = true,
                thirdActionMode = PmBatchThirdActionMode.DirectAction(
                    iconRes = R.drawable.ic_import_playlist_24,
                    baseLabel = getString(R.string.pm_batch_action_import),
                    countLabelFormatRes = R.string.pm_batch_action_import_count,
                    style = PmBatchDirectActionStyle.PRIMARY,
                ),
            ),
        )
        binding.headerActionButton.contentDescription = getString(R.string.third_party_import_refresh_cd)
        batchController.attachSystemBars(this)
        batchController.setBackListener { finish() }
        onBackPressedDispatcher.addCallback(this) { finish() }

        if (savedInstanceState != null) {
            savedInstanceState.getString(STATE_SOURCE_FILTER)?.let { name ->
                activeSourceFilter = runCatching { ThirdPartySourceFilter.valueOf(name) }
                    .getOrDefault(ThirdPartySourceFilter.ALL)
            }
            savedInstanceState.getStringArrayList(STATE_SELECTED_KEYS)?.let { restored ->
                selectedKeys.addAll(restored)
            }
        }
        batchController.setSearchTextSilently(savedInstanceState?.getString(STATE_QUERY).orEmpty())

        setupList()
        setupInteractions()
        render()

        observeCollectedPlaylists()
        loadInitialSnapshot()
        lifecycleScope.launch {
            importRepository.qqSessionChanges.drop(1).collect {
                applySnapshot(importRepository.readSnapshot())
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batchController.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SOURCE_FILTER, activeSourceFilter.name)
        outState.putString(STATE_QUERY, batchController.currentQuery())
        outState.putStringArrayList(STATE_SELECTED_KEYS, ArrayList(selectedKeys))
    }

    override fun onDestroy() {
        filterJob?.cancel()
        pullJob?.cancel()
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        batchController.dispose()
        super.onDestroy()
    }

    private fun setupList() {
        adapter = PmBatchPlaylistAdapter { item ->
            if (busy()) return@PmBatchPlaylistAdapter
            val key = item.stableKey
            if (key in importedKeys) return@PmBatchPlaylistAdapter
            if (!selectedKeys.add(key)) {
                selectedKeys.remove(key)
            }
            render()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@ThirdPartyPlaylistImportActivity)
            adapter = this@ThirdPartyPlaylistImportActivity.adapter
            itemAnimator = null
        }
    }

    private fun setupInteractions() {
        val triggerManualRefresh = {
            if (!busy()) {
                triggerRefresh(targetSources = importRepository.loggedInSources(), autoTriggered = false)
            }
        }
        batchController.setHeaderActionListener(triggerManualRefresh)
        batchController.setStatusStripClickListener(triggerManualRefresh)
        batchController.setSourceFilterListener {
            if (!busy()) showSourceFilterPopup()
        }
        batchController.bindSearch(scope = lifecycleScope, debounceMs = FILTER_DEBOUNCE_MS) {
            runFilter()
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                if (busy()) return@setBottomActionListeners
                val next = ThirdPartyPlaylistImportRules.selectAllImportable(
                    filtered = filteredItems,
                    importedKeys = importedKeys,
                    currentSelected = selectedKeys,
                )
                selectedKeys.clear()
                selectedKeys.addAll(next)
                render()
            },
            onInvert = {
                if (busy()) return@setBottomActionListeners
                val next = ThirdPartyPlaylistImportRules.invertImportable(
                    filtered = filteredItems,
                    importedKeys = importedKeys,
                    currentSelected = selectedKeys,
                )
                selectedKeys.clear()
                selectedKeys.addAll(next)
                render()
            },
            onThirdAction = { importSelectedCandidates() },
        )
    }

    private fun observeCollectedPlaylists() {
        lifecycleScope.launch {
            val initial = withContext(Dispatchers.IO) { playlistCollectionManager.getAllPlaylists() }
            applyCollectedKeys(ThirdPartyPlaylistImportRules.collectedKeySet(initial))
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                playlistCollectionManager.playlistsFlow.collect { playlists ->
                    applyCollectedKeys(ThirdPartyPlaylistImportRules.collectedKeySet(playlists))
                }
            }
        }
    }

    private fun applyCollectedKeys(nextImported: Set<String>) {
        importedKeys = nextImported
        val retained = ThirdPartyPlaylistImportRules.retainValidSelection(
            allCandidates = candidateItems,
            importedKeys = importedKeys,
            currentSelected = selectedKeys,
        )
        selectedKeys.clear()
        selectedKeys.addAll(retained)
        render()
    }

    private fun loadInitialSnapshot() {
        lifecycleScope.launch {
            val snapshot = importRepository.readSnapshot()
            initialLoaded = true
            applySnapshot(snapshot)
            val loggedIn = importRepository.loggedInSources()
            if (loggedIn.isEmpty()) return@launch
            if (!snapshot.hasAnyCache()) {
                triggerRefresh(targetSources = loggedIn, autoTriggered = true)
            } else {
                val missingSources = loggedIn.filter { !snapshot.hasCacheFor(it) }
                if (missingSources.isNotEmpty()) {
                    triggerRefresh(targetSources = missingSources, autoTriggered = true)
                }
            }
        }
    }

    private fun applySnapshot(snapshot: ThirdPartyCandidateSnapshot) {
        filterJob?.cancel()
        if (qqSessionKey != snapshot.qqSessionKey && qqSessionKey != null) {
            selectedKeys.removeAll { it.startsWith("qq:") }
        }
        qqSessionKey = snapshot.qqSessionKey
        candidateItems = snapshot.items
        val retained = ThirdPartyPlaylistImportRules.retainValidSelection(
            allCandidates = candidateItems,
            importedKeys = importedKeys,
            currentSelected = selectedKeys,
        )
        selectedKeys.clear()
        selectedKeys.addAll(retained)
        filteredItems = ThirdPartyPlaylistImportRules.filterCandidates(
            items = candidateItems,
            sourceFilter = activeSourceFilter,
            query = batchController.currentQuery(),
        )
        render()
    }

    private fun triggerRefresh(targetSources: List<String>, autoTriggered: Boolean) {
        if (pulling || importing) return
        if (targetSources.isEmpty()) {
            PmMessage.warning(this, R.string.third_party_import_empty_login)
            return
        }
        pullJob?.cancel()
        pulling = true
        render()
        pullJob = lifecycleScope.launch {
            try {
                when (val outcome = importRepository.pullCandidates(targetSources)) {
                    is ThirdPartyPullOutcome.NoLogin -> {
                        applySnapshot(outcome.snapshot)
                        if (!autoTriggered) {
                            PmMessage.warning(this@ThirdPartyPlaylistImportActivity, R.string.third_party_import_empty_login)
                        }
                    }
                    is ThirdPartyPullOutcome.Success -> {
                        applySnapshot(outcome.snapshot)
                        if (!autoTriggered) {
                            PmMessage.success(
                                this@ThirdPartyPlaylistImportActivity,
                                getString(R.string.third_party_import_refresh_done, outcome.snapshot.items.size),
                            )
                        }
                    }
                    is ThirdPartyPullOutcome.PartialFailure -> {
                        applySnapshot(outcome.snapshot)
                        PmMessage.warning(
                            this@ThirdPartyPlaylistImportActivity,
                            R.string.third_party_import_partial_failed,
                            durationMs = 3500L,
                        )
                    }
                    is ThirdPartyPullOutcome.AllFailed -> {
                        applySnapshot(outcome.snapshot)
                        PmMessage.warning(
                            this@ThirdPartyPlaylistImportActivity,
                            R.string.third_party_import_all_failed,
                            durationMs = 3500L,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                cn.partialy.pm.utils.GlobalExceptionHandler.recordHandledException(
                    methodName = "ThirdPartyPlaylistImportActivity.triggerRefresh",
                    throwable = err,
                )
                PmMessage.warning(this@ThirdPartyPlaylistImportActivity, R.string.third_party_import_all_failed)
            } finally {
                pulling = false
                if (!isDestroyed) render()
            }
        }
    }

    private fun importSelectedCandidates() {
        if (busy()) return
        val targets = ThirdPartyPlaylistImportRules.resolveSelectedCandidates(
            allCandidates = candidateItems,
            importedKeys = importedKeys,
            selectedKeys = selectedKeys,
        )
        if (targets.isEmpty()) return
        val expectedQqSession = qqSessionKey
        importing = true
        render()
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val playlists = targets.map { it.toCollectedPlaylist() }
                    if (targets.any { it.source == "qq" }) {
                        importRepository.withCurrentQqCandidates(expectedQqSession) {
                            playlistCollectionManager.addNetworkPlaylists(playlists)
                        }
                    } else {
                        playlistCollectionManager.addNetworkPlaylists(playlists)
                    }
                }
                targets.forEach { selectedKeys.remove(it.key()) }
                PmMessage.success(
                    this@ThirdPartyPlaylistImportActivity,
                    getString(R.string.drawer_import_all_done, result.added, result.skipped),
                    durationMs = 3500L,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                cn.partialy.pm.utils.GlobalExceptionHandler.recordHandledException(
                    methodName = "ThirdPartyPlaylistImportActivity.importSelectedCandidates",
                    throwable = err,
                )
                PmMessage.error(this@ThirdPartyPlaylistImportActivity, R.string.drawer_import_all_failed)
            } finally {
                importing = false
                if (!isDestroyed) render()
            }
        }
    }

    private fun runFilter() {
        filterJob?.cancel()
        val snapshot = candidateItems
        val sourceFilter = activeSourceFilter
        val query = batchController.currentQuery()
        filterJob = lifecycleScope.launch {
            filteredItems = withContext(Dispatchers.Default) {
                ThirdPartyPlaylistImportRules.filterCandidates(snapshot, sourceFilter, query)
            }
            render()
        }
    }

    private fun showSourceFilterPopup() {
        val counts = ThirdPartySourceFilter.values().associateWith { filter ->
            candidateItems.count { filter.sourceKey == null || it.source == filter.sourceKey }
        }
        sourcePopup = PlaylistSourceFilterPopup.show(
            anchor = binding.sourceFilterPill,
            arrowView = binding.sourceFilterArrow,
            selected = activeSourceFilter,
            counts = counts,
        ) { filter ->
            if (activeSourceFilter != filter) {
                activeSourceFilter = filter
                runFilter()
            }
        }
    }

    private fun render() {
        val isBusy = busy()
        val rows = ThirdPartyPlaylistImportRules.buildRows(
            filtered = filteredItems,
            importedKeys = importedKeys,
            selectedKeys = selectedKeys,
        )
        val fallbackCover = MinePlaylistCoverResolver.fallbackCoverRes
        val importedBadge = getString(R.string.third_party_import_badge_imported)
        val items = rows.map { row ->
            val candidate = row.candidate
            val songType = when (candidate.source.lowercase()) {
                MusicCookieManager.SOURCE_KG -> SongType.KG
                MusicCookieManager.SOURCE_WY -> SongType.WY
                "qq" -> SongType.QQ
                else -> null
            }
            val countText = getString(R.string.mine_playlist_track_count, candidate.songCount.coerceAtLeast(0))
            val intro = candidate.intro.trim()
            PmBatchPlaylistItem(
                stableKey = candidate.key(),
                title = candidate.name,
                metaText = if (intro.isNotEmpty()) "$countText · $intro" else countText,
                sourceType = songType,
                coverUrl = SongCoverUrl.getRemoteCover(candidate.source, candidate.cover, SongCoverUrl.SIZE_MEDIUM),
                fallbackCoverRes = fallbackCover,
                selected = row.selected,
                enabled = !row.imported && !isBusy,
                trailingBadgeText = if (row.imported) importedBadge else null,
            )
        }
        adapter.submitList(items)

        val totalImportable = candidateItems.count { it.key() !in importedKeys }
        val filteredImportable = filteredItems.count { it.key() !in importedKeys }
        val selectedCount = selectedKeys.size

        batchController.renderHeaderAction(enabled = !isBusy)
        batchController.setSearchEnabled(!isBusy)
        batchController.renderSourceFilter(
            label = getString(PlaylistSourceFilterPopup.labelRes(activeSourceFilter)),
            filtered = activeSourceFilter != ThirdPartySourceFilter.ALL,
            enabled = !isBusy,
        )

        val statusStripState = when {
            pulling -> PmBatchStatusStripState(
                text = getString(R.string.third_party_import_status_pulling),
                loading = true,
                clickable = false,
            )
            importing -> PmBatchStatusStripState(
                text = getString(R.string.third_party_import_status_importing),
                loading = true,
                clickable = false,
            )
            candidateItems.isNotEmpty() -> PmBatchStatusStripState(
                text = getString(R.string.third_party_import_status_cached, candidateItems.size, totalImportable),
                actionText = getString(R.string.refresh),
                iconRes = R.drawable.ic_detail_24,
                clickable = true,
            )
            else -> PmBatchStatusStripState(
                text = getString(R.string.third_party_import_status_empty),
                actionText = getString(R.string.refresh),
                iconRes = R.drawable.ic_detail_24,
                clickable = true,
            )
        }
        batchController.renderStatusStrip(statusStripState)

        val hasRows = items.isNotEmpty()
        val needsLogin = candidateItems.isEmpty() && !importRepository.hasAnyThirdPartyLogin()
        val filtering = batchController.currentQuery().isNotBlank() || activeSourceFilter != ThirdPartySourceFilter.ALL
        val emptyMessage = when {
            pulling -> getString(R.string.third_party_import_status_pulling)
            needsLogin -> getString(R.string.third_party_import_empty_login)
            filtering -> getString(R.string.third_party_import_empty_search)
            else -> getString(R.string.third_party_import_empty)
        }
        batchController.renderEmpty(
            visible = !hasRows && initialLoaded,
            kind = if (filtering) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY,
            message = emptyMessage,
            loading = !hasRows && pulling,
            showIllustration = !pulling && !needsLogin,
        )

        batchController.renderSelection(
            selectedCount = selectedCount,
            totalSelectable = totalImportable,
            unitText = getString(R.string.pm_batch_unit_playlist),
            hasVisibleSelectable = filteredImportable > 0,
            busy = isBusy,
        )
    }

    private fun busy(): Boolean = pulling || importing

    companion object {
        private const val FILTER_DEBOUNCE_MS = 150L
        private const val STATE_SOURCE_FILTER = "third_party_source_filter"
        private const val STATE_QUERY = "third_party_query"
        private const val STATE_SELECTED_KEYS = "third_party_selected_keys"

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, ThirdPartyPlaylistImportActivity::class.java),
            )
        }
    }
}
