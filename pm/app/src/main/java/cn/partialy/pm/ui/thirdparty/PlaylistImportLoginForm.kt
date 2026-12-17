package cn.partialy.pm.ui.thirdparty

import android.content.res.ColorStateList
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.IncludePlaylistImportKgLoginBinding
import cn.partialy.pm.databinding.IncludePmSmsLoginFieldsBinding
import cn.partialy.pm.ui.dialog.bindEditorActions
import cn.partialy.pm.ui.dialog.hideKeyboard
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun IncludePlaylistImportKgLoginBinding.bindPlaylistImportLoginForm(
    @ColorRes brandColorRes: Int,
    onQrModeChanged: (Boolean) -> Unit,
) {
    val context = root.context
    val brandColor = ContextCompat.getColor(context, brandColorRes)
    val brandTint = ColorStateList.valueOf(brandColor)
    val disabled = intArrayOf(-android.R.attr.state_enabled)
    smsFields.sendSms.apply {
        val disabledColor = textColors.getColorForState(disabled, currentTextColor)
        setTextColor(ColorStateList(arrayOf(disabled, intArrayOf()), intArrayOf(disabledColor, brandColor)))
    }
    val confirmButton = smsAction.verifySms
    confirmButton.setText(R.string.playlist_import_kg_login_now)
    confirmButton.backgroundTintList = brandTint
    confirmButton.isVisible = true
    smsFields.root.isVisible = true
    smsFields.bindEditorActions(confirmButton)
    kgQrRefreshBtn.backgroundTintList = brandTint
    kgQrSuccessReturnBtn.backgroundTintList = brandTint

    kgMethodSegments.setStyle(PmSegmentStyle.Large)
    kgMethodSegments.submitItems(
        listOf(
            PmSegmentItem("phone", context.getString(R.string.playlist_import_kg_tab_phone)),
            PmSegmentItem("qr", context.getString(R.string.playlist_import_kg_tab_qr)),
        ),
        selectedId = "phone",
        animate = false,
    )
    kgPhonePanel.isVisible = true
    kgQrPanel.isVisible = false
    kgMethodSegments.onItemSelected = { item ->
        val qrSelected = item.id == "qr"
        if (qrSelected) smsFields.hideKeyboard()
        kgPhonePanel.isVisible = !qrSelected
        kgQrPanel.isVisible = qrSelected
        onQrModeChanged(qrSelected)
    }
}

internal fun IncludePmSmsLoginFieldsBinding.requestPlaylistImportCaptcha(
    scope: CoroutineScope,
    request: suspend () -> Boolean,
) {
    if (!sendSms.isEnabled) return
    sendSms.isEnabled = false
    scope.launch {
        try {
            if (!request()) return@launch
            for (seconds in 60 downTo 1) {
                sendSms.text = root.context.getString(R.string.pm_sms_send_countdown, seconds)
                delay(1_000)
            }
        } finally {
            sendSms.setText(R.string.account_profile_send_code)
            sendSms.isEnabled = true
        }
    }
}
