package cn.partialy.pm.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMusicScanBinding
import cn.partialy.pm.databinding.DialogLocalMusicScanFilterBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.ScanTarget
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.State
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.utils.LocalSongScanCandidate
import cn.partialy.pm.utils.LocalMusicTreeAccess
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LocalMusicScanActivity : BaseActivity() {
    private lateinit var binding: ActivityLocalMusicScanBinding
    private lateinit var coverLoader: LocalCoverLoader
    private lateinit var adapter: PmBatchSongAdapter
    private val model: LocalMusicScanViewModel by viewModels()
    private val prefs by lazy { getSharedPreferences("local_music_scan", MODE_PRIVATE) }
    private val directTree by lazy { intent.getStringExtra(EXTRA_TREE)?.let(Uri::parse) }
    private val filterShort get() = prefs.getBoolean(PREF_FILTER_SHORT, true)
    private var visibleCandidates = emptyList<LocalSongScanCandidate>()
    private var shownCandidates: List<LocalSongScanCandidate>? = null
    private var baseImportBarPaddingBottom = 0

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.scan(ScanTarget(null, filterShort))
        else showPermissionChoice(settings = !shouldShowRequestPermissionRationale(audioPermission()))
    }
    private val settingsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasAudioPermission()) model.scan(ScanTarget(null, filterShort))
    }
    private val treeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            try {
                val tree = LocalMusicTreeAccess.persistRead(this, requireNotNull(result.data))
                model.scan(ScanTarget(tree, directTree == null && filterShort))
            } catch (_: Exception) {
                PmMessage.warning(this, R.string.local_music_tree_permission_failed)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityLocalMusicScanBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        baseImportBarPaddingBottom = binding.scanImportBar.paddingBottom
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.localMusicScanRoot.applySystemBarsInsets(protectIme = true) { insets ->
            binding.localMusicScanStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.scanImportBar.updatePadding(bottom = baseImportBarPaddingBottom + insets.bottom)
        }

        coverLoader = LocalCoverLoader(applicationContext, lifecycleScope)
        adapter = PmBatchSongAdapter(localCoverLoader = coverLoader) { item ->
            if (model.state.value !is State.Results) return@PmBatchSongAdapter
            if (item.stableKey in model.selectedKeys) {
                model.selectedKeys.remove(item.stableKey)
            } else {
                model.selectedKeys.add(item.stableKey)
            }
            submitVisibleCandidateItems()
            renderSelection()
        }
        binding.scanResultRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.scanResultRecyclerView.adapter = adapter
        binding.scanResultRecyclerView.itemAnimator = null

        binding.scanCloseButton.setOnClickListener { goBack(close = true) }
        onBackPressedDispatcher.addCallback(this) { goBack(close = false) }
        binding.startScanButton.setOnClickListener { startDefaultScan() }
        binding.customScanButton.setOnClickListener { openTreePicker() }
        binding.scanFilterButton.setOnClickListener { showFilterDialog() }
        binding.scanCancelButton.setOnClickListener { goBack(close = false) }
        binding.scanImportButton.setOnClickListener { model.import() }
        binding.scanRetryButton.setOnClickListener { retryScan() }
        binding.scanSelectAllButton.setOnClickListener { changeVisibleSelection(invert = false) }
        binding.scanInvertButton.setOnClickListener { changeVisibleSelection(invert = true) }
        binding.scanClearSearchButton.setOnClickListener { binding.scanSearchInput.text?.clear() }
        binding.scanSearchInput.setText(model.query)
        binding.scanClearSearchButton.isVisible = model.query.isNotEmpty()
        binding.scanSearchInput.doAfterTextChanged {
            val text = it?.toString().orEmpty()
            binding.scanClearSearchButton.isVisible = text.isNotEmpty()
            model.query = text
            shownCandidates?.let(::renderCandidates)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.state.collect(::render) }
        }
        if (model.state.value == State.Initial) {
            if (directTree != null && savedInstanceState == null) model.scan(ScanTarget(directTree, false))
            if (savedInstanceState?.getBoolean(KEY_INTERRUPTED) == true) {
                PmMessage.warning(this, R.string.local_music_scan_interrupted)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.scanResultRecyclerView.applyAppearanceFromPrefs()
    }

    override fun onDestroy() {
        coverLoader.clear()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_INTERRUPTED, model.state.value != State.Initial)
        super.onSaveInstanceState(outState)
    }

    private fun startDefaultScan() {
        if (directTree != null) {
            model.scan(ScanTarget(directTree, false))
            return
        }
        if (hasAudioPermission()) {
            model.scan(ScanTarget(null, filterShort))
        } else if (shouldShowRequestPermissionRationale(audioPermission())) {
            showPermissionChoice(settings = false)
        } else {
            permissionLauncher.launch(audioPermission())
        }
    }

    private fun showPermissionChoice(settings: Boolean) {
        PmMinimalDialog.Builder(this)
            .setTitle(getString(R.string.local_music_audio_permission_title))
            .setMessage(getString(if (settings) R.string.local_music_audio_permission_settings else R.string.local_music_audio_permission_rationale))
            .setCancelButton(getString(R.string.local_music_scan_custom)) { openTreePicker() }
            .setConfirmButton(getString(if (settings) R.string.local_music_go_settings else R.string.local_music_allow_audio)) {
                if (settings) {
                    settingsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                } else permissionLauncher.launch(audioPermission())
            }
            .show()
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission()) == PackageManager.PERMISSION_GRANTED

    private fun audioPermission(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun openTreePicker() {
        try {
            treeLauncher.launch(LocalMusicTreeAccess.picker())
        } catch (_: android.content.ActivityNotFoundException) {
            PmMessage.warning(this, R.string.local_music_tree_picker_missing)
        }
    }

    private fun retryScan() {
        when (val state = model.state.value) {
            is State.Failed -> {
                if (state.target.tree != null && state.reason == LocalMusicScanViewModel.ScanFailure.PERMISSION) openTreePicker()
                else if (state.target.tree == null && !hasAudioPermission()) startDefaultScan()
                else model.scan(state.target)
            }
            is State.Results -> model.scan(state.target)
            else -> Unit
        }
    }

    private fun goBack(close: Boolean) {
        if (model.state.value is State.Importing) return
        if (close || directTree != null || model.state.value == State.Initial) finish()
        else model.cancel()
    }

    private fun render(state: State) = with(binding) {
        val results = when (state) {
            is State.Results -> state
            is State.Importing -> state.results
            else -> null
        }
        val failure = state as? State.Failed
        scanInitialContent.isVisible = state == State.Initial
        scanLoadingContent.isVisible = state is State.Scanning
        scanResultContent.isVisible = results != null || failure != null
        scanImportBar.isVisible = results != null
        scanSelectionCounterText.isVisible = results != null
        scanSourceStrip.isVisible = results != null
        if (results != null) {
            scanResultSource.text = buildSourceStripText(results)
        }
        val hasAnyCandidate = results?.candidates?.any { !it.filteredOut } == true
        scanSearchField.isVisible = hasAnyCandidate
        scanSearchInput.isEnabled = state !is State.Importing
        scanClearSearchButton.isEnabled = state !is State.Importing
        scanResultRecyclerView.isEnabled = state !is State.Importing
        scanTitleText.setText(when {
            directTree != null -> R.string.local_music_import_songs
            results != null -> R.string.local_music_scan_result
            else -> R.string.local_music_scan_songs
        })
        scanCloseButton.isEnabled = state !is State.Importing

        if (state is State.Scanning) {
            if (scanSearchInput.text.isNotEmpty()) scanSearchInput.text.clear()
            scanLoadingTitle.setText(if (state.target.tree == null) R.string.local_music_scan_running else R.string.local_music_tree_scanning)
            scanProgressText.text = if (state.progress.folder == null) {
                getString(R.string.local_music_scan_found, state.progress.found)
            } else {
                getString(R.string.local_music_scan_found_in, state.progress.found, state.progress.folder)
            }
        }
        scanRadar.setScanning(state is State.Scanning)
        if (results != null && results.candidates !== shownCandidates) {
            shownCandidates = results.candidates
            renderCandidates(results.candidates)
        } else if (results != null) {
            submitVisibleCandidateItems()
        } else {
            shownCandidates = null
            visibleCandidates = emptyList()
            scanResultRecyclerView.isVisible = false
        }
        if (failure != null) {
            scanEmptyContainer.isVisible = true
            scanEmptyStateView.stateKind = PmStateKind.ERROR
            scanEmptyStateView.setText(when (failure.reason) {
                LocalMusicScanViewModel.ScanFailure.PERMISSION ->
                    if (failure.target.tree == null) R.string.local_music_scan_permission_denied else R.string.local_music_tree_permission_failed
                LocalMusicScanViewModel.ScanFailure.LIMIT -> R.string.local_music_scan_limit
                LocalMusicScanViewModel.ScanFailure.READ -> R.string.local_music_tree_unavailable
            })
            scanRetryButton.isVisible = true
        }
        if (results != null) renderSelection()
        if (state is State.Results && state.importFailed) {
            PmMessage.error(this@LocalMusicScanActivity, R.string.local_music_scan_import_failed)
            model.acknowledgeImportError()
        }
        startScanButton.setText(if (directTree == null) R.string.local_music_scan_start else R.string.local_music_retry_scan)
        scanFilterButton.isVisible = directTree == null

        if (state is State.Imported && !isFinishing) {
            setResult(RESULT_OK, Intent().apply {
                putExtra(EXTRA_IMPORTED, state.summary.importedCount)
                putExtra(EXTRA_SKIPPED, state.summary.skippedCount)
                putExtra(EXTRA_UNAVAILABLE, state.summary.unavailableCount)
            })
            finish()
        }
    }

    private fun buildSourceStripText(results: State.Results): String {
        val visibleAll = results.candidates.filterNot { it.filteredOut }
        val importable = visibleAll.count { !it.isExisting }
        val folderPath = results.candidates.firstNotNullOfOrNull { it.folder?.path?.takeIf(String::isNotBlank) }
        val sourceSummary = if (results.target.tree != null && folderPath != null) {
            "$folderPath · 共 ${visibleAll.size} 首（可导入 $importable 首）"
        } else {
            getString(
                R.string.local_music_scan_source_summary,
                getString(if (results.target.tree == null) R.string.local_music_scan_source_media else R.string.local_music_scan_source_folder),
                getString(if (results.target.filterShort) R.string.local_music_scan_short_filtered else R.string.local_music_scan_short_kept),
            )
        }
        return sourceSummary
    }

    private fun renderCandidates(candidates: List<LocalSongScanCandidate>) = with(binding) {
        val keyword = model.query.trim()
        visibleCandidates = candidates.filter {
            !it.filteredOut && (keyword.isEmpty() || it.title.contains(keyword, true) ||
                it.artist.contains(keyword, true) || it.displayName.contains(keyword, true) ||
                it.folder?.name?.contains(keyword, true) == true)
        }
        submitVisibleCandidateItems()
        val empty = visibleCandidates.isEmpty()
        scanResultRecyclerView.isVisible = !empty
        scanEmptyContainer.isVisible = empty
        if (empty) {
            scanEmptyStateView.stateKind = if (keyword.isEmpty()) PmStateKind.LIST_EMPTY else PmStateKind.SEARCH_EMPTY
            scanEmptyStateView.setText(if (keyword.isEmpty()) R.string.local_music_scan_empty else R.string.local_music_scan_no_matches)
            scanRetryButton.isVisible = keyword.isEmpty()
        }
        renderSelection()
    }

    private fun submitVisibleCandidateItems() {
        val importing = model.state.value is State.Importing
        val existingLabel = getString(R.string.local_music_scan_existing)
        val unknownTitle = getString(R.string.unknown_media_title)
        val unknownArtist = getString(R.string.local_music_scan_unknown_artist)
        val items = visibleCandidates.map { candidate ->
            val extra = candidate.folder?.name?.takeIf { it.isNotBlank() }
                ?: candidate.duration?.let(::formatDuration)
            val coverRef = candidate.contentUri.ifBlank { candidate.filePath }
            PmBatchSongItem(
                stableKey = candidate.scanKey,
                title = candidate.title.ifBlank { candidate.displayName.ifBlank { unknownTitle } },
                artist = candidate.artist.ifBlank { unknownArtist },
                subtitleExtra = extra,
                sourceType = SongType.LOCAL,
                localGrade = LocalAudioGrade.fromStorage(candidate.audioGrade),
                hasLyrics = candidate.hasLyrics == 1,
                localCoverReference = coverRef,
                selected = candidate.scanKey in model.selectedKeys && !candidate.isExisting,
                enabled = !importing && !candidate.isExisting,
                trailingBadgeText = if (candidate.isExisting) existingLabel else null,
            )
        }
        adapter.submitList(items)
    }

    private fun changeVisibleSelection(invert: Boolean) {
        if (model.state.value !is State.Results) return
        val keys = visibleCandidates.filterNot { it.isExisting }.map { it.scanKey }
        val allSelected = keys.isNotEmpty() && keys.all { it in model.selectedKeys }
        keys.forEach { key ->
            if (allSelected && !invert || invert && key in model.selectedKeys) model.selectedKeys.remove(key)
            else model.selectedKeys.add(key)
        }
        submitVisibleCandidateItems()
        renderSelection()
    }

    private fun renderSelection(): Unit = with(binding) {
        val state = model.state.value
        val candidates = shownCandidates ?: return
        val totalImportable = candidates.count { !it.filteredOut && !it.isExisting }
        val count = model.selectedKeys.size
        val canSelect = state is State.Results && visibleCandidates.any { !it.isExisting }

        scanSelectionCounterText.text = getString(
            R.string.pm_batch_selected_count_format,
            count,
            totalImportable,
            getString(R.string.pm_batch_unit_song),
        )
        if (count > 0) {
            scanSelectionCounterText.setBackgroundResource(R.drawable.bg_pm_batch_counter_active)
            scanSelectionCounterText.setTextColor(ContextCompat.getColor(this@LocalMusicScanActivity, R.color.search_brand))
        } else {
            scanSelectionCounterText.background = null
            scanSelectionCounterText.setTextColor(ContextCompat.getColor(this@LocalMusicScanActivity, R.color.search_text_secondary))
        }

        scanSelectAllButton.isEnabled = canSelect
        scanSelectAllButton.alpha = if (canSelect) 1f else 0.38f
        scanInvertButton.isEnabled = canSelect
        scanInvertButton.alpha = if (canSelect) 1f else 0.38f

        val canImport = state is State.Results && count > 0
        scanImportButton.isEnabled = canImport
        scanImportButton.alpha = if (canImport) 1f else 0.38f
        scanImportButtonLabel.text = when {
            state is State.Importing -> getString(R.string.local_music_scan_importing)
            count > 0 -> getString(R.string.pm_batch_action_import_count, count)
            else -> getString(R.string.pm_batch_action_import)
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private fun showFilterDialog() {
        val dialog = DialogLocalMusicScanFilterBinding.inflate(layoutInflater)
        dialog.filterShortSwitch.isChecked = filterShort
        dialog.scanFilterRow.setOnClickListener { dialog.filterShortSwitch.toggle() }
        PmSlotDialog.Builder(this)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.local_music_scan_filter_settings)
            }
            .setContentView(dialog.root)
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.dialog_ok)) {
                prefs.edit().putBoolean(PREF_FILTER_SHORT, dialog.filterShortSwitch.isChecked).apply()
            }
            .show()
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    companion object {
        const val EXTRA_TREE = "cn.partialy.pm.extra.LOCAL_IMPORT_TREE"
        const val EXTRA_IMPORTED = "cn.partialy.pm.extra.LOCAL_IMPORTED"
        const val EXTRA_SKIPPED = "cn.partialy.pm.extra.LOCAL_SKIPPED"
        const val EXTRA_UNAVAILABLE = "cn.partialy.pm.extra.LOCAL_UNAVAILABLE"
        private const val PREF_FILTER_SHORT = "filter_short_songs"
        private const val KEY_INTERRUPTED = "scan_interrupted"
    }
}
