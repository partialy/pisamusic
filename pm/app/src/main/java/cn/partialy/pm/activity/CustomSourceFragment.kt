package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.app.Dialog
import android.content.res.ColorStateList
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.viewModels
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.ui.customsource.CustomSourceCodeSheet
import cn.partialy.pm.ui.customsource.CustomSourceDetailSheet
import cn.partialy.pm.ui.customsource.CustomSourceDisplayMapper
import cn.partialy.pm.ui.customsource.CustomSourceDragCallback
import cn.partialy.pm.ui.customsource.CustomSourceHeaderAdapter
import cn.partialy.pm.ui.customsource.CustomSourceImportSheet
import cn.partialy.pm.ui.customsource.CustomSourceListAdapter
import cn.partialy.pm.ui.customsource.CustomSourceMessageType
import cn.partialy.pm.ui.customsource.CustomSourceUiEvent
import cn.partialy.pm.ui.customsource.CustomSourceViewModel
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.message.MessageHandle
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@AndroidEntryPoint
class CustomSourceFragment : SettingsPageFragment() {

    private val viewModel: CustomSourceViewModel by viewModels()

    private var headerController: SettingsHeaderController? = null
    private lateinit var headerAdapter: CustomSourceHeaderAdapter
    private lateinit var listAdapter: CustomSourceListAdapter
    private var dragCallback: CustomSourceDragCallback? = null

    private var importSheet: CustomSourceImportSheet? = null
    private var detailSheet: CustomSourceDetailSheet? = null
    private var codeDialog: BottomSheetDialog? = null
    private var infoDialog: BottomSheetDialog? = null
    private var errorDialog: Dialog? = null
    private var loadingHandle: MessageHandle? = null

    private var pendingSafUpdateTarget: CustomSourceRecord? = null
    private var pendingSafExportScriptId: String? = null

