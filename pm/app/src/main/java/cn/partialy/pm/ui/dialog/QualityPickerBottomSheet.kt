package cn.partialy.pm.ui.dialog

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.LayoutBottomRadiusOptionsSheetBinding
import cn.partialy.pm.databinding.LayoutDownloadQualityBottomSheetBinding
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.DownloadQualityOption
import cn.partialy.pm.model.KgLiteQualityPanelMapper
import cn.partialy.pm.model.KgLiteQualityPanelModel
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.KgLiteQualityState
import cn.partialy.pm.network.api.KgLiteSongQualitiesPayload
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.utils.SettingsPrefs
import android.app.Dialog
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

sealed interface DefaultDownloadQualitySelection {
    object AskEveryTime : DefaultDownloadQualitySelection
    data class Choice(val option: DownloadQualityOption) : DefaultDownloadQualitySelection
}

internal fun Context.readMusicQualityAccessState(): MusicQualityAccessState {
    val session = AccountSessionStore.read(this)
    return MusicQualityAccessState(session.loggedIn, session.vipActive)
}

internal fun Context.openQualityRestrictionAction(access: MusicQualityAccessState) {
    if (access.loggedIn) FeedbackActivity.startForQualityUnlock(this)
    else LoginActivity.start(this)
}

internal fun effectivePlaybackQualityChoice(
    context: Context,
    type: SongType,
    access: MusicQualityAccessState = context.readMusicQualityAccessState(),
): DownloadQualityChoice? {
    val savedChoice = playbackQualityChoiceFromKey(SettingsPrefs.getPlaybackQualityKey(context, type))
    return MusicQualityAccessPolicy.allowedChoiceOrFallback(type, savedChoice, access)
}

internal fun displayPlaybackQualityChoice(
    context: Context,
    type: SongType,
    access: MusicQualityAccessState = context.readMusicQualityAccessState(),
): DownloadQualityChoice? {
    val savedChoice = playbackQualityChoiceFromKey(SettingsPrefs.getPlaybackQualityKey(context, type))
    return MusicQualityAccessPolicy.displayPlaybackChoice(type, savedChoice, access)
}

internal fun formatQualityOptionLabel(
    context: Context,
    type: SongType,
    choice: DownloadQualityChoice?,
): String {
    if (choice == null) return ""
    return playbackOptionsForSongType(type).firstOrNull { it.choice == choice }?.displayLabel(context).orEmpty()
}

internal fun qualitySourceDisplayName(context: Context, type: SongType): String = when (type) {
    SongType.KG -> context.getString(R.string.download_details_source_kg)
    SongType.KGL -> "酷狗概念版"
    SongType.WY -> context.getString(R.string.download_details_source_wy)
    else -> type.name
}

/**
 * 酷狗概念版按需音质权限选择 Sheet：
 * - 打开时才请求 `GET /api/music/v2/kg-lite/song/qualities`，不预取；
 * - 渲染 available / locked / missing / unknown 四态；
 * - 请求失败回落静态目录并提示未知；
 * - 切歌或关闭弹窗后取消协程并丢弃旧响应。
 */
