package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerThemeBinding
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.background.DynamicBackgroundSettingsSheet
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.pkg.ThemeCatalogMerger
import cn.partialy.pm.ui.player.theme.pkg.ThemeCatalogState
import cn.partialy.pm.ui.player.theme.pkg.ThemePackageRepository
import cn.partialy.pm.ui.player.theme.pkg.ThemePackageExporter
import cn.partialy.pm.ui.player.theme.pkg.ThemePackageValidator
import java.io.File
import cn.partialy.pm.ui.player.theme.settings.ClassicModePaneController
import cn.partialy.pm.ui.player.theme.settings.CustomGalleryPaneController
import cn.partialy.pm.ui.player.theme.settings.RefreshedStorePaneController
import cn.partialy.pm.ui.player.theme.settings.StoreThemeInstallStatus
import cn.partialy.pm.ui.player.theme.settings.StoreThemeItem
import cn.partialy.pm.ui.player.theme.settings.ThemeCenterTabController
import cn.partialy.pm.ui.player.theme.settings.ThemePackageManagerSheet
import cn.partialy.pm.ui.player.theme.settings.ThemeSettingsUiKit
import cn.partialy.pm.ui.player.theme.settings.ThemePreviewSheet
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 播放器外观设置中心宿主 Activity：
 * - 只做宿主路由、系统栏 Insets、相册选图与各子模块接线，全部业务视图拆分在 ui/player/theme/settings/
 * - 同时支持浅色与深色模式，外层 3 列网格 0 帧耗电，仅全屏预览或内置工坊打开时运行独立预览 Canvas
 */
@AndroidEntryPoint
class PlayerThemeFragment : SettingsPageFragment() {

    @Inject
    lateinit var serviceDiscoveryManager: ServiceDiscoveryManager

    private val packageRepository: ThemePackageRepository by lazy {
        ThemePackageRepository.shared(settingsHost.applicationContext)
    }

    private lateinit var binding: ActivityPlayerThemeBinding
    private lateinit var tabController: ThemeCenterTabController
    private lateinit var storePane: RefreshedStorePaneController
    private lateinit var classicPane: ClassicModePaneController
    private lateinit var customPane: CustomGalleryPaneController
    private var previewSheet: ThemePreviewSheet? = null

    private var currentProfile: PlayerThemeProfile = PlayerThemeProfile.DEFAULT
    private var currentCatalogState: ThemeCatalogState = ThemeCatalogState()
    private var currentStoreItems: List<StoreThemeItem> = emptyList()