    private val openJsFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val target = pendingSafUpdateTarget
        pendingSafUpdateTarget = null
        if (uri != null) {
            viewModel.previewFromSafUri(uri, target)
        }
    }

    private val createJsExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/javascript"),
    ) { uri ->
        val scriptId = pendingSafExportScriptId
        pendingSafExportScriptId = null
        if (uri != null && scriptId != null) {
            viewModel.exportToSafUri(scriptId, uri)
        }
    }

    override fun createPage(savedInstanceState: Bundle?) {
        if (!MusicSourceRuntime.isModuleEnabled("custom_source")) {
            val blockedView = View(requireContext())
            setPageContentView(blockedView)
            blockedView.post {
                if (view !== blockedView) return@post
                MusicSourceRuntime.guardModule(settingsHost, "custom_source")
                closePage()
            }
            return
        }
        val root = layoutInflater.inflate(R.layout.activity_custom_source_refreshed, null) as ViewGroup
        setPageContentView(root)
        super.createPage(savedInstanceState)

        val toolbar = root.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(R.string.custom_source_title)
        toolbar.setNavigationOnClickListener { closePage() }
        attachIntroButton(toolbar)

        val recycler = root.findViewById<RecyclerView>(R.id.customSourceRecycler)
        recycler.layoutManager = LinearLayoutManager(settingsHost)

        headerAdapter = CustomSourceHeaderAdapter(
            onToggleMaster = viewModel::setMasterEnabled,
            onPickMode = {openPlaybackModePicker()},
            onPickDownloadMode = {openPlaybackModePicker(true)},
            onImportClick = {
                openImportSheet(
                    method = CustomSourceImportSheet.Method.FILE,
                    lockMethod = false,
                    updateTarget = null,
                )
            },
            onRetryClick = { viewModel.refresh(silent = false) },
        )

        listAdapter = CustomSourceListAdapter(
            onItemClick = ::openDetailSheet,
            onToggleEnabled = viewModel::setScriptEnabled,
        )

        recycler.adapter = ConcatAdapter(headerAdapter, listAdapter)
        dragCallback = CustomSourceDragCallback(
            recyclerView = recycler,
            adapter = listAdapter,
            canSort = {
                val ui = viewModel.uiState.value
                ui.scripts.size > 1 && !ui.reordering && ui.busyScriptId == null
            },
            onCommitOrder = viewModel::reorder,
        )

        headerController = SettingsHeaderController(settingsHost, root, recycler, protectIme = true)

        collectState()
        collectEvents()
    }

    override fun onResume() {
        super.onResume()
        headerController?.refresh()
    }

    override fun onDestroyView() {
        loadingHandle?.dismiss()
        loadingHandle = null
        importSheet?.dismiss()
        detailSheet?.dismiss()
        codeDialog?.dismiss()
        infoDialog?.dismiss()
        infoDialog = null
        errorDialog?.dismiss()
        errorDialog = null
        dragCallback?.release()
        headerController?.release()
        super.onDestroyView()
    }

    private fun collectState() {
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { ui ->
                    headerAdapter.submitState(ui)
                    listAdapter.submit(
                        records = ui.scripts,
                        masterEnabled = ui.registry.enabled,
                        busyScriptId = ui.busyScriptId,
                        reordering = ui.reordering,
                    )
                    importSheet?.render(ui)
                    detailSheet?.render(ui)
                    val needMessageLoading = ui.previewLoading && importSheet?.isShowing() != true
                    if (needMessageLoading && loadingHandle == null) {
                        loadingHandle = PmMessage.loading(settingsHost, "正在加载脚本...")
                    } else if (!needMessageLoading && loadingHandle != null) {
                        loadingHandle?.dismiss()
                        loadingHandle = null
                    }
                }
            }
        }
    }

    private fun collectEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is CustomSourceUiEvent.ShowMessage -> displaySourceNotice(event.type, event.text)
                        CustomSourceUiEvent.ShowPreviewSheet -> {
                            val ui = viewModel.uiState.value
                            if (importSheet?.isShowing() == true) {
                                importSheet?.render(ui)
                            } else {
                                openImportSheet(
                                    method = CustomSourceImportSheet.Method.FILE,
                                    lockMethod = true,
                                    updateTarget = ui.activePreview?.targetId?.let(ui::findScript),
                                )
                            }
                        }
                        is CustomSourceUiEvent.CloseImportSheet -> {
                            importSheet?.dismiss()
                            if (event.backgroundTestStarted) {
                                PmMessage.info(settingsHost, R.string.custom_source_test_background)
                            }
                        }
                        is CustomSourceUiEvent.OpenCodeSheet -> {
                            codeDialog?.dismiss()
                            codeDialog = CustomSourceCodeSheet.show(settingsHost, event.title, event.code)
                        }
                        is CustomSourceUiEvent.RequestSafExport -> {
                            pendingSafExportScriptId = event.scriptId
                            createJsExportLauncher.launch(event.suggestedFileName)
                        }
                    }
                }
            }
        }
    }

    private fun openPlaybackModePicker(download:Boolean=false) {
        val currentMode = viewModel.uiState.value.registry.let{if(download)it.downloadMode else it.playbackMode}
        val options = CustomSourceDisplayMapper.providerModes.map { item ->
            SettingsOption(
                id = item.mode.name,
                label = item.label,
                summary = item.summary,
            )
        }
        val selectedIndex = CustomSourceDisplayMapper.providerModes
            .indexOfFirst { it.mode == currentMode }
            .coerceAtLeast(0)

        viewLifecycleOwner.lifecycleScope.launch {
            val picked = showSettingsOptionPicker(
                context = settingsHost,
                title = if(download)"下载取链策略" else getString(R.string.custom_source_playback_mode),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val mode = runCatching { ProviderMode.valueOf(picked.id) }.getOrNull() ?: return@launch
            if(download)viewModel.setDownloadMode(mode)else viewModel.setPlaybackMode(mode)
        }
    }

    private fun openImportSheet(
        method: CustomSourceImportSheet.Method,
        lockMethod: Boolean,
        updateTarget: CustomSourceRecord?,
    ) {
        importSheet?.dismiss()
        lateinit var sheet: CustomSourceImportSheet
        sheet = CustomSourceImportSheet(
            activity = settingsHost,
            initialMethod = method,
            lockMethod = lockMethod,
            updateTarget = updateTarget,
            onPickSafFile = { target ->
                pendingSafUpdateTarget = target
                openJsFileLauncher.launch(
                    arrayOf("text/javascript", "application/javascript", "application/x-javascript", "text/plain", "*/*"),
                )
            },
            onPreviewUrl = viewModel::previewFromUrl,
            onInputError = { displaySourceNotice(CustomSourceMessageType.ERROR, it) },
            onConfirmImport = viewModel::confirmActivePreview,
            onCancelPreview = viewModel::cancelActivePreview,
            onDismissed = { if (importSheet === sheet) importSheet = null },
        )
        importSheet = sheet
        sheet.show(viewModel.uiState.value)
    }

    private fun openDetailSheet(record: CustomSourceRecord) {
        detailSheet?.dismiss()
        lateinit var sheet: CustomSourceDetailSheet
        sheet = CustomSourceDetailSheet(
            activity = settingsHost,
            scriptId = record.id,
            onToggleEnabled = viewModel::setScriptEnabled,
            onTest = viewModel::testSource,
            onCheckUpdate = viewModel::checkUpdate,
            onUpdateFile = { target ->
                pendingSafUpdateTarget = target
                openJsFileLauncher.launch(
                    arrayOf("text/javascript", "application/javascript", "application/x-javascript", "text/plain", "*/*"),
                )
            },
            onUpdateUrl = { target ->
                openImportSheet(
                    method = CustomSourceImportSheet.Method.URL,
                    lockMethod = true,
                    updateTarget = target,
                )
            },
            onRollback = viewModel::previewRollback,
            onViewCode = viewModel::readCode,
            onExport = viewModel::requestExport,
            onDelete = ::confirmDelete,
            onDismissed = { if (detailSheet === sheet) detailSheet = null },
        )
        detailSheet = sheet
        sheet.show(viewModel.uiState.value)
    }

    private fun confirmDelete(record: CustomSourceRecord) {
        val name = record.metadata.name.ifBlank { getString(R.string.custom_source_unnamed) }
        PmMinimalDialog.show(
            context = settingsHost,
            title = getString(R.string.custom_source_delete_confirm_title),
            message = getString(R.string.custom_source_delete_confirm_message, name),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.custom_source_delete_confirm_ok),
            confirmColor = ContextCompat.getColor(settingsHost, R.color.pm_dialog_danger),
            onConfirm = {
                detailSheet?.dismiss()
                viewModel.deleteScript(record.id)
            },
        )
    }

    private fun attachIntroButton(toolbar: MaterialToolbar) {
        val density = resources.displayMetrics.density
        val sizePx = (44f * density).roundToInt()
        val padPx = (10f * density).roundToInt()
        val marginEndPx = (8f * density).roundToInt()
        val rippleAttr = TypedValue()
        settingsHost.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleAttr, true)
        val tintColor = MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface)
        val button = ImageButton(settingsHost).apply {
            layoutParams = Toolbar.LayoutParams(sizePx, sizePx, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = marginEndPx
            }
            setBackgroundResource(rippleAttr.resourceId)
            setPadding(padPx, padPx, padPx, padPx)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(R.drawable.ic_detail_24)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(tintColor))
            contentDescription = getString(R.string.custom_source_intro_title)
            setOnClickListener { showIntroSheet() }
        }
        toolbar.addView(button)
    }

    private fun showIntroSheet() {
        if (settingsHost.isFinishing || settingsHost.isDestroyed) return
        infoDialog?.dismiss()
        infoDialog = PmBottomSheet.showInfoSheet(
            activity = settingsHost,
            title = getString(R.string.custom_source_intro_title),
            message = getString(R.string.custom_source_intro_content),
            onDismiss = { infoDialog = null },
        )
    }

    private fun displaySourceNotice(type: CustomSourceMessageType, text: String) {
        when (type) {
            CustomSourceMessageType.INFO -> PmMessage.info(settingsHost, text)
            CustomSourceMessageType.SUCCESS -> PmMessage.success(settingsHost, text)
            CustomSourceMessageType.WARNING -> PmMessage.warning(settingsHost, text)
            CustomSourceMessageType.ERROR -> {
                if (settingsHost.isFinishing || settingsHost.isDestroyed) return
                errorDialog?.dismiss()
                errorDialog = PmMinimalDialog.Builder(settingsHost)
                    .setTitle(getString(R.string.common_operation_failed))
                    .setMessage(text)
                    .setMessageGravity(Gravity.START)
                    .setMessageSelectable(true)
                    .setMessageMaxHeightDp(320)
                    .setSingleButton()
                    .show()
            }
        }
    }
}
