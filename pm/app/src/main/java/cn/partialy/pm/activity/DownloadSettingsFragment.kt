package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.model.DownloadQualityResolution
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.ui.dialog.DefaultDownloadQualitySelection
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.formatQualityOptionLabel
import cn.partialy.pm.ui.dialog.qualitySourceDisplayName
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDefaultDownloadQualityPicker
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import cn.partialy.pm.download.storage.*

@AndroidEntryPoint
class DownloadSettingsFragment : SubSettingsFragment() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_download_title) }

    private var directoryBusy = false
    private var directoryCheckSummary: String? = null
    private val destination get() = runCatching { DownloadPathManager.getDestination(settingsHost) }.getOrNull()

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (hasFolderAccessPermission()) {
            showDirectoryPicker()
        } else {
            showPermissionDeniedMessage()
        }
    }

    private val folderAccessPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshSettings()
        if (!hasFolderAccessPermission()) showPermissionDeniedMessage()
    }

    private val directoryPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uri = data.data ?: return@registerForActivityResult
        if (DownloadStorageRollout.enabled) validateTree(uri, data.flags) else saveDownloadPath(uri)
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val askLabel = getString(R.string.settings_download_quality_ask)
        val kgQuality = downloadQualitySummary(SongType.KG)
        val wyQuality = downloadQualitySummary(SongType.WY)
        val locationPath = if (DownloadStorageRollout.enabled) {
            destination?.displayName ?: getString(R.string.download_storage_invalid)
        } else {
            DownloadPathManager.getDisplayPath(settingsHost)
        }
        val probePassed = directoryCheckSummary == getString(R.string.download_storage_probe_pass)
        return listOf(
            SubSettingsSection(
                id = "download",
                items = listOfNotNull(
                    SubSettingsItem.Switch(
                        id = ITEM_FOLDER_ACCESS,
                        title = getString(R.string.settings_folder_access_title),
                        checked = hasFolderAccessPermission(),
                        summary = getString(if (DownloadStorageRollout.enabled) R.string.download_storage_legacy_permission_summary else R.string.settings_folder_access_summary),
                        systemManaged = true,
                        iconRes = R.drawable.ic_permission_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    if (DownloadStorageRollout.enabled) SubSettingsItem.Option(
                        id = ITEM_STORAGE_MODE,
                        title = getString(R.string.download_storage_mode),
                        value = destination?.let(DownloadDestinationPreferences::label) ?: getString(R.string.download_storage_invalid),
                        summary = getString(R.string.download_storage_mode_summary),
                        enabled = !directoryBusy,
                        iconRes = R.drawable.ic_settings_storage_v2,
                        iconTone = SettingsTone.SKY,
                    ) else null,
                    SubSettingsItem.Option(
                        id = ITEM_DOWNLOAD_LOCATION,
                        title = getString(R.string.download_location),
                        value = null,
                        pathCode = locationPath,
                        enabled = !directoryBusy,
                        iconRes = R.drawable.ic_local_music_folder,
                        iconTone = SettingsTone.AMBER,
                    ),
                    if (DownloadStorageRollout.enabled) SubSettingsItem.Option(
                        id = ITEM_PROBE_DIRECTORY,
                        title = getString(R.string.download_storage_probe),
                        value = directoryCheckSummary,
                        summary = getString(R.string.download_storage_probe_summary),
                        enabled = !directoryBusy && destination != null,
                        iconRes = R.drawable.ic_check_24,
                        iconTone = SettingsTone.VIOLET,
                        valueTextColorRes = if (probePassed) R.color.settings_tone_emerald_fg else 0,
                    ) else null,
                    SubSettingsItem.Option(
                        id = ITEM_FILE_NAMING_RULE,
                        title = getString(R.string.settings_file_naming_title),
                        value = fileNamingRuleSummary(SettingsPrefs.getFileNamingRule(settingsHost)),
                        iconRes = R.drawable.ic_edit_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_DOWNLOAD_QUALITY_KG,
                        title = getString(R.string.settings_default_download_quality),
                        value = kgQuality,
                        sourceTag = SongType.KG,
                        iconRes = R.drawable.ic_download_24,
                        iconTone = SettingsTone.SKY,
                        accentValue = kgQuality != askLabel,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_DOWNLOAD_QUALITY_WY,
                        title = getString(R.string.settings_default_download_quality),
                        value = wyQuality,
                        sourceTag = SongType.WY,
                        iconRes = R.drawable.ic_download_24,
                        iconTone = SettingsTone.ROSE,
                        accentValue = wyQuality != askLabel,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_DOWNLOAD_LYRICS,
                        title = getString(R.string.settings_download_lyrics),
                        value = downloadLyricModeSummary(SettingsPrefs.getDownloadLyricMode(settingsHost)),
                        summary = getString(R.string.settings_download_lyrics_summary),
                        iconRes = R.drawable.ic_lyric_setting,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_WRITE_COVER,
                        title = getString(R.string.settings_write_cover),
                        checked = SettingsPrefs.isWriteCoverEnabled(settingsHost),
                        iconRes = R.drawable.ic_image_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_WRITE_TAGS,
                        title = getString(R.string.settings_write_tag),
                        checked = SettingsPrefs.isWriteTagsEnabled(settingsHost),
                        summary = getString(R.string.settings_write_tags_summary),
                        iconRes = R.drawable.ic_list_check_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_WRITE_LYRICS,
                        title = getString(R.string.settings_write_lyric),
                        checked = SettingsPrefs.isWriteLyricsEnabled(settingsHost),
                        iconRes = R.drawable.ic_notification_lyric_enabled_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                ).filter { item ->
                    val type = (item as? SubSettingsItem.Option)?.sourceTag
                    type == null || MusicSourceRuntime.can(type, MusicCapability.DOWNLOAD)
                },
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_DOWNLOAD_LOCATION -> if (DownloadStorageRollout.enabled) showStorageModePicker() else checkStoragePermission()
            ITEM_STORAGE_MODE -> showStorageModePicker()
            ITEM_PROBE_DIRECTORY -> destination?.let { checkDestination(it, persist = false) }
            ITEM_FILE_NAMING_RULE -> showFileNamingRulePicker()
            ITEM_DOWNLOAD_QUALITY_KG -> showDefaultDownloadQualityPickerDialog(SongType.KG)
            ITEM_DOWNLOAD_QUALITY_WY -> showDefaultDownloadQualityPickerDialog(SongType.WY)
            ITEM_DOWNLOAD_LYRICS -> showDownloadLyricModePicker()
        }
    }

    private fun downloadQualitySummary(type: SongType): String {
        val access = settingsHost.readMusicQualityAccessState()
        return when (val resolution = MusicQualityAccessPolicy.resolveDownloadDefaultChoice(
            type = type,
            savedKey = SettingsPrefs.getDownloadQualityKey(settingsHost, type),
            access = access,
        )) {
            DownloadQualityResolution.AskEveryTime,
            is DownloadQualityResolution.Restricted,
            -> getString(R.string.settings_download_quality_ask)
            is DownloadQualityResolution.Allowed -> formatQualityOptionLabel(settingsHost, type, resolution.choice)
        }
    }

    private fun showDefaultDownloadQualityPickerDialog(type: SongType) {
        if (!MusicSourceRuntime.can(type, MusicCapability.DOWNLOAD)) return
        viewLifecycleOwner.lifecycleScope.launch {
            val access = settingsHost.readMusicQualityAccessState()
            val options = MusicQualityAccessPolicy.optionsFor(type, access)
            val resolution = MusicQualityAccessPolicy.resolveDownloadDefaultChoice(
                type = type,
                savedKey = SettingsPrefs.getDownloadQualityKey(settingsHost, type),
                access = access,
            )
            val selectedKey = when (resolution) {
                is DownloadQualityResolution.Allowed -> resolution.choice.toPlaybackQualityKey()
                DownloadQualityResolution.AskEveryTime,
                is DownloadQualityResolution.Restricted,
                -> null
            }
            val picked = showDefaultDownloadQualityPicker(
                context = settingsHost,
                title = getString(
                    R.string.settings_download_quality_picker_title,
                    qualitySourceDisplayName(type),
                ),
                askLabel = getString(R.string.settings_download_quality_ask),
                options = options,
                selectedQualityKey = selectedKey,
            ) ?: return@launch

            when (picked) {
                DefaultDownloadQualitySelection.AskEveryTime ->
                    SettingsPrefs.setDownloadQualityKey(settingsHost, type, null)
                is DefaultDownloadQualitySelection.Choice ->
                    SettingsPrefs.setDownloadQualityKey(
                        settingsHost,
                        type,
                        picked.option.choice.toPlaybackQualityKey(),
                    )
            }
            refreshSettings()
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            ITEM_FOLDER_ACCESS -> {
                changeFolderAccessPermission(checked)
                return
            }
            ITEM_WRITE_COVER -> SettingsPrefs.setWriteCoverEnabled(settingsHost, checked)
            ITEM_WRITE_TAGS -> SettingsPrefs.setWriteTagsEnabled(settingsHost, checked)
            ITEM_WRITE_LYRICS -> SettingsPrefs.setWriteLyricsEnabled(settingsHost, checked)
            else -> return
        }
        refreshSettings()
    }

    private fun showFileNamingRulePicker() {
        viewLifecycleOwner.lifecycleScope.launch {
            val current = SettingsPrefs.getFileNamingRule(settingsHost)
            val picked = showSettingsOptionPicker(
                context = settingsHost,
                title = getString(R.string.settings_file_naming_title),
                options = listOf(
                    SettingsOption("title_artist", getString(R.string.settings_naming_title_artist)),
                    SettingsOption("artist_title", getString(R.string.settings_naming_artist_title)),
                ),
                selectedIndex = when (current) {
                    SettingsPrefs.FileNamingRule.TitleDashArtist -> 0
                    SettingsPrefs.FileNamingRule.ArtistDashTitle -> 1
                },
            )
            val rule = when (picked?.id) {
                "title_artist" -> SettingsPrefs.FileNamingRule.TitleDashArtist
                "artist_title" -> SettingsPrefs.FileNamingRule.ArtistDashTitle
                else -> return@launch
            }
            SettingsPrefs.setFileNamingRule(settingsHost, rule)
            refreshSettings()
        }
    }

    private fun showDownloadLyricModePicker() {
        viewLifecycleOwner.lifecycleScope.launch {
            val current = SettingsPrefs.getDownloadLyricMode(settingsHost)
            val modes = listOf(
                SettingsPrefs.DownloadLyricMode.Off,
                SettingsPrefs.DownloadLyricMode.Word,
                SettingsPrefs.DownloadLyricMode.Line,
                SettingsPrefs.DownloadLyricMode.All,
            )
            val picked = showSettingsOptionPicker(
                context = settingsHost,
                title = getString(R.string.settings_download_lyrics),
                options = listOf(
                    SettingsOption("off", getString(R.string.settings_download_lyrics_off)),
                    SettingsOption("word", getString(R.string.settings_download_lyrics_word)),
                    SettingsOption("line", getString(R.string.settings_download_lyrics_line)),
                    SettingsOption("all", getString(R.string.settings_download_lyrics_all)),
                ),
                selectedIndex = modes.indexOf(current),
            )
            val mode = when (picked?.id) {
                "off" -> SettingsPrefs.DownloadLyricMode.Off
                "word" -> SettingsPrefs.DownloadLyricMode.Word
                "line" -> SettingsPrefs.DownloadLyricMode.Line
                "all" -> SettingsPrefs.DownloadLyricMode.All
                else -> return@launch
            }
            SettingsPrefs.setDownloadLyricMode(settingsHost, mode)
            refreshSettings()
        }
    }

    private fun legacyStoragePermissions() = cn.partialy.pm.permission.PermissionRegistry.legacyStoragePermissions()

    private fun hasFolderAccessPermission(): Boolean = cn.partialy.pm.permission.PmPermissionManager.hasFolderAccess(settingsHost)

    private fun changeFolderAccessPermission(checked: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appSettings = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.fromParts("package", settingsHost.packageName, null)
            }
            if (runCatching { startActivity(appSettings) }.isFailure &&
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }.isFailure
            ) {
                showPermissionDeniedMessage()
            }
        } else if (checked) {
            folderAccessPermissionLauncher.launch(legacyStoragePermissions())
        } else {
            openAppSettings()
        }
    }

    private fun showStorageModePicker() {
        if (directoryBusy) return
        viewLifecycleOwner.lifecycleScope.launch {
            val options = listOf(
                SettingsOption("auto", getString(R.string.download_storage_auto)),
                SettingsOption("saf", getString(R.string.download_storage_saf)),
                SettingsOption("legacy", getString(R.string.download_storage_legacy)),
            )
            val index = when (destination) {
                DownloadDestination.MediaStoreDefault -> 0
                is DownloadDestination.SafTree -> 1
                is DownloadDestination.LegacyFile -> 2
                null -> -1
            }
            when (showSettingsOptionPicker(settingsHost, getString(R.string.download_storage_mode), options, selectedIndex = index).let { it?.id }) {
                "auto" -> checkDestination(DownloadDestination.MediaStoreDefault, persist = true)
                "saf" -> directoryPickerLauncher.launch(DownloadDestinationPreferences.treePicker())
                "legacy" -> {
                    if (!hasFolderAccessPermission()) {
                        showPermissionDeniedMessage()
                        return@launch
                    }
                    val old = runCatching { DownloadDestinationPreferences.legacy(settingsHost) }.getOrNull()
                    if (old == null) showStorageMessage(getString(R.string.download_storage_invalid))
                    else checkDestination(old, persist = true)
                }
            }
        }
    }

    private fun validateTree(uri: Uri, flags: Int) {
        if (directoryBusy) return
        directoryBusy = true
        refreshSettings()
        viewLifecycleOwner.lifecycleScope.launch {
            val selected = try {
                withContext(Dispatchers.IO) {
                    DownloadDestinationPreferences.authorize(settingsHost, uri, flags)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                showStorageMessage(getString(R.string.download_storage_authorize_failed))
                null
            } finally {
                directoryBusy = false
                refreshSettings()
            }
            selected?.let { checkDestination(it, persist = true) }
        }
    }

    private fun checkDestination(selected: DownloadDestination, persist: Boolean) {
        if (directoryBusy) return
        directoryBusy = true
        directoryCheckSummary = getString(R.string.download_storage_checking)
        refreshSettings()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    DownloadDirectoryProbe.run(DownloadStorageRegistry(settingsHost).backend(selected), settingsHost.applicationContext)
                        .also { if (it.usable && persist) DownloadPathManager.setDestination(settingsHost, selected) }
                }
                directoryCheckSummary = getString(if (result.usable) R.string.download_storage_probe_pass else R.string.download_storage_probe_fail)
                fun status(ok: Boolean) = getString(if (ok) R.string.download_storage_probe_pass else R.string.download_storage_probe_fail)
                val details = getString(R.string.download_storage_probe_result,
                    status(result.created), status(result.written), status(result.readable),
                    result.renamed?.let(::status) ?: getString(R.string.download_storage_not_verified), status(result.deleted))
                PmMinimalDialog.Builder(settingsHost)
                    .setTitle(getString(R.string.download_storage_probe))
                    .setMessage(listOfNotNull(details, result.error,
                        result.pendingNames.takeIf { it.isNotEmpty() }?.let {
                            getString(R.string.download_storage_probe_cleanup_pending, it.take(5).joinToString("、"))
                        }).joinToString("\n"))
                    .setMessageGravity(android.view.Gravity.START)
                    .setMessageMaxHeightDp(280)
                    .setSingleButton(getString(R.string.dialog_ok))
                    .show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                directoryCheckSummary = getString(R.string.download_storage_probe_fail)
                showStorageMessage(getString(R.string.download_storage_probe_fail))
            } finally {
                directoryBusy = false
                refreshSettings()
            }
        }
    }

    private fun showStorageMessage(message: String) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show()
    }

    private fun checkStoragePermission() {
        // SAF 目录选择不需要媒体读取权限；全部文件访问由独立开关管理。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            showDirectoryPicker()
            return
        }
        val permissions = legacyStoragePermissions()
        when {
            permissions.all { permission ->
                ContextCompat.checkSelfPermission(settingsHost, permission) == PackageManager.PERMISSION_GRANTED
            } -> showDirectoryPicker()
            permissions.any { permission ->
                ActivityCompat.shouldShowRequestPermissionRationale(settingsHost, permission)
            } -> showPermissionRationaleDialog(permissions)
            else -> requestPermissionLauncher.launch(permissions)
        }
    }

    private fun showDirectoryPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            putExtra(
                "android.provider.extra.INITIAL_URI",
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).toUri(),
            )
        }
        directoryPickerLauncher.launch(intent)
    }

    private fun showPermissionRationaleDialog(permissions: Array<String>) {
        MaterialAlertDialogBuilder(settingsHost)
            .setTitle(R.string.storage_permission_required)
            .setMessage(R.string.storage_permission_rationale)
            .setPositiveButton(R.string.settings_grant_permission) { _, _ -> requestPermissionLauncher.launch(permissions) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showPermissionDeniedMessage() {
        Snackbar.make(
            findViewById(android.R.id.content),
            R.string.storage_permission_denied,
            Snackbar.LENGTH_LONG,
        ).setAction(R.string.settings_open_settings) { openAppSettings() }.show()
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", settingsHost.packageName, null)
            },
        )
    }

    private fun saveDownloadPath(uri: Uri) {
        val path = getPathFromUri(uri)
        DownloadPathManager.setDownloadPath(settingsHost, path)
        DownloadPathManager.createDownloadDirectory(path)
        refreshSettings()
    }

    private fun getPathFromUri(uri: Uri): String {
        val docFile = DocumentFile.fromTreeUri(settingsHost, uri)
        if (docFile?.exists() != true) return DownloadPathManager.getDefaultPath()
        return uri.path?.replace("/tree/primary:", "/storage/emulated/0/")
            ?: DownloadPathManager.getDefaultPath()
    }

    private fun fileNamingRuleSummary(rule: SettingsPrefs.FileNamingRule): String = when (rule) {
        SettingsPrefs.FileNamingRule.TitleDashArtist -> getString(R.string.settings_naming_title_artist)
        SettingsPrefs.FileNamingRule.ArtistDashTitle -> getString(R.string.settings_naming_artist_title_default)
    }

    private fun downloadLyricModeSummary(mode: SettingsPrefs.DownloadLyricMode): String = when (mode) {
        SettingsPrefs.DownloadLyricMode.Off -> getString(R.string.settings_download_lyrics_off)
        SettingsPrefs.DownloadLyricMode.Word -> getString(R.string.settings_download_lyrics_word)
        SettingsPrefs.DownloadLyricMode.Line -> getString(R.string.settings_download_lyrics_line)
        SettingsPrefs.DownloadLyricMode.All -> getString(R.string.settings_download_lyrics_all)
    }

    companion object {
        private const val ITEM_FOLDER_ACCESS = "folder_access"
        private const val ITEM_STORAGE_MODE = "storage_mode"
        private const val ITEM_PROBE_DIRECTORY = "probe_directory"
        private const val ITEM_DOWNLOAD_LOCATION = "download_location"
        private const val ITEM_FILE_NAMING_RULE = "file_naming_rule"
        private const val ITEM_DOWNLOAD_QUALITY_KG = "download_quality_kg"
        private const val ITEM_DOWNLOAD_QUALITY_WY = "download_quality_wy"
        private const val ITEM_DOWNLOAD_LYRICS = "download_lyrics"
        private const val ITEM_WRITE_COVER = "write_cover"
        private const val ITEM_WRITE_TAGS = "write_tags"
        private const val ITEM_WRITE_LYRICS = "write_lyrics"

        fun start(context: Context) {
            val intent = SettingsActivity.pageIntent(context, DownloadSettingsFragment::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
