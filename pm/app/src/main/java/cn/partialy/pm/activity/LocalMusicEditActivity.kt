package cn.partialy.pm.activity

import cn.partialy.pm.librarysort.BatchSongDrag
import cn.partialy.pm.librarysort.LibrarySortController
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.librarysort.LibrarySort
import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.local.viewModels.LocalMusicLibrary
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.PlaylistBatchActionCoordinator
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalMusicMediaRow
import cn.partialy.pm.utils.LocalMusicMediaStore
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class LocalMusicEditActivity : BaseActivity() {

    @Inject lateinit var localSongStore: LocalSongStore
    @Inject lateinit var mediaMatchScheduler: cn.partialy.pm.localmedia.LocalMediaMatchScheduler
    @Inject lateinit var mediaMatchTasks: cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
    @Inject lateinit var downloadTasks: cn.partialy.pm.download.task.DownloadTaskRepository
    @Inject lateinit var deleteDownloads: DeleteDownloadTasksUseCase
    @Inject lateinit var localLibrary: LocalMusicLibrarySource
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var manualLyricMatches: LocalLyricMatchRepository

    private lateinit var binding: LayoutPmBatchSelectionBinding
    private lateinit var batchController: PmBatchSelectionController
    private lateinit var coverLoader: LocalCoverLoader
    private val sorting by lazy { LibrarySortController(this) }
    private lateinit var drag: BatchSongDrag
    private lateinit var adapter: PmBatchSongAdapter

    private val selectedIds = linkedSetOf<String>()
    private var allRows: List<LocalMusicMediaRow> = emptyList()
    private var downloadTaskIds: Map<String, Set<String>> = emptyMap()
    private var filteredRows: List<LocalMusicMediaRow> = emptyList()
    private var matchedLyricKeys: Set<String> = emptySet()
    private var hasLoadedRows = false
    private var busy = false
    private var pendingInitialSongId: String? = null
    private var pendingScrollRecordId: String? = null
    private var pendingScrollOffset = 0
    private var pendingDeleteHadFailure = false
    private var rowsLoadJob: Job? = null

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val messageRes = if (result.resultCode == RESULT_OK && !pendingDeleteHadFailure) {
            R.string.local_music_delete_file_done
        } else if (result.resultCode == RESULT_OK) {
            R.string.local_music_delete_file_failed
        } else {
            R.string.local_music_delete_cancelled
        }
        when (messageRes) {
            R.string.local_music_delete_file_done -> PmMessage.success(this, messageRes)
            R.string.local_music_delete_file_failed -> PmMessage.error(this, messageRes)
            else -> PmMessage.info(this, messageRes)
        }
        pendingDeleteHadFailure = false
        busy = false
        loadRows()
        setResult(RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutPmBatchSelectionBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        batchController = PmBatchSelectionController(
            binding = binding,
            config = PmBatchSelectionConfig(
                title = getString(R.string.local_music_edit_title),
                searchHint = getString(R.string.pm_batch_local_edit_search_hint),
                thirdActionMode = PmBatchThirdActionMode.OperationsMenu,
            ),
        )
        batchController.attachSystemBars(this)
        batchController.setBackListener { finish() }

        selectedIds.addAll(savedInstanceState?.getStringArrayList(SAVED_SELECTION).orEmpty())
        pendingInitialSongId = if (savedInstanceState == null) intent.getStringExtra(EXTRA_INITIAL_SONG_ID)
            else savedInstanceState.getString(SAVED_INITIAL_SONG)
        pendingScrollRecordId = savedInstanceState?.getString(SAVED_SCROLL_RECORD)
        pendingScrollOffset = savedInstanceState?.getInt(SAVED_SCROLL_OFFSET) ?: 0
        batchController.setSearchTextSilently(savedInstanceState?.getString(SAVED_QUERY).orEmpty())

        coverLoader = LocalCoverLoader(applicationContext, lifecycleScope)
        adapter = PmBatchSongAdapter(localCoverLoader = coverLoader) { item ->
            if (busy) return@PmBatchSongAdapter
            if (!selectedIds.remove(item.stableKey)) {
                selectedIds.add(item.stableKey)
            }
            renderListAndActions()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@LocalMusicEditActivity)
            adapter = this@LocalMusicEditActivity.adapter
        }

        drag = BatchSongDrag(this, binding, adapter, sorting, { allRows.map { it.recordId } }, { renderListAndActions() })
        batchController.bindSearch(scope = lifecycleScope, debounceMs = 120L) {
            applySearchFilter()
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                if (busy) return@setBottomActionListeners
                selectedIds.addAll(filteredRows.map { it.recordId })
                renderListAndActions()
            },
            onInvert = {
                if (busy) return@setBottomActionListeners
                filteredRows.forEach { row ->
                    if (!selectedIds.remove(row.recordId)) selectedIds.add(row.recordId)
                }
                renderListAndActions()
            },
            onThirdAction = { showOperationsMenu() },
        )

        renderListAndActions()
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                val scope = SortScope.library(intent.getStringExtra(EXTRA_GROUP_KEY))
                combine(sorting.store.observe(scope), localLibrary.completedChanges) { state, _ -> state }
                    .collect { state -> loadRows(state) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                manualLyricMatches.versions.collect {
                    val keys = manualLyricMatches.matchedKeys()
                    matchedLyricKeys = keys
                    if (hasLoadedRows) renderListAndActions()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batchController.onResume()
    }

    override fun onDestroy() {
        drag.release()
        rowsLoadJob?.cancel()
        coverLoader.clear()
        batchController.dispose()
        super.onDestroy()
    }

    private fun showOperationsMenu() {
        if (busy || selectedIds.isEmpty()) return
        batchController.showOperationsMenu(
            buildList {
                add(PmAnchoredMenuItem(
                    title = getString(R.string.pm_batch_action_add_playlist),
                    iconRes = R.drawable.ic_add_to_playlist_24,
                    onClick = { addSelectedToPlaylist() },
                ))
                if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH && !runtimeConfigManager.isLocalMode()) add(PmAnchoredMenuItem(
                    title = "批量词图",
                    iconRes = R.drawable.ic_lyric_setting,
                    onClick = { openSelectedMediaMatch() },
                ))
                add(PmAnchoredMenuItem(
                    title = getString(R.string.delete),
                    iconRes = R.drawable.ic_delete_24,
                    danger = true,
                    onClick = { confirmDelete() },
                ))
            },
        )
    }

    private fun openSelectedMediaMatch() {
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH || busy || selectedIds.isEmpty()) return
        val ids = selectedIds.toSet()
        lifecycleScope.launch {
            try {
                val tracks = withContext(Dispatchers.IO) { localLibrary.queryTracksByIds(ids).values.toList() }
                cn.partialy.pm.ui.localmedia.LocalMediaMatchOptionsSheet.open(
                    this@LocalMusicEditActivity, mediaMatchScheduler, mediaMatchTasks, "selection", "已选歌曲", tracks)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMusicEditActivity, R.string.local_music_library_failed)
            }
        }
    }

    private fun addSelectedToPlaylist() {
        if (busy) return
        val selectedRows = allRows.filter { it.recordId in selectedIds }
        if (selectedRows.isEmpty()) return
        val songs = selectedRows.map { it.toSongInfo() }
        val keyToRecordId = selectedRows.associate { row ->
            playlistSongKey(row.toSongInfo()) to row.recordId
        }
        busy = true
        renderListAndActions()
        PlaylistBatchActionCoordinator.addSelected(
            activity = this,
            songs = songs,
            controller = musicController,
            manager = playlistCollectionManager,
            onHandled = { handledKeys ->
                handledKeys.mapNotNullTo(mutableSetOf()) { keyToRecordId[it] }
                    .let { selectedIds.removeAll(it) }
                if (!isDestroyed) renderListAndActions()
            },
            onFinished = {
                busy = false
                if (!isDestroyed) renderListAndActions()
            },
        )
    }

    private fun loadRows(state: LibrarySort? = sorting.current) {
        if (state == null) return
        rowsLoadJob?.cancel()
        rowsLoadJob = lifecycleScope.launch(Dispatchers.IO) {
            val groupKey = intent.getStringExtra(EXTRA_GROUP_KEY)
            val originals = localSongStore.queryRows(refreshTags = false).associateBy { it.recordId }
            val imported = if (groupKey == null) localSongStore.queryTrackList() else localSongStore.queryLibrary()
            val snapshot = localLibrary.merge(imported, localLibrary.readDownloads())
            val tracks = if (groupKey == null) snapshot.tracks else {
                val library = LocalMusicLibrary.from(snapshot.tracks)
                (library.artists + library.albums + library.folders).firstOrNull { it.key == groupKey }
                    ?.tracks.orEmpty()
            }
            val rows = tracks.map { track ->
                originals[track.recordId]?.copy(audioGrade = track.audioGrade, hasLyrics = track.hasLyrics)
                    ?: localLibrary.toDownloadRow(track)
            }
            val sorted = state.order(rows, { it.recordId }, { it.title.ifBlank { it.displayName } }, { it.artist })
            val matched = manualLyricMatches.matchedKeys()
            withContext(Dispatchers.Main) {
                sorting.current = state
                allRows = sorted
                downloadTaskIds = snapshot.taskIds
                matchedLyricKeys = matched
                hasLoadedRows = true
                selectedIds.retainAll(rows.mapTo(hashSetOf()) { it.recordId })
                // 播放 ID 可能是 content URI 或文件路径，不能直接作为索引主键。
                pendingInitialSongId?.let { initialId ->
                    rows.firstOrNull { row ->
                        LocalSongStore.resolvePlaybackId(row.contentUri, row.filePath, row.recordId) == initialId
                    }?.let { row ->
                        selectedIds.add(row.recordId)
                        pendingScrollRecordId = row.recordId
                        pendingScrollOffset = 0
                    }
                    pendingInitialSongId = null
                }
                applySearchFilter()
            }
        }
    }

    private fun applySearchFilter() {
        val keyword = batchController.currentQuery().trim()
        filteredRows = if (keyword.isBlank()) {
            allRows
        } else {
            allRows.filter { row ->
                row.title.contains(keyword, ignoreCase = true) ||
                    row.artist.contains(keyword, ignoreCase = true) ||
                    row.displayName.contains(keyword, ignoreCase = true)
            }
        }
        renderListAndActions(scrollToPending = true)
    }

    private fun renderListAndActions(scrollToPending: Boolean = false) {
        val items = filteredRows.map { row ->
            val playId = LocalSongStore.resolvePlaybackId(row.contentUri, row.filePath, row.recordId)
            val mediaKey = LocalMediaIndexDbStore.mediaKey(SongType.LOCAL, playId)
            PmBatchSongItem(
                stableKey = row.recordId,
                title = row.title.ifBlank {
                    row.displayName.ifBlank { getString(R.string.unknown_media_title) }
                },
                artist = row.artist.ifBlank { getString(R.string.local_music_scan_unknown_artist) },
                sourceType = SongType.LOCAL,
                linkedLocalSource = row.sourceTag.source,
                localGrade = LocalAudioGrade.fromStorage(row.audioGrade),
                hasLyrics = row.hasLyrics == 1 || mediaKey in matchedLyricKeys,
                localCoverReference = playId,
                selected = row.recordId in selectedIds,
                enabled = !busy,
            )
        }
        drag.submit(items, ready = !busy && hasLoadedRows && filteredRows.size == allRows.size) {
            if (scrollToPending) {
                pendingScrollRecordId?.takeIf { hasLoadedRows }?.let { recordId ->
                    val index = filteredRows.indexOfFirst { it.recordId == recordId }
                    if (index >= 0) {
                        (binding.batchRecyclerView.layoutManager as? LinearLayoutManager)
                            ?.scrollToPositionWithOffset(index, pendingScrollOffset)
                    }
                    pendingScrollRecordId = null
                }
            }
        }

        val hasKeyword = batchController.currentQuery().isNotBlank()
        batchController.renderEmpty(
            visible = hasLoadedRows && filteredRows.isEmpty(),
            kind = if (hasKeyword) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY,
            message = getString(
                if (hasKeyword) R.string.pm_batch_search_empty else R.string.pm_batch_local_edit_empty,
            ),
        )
        batchController.renderSelection(
            selectedCount = selectedIds.size,
            totalSelectable = allRows.size,
            unitText = getString(R.string.pm_batch_unit_song),
            hasVisibleSelectable = filteredRows.isNotEmpty(),
            busy = busy,
        )
    }

    private fun LocalMusicMediaRow.toSongInfo(): SongInfo {
        val playId = LocalSongStore.resolvePlaybackId(contentUri, filePath, recordId)
        return SongInfo(
            id = playId,
            type = SongType.LOCAL,
            name = title.ifBlank { displayName.ifBlank { File(playId).nameWithoutExtension } },
            artist = artist,
            album = album,
            coverUrl = "",
            duration = duration?.div(1000)?.toInt(),
            durationMs = duration,
        )
    }

    private fun confirmDelete() {
        val n = selectedIds.size
        if (n == 0 || busy) return
        val dialogView = layoutInflater.inflate(R.layout.dialog_local_music_delete_confirm, null, false)
        val deleteFileCheckBox = dialogView.findViewById<MaterialCheckBox>(R.id.deleteOriginalFileCheckBox)
        dialogView.findViewById<TextView>(R.id.deleteConfirmMessage).text =
            getString(R.string.confirm_delete_local, n)
        PmSlotDialog.Builder(this)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.cache_confirm_title)
            }
            .setContentView(dialogView)
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(
                text = getString(R.string.dialog_ok),
                textColor = ContextCompat.getColor(this, R.color.red),
            ) {
                deleteSelected(deleteOriginalFiles = deleteFileCheckBox.isChecked)
            }
            .show()
    }

    private fun deleteSelected(deleteOriginalFiles: Boolean) {
        val ids = selectedIds.toSet()
        if (ids.isEmpty()) return
        val rows = allRows.filter { it.recordId in ids }
        val managed = downloadTaskIds.filterKeys { it in ids }
        val unmanaged = rows.filter { it.recordId !in managed }

        busy = true
        renderListAndActions()
        lifecycleScope.launch {
            try {
                val managedResult = if (managed.isEmpty()) null else {
                    deleteDownloads.execute(managed.values.flatten().toSet(), deleteOriginalFiles)
                }
                val removedManaged = managed.filterValues { tasks -> tasks.none { downloadTasks.find(it) != null } }.keys
                val managedFailed = managedResult != null && (managedResult.failedCount > 0 ||
                    managedResult.sharedFileCount > 0 || removedManaged.size != managed.size)
                val removed = if (deleteOriginalFiles) removedManaged else removedManaged + unmanaged.map { it.recordId }
                if (removed.isNotEmpty()) {
                    withContext(Dispatchers.IO) { localSongStore.markDeleted(removed) }
                    selectedIds.removeAll(removed)
                    setResult(RESULT_OK)
                }
                if (deleteOriginalFiles && unmanaged.isNotEmpty()) {
                    deleteUnmanagedOriginalRows(unmanaged, managedFailed)
                } else {
                    finishDelete(deleteOriginalFiles, managedFailed)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                finishDelete(deleteOriginalFiles, failed = true)
            }
        }
    }

    private suspend fun deleteUnmanagedOriginalRows(rows: List<LocalMusicMediaRow>, managedFailed: Boolean) {
        withContext(Dispatchers.IO) {
            // Download-owned files must go through the download deletion journal, not
            // the generic MediaStore system deletion request.
            val managedKeys = downloadTasks.tasks.value.flatMap { task ->
                listOfNotNull(task.finalReference, task.workPath) + task.sidecarPaths +
                    task.finalSidecars.map { it.reference }
            }.flatMap { cn.partialy.pm.download.storage.DownloadReferenceLeases.keys(applicationContext, it) }.toSet()
            val pendingKeys = downloadTasks.uncommittedDownloadArtifacts().mapNotNull { it.ref?.reference }
                .flatMap { cn.partialy.pm.download.storage.DownloadReferenceLeases.keys(applicationContext, it) }.toSet()
            val allowed = rows.filter { row ->
                val refs = listOfNotNull(
                    row.mediaId?.let { LocalMusicMediaStore.contentUri(it).toString() },
                    row.contentUri.takeIf { it.isNotBlank() },
                    row.filePath.takeIf { it.isNotBlank() },
                )
                refs.isNotEmpty() && refs.none { ref ->
                    val keys = cn.partialy.pm.download.storage.DownloadReferenceLeases.keys(applicationContext, ref)
                    keys.any { it in managedKeys || it in pendingKeys } ||
                        cn.partialy.pm.download.task.UriRepairJournal.hasUnresolved(applicationContext, ref)
                }
            }
            val blocked = rows.size - allowed.size
            val mediaUris = allowed.mapNotNull { it.mediaId?.let(LocalMusicMediaStore::contentUri) }
            val allowedIds = allowed.map { it.recordId }.toSet()
            localSongStore.markDeleted(allowedIds)
            val result = deleteOriginalRows(allowed, deleteMediaImmediately = Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            withContext(Dispatchers.Main) {
                if (blocked > 0) PmMessage.warning(this@LocalMusicEditActivity, R.string.local_music_download_managed)
                if (allowedIds.isNotEmpty()) {
                    selectedIds.removeAll(allowedIds)
                    setResult(RESULT_OK)
                }
                pendingDeleteHadFailure = managedFailed || result.failedCount > 0 || blocked > 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mediaUris.isNotEmpty()) {
                    requestDeleteMediaRows(mediaUris)
                    return@withContext
                }
                result.pendingSender?.let { sender ->
                    deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    return@withContext
                }
                finishDelete(deleteOriginalFiles = true, failed = pendingDeleteHadFailure)
            }
        }
    }

    private fun finishDelete(deleteOriginalFiles: Boolean, failed: Boolean) {
        pendingDeleteHadFailure = false
        busy = false
        if (failed) {
            PmMessage.warning(this, R.string.local_music_delete_file_failed)
        } else {
            val message = if (deleteOriginalFiles) R.string.local_music_delete_file_done else R.string.local_music_delete_reference_done
            PmMessage.success(this, message)
        }
        loadRows()
    }

    private fun requestDeleteMediaRows(mediaUris: List<Uri>) {
        try {
            val pi = MediaStore.createDeleteRequest(contentResolver, mediaUris)
            deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } catch (_: Exception) {
            finishDelete(deleteOriginalFiles = true, failed = true)
        }
    }

    private fun deleteOriginalRows(
        rows: List<LocalMusicMediaRow>,
        deleteMediaImmediately: Boolean,
    ): OriginalDeleteResult {
        var failedCount = 0
        var pendingSender: IntentSender? = null
        rows.forEach { row ->
            if (row.mediaId != null) {
                if (deleteMediaImmediately) {
                    val uri = LocalMusicMediaStore.contentUri(row.mediaId)
                    val result = deleteByContentResolver(uri)
                    if (result.pendingSender != null) pendingSender = result.pendingSender
                    if (!result.success) failedCount++
                }
                return@forEach
            }
            if (row.contentUri.isBlank()) return@forEach
            if (!deleteDocumentUri(Uri.parse(row.contentUri))) {
                failedCount++
            }
        }
        return OriginalDeleteResult(failedCount, pendingSender)
    }

    private fun deleteByContentResolver(uri: Uri): SingleDeleteResult {
        return try {
            SingleDeleteResult(success = contentResolver.delete(uri, null, null) > 0)
        } catch (e: RecoverableSecurityException) {
            SingleDeleteResult(success = false, pendingSender = e.userAction.actionIntent.intentSender)
        } catch (_: Exception) {
            SingleDeleteResult(success = false)
        }
    }

    private fun deleteDocumentUri(uri: Uri): Boolean =
        try {
            DocumentsContract.deleteDocument(contentResolver, uri)
        } catch (_: Exception) {
            false
        }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(SAVED_SELECTION, ArrayList(selectedIds))
        outState.putString(SAVED_QUERY, batchController.currentQuery())
        outState.putString(SAVED_INITIAL_SONG, pendingInitialSongId)
        val layoutManager = binding.batchRecyclerView.layoutManager as? LinearLayoutManager
        val firstPosition = layoutManager?.findFirstVisibleItemPosition() ?: -1
        val firstRow = filteredRows.getOrNull(firstPosition)
        outState.putString(SAVED_SCROLL_RECORD, firstRow?.recordId ?: pendingScrollRecordId)
        outState.putInt(
            SAVED_SCROLL_OFFSET,
            if (firstRow != null) layoutManager?.findViewByPosition(firstPosition)?.top ?: 0 else pendingScrollOffset,
        )
        super.onSaveInstanceState(outState)
    }

    companion object {
        const val EXTRA_INITIAL_SONG_ID = "initial_local_song_id"
        const val EXTRA_GROUP_KEY = "local_music_group_key"
        private const val SAVED_SELECTION = "selected_local_record_ids"
        private const val SAVED_QUERY = "local_edit_query"
        private const val SAVED_INITIAL_SONG = "initial_local_song_id_pending"
        private const val SAVED_SCROLL_RECORD = "local_edit_scroll_record"
        private const val SAVED_SCROLL_OFFSET = "local_edit_scroll_offset"
    }

    private data class OriginalDeleteResult(
        val failedCount: Int,
        val pendingSender: IntentSender?,
    )

    private data class SingleDeleteResult(
        val success: Boolean,
        val pendingSender: IntentSender? = null,
    )
}
