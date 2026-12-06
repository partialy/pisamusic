package cn.partialy.pm.ui.dialog

import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.DialogAccountProfileChangePasswordBinding
import cn.partialy.pm.ui.message.PmMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

fun showAccountPasswordDialog(
    activity: ComponentActivity,
    changePassword: suspend (currentPassword: String, newPassword: String) -> Unit,
    onChanged: () -> Unit,
) {
    val fields = DialogAccountProfileChangePasswordBinding.inflate(activity.layoutInflater)
    val inputs = listOf(fields.currentPasswordField, fields.newPasswordField, fields.confirmPasswordField)
    PmSlotDialog.Builder(activity)
        .setContentView(fields.root)
        .setCancelButton()
        .setConfirmButton(
            text = activity.getString(R.string.account_profile_edit_confirm),
            dismissOnConfirm = false,
        ) { dialog ->
            val confirm = dialog.findViewById<View>(R.id.confirmButton)
            if (!confirm.isEnabled) return@setConfirmButton
            val cancel = dialog.findViewById<View>(R.id.cancelButton)
            val current = fields.currentPasswordInput.text?.toString().orEmpty()
            val password = fields.newPasswordInput.text?.toString().orEmpty()
            val confirmation = fields.confirmPasswordInput.text?.toString().orEmpty()
            inputs.forEach { it.error = null }
            val error = when {
                current.isEmpty() -> fields.currentPasswordField to R.string.account_profile_current_password_required
                password.length !in 6..128 -> fields.newPasswordField to R.string.account_profile_new_password_length
                password == current -> fields.newPasswordField to R.string.account_profile_new_password_same
                password != confirmation -> fields.confirmPasswordField to R.string.account_profile_password_mismatch
                else -> null
            }
            if (error != null) {
                error.first.error = activity.getText(error.second)
                error.first.editText?.requestFocus()
                return@setConfirmButton
            }

            confirm.isEnabled = false
            cancel.isEnabled = false
            inputs.forEach { it.isEnabled = false }
            dialog.setCancelable(false)
            ViewCompat.getWindowInsetsController(fields.root)?.hide(WindowInsetsCompat.Type.ime())
            val loading = PmMessage.loading(activity, dialog = dialog)
            activity.lifecycleScope.launch {
                try {
                    changePassword(current, password)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    PmMessage.error(activity, error.message ?: activity.getString(R.string.account_profile_password_change_failed), dialog = dialog)
                    return@launch
                } finally {
                    loading.dismiss()
                    confirm.isEnabled = true
                    cancel.isEnabled = true
                    inputs.forEach { it.isEnabled = true }
                    dialog.setCancelable(true)
                }
                inputs.forEach { it.editText?.text?.clear() }
                dialog.dismiss()
                onChanged()
            }
        }
        .show()
}