    private var pendingExport: File? = null
    private var exportBusy = false
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val file = pendingExport
        pendingExport = null
        exportBusy = false
        if (file != null) {
            if (uri == null) file.delete()
            else viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val output = settingsHost.contentResolver.openOutputStream(uri) ?: error("无法打开保存位置")
                        output.use { out -> file.inputStream().use { it.copyTo(out) } }
                    }.also { file.delete() }
                }
                result.onSuccess { PmMessage.success(settingsHost, "主题包已导出") }
                    .onFailure { PmMessage.error(settingsHost, it.message ?: "导出失败") }
            }
        }
    }

    private val pickBackgroundImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null) {
            importSelectedBackground(uri)
        }
    }

    override fun createPage(savedInstanceState: Bundle?) {
        super.createPage(savedInstanceState)
        pendingExport = savedInstanceState?.getString("pendingThemeExport")?.let { name ->
            if (name.matches(Regex("theme-[a-zA-Z0-9-]+\\.zip"))) File(File(settingsHost.cacheDir, "theme-exports"), name).takeIf { it.isFile } else null
        }
        exportBusy = pendingExport != null
        binding = ActivityPlayerThemeBinding.inflate(layoutInflater)
        setPageContentView(binding.root)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        settingsHost.enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )

        setupInsets()
        setupControllers()
        observeProfile()
        observeCatalogState()
        refreshRemoteCatalogAsync()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingThemeExport", pendingExport?.name)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        binding.customEditorView.setHostResumed(true)
        previewSheet?.setHostResumed(true)
        refreshUi(ThemeConfigRepository.read(settingsHost))
    }

    override fun onPause() {
        binding.customEditorView.setHostResumed(false)
        previewSheet?.setHostResumed(false)
        super.onPause()
    }

    override fun onDestroyView() {
        tabController.dispose()
        binding.customEditorView.release()
        previewSheet?.dismiss()
        previewSheet = null
        super.onDestroyView()
    }

    private fun setupInsets() {
        val density = resources.displayMetrics.density
        binding.themeCenterRoot.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.bottomActiveBar)),
            onSystemBarsChanged = { insets ->
                binding.statusBarSpacer.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = insets.top
                }
                binding.bottomActiveBar.updatePadding(
                    bottom = insets.bottom + (12f * density).roundToInt(),
                )
                binding.customEditorView.applySystemInsets(insets.top, insets.bottom)
            },
        )
    }

    private fun setupControllers() {
        binding.backButton.setOnClickListener { closePage() }
        binding.pkgManagerButton.setOnClickListener { openPackageManagerSheet() }
        binding.offlineRetryButton.setOnClickListener {
            refreshRemoteCatalogAsync()
        }

        tabController = ThemeCenterTabController(
            context = settingsHost,
            binding = binding,
            onBottomBarCtaClick = ::handleBottomBarCta,
        )

        storePane = RefreshedStorePaneController(
            context = settingsHost,
            categoryStrip = binding.categoryStrip,
            recyclerView = binding.storeRecyclerView,
            onThemeClick = ::openFullPreview,
        )

        classicPane = ClassicModePaneController(
            context = settingsHost,
            introCard = binding.classicIntroCard,
            cardsContainer = binding.classicCardsContainer,
            flowSettingsCard = binding.classicFlowSettingsCard,
            onSelectClassicBackground = ::handleSelectClassicBackground,
            onOpenFlowAdvanced = ::openClassicFlowAdvanced,
        )

        customPane = CustomGalleryPaneController(
            activity = settingsHost,
            countTextView = binding.customCountText,
            recyclerView = binding.customRecyclerView,
            onCreateNew = { openCustomEditor(editingId = null, seedConfig = null, initialName = null) },
            onPreviewCustom = ::openCustomPreview,
            onEditCustom = { entry ->
                openCustomEditor(
                    editingId = entry.id,
                    seedConfig = entry.config,
                    initialName = entry.name,
                )
            },
            onUseCustom = ::handleApplyCustomTheme,
            onRenameCustom = { entry ->
                showRenameDialog(entry.name) { newName ->
                    ThemeConfigRepository.renameCustomTheme(settingsHost, entry.id, newName)
                    PmMessage.success(settingsHost, R.string.player_theme_renamed_msg)
                }
            },
            onDuplicateCustom = { entry ->
                ThemeConfigRepository.duplicateCustomTheme(settingsHost, entry.id)
                PmMessage.success(settingsHost, R.string.player_theme_duplicated_msg)
            },
            onExportCustom = ::showExportDialog,
            onDeleteCustom = ::confirmDeleteCustomTheme,
        )

        // 配置内置自定义编辑器子页回调
        binding.customEditorView.onRequestPickPhoto = {
            pickBackgroundImageLauncher.launch("image/*")
        }
        binding.customEditorView.onRequestRename = { currentName, onRenamed ->
            showRenameDialog(currentName, onRenamed)
        }
        binding.customEditorView.onSaveAndApply = { editingId, name, config, performance ->
            val savedName = if (editingId == null) {
                ThemeConfigRepository.createCustomTheme(
                    context = settingsHost,
                    name = name,
                    config = config,
                    selectImmediately = true,
                    performance = performance,
                ).name
            } else {
                ThemeConfigRepository.updateCustomTheme(
                    context = settingsHost,
                    id = editingId,
                    name = name,
                    config = config,
                    selectImmediately = true,
                    performance = performance,
                )?.name ?: name
            }
            cleanupUnusedUserBackgroundsAsync()
            binding.customEditorView.close()
            tabController.selectTab(ThemeCenterTabController.Tab.CUSTOM)
            PmMessage.success(settingsHost, getString(R.string.player_theme_editor_saved_applied, savedName))
        }
        binding.customEditorView.onClosed = {
            tabController.setEditorOpen(false)
            cleanupUnusedUserBackgroundsAsync()
        }

        // 根据参数或当前生效模式定位初始 Tab
        val requestedTab = pageArguments.getInt(EXTRA_INITIAL_TAB, -1)
        val initialProfile = ThemeConfigRepository.read(settingsHost)
        val initialTab = when {
            requestedTab in ThemeCenterTabController.Tab.entries.indices -> ThemeCenterTabController.Tab.entries[requestedTab]
            initialProfile.themeMode == PlayerThemeMode.CLASSIC -> ThemeCenterTabController.Tab.CLASSIC
            ThemeIds.isCustomThemeId(initialProfile.refreshed.selectedThemeId) -> ThemeCenterTabController.Tab.CUSTOM
            else -> ThemeCenterTabController.Tab.REFRESHED
        }
        tabController.selectTab(initialTab, smooth = false)
    }

    override fun onSecondaryBackPressed(): Boolean {
        if (!binding.customEditorView.isVisible) return false
        binding.customEditorView.requestClose()
        return true
    }

    private fun observeProfile() {
        viewLifecycleOwner.lifecycleScope.launch {
            ThemeConfigRepository.profileFlow(settingsHost).collectLatest { profile ->
                refreshUi(profile)
            }
        }
    }

    private fun observeCatalogState() {
        viewLifecycleOwner.lifecycleScope.launch {
            packageRepository.state.collectLatest { catalogState ->
                currentCatalogState = catalogState
                refreshUi(currentProfile)
            }
        }
    }

    private fun refreshRemoteCatalogAsync() {
        if (settingsHost.runtimeConfigManager.isLocalMode()) {
            tabController.setOfflineVisible(false)
            return
        }
        val endpointUrl = runCatching {
            serviceDiscoveryManager.resolveApiUrl(ThemePackageRepository.CATALOG_API_PATH)
        }.getOrNull().orEmpty()
        if (endpointUrl.isBlank()) return
        viewLifecycleOwner.lifecycleScope.launch {
            packageRepository.refreshCatalog(endpointUrl)
        }
    }

    private fun refreshUi(profile: PlayerThemeProfile) {
        currentProfile = profile
        val registry = ThemeConfigRepository.registry(settingsHost)
        val storeItems = packageRepository.buildMergedStoreItems(registry.builtinThemes())
        val categories = ThemeCatalogMerger.resolveCategories(
            defaultCategories = RefreshedStorePaneController.defaultCategories(settingsHost),
            remoteCategories = currentCatalogState.categories,
        )
        currentStoreItems = storeItems

        storePane.submitData(profile, storeItems, categories)
        classicPane.render(profile)
        customPane.render(profile)
        tabController.renderBottomActiveBar(profile, registry)
        tabController.setOfflineVisible(currentCatalogState.isOffline)
        tabController.setHasPackageUpdate(
            storeItems.any { it.status == StoreThemeInstallStatus.UPDATE_AVAILABLE },
        )
        previewSheet?.let { sheet ->
            if (sheet.isStore) {
                storeItems.firstOrNull { it.id == sheet.itemId }?.let { sheet.refreshStore(it, profile) }
            } else {
                profile.customThemes.firstOrNull { it.id == sheet.itemId }?.let { sheet.refreshCustom(it, profile) }
                    ?: sheet.dismiss()
            }
        }
    }

    private fun handleSelectClassicBackground(style: ClassicBackgroundStyle) {
        ThemeConfigRepository.setClassicBackground(settingsHost, style)
        val name = when (style) {
            ClassicBackgroundStyle.COVER_FLOW -> getString(R.string.player_theme_classic_flow_title)
            ClassicBackgroundStyle.COVER_BLUR -> getString(R.string.player_theme_classic_blur_title)
            ClassicBackgroundStyle.BLACK -> getString(R.string.player_theme_classic_black_title)
        }
        PmMessage.success(settingsHost, getString(R.string.player_theme_applied_msg, "经典 · $name"))
    }

    private fun openClassicFlowAdvanced() {
        DynamicBackgroundSettingsSheet.show(
            activity = settingsHost,
            song = settingsHost.musicController.currentSong.value,
            onSaved = { refreshUi(ThemeConfigRepository.read(settingsHost)) },
        )
    }

    private fun handleBottomBarCta(profile: PlayerThemeProfile) {
        if (profile.themeMode == PlayerThemeMode.CLASSIC) {
            tabController.selectTab(ThemeCenterTabController.Tab.REFRESHED)
            return
        }
        val selectedId = profile.refreshed.selectedThemeId
        if (ThemeIds.isCustomThemeId(selectedId)) {
            val entry = profile.customThemes.firstOrNull { it.id == selectedId }
            if (entry != null) {
                openCustomEditor(entry.id, entry.config, entry.name)
            } else {
                tabController.selectTab(ThemeCenterTabController.Tab.CUSTOM)
            }
        } else {
            val item = currentStoreItems.firstOrNull { it.id == selectedId }
                ?: currentStoreItems.firstOrNull()
            if (item != null) {
                openFullPreview(item)
            }
        }
    }

    private fun openFullPreview(item: StoreThemeItem) {
        previewSheet?.dismiss()
        lateinit var sheet: ThemePreviewSheet
        sheet = ThemePreviewSheet(
            activity = settingsHost,
            storeItem = item,
            customEntry = null,
            profile = currentProfile,
            onEdit = {
                val latest = currentStoreItems.firstOrNull { it.id == item.id } ?: item
                openCustomEditor(null, latest.config, latest.name + " 自定义")
            },
            onApplyStore = ::handleApplyStoreTheme,
            onApplyCustom = ::handleApplyCustomTheme,
            onClosed = { if (previewSheet === sheet) previewSheet = null },
        )
        previewSheet = sheet
        sheet.show()
    }

    private fun openCustomPreview(entry: CustomThemeEntry) {
        previewSheet?.dismiss()
        lateinit var sheet: ThemePreviewSheet
        sheet = ThemePreviewSheet(
            activity = settingsHost,
            storeItem = null,
            customEntry = entry,
            profile = currentProfile,
            onEdit = {
                currentProfile.customThemes.firstOrNull { it.id == entry.id }?.let {
                    openCustomEditor(it.id, it.config, it.name)
                }
            },
            onApplyStore = ::handleApplyStoreTheme,
            onApplyCustom = ::handleApplyCustomTheme,
            onClosed = { if (previewSheet === sheet) previewSheet = null },
        )
        previewSheet = sheet
        sheet.show()
    }

    private fun handleApplyCustomTheme(entry: CustomThemeEntry) {
        ThemeConfigRepository.selectRefreshedTheme(settingsHost, entry.id)
        previewSheet?.takeIf { it.itemId == entry.id }?.dismiss()
        PmMessage.success(settingsHost, getString(R.string.player_theme_applied_msg, entry.name))
    }

    private fun handleApplyStoreTheme(item: StoreThemeItem) {
        if (item.status == StoreThemeInstallStatus.INCOMPATIBLE) {
            PmMessage.warning(settingsHost, R.string.player_theme_preview_need_upgrade)
            return
        }
        if (item.status == StoreThemeInstallStatus.AVAILABLE ||
            item.status == StoreThemeInstallStatus.UPDATE_AVAILABLE
        ) {
            val remoteItem = packageRepository.findRemoteCatalogItem(item.id)
            if (remoteItem == null) {
                PmMessage.warning(settingsHost, getString(R.string.player_theme_offline_tip))
                refreshRemoteCatalogAsync()
                return
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val result = packageRepository.downloadAndInstall(remoteItem)
                if (settingsHost.isFinishing || settingsHost.isDestroyed) return@launch
                result.onSuccess { installedDef ->
                    ThemeConfigRepository.selectRefreshedTheme(settingsHost, installedDef.id)
                    refreshUi(ThemeConfigRepository.read(settingsHost))
                    previewSheet?.takeIf { it.itemId == item.id }?.dismiss()
                    PmMessage.success(
                        settingsHost,
                        getString(R.string.player_theme_applied_msg, installedDef.name),
                    )
                }.onFailure { err ->
                    PmMessage.error(
                        settingsHost,
                        err.message ?: getString(R.string.player_theme_offline_tip),
                    )
                }
            }
            return
        }
        ThemeConfigRepository.selectRefreshedTheme(settingsHost, item.id)
        previewSheet?.takeIf { it.itemId == item.id }?.dismiss()
        PmMessage.success(settingsHost, getString(R.string.player_theme_applied_msg, item.name))
    }

    private fun openCustomEditor(
        editingId: String?,
        seedConfig: PlayerThemeConfigSpec?,
        initialName: String?,
    ) {
        val defaultSeed = seedConfig
            ?: ThemeConfigRepository.registry(settingsHost).defaultDefinition()?.config
            ?: PlayerThemeConfigSpec()
        val resolvedName = initialName?.trim()?.takeIf { it.isNotEmpty() }
            ?: "自定义搭配 ${currentProfile.customThemes.size + 1}"
        tabController.setEditorOpen(true)
        binding.customEditorView.open(
            editingId = editingId,
            initialName = resolvedName,
            seedConfig = defaultSeed,
            performance = currentProfile.performance,
        )
    }

    private fun openPackageManagerSheet() {
        // 打开二级 Sheet 时暂停外层预览，关闭后恢复
        previewSheet?.setHostResumed(false)
        binding.customEditorView.setHostResumed(false)
        val dialog = ThemePackageManagerSheet.show(
            activity = settingsHost,
            items = currentStoreItems,
            onDeletePackage = { item ->
                viewLifecycleOwner.lifecycleScope.launch {
                    packageRepository.uninstallPackage(item.id)
                    if (settingsHost.isFinishing || settingsHost.isDestroyed) return@launch
                    refreshUi(ThemeConfigRepository.read(settingsHost))
                    PmMessage.success(
                        settingsHost,
                        getString(R.string.player_theme_pkg_deleted, item.name),
                    )
                }
            },
        )
        dialog.setOnDismissListener {
            previewSheet?.setHostResumed(true)
            binding.customEditorView.setHostResumed(true)
        }
    }

    private fun showExportDialog(entry: CustomThemeEntry) {
        if (exportBusy) return
        val container = LinearLayout(settingsHost).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        fun field(label: String, value: String, numeric: Boolean): TextInputEditText {
            val layout = TextInputLayout(settingsHost, null, com.google.android.material.R.attr.textInputOutlinedStyle)
            layout.hint = label
            val edit = TextInputEditText(layout.context).apply {
                isSingleLine = true
                if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(value)
            }
            layout.addView(edit)
            container.addView(layout)
            return edit
        }
        container.addView(TextView(settingsHost).apply {
            text = "导出主题包（包含当前搭配使用的本地背景图片，请确认可公开分享）"
        })
        val idInput = field("主题 ID", ThemePackageExporter.suggestedId(entry), false)
        val versionInput = field("版本号", "1", true)
        PmSlotDialog.Builder(settingsHost)
            .setContentView(container)
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton("导出", dismissOnConfirm = false) { dialog ->
                val id = idInput.text.toString().trim()
                val version = versionInput.text.toString().toIntOrNull()
                if (!ThemePackageValidator.isSafeThemeId(id)) {
                    idInput.error = "请输入合法主题 ID"
                    return@setConfirmButton
                }
                if (version == null || version < 1) {
                    versionInput.error = "版本号必须为正整数"
                    return@setConfirmButton
                }
                dialog.dismiss()
                exportBusy = true
                val handle = PmMessage.loading(settingsHost, "正在打包主题")
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { ThemePackageExporter.create(settingsHost.applicationContext, entry, id, version) }
                    }
                    handle.dismiss()
                    result.onSuccess { file ->
                        pendingExport = file
                        runCatching { exportLauncher.launch("$id-v$version.zip") }.onFailure {
                            pendingExport = null
                            exportBusy = false
                            file.delete()
                            PmMessage.error(settingsHost, "无法打开文件保存器")
                        }
                    }.onFailure {
                        exportBusy = false
                        PmMessage.error(settingsHost, it.message ?: "主题打包失败")
                    }
                }
            }.show()
    }

    private fun confirmDeleteCustomTheme(entry: CustomThemeEntry) {
        PmMinimalDialog.show(
            context = settingsHost,
            title = getString(R.string.player_theme_delete_confirm_title),
            message = getString(R.string.player_theme_delete_confirm_msg, entry.name),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.delete),
            confirmColor = ContextCompat.getColor(settingsHost, R.color.pm_dialog_danger),
            onConfirm = {
                ThemeConfigRepository.deleteCustomTheme(settingsHost, entry.id)
                cleanupUnusedUserBackgroundsAsync()
                PmMessage.success(settingsHost, getString(R.string.player_theme_deleted_msg, entry.name))
            },
        )
    }

    private fun showRenameDialog(currentName: String, onRenamed: (String) -> Unit) {
        val density = resources.displayMetrics.density
        val container = LinearLayout(settingsHost).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (18f * density).roundToInt(),
                (16f * density).roundToInt(),
                (18f * density).roundToInt(),
                (8f * density).roundToInt(),
            )
        }
        container.addView(
            TextView(settingsHost).apply {
                text = getString(R.string.player_theme_editor_rename_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(ContextCompat.getColor(settingsHost, R.color.pm_dialog_title))
                paint.isFakeBoldText = true
                setPadding(0, 0, 0, (12f * density).roundToInt())
            },
        )
        val inputLayout = TextInputLayout(
            settingsHost,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle,
        ).apply {
            hint = getString(R.string.player_theme_editor_rename_hint)
            val corner = resources.getDimension(R.dimen.pm_text_input_corner_radius)
            setBoxCornerRadii(corner, corner, corner, corner)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val editText = TextInputEditText(inputLayout.context).apply {
            setText(currentName)
            setSelection(currentName.length)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(CustomThemeEntry.MAX_NAME_LENGTH))
        }
        inputLayout.addView(editText)
        container.addView(inputLayout)

        PmSlotDialog.Builder(settingsHost)
            .setContentView(container)
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(getString(R.string.dynamic_background_save), dismissOnConfirm = false) { dialog ->
                val trimmed = editText.text?.toString()?.trim().orEmpty()
                if (trimmed.isEmpty()) {
                    inputLayout.error = getString(R.string.player_theme_editor_rename_empty)
                    return@setConfirmButton
                }
                inputLayout.error = null
                dialog.dismiss()
                onRenamed(trimmed)
            }
            .show()
    }

    private fun importSelectedBackground(uri: Uri) {
        val handle = PmMessage.loading(settingsHost, getString(R.string.loading))
        viewLifecycleOwner.lifecycleScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                ThemeSettingsUiKit.importUserBackgroundImage(settingsHost, uri)
            }
            handle.dismiss()
            if (settingsHost.isFinishing || settingsHost.isDestroyed) return@launch
            if (savedPath != null) {
                binding.customEditorView.applySelectedPhotoRelativePath(savedPath)
                PmMessage.success(settingsHost, R.string.player_theme_editor_photo_saved)
            } else {
                PmMessage.error(settingsHost, R.string.player_theme_editor_photo_failed)
            }
        }
    }

    private fun cleanupUnusedUserBackgroundsAsync() {
        val snapshot = ThemeConfigRepository.read(settingsHost)
        val keepDraft = binding.customEditorView.currentDraftPhotoPath()
        val filesDirCopy = settingsHost.filesDir
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            ThemeSettingsUiKit.cleanupUnreferencedBackgroundImages(
                filesDir = filesDirCopy,
                profile = snapshot,
                extraKeepRelativePath = keepDraft,
            )
        }
    }

    companion object {
        private const val EXTRA_INITIAL_TAB = "cn.partialy.pm.extra.PLAYER_THEME_TAB"
        const val TAB_REFRESHED = 0
        const val TAB_CLASSIC = 1
        const val TAB_CUSTOM = 2

        fun start(context: Context, initialTab: Int? = null) {
            val intent = SettingsActivity.pageIntent(context, PlayerThemeFragment::class.java).apply {
                if (initialTab != null) putExtra(EXTRA_INITIAL_TAB, initialTab)
            }
            AppActivityTransitions.startDrawerPage(context, intent)
        }
    }
}