suspend fun showKgLitePlaybackQualityPicker(
    context: Context,
    baseOptions: List<DownloadQualityOption>,
    selectedQualityKey: String?,
    isStillCurrentSong: () -> Boolean,
    loadQualities: suspend () -> Result<KgLiteSongQualitiesPayload>,
    onLockedOptionClick: ((DownloadQualityOption) -> Unit)? = null,
    onMissingOptionClick: ((DownloadQualityOption) -> Unit)? = null,
): DownloadQualityOption? {
    if (baseOptions.isEmpty()) return null
    return suspendCancellableCoroutine { cont ->
        val dialog = PmBottomSheet.createAdaptiveDialog(context)
        val binding = LayoutBottomRadiusOptionsSheetBinding.inflate(dialog.layoutInflater)
        binding.bottomRadiusOptionsSheetTitle.text = context.getString(R.string.playback_quality)

        val density = context.resources.displayMetrics.density
        val loadingWrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val padV = (28 * density).toInt()
            setPadding(0, padV, 0, padV)
        }
        val loadingAnim = PmLoadingAnimationView(context).apply {
            val sizePx = (48 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
        val loadingText = TextView(context).apply {
            text = context.getString(R.string.kgl_quality_loading)
            setTextColor(ContextCompat.getColor(context, R.color.search_text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (10 * density).toInt()
            }
        }
        loadingWrapper.addView(loadingAnim)
        loadingWrapper.addView(loadingText)
        binding.bottomRadiusOptionsSheetContainer.addView(loadingWrapper)

        var confirmed = false
        var dismissed = false
        val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        fun renderPanel(model: KgLiteQualityPanelModel) {
            if (dismissed || !dialog.isShowing) return
            if (!isStillCurrentSong()) {
                dialog.dismiss()
                return
            }
            binding.bottomRadiusOptionsSheetContainer.removeAllViews()
            if (model.fallbackUnknown) {
                val hintView = TextView(context).apply {
                    text = context.getString(R.string.kgl_quality_query_fallback_hint)
                    setTextColor(ContextCompat.getColor(context, R.color.search_text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    val padH = (4 * density).toInt()
                    val padBottom = (8 * density).toInt()
                    setPadding(padH, 0, padH, padBottom)
                }
                binding.bottomRadiusOptionsSheetContainer.addView(hintView)
            }
            val options = model.rows.map { it.option }
            val states = model.rows.map { it.state }
            val initialIndex = options.indexOfFirst {
                it.choice.toPlaybackQualityKey() == selectedQualityKey && it.enabled
            }
            OptionPickerRows.bindQualityOptions(
                context = context,
                container = binding.bottomRadiusOptionsSheetContainer,
                options = options,
                selectedIndex = initialIndex,
                allowNoSelection = initialIndex !in options.indices,
                onOptionClick = { index, alreadySelected ->
                    if (alreadySelected) {
                        dialog.dismiss()
                        return@bindQualityOptions
                    }
                    val picked = options.getOrNull(index)?.takeIf { it.enabled } ?: return@bindQualityOptions
                    confirmed = true
                    if (cont.isActive) cont.resume(picked)
                    dialog.dismiss()
                },
                onDisabledOptionClick = { option ->
                    val rowIndex = options.indexOf(option)
                    when (states.getOrNull(rowIndex)) {
                        KgLiteQualityState.MISSING -> {
                            if (onMissingOptionClick != null) {
                                onMissingOptionClick(option)
                            } else if (context is android.app.Activity) {
                                PmMessage.warning(context, R.string.kgl_quality_state_missing, dialog = dialog)
                            }
                        }
                        else -> {
                            if (onLockedOptionClick != null) {
                                dialog.dismiss()
                                onLockedOptionClick(option)
                            } else if (context is android.app.Activity) {
                                PmMessage.warning(context, R.string.kgl_quality_state_locked, dialog = dialog)
                            }
                        }
                    }
                },
            )
        }

        dialog.setContentView(binding.root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.setOnDismissListener {
            dismissed = true
            sheetScope.cancel()
            if (cont.isActive && !confirmed) cont.resume(null)
        }
        cont.invokeOnCancellation {
            dismissed = true
            sheetScope.cancel()
            dialog.dismiss()
        }
        dialog.show()
        PmMessage.register(dialog)

        sheetScope.launch {
            val result = withContext(Dispatchers.IO) { loadQualities() }
            if (dismissed || !dialog.isShowing) return@launch
            if (!isStillCurrentSong()) {
                dialog.dismiss()
                return@launch
            }
            val model = result.fold(
                onSuccess = { payload -> KgLiteQualityPanelMapper.build(baseOptions, payload, queryFailed = false) },
                onFailure = { KgLiteQualityPanelMapper.build(baseOptions, null, queryFailed = true) },
            )
            renderPanel(model)
        }
    }
}

suspend fun showDefaultDownloadQualityPicker(
    context: Context,
    title: CharSequence,
    askLabel: String,
    options: List<DownloadQualityOption>,
    selectedQualityKey: String? = null,
    onRestrictedOptionClick: ((DownloadQualityOption) -> Unit)? = null,
): DefaultDownloadQualitySelection? {
    val sheetOptions = buildList {
        add(SettingsOption(id = MusicQualityAccessPolicy.DOWNLOAD_QUALITY_ASK, label = askLabel))
        options.forEach { option ->
            add(
                SettingsOption(
                    id = option.choice.toPlaybackQualityKey(),
                    label = option.displayLabel(context),
                    enabled = option.enabled,
                    badge = option.badgeRes?.let { context.getString(it) },
                ),
            )
        }
    }
    val initialIndex = if (selectedQualityKey.isNullOrBlank()) {
        0
    } else {
        options.indexOfFirst { it.choice.toPlaybackQualityKey() == selectedQualityKey }
            .let { idx -> if (idx >= 0) idx + 1 else 0 }
    }
    return showBottomQualitySheet(
        context = context,
        title = title,
        bindSelection = { dialog, container, onOptionClick ->
            OptionPickerRows.bindOptions(
                context = context,
                container = container,
                options = sheetOptions,
                selectedIndex = initialIndex,
                allowNoSelection = false,
                onOptionClick = onOptionClick,
                onDisabledOptionClick = onRestrictedOptionClick?.let { action ->
                    { picked ->
                        val optionIndex = sheetOptions.indexOf(picked) - 1
                        options.getOrNull(optionIndex)?.let { option ->
                            dialog.dismiss()
                            action(option)
                        }
                    }
                },
            )
        },
        resolveConfirmed = { selectedIndex ->
            when {
                selectedIndex == 0 -> DefaultDownloadQualitySelection.AskEveryTime
                selectedIndex > 0 -> options.getOrNull(selectedIndex - 1)
                    ?.takeIf { it.enabled }
                    ?.let { DefaultDownloadQualitySelection.Choice(it) }
                else -> null
            }
        },
    )
}

@Suppress("UNUSED_PARAMETER")
suspend fun showDownloadQualityPicker(
    context: Context,
    songSubtitle: String,
    options: List<DownloadQualityOption>,
    title: CharSequence? = null,
    confirmText: CharSequence? = null,
    selectedQualityKey: String? = null,
    song: SongInfo? = null,
    onRestrictedOptionClick: ((DownloadQualityOption) -> Unit)? = null,
): DownloadQualityOption? {
    if (options.isEmpty()) return null
    val initialIndex = options.indexOfFirst {
        it.choice.toPlaybackQualityKey() == selectedQualityKey
    }
    return showBottomQualitySheet(
        context = context,
        title = title ?: context.getString(R.string.playback_quality),
        bindSelection = { dialog, container, onOptionClick ->
            OptionPickerRows.bindQualityOptions(
                context = context,
                container = container,
                options = options,
                selectedIndex = initialIndex,
                allowNoSelection = initialIndex !in options.indices,
                onOptionClick = onOptionClick,
                onDisabledOptionClick = onRestrictedOptionClick?.let { action ->
                    { option ->
                        dialog.dismiss()
                        action(option)
                    }
                },
            )
        },
        resolveConfirmed = { selectedIndex ->
            options.getOrNull(selectedIndex)?.takeIf { it.enabled }
        },
    )
}

private suspend fun <T> showBottomQualitySheet(
    context: Context,
    title: CharSequence,
    bindSelection: (Dialog, LinearLayout, (Int, Boolean) -> Unit) -> OptionPickerRows,
    resolveConfirmed: (Int) -> T?,
): T? = suspendCancellableCoroutine { cont ->
    val dialog = PmBottomSheet.createAdaptiveDialog(context)
    val binding = LayoutBottomRadiusOptionsSheetBinding.inflate(dialog.layoutInflater)
    binding.bottomRadiusOptionsSheetTitle.text = title
    var confirmed = false
    bindSelection(dialog, binding.bottomRadiusOptionsSheetContainer) { index, alreadySelected ->
        if (alreadySelected) {
            dialog.dismiss()
            return@bindSelection
        }
        val result = resolveConfirmed(index) ?: return@bindSelection
        confirmed = true
        if (cont.isActive) cont.resume(result)
        dialog.dismiss()
    }

    dialog.setContentView(binding.root)
    PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, binding.root)
    dialog.setOnShowListener {
        PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.78f)
    }
    dialog.setOnDismissListener {
        if (cont.isActive && !confirmed) cont.resume(null)
    }
    cont.invokeOnCancellation { dialog.dismiss() }
    dialog.show()
    PmMessage.register(dialog)
}

suspend fun showDownloadQualityConfirmDialog(
    context: Context,
    songSubtitle: String,
    options: List<DownloadQualityOption>,
    selectedQualityKey: String? = null,
    song: SongInfo? = null,
    onRestrictedOptionClick: ((DownloadQualityOption) -> Unit)? = null,
): DownloadQualityOption? {
    if (options.isEmpty()) return null
    return suspendCancellableCoroutine { cont ->
        val dialog = PmBottomSheet.createDialog(context)
        val binding = LayoutDownloadQualityBottomSheetBinding.inflate(dialog.layoutInflater)
        SongInfoHeaderBinder.bind(
            root = binding.downloadQualityHeader,
            song = song,
            fallbackTitle = context.getString(R.string.download_current_song),
            fallbackSubtitle = songSubtitle,
        )

        val initialIndex = options.indexOfFirst {
            it.choice.toPlaybackQualityKey() == selectedQualityKey
        }
        val restrictedAction = onRestrictedOptionClick
        val selection = OptionPickerRows.bindQualityOptions(
            context = context,
            container = binding.downloadQualityOptionsContainer,
            options = options,
            selectedIndex = initialIndex,
            allowNoSelection = false,
            onOptionClick = null,
            onDisabledOptionClick = if (restrictedAction == null) null else {
                { option ->
                    dialog.dismiss()
                    restrictedAction(option)
                }
            },
        )

        var confirmed = false
        binding.downloadQualityCancelButton.setOnClickListener {
            dialog.dismiss()
        }
        binding.downloadQualityConfirmButton.setOnClickListener {
            val selected = options.getOrNull(selection.selectedIndex)
                ?.takeIf { it.enabled }
                ?: return@setOnClickListener
            confirmed = true
            if (cont.isActive) cont.resume(selected)
            dialog.dismiss()
        }

        dialog.setContentView(binding.root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.setOnDismissListener {
            if (cont.isActive && !confirmed) cont.resume(null)
        }
        cont.invokeOnCancellation { dialog.dismiss() }
        dialog.show()
        PmMessage.register(dialog)
    }
}
