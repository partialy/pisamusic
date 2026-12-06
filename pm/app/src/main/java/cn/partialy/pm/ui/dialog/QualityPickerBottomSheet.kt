package cn.partialy.pm.ui.dialog

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.LayoutBottomRadiusOptionsSheetBinding
import cn.partialy.pm.databinding.LayoutDownloadQualityBottomSheetBinding
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.DownloadQualityOption
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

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
    SongType.WY -> context.getString(R.string.download_details_source_wy)
    else -> type.name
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
    bindSelection: (BottomSheetDialog, LinearLayout, (Int, Boolean) -> Unit) -> OptionPickerRows,
    resolveConfirmed: (Int) -> T?,
): T? = suspendCancellableCoroutine { cont ->
    val dialog = PmBottomSheet.createDialog(context)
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
    PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
    dialog.setOnShowListener {
        PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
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
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
            binding.root.post {
                val maxSheetHeight = (context.resources.displayMetrics.heightPixels * 0.78f).roundToInt()
                val headerHeight = binding.downloadQualityHeader.measuredHeight
                val footerHeight = binding.downloadQualityFooter.measuredHeight
                val dragHandleHeight = binding.root.findViewById<View>(R.id.pmSheetDragHandle)?.let {
                    it.measuredHeight + (22f * context.resources.displayMetrics.density).roundToInt()
                } ?: 0
                val fixedHeight = headerHeight + footerHeight + dragHandleHeight +
                    binding.root.paddingTop + binding.root.paddingBottom
                val maxScrollHeight = (maxSheetHeight - fixedHeight).coerceAtLeast(1)
                if (binding.downloadQualityScroll.measuredHeight > maxScrollHeight) {
                    binding.downloadQualityScroll.layoutParams = binding.downloadQualityScroll.layoutParams.apply {
                        height = maxScrollHeight
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            if (cont.isActive && !confirmed) cont.resume(null)
        }
        cont.invokeOnCancellation { dialog.dismiss() }
        dialog.show()
        PmMessage.register(dialog)
    }
}
