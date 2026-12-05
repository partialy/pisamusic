package cn.partialy.pm.activity

import cn.partialy.pm.ui.widget.PmStateKind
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
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.adapters.LocalMusicScanResultAdapter
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.ScanTarget
import cn.partialy.pm.ui.local.viewModels.LocalMusicScanViewModel.State
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.LocalMusicTreeAccess
import cn.partialy.pm.utils.LocalSongScanCandidate
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LocalMusicScanActivity : BaseActivity() {
    private lateinit var binding: ActivityLocalMusicScanBinding
    private lateinit var adapter: LocalMusicScanResultAdapter
    private val model: LocalMusicScanViewModel by viewModels()
    private val prefs by lazy { getSharedPreferences("local_music_scan", MODE_PRIVATE) }
    private val directTree by lazy { intent.getStringExtra(EXTRA_TREE)?.let(Uri::parse) }
    private val filterShort get() = prefs.getBoolean(PREF_FILTER_SHORT, true)
    private var visibleCandidates = emptyList<LocalSongScanCandidate>()
    private var shownCandidates: List<LocalSongScanCandidate>? = null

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
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.localMusicScanRoot.applySystemBarsInsets(protectIme = true) { insets ->
            binding.localMusicScanStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.scanImportBar.updatePadding(bottom = insets.bottom + dp(12))
        }

        adapter = LocalMusicScanResultAdapter(model.selectedKeys) { renderSelection() }
        binding.scanResultRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.scanResultRecyclerView.adapter = adapter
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
        binding.scanSearchInput.setText(model.query)
        binding.scanSearchInput.doAfterTextChanged {
            model.query = it?.toString().orEmpty()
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
        scanResultSource.isVisible = results != null
        if (results != null) scanResultSource.text = getString(
            R.string.local_music_scan_source_summary,
            getString(if (results.target.tree == null) R.string.local_music_scan_source_media else R.string.local_music_scan_source_folder),
            getString(if (results.target.filterShort) R.string.local_music_scan_short_filtered else R.string.local_music_scan_short_kept),
        )
        scanRetryButton.isVisible = failure != null || results?.candidates?.none { !it.isExisting && !it.filteredOut } == true
        scanSearchInput.isVisible = results?.candidates?.any { !it.filteredOut } == true
        scanSearchInput.isEnabled = state !is State.Importing
        scanResultRecyclerView.isEnabled = state !is State.Importing
        adapter.selectionEnabled = state !is State.Importing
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
        } else if (results == null) {
            shownCandidates = null
            visibleCandidates = emptyList()
            scanResultRecyclerView.isVisible = false
            scanResultSummaryText.text = ""
        }
        if (failure != null) {
            scanEmptyView.stateKind = PmStateKind.ERROR
            scanEmptyView.isVisible = true
            scanEmptyView.setText(when (failure.reason) {
                LocalMusicScanViewModel.ScanFailure.PERMISSION ->
                    if (failure.target.tree == null) R.string.local_music_scan_permission_denied else R.string.local_music_tree_permission_failed
                LocalMusicScanViewModel.ScanFailure.LIMIT -> R.string.local_music_scan_limit
                LocalMusicScanViewModel.ScanFailure.READ -> R.string.local_music_tree_unavailable
            })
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

    private fun renderCandidates(candidates: List<LocalSongScanCandidate>) = with(binding) {
        val keyword = model.query.trim()
        visibleCandidates = candidates.filter {
            !it.filteredOut && (keyword.isEmpty() || it.title.contains(keyword, true) ||
                it.artist.contains(keyword, true) || it.displayName.contains(keyword, true))
        }
        adapter.submitList(visibleCandidates)
        scanResultRecyclerView.isVisible = visibleCandidates.isNotEmpty()
        scanEmptyView.isVisible = visibleCandidates.isEmpty()
        scanEmptyView.stateKind = if (keyword.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
        scanEmptyView.setText(if (keyword.isEmpty()) R.string.local_music_scan_empty else R.string.local_music_scan_no_matches)
        renderSelection()
    }

    private fun changeVisibleSelection(invert: Boolean) {
        if (model.state.value !is State.Results) return
        val keys = visibleCandidates.filterNot { it.isExisting }.map { it.scanKey }
        val allSelected = keys.isNotEmpty() && keys.all { it in model.selectedKeys }
        keys.forEach { key ->
            if (allSelected && !invert || invert && key in model.selectedKeys) model.selectedKeys.remove(key)
            else model.selectedKeys.add(key)
        }
        adapter.refreshSelection()
        renderSelection()
    }

    private fun renderSelection(): Unit = with(binding) {
        val state = model.state.value
        val candidates = shownCandidates ?: return
        val count = model.selectedKeys.size
        val canSelect = state is State.Results && visibleCandidates.any { !it.isExisting }
        scanResultSummaryText.text = getString(R.string.local_music_scan_summary, candidates.count { !it.filteredOut }, count)
        scanSelectAllButton.isEnabled = canSelect
        scanInvertButton.isEnabled = canSelect
        scanImportButton.isEnabled = state is State.Results && count > 0
        scanImportButton.setText(R.string.local_music_scan_import)
        if (state is State.Importing) scanImportButton.setText(R.string.local_music_scan_importing)
        else if (count > 0) scanImportButton.text = getString(R.string.local_music_scan_import_count, count)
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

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
