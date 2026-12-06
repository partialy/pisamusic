package cn.partialy.pm.ui.local.cloud

import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.PlaylistBatchActionCoordinator
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchDirectActionStyle
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionConfig
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.ui.widget.batchselection.PmBatchThirdActionMode
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import kotlinx.coroutines.launch

internal class LocalCloudBatchController(
    private val activity: FragmentActivity,
    private val scope: LifecycleCoroutineScope,
    private val binding: LayoutPmBatchSelectionBinding,
    coverLoader: LocalCoverLoader,
    private val musicController: MusicController,
    private val playlistCollectionManager: PlaylistCollectionManager,
    private val onBack: () -> Unit,
    private val onConfirmUploadLocal: (PersonalCloudPlatform, List<LocalLibraryTrack>) -> Unit,
    private val onConfirmDeleteCloud: suspend (PersonalCloudPlatform, List<PersonalCloudTrack>) -> Unit,
) {
    enum class Mode {
        CLOUD_MANAGE,
        UPLOAD_PICK_LOCAL,
    }

    private var mode = Mode.CLOUD_MANAGE
    private var platform = PersonalCloudPlatform.KG
    private var cloudTracks: List<PersonalCloudTrack> = emptyList()
    private var localTracks: List<LocalLibraryTrack> = emptyList()
    private var filteredKeys: List<String> = emptyList()
    private val selectedKeys = linkedSetOf<String>()
    private var busy = false
    private var confirmDialog: android.app.Dialog? = null
    private val baseBottomPadding = binding.bottomActionSurface.paddingBottom

    private val batchController = PmBatchSelectionController(
        binding = binding,
        config = PmBatchSelectionConfig(
            title = "",
            searchHint = activity.getString(R.string.personal_cloud_batch_search_hint),
            thirdActionMode = PmBatchThirdActionMode.OperationsMenu,
        ),
    )

    private val adapter = PmBatchSongAdapter(localCoverLoader = coverLoader) { item ->
        if (busy) return@PmBatchSongAdapter
        if (!selectedKeys.remove(item.stableKey)) {
            selectedKeys.add(item.stableKey)
        }
        renderListAndActions()
    }

    init {
        batchController.setBackListener {
            hideKeyboard()
            onBack()
        }
        binding.batchRecyclerView.apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = this@LocalCloudBatchController.adapter
            itemAnimator = null
        }
        batchController.bindSearch(scope, debounceMs = 80L) {
            renderListAndActions()
        }
        batchController.setBottomActionListeners(
            onSelectAll = {
                if (busy) return@setBottomActionListeners
                selectedKeys.addAll(filteredKeys)
                renderListAndActions()
            },
            onInvert = {
                if (busy) return@setBottomActionListeners
                filteredKeys.forEach { key ->
                    if (!selectedKeys.remove(key)) selectedKeys.add(key)
                }
                renderListAndActions()
            },
            onThirdAction = { handleThirdAction() },
        )
    }

    fun applyInsets(topPx: Int, bottomPx: Int) {
        binding.statusBarSpacer.updateLayoutParams { height = topPx }
        binding.bottomActionSurface.updatePadding(bottom = baseBottomPadding + bottomPx)
    }

    fun openCloudManage(
        platform: PersonalCloudPlatform,
        tracks: List<PersonalCloudTrack>,
        initialStableKey: String? = null,
    ) {
        this.mode = Mode.CLOUD_MANAGE
        this.platform = platform
        this.cloudTracks = tracks
        this.localTracks = emptyList()
        this.selectedKeys.clear()
        if (!initialStableKey.isNullOrBlank() && tracks.any { it.stableKey == initialStableKey }) {
            this.selectedKeys.add(initialStableKey)
        }
        batchController.setSearchTextSilently("")
        batchController.applyConfig(
            PmBatchSelectionConfig(
                title = activity.getString(R.string.personal_cloud_batch_manage_title, platform.name),
                searchHint = activity.getString(R.string.personal_cloud_batch_search_hint),
                thirdActionMode = PmBatchThirdActionMode.OperationsMenu,
            ),
        )
        renderListAndActions()
    }

    fun openPickLocalForUpload(platform: PersonalCloudPlatform, tracks: List<LocalLibraryTrack>) {
        this.mode = Mode.UPLOAD_PICK_LOCAL
        this.platform = platform
        this.localTracks = tracks
        this.cloudTracks = emptyList()
        this.selectedKeys.clear()
        batchController.setSearchTextSilently("")
        batchController.applyConfig(
            PmBatchSelectionConfig(
                title = activity.getString(R.string.personal_cloud_upload_pick_title, platform.name),
                searchHint = activity.getString(R.string.pm_batch_local_edit_search_hint),
                thirdActionMode = PmBatchThirdActionMode.DirectAction(
                    iconRes = R.drawable.ic_cloud_upload_24,
                    baseLabel = activity.getString(R.string.personal_cloud_upload_action),
                    countLabelFormatRes = R.string.personal_cloud_upload_action_count,
                    style = PmBatchDirectActionStyle.PRIMARY,
                ),
            ),
        )
        renderListAndActions()
    }

    fun applyAppearanceFromPrefs() {
        binding.batchRecyclerView.applyAppearanceFromPrefs()
    }

    fun hideKeyboard() {
        activity.getSystemService<InputMethodManager>()
            ?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchInput.clearFocus()
    }

    fun dispose() {
        confirmDialog?.dismiss()
        confirmDialog = null
        batchController.dispose()
        binding.batchRecyclerView.adapter = null
    }

    private fun renderListAndActions() {
        val kw = batchController.currentQuery().trim()
        val items: List<PmBatchSongItem> = when (mode) {
            Mode.CLOUD_MANAGE -> {
                val filtered = if (kw.isEmpty()) cloudTracks else cloudTracks.filter {
                    it.song.name.contains(kw, ignoreCase = true) ||
                        it.song.artist.contains(kw, ignoreCase = true)
                }
                filtered.map { t ->
                    PmBatchSongItem(
                        stableKey = t.stableKey,
                        title = t.song.name,
                        artist = t.song.artist,
                        sourceType = t.song.type,
                        sourcePlayable = t.song.playable,
                        localGrade = t.audioGrade,
                        hasLyrics = false,
                        coverModel = t.song.coverUrl.takeIf { it.isNotBlank() },
                        selected = t.stableKey in selectedKeys,
                        enabled = !busy,
                        personalCloud = true,
                    )
                }
            }
            Mode.UPLOAD_PICK_LOCAL -> {
                val filtered = if (kw.isEmpty()) localTracks else localTracks.filter {
                    it.song.name.contains(kw, ignoreCase = true) ||
                        it.song.artist.contains(kw, ignoreCase = true)
                }
                filtered.map { t ->
                    PmBatchSongItem(
                        stableKey = t.song.id,
                        title = t.song.name,
                        artist = t.song.artist,
                        sourceType = t.song.type,
                        sourcePlayable = t.song.playable,
                        localGrade = LocalAudioGrade.fromStorage(t.audioGrade),
                        hasLyrics = t.hasLyrics == 1,
                        localCoverReference = t.reference,
                        selected = t.song.id in selectedKeys,
                        enabled = !busy,
                    )
                }
            }
        }
        filteredKeys = items.map { it.stableKey }
        adapter.submitList(items)

        val totalCount = if (mode == Mode.CLOUD_MANAGE) cloudTracks.size else localTracks.size
        batchController.renderSelection(
            selectedCount = selectedKeys.size,
            totalSelectable = totalCount,
            unitText = activity.getString(R.string.pm_batch_unit_song),
            hasVisibleSelectable = items.isNotEmpty(),
            busy = busy,
        )
        batchController.renderEmpty(
            visible = items.isEmpty(),
            kind = if (totalCount == 0) PmStateKind.LIST_EMPTY else PmStateKind.SEARCH_EMPTY,
            message = activity.getString(
                if (totalCount == 0) R.string.local_music_empty else R.string.local_music_no_matches,
            ),
        )
    }

    private fun handleThirdAction() {
        if (busy || selectedKeys.isEmpty()) return
        if (mode == Mode.UPLOAD_PICK_LOCAL) {
            val picked = localTracks.filter { it.song.id in selectedKeys }
            if (picked.isEmpty()) return
            onConfirmUploadLocal(platform, picked)
            return
        }
        batchController.showOperationsMenu(
            listOf(
                PmAnchoredMenuItem(
                    title = activity.getString(R.string.pm_batch_action_add_playlist),
                    iconRes = R.drawable.ic_add_to_playlist_24,
                ) { addSelectedToPlaylist() },
                PmAnchoredMenuItem(
                    title = activity.getString(R.string.delete),
                    iconRes = R.drawable.ic_delete_24,
                    danger = true,
                ) { confirmDeleteSelected() },
            ),
        )
    }

    private fun addSelectedToPlaylist() {
        val picked = cloudTracks.filter { it.stableKey in selectedKeys }
        if (picked.isEmpty()) return
        val songs = picked.map { it.song }
        val keyMap = picked.associate { playlistSongKey(it.song) to it.stableKey }
        busy = true
        renderListAndActions()
        PlaylistBatchActionCoordinator.addSelected(
            activity = activity,
            songs = songs,
            controller = musicController,
            manager = playlistCollectionManager,
            onHandled = { handled ->
                handled.mapNotNullTo(mutableSetOf()) { keyMap[it] }.let(selectedKeys::removeAll)
                renderListAndActions()
            },
            onFinished = {
                busy = false
                renderListAndActions()
            },
        )
    }

    private fun confirmDeleteSelected() {
        val picked = cloudTracks.filter { it.stableKey in selectedKeys }
        if (picked.isEmpty()) return
        confirmDialog?.dismiss()
        confirmDialog = PmMinimalDialog.Builder(activity)
            .setTitle(activity.getString(R.string.personal_cloud_delete_title))
            .setMessage(activity.getString(R.string.personal_cloud_delete_batch_msg, platform.name, picked.size))
            .setCancelButton(activity.getString(R.string.cancel))
            .setConfirmButton(
                activity.getString(R.string.delete),
                ContextCompat.getColor(activity, R.color.pm_dialog_danger),
            ) {
                busy = true
                renderListAndActions()
                scope.launch {
                    try {
                        onConfirmDeleteCloud(platform, picked)
                    } finally {
                        busy = false
                        if (!activity.isDestroyed) {
                            renderListAndActions()
                        }
                    }
                }
            }
            .show()
    }
}
