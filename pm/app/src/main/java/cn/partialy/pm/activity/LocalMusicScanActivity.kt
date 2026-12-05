package cn.partialy.pm.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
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
import cn.partialy.pm.databinding.SheetLocalMusicScanFilterBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.LocalMusicScanRules
import cn.partialy.pm.ui.local.LocalScanResultFilter
import cn.partialy.pm.ui.local.LocalScanResultSummary
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.ScanTarget
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.State
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem
import cn.partialy.pm.utils.LocalMusicTreeAccess
import cn.partialy.pm.utils.LocalSongScanCandidate
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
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
    private var baseInitialPaddingBottom = 0
    private var baseLoadingPaddingBottom = 0
    private var baseImportBarPaddingBottom = 0
    private var navigationBarInsetBottom = 0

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

        baseInitialPaddingBottom = binding.scanInitialInner.paddingBottom
        baseLoadingPaddingBottom = binding.scanLoadingContent.paddingBottom
        baseImportBarPaddingBottom = binding.scanImportBar.paddingBottom

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.localMusicScanRoot.applySystemBarsInsets(protectIme = true) { insets ->
            navigationBarInsetBottom = insets.bottom
            binding.localMusicScanStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.scanInitialInner.updatePadding(bottom = baseInitialPaddingBottom + insets.bottom)
            binding.scanLoadingContent.updatePadding(bottom = baseLoadingPaddingBottom + insets.bottom)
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
        binding.scanRescanHeaderButton.setOnClickListener { retryScan() }
        binding.startScanButton.setOnClickListener { startDefaultScan() }
        binding.customScanButton.setOnClickListener { openTreePicker() }
        binding.scanFilterStatusChip.setOnClickListener { showFilterDialog() }
        binding.scanFilterButton.setOnClickListener { showFilterDialog() }
        binding.scanEmptyFilterButton.setOnClickListener { showFilterDialog() }
        binding.scanCancelButton.setOnClickListener { goBack(close = false) }
        binding.scanImportButton.setOnClickListener { model.import() }
        binding.scanRetryButton.setOnClickListener { retryScan() }
        binding.scanSelectAllButton.setOnClickListener { changeVisibleSelection(invert = false) }
        binding.scanInvertButton.setOnClickListener { changeVisibleSelection(invert = true) }
        binding.scanClearSearchButton.setOnClickListener { binding.scanSearchInput.text?.clear() }

        binding.scanFilterPillAll.setOnClickListener { selectResultFilter(LocalScanResultFilter.ALL) }
        binding.scanFilterPillImportable.setOnClickListener { selectResultFilter(LocalScanResultFilter.IMPORTABLE) }
        binding.scanFilterPillExisting.setOnClickListener { selectResultFilter(LocalScanResultFilter.EXISTING) }

        binding.scanSearchInput.setText(model.query)
        binding.scanClearSearchButton.isVisible = model.query.isNotEmpty()
        binding.scanSearchInput.doAfterTextChanged {
            val text = it?.toString().orEmpty()
            binding.scanClearSearchButton.isVisible = text.isNotEmpty()
            model.query = text
            shownCandidates?.let(::renderCandidates)
        }

        binding.scanInitialAnim.setScanning(false)
        syncFilterLabels()
        renderResultFilterPills()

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
                val target = state.target.copy(filterShort = directTree == null && filterShort)
                if (target.tree != null && state.reason == LocalMusicScanViewModel.ScanFailure.PERMISSION) openTreePicker()
                else if (target.tree == null && !hasAudioPermission()) startDefaultScan()
                else model.scan(target)
            }
            is State.Results -> {
                val target = state.target.copy(filterShort = directTree == null && filterShort)
                if (target.tree == null && !hasAudioPermission()) startDefaultScan()
                else model.scan(target)
            }
            else -> Unit
        }
    }

    private fun goBack(close: Boolean) {
        if (model.state.value is State.Importing) return
        if (close || directTree != null || model.state.value == State.Initial) finish()
        else model.cancel()
    }

    private fun syncFilterLabels() = with(binding) {
        val enabled = filterShort
        val dotColor = ContextCompat.getColor(
            this@LocalMusicScanActivity,
            if (enabled) R.color.local_scan_filter_dot_on else R.color.local_scan_filter_dot_off,
        )
        scanFilterStatusDot.backgroundTintList = ColorStateList.valueOf(dotColor)
        scanFilterStatusText.setText(
            if (enabled) R.string.local_music_scan_filter_chip_on else R.string.local_music_scan_filter_chip_off,
        )
        scanFilterCardSubText.setText(
            if (enabled) R.string.local_music_scan_filter_card_sub_on else R.string.local_music_scan_filter_card_sub_off,
        )
        val allowFilter = directTree == null
        scanFilterStatusChip.isVisible = allowFilter
        scanFilterButton.isVisible = allowFilter
        scanSecondaryCardsSpacer.isVisible = allowFilter
    }

    private fun selectResultFilter(filter: LocalScanResultFilter) {
        if (model.state.value !is State.Results || model.resultFilter == filter) return
        model.resultFilter = filter
        renderResultFilterPills()
        shownCandidates?.let(::renderCandidates)
    }

    private fun renderResultFilterPills() = with(binding) {
        val activeColor = ContextCompat.getColor(this@LocalMusicScanActivity, R.color.search_brand)
        val normalColor = ContextCompat.getColor(this@LocalMusicScanActivity, R.color.search_text_secondary)
        fun stylePill(view: TextView, active: Boolean) {
            view.setBackgroundResource(if (active) R.drawable.bg_local_scan_pill_active else R.drawable.bg_local_scan_pill_normal)
            view.setTextColor(if (active) activeColor else normalColor)
            view.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
        stylePill(scanFilterPillAll, model.resultFilter == LocalScanResultFilter.ALL)
        stylePill(scanFilterPillImportable, model.resultFilter == LocalScanResultFilter.IMPORTABLE)
        stylePill(scanFilterPillExisting, model.resultFilter == LocalScanResultFilter.EXISTING)
    }

    private fun render(state: State) = with(binding) {
        val results = when (state) {
            is State.Results -> state
            is State.Importing -> state.results
            else -> null
        }
        val failure = state as? State.Failed
        val summary = results?.let { LocalMusicScanRules.summarizeResults(it.candidates, model.selectedKeys) }
        val hasAnyCandidate = (summary?.totalCount ?: 0) > 0

        scanInitialContent.isVisible = state == State.Initial
        scanLoadingContent.isVisible = state is State.Scanning
        scanResultContent.isVisible = results != null || failure != null

        scanRescanHeaderButton.isVisible = results != null
        scanRescanHeaderButton.isEnabled = state is State.Results
        scanRescanHeaderButton.alpha = if (state is State.Results) 1f else 0.42f

        scanSourceStrip.isVisible = results != null
        scanSearchField.isVisible = results != null && hasAnyCandidate
        scanResultFilterRow.isVisible = results != null && hasAnyCandidate
        scanImportBar.isVisible = results != null && hasAnyCandidate

        scanSearchInput.isEnabled = state !is State.Importing
        scanClearSearchButton.isEnabled = state !is State.Importing
        scanFilterPillAll.isEnabled = state !is State.Importing
        scanFilterPillImportable.isEnabled = state !is State.Importing
        scanFilterPillExisting.isEnabled = state !is State.Importing
        scanResultRecyclerView.isEnabled = state !is State.Importing

        scanTitleText.setText(when {
            directTree != null -> R.string.local_music_import_songs
            results != null -> R.string.local_music_scan_result
            else -> R.string.local_music_scan_songs
        })
        scanCloseButton.isEnabled = state !is State.Importing

        scanInitialAnim.setScanning(false)
        scanLoadingAnim.setScanning(state is State.Scanning)

        if (state is State.Scanning) {
            if (scanSearchInput.text.isNotEmpty()) scanSearchInput.text.clear()
            val isMedia = state.target.tree == null
            scanLoadingTitle.setText(if (isMedia) R.string.local_music_scan_running else R.string.local_music_tree_scanning)
            scanLoadingSubtitle.setText(if (isMedia) R.string.local_music_scan_running_sub_media else R.string.local_music_scan_running_sub_tree)
            scanStatFoundNum.text = state.progress.found.toString()
            scanStatLyricsNum.text = state.progress.matchedLyrics.toString()
            scanStatFilteredNum.text = state.progress.filteredShort.toString()
            scanLivePathText.text = state.progress.folder?.takeIf(String::isNotBlank)
                ?: getString(if (isMedia) R.string.local_music_scan_path_media_default else R.string.local_music_scan_path_tree_default)
        }

        if (results != null) {
            renderResultFilterPills()
            if (results.candidates !== shownCandidates) {
                shownCandidates = results.candidates
                renderCandidates(results.candidates)
            } else {
                submitVisibleCandidateItems()
                renderSelection()
            }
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
            scanEmptyFilterButton.isVisible = false
            scanRetryButton.isVisible = true
        }

        if (state is State.Results && state.importFailed) {
            PmMessage.error(this@LocalMusicScanActivity, R.string.local_music_scan_import_failed)
            model.acknowledgeImportError()
        }
        startScanButtonLabel.setText(if (directTree == null) R.string.local_music_scan_start else R.string.local_music_retry_scan)
        syncFilterLabels()

        if (state is State.Imported && !isFinishing) {
            setResult(RESULT_OK, Intent().apply {
                putExtra(EXTRA_IMPORTED, state.summary.importedCount)
                putExtra(EXTRA_SKIPPED, state.summary.skippedCount)
                putExtra(EXTRA_UNAVAILABLE, state.summary.unavailableCount)
            })
            finish()
        }
    }

    private fun buildSourceStripText(results: State.Results, summary: LocalScanResultSummary): String {
        val folderPath = results.candidates.firstNotNullOfOrNull { it.folder?.path?.takeIf(String::isNotBlank) }
        val sourceLabel = if (results.target.tree != null && folderPath != null) {
            folderPath
        } else {
            getString(if (results.target.tree == null) R.string.local_music_scan_source_media else R.string.local_music_scan_source_folder)
        }
        val filterLabel = if (results.target.filterShort) {
            getString(R.string.local_music_scan_result_filtered_count, summary.filteredShortCount)
        } else {
            getString(R.string.local_music_scan_short_kept)
        }
        return getString(R.string.local_music_scan_source_summary, sourceLabel, filterLabel)
    }

    private fun renderCandidates(candidates: List<LocalSongScanCandidate>) = with(binding) {
        val summary = LocalMusicScanRules.summarizeResults(candidates, model.selectedKeys)
        visibleCandidates = LocalMusicScanRules.filterCandidates(candidates, model.query, model.resultFilter)
        submitVisibleCandidateItems()
        val empty = visibleCandidates.isEmpty()
        scanResultRecyclerView.isVisible = !empty
        scanEmptyContainer.isVisible = empty
        if (empty) {
            val noRawResults = summary.totalCount == 0
            scanEmptyStateView.stateKind = if (noRawResults) PmStateKind.LIST_EMPTY else PmStateKind.SEARCH_EMPTY
            scanEmptyStateView.setText(if (noRawResults) R.string.local_music_scan_empty else R.string.local_music_scan_no_matches)
            scanRetryButton.isVisible = noRawResults
            scanEmptyFilterButton.isVisible = noRawResults && directTree == null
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
        val results = when (state) {
            is State.Results -> state
            is State.Importing -> state.results
            else -> return
        }
        val summary = LocalMusicScanRules.summarizeResults(results.candidates, model.selectedKeys)
        val count = summary.selectedCount
        val canSelect = state is State.Results && visibleCandidates.any { !it.isExisting }

        scanResultSummaryMain.text = getString(
            R.string.local_music_scan_result_summary_main,
            summary.totalCount,
            count,
        )
        scanResultSource.text = buildSourceStripText(results, summary)
        scanSelectionCounterText.text = getString(
            R.string.pm_batch_selected_count_format,
            count,
            summary.importableCount,
            getString(R.string.pm_batch_unit_song),
        )

        scanSelectAllButton.isEnabled = canSelect
        scanSelectAllButton.alpha = if (canSelect) 1f else 0.36f
        scanInvertButton.isEnabled = canSelect
        scanInvertButton.alpha = if (canSelect) 1f else 0.36f

        val canImport = state is State.Results && count > 0
        scanImportButton.isEnabled = canImport
        scanImportButtonLabel.setTextColor(
            ContextCompat.getColor(
                this@LocalMusicScanActivity,
                if (canImport || state is State.Importing) android.R.color.white else R.color.local_scan_btn_disabled_text,
            ),
        )
        scanImportButtonLabel.text = when {
            state is State.Importing -> getString(R.string.local_music_scan_importing)
            count > 0 -> getString(R.string.local_music_scan_import_count, count)
            else -> getString(R.string.local_music_scan_import)
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private fun showFilterDialog() {
        val sheetBinding = SheetLocalMusicScanFilterBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Pm_BottomSheetDialog)
        sheetBinding.filterShortSwitch.isChecked = filterShort
        sheetBinding.scanFilterRow.setOnClickListener { sheetBinding.filterShortSwitch.toggle() }
        sheetBinding.scanFilterSheetRoot.updatePadding(
            bottom = sheetBinding.scanFilterSheetRoot.paddingBottom + navigationBarInsetBottom,
        )
        sheetBinding.scanFilterCancelButton.setOnClickListener { dialog.dismiss() }
        sheetBinding.scanFilterConfirmButton.setOnClickListener {
            val next = sheetBinding.filterShortSwitch.isChecked
            val changed = next != filterShort
            prefs.edit().putBoolean(PREF_FILTER_SHORT, next).apply()
            syncFilterLabels()
            dialog.dismiss()
            PmMessage.info(
                this,
                if (next) R.string.local_music_scan_filter_chip_on else R.string.local_music_scan_filter_chip_off,
            )
            val currentState = model.state.value
            if (changed && directTree == null && currentState is State.Results) {
                val target = currentState.target.copy(filterShort = next)
                if (target.tree == null && !hasAudioPermission()) startDefaultScan()
                else model.scan(target)
            }
        }
        dialog.setContentView(sheetBinding.root)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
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
