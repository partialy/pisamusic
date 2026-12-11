package cn.partialy.pm.ui.dialog

import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.BottomSheetRedemptionCodeBinding
import cn.partialy.pm.network.redemption.RedemptionCode
import cn.partialy.pm.network.redemption.RedemptionRepository
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 单一原生入口；不再跳转全屏 Activity。 */
object RedemptionCodeBottomSheet {
    private val active = mutableMapOf<ComponentActivity, BottomSheetDialog>()

    fun show(context: Context, onDismiss: (() -> Unit)? = null) {
        val activity = findActivity(context) ?: run {
            onDismiss?.invoke()
            return
        }
        if (activity.isFinishing || activity.isDestroyed || active[activity]?.isShowing == true) {
            onDismiss?.invoke()
            return
        }
        val repository = EntryPointAccessors.fromApplication(
            activity.applicationContext, Dependencies::class.java,
        ).redemptionRepository()
        val sheet = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetRedemptionCodeBinding.inflate(activity.layoutInflater)
        val input = binding.redemptionCodeInput
        var busy = false
        var submitJob: Job? = null
        var rules: BottomSheetDialog? = null
        var history: BottomSheetDialog? = null
        var closed = false

        fun hideKeyboard() {
            activity.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
            input.clearFocus()
        }

        fun setBusy(value: Boolean) {
            busy = value
            listOf(input, binding.redemptionPaste, binding.redemptionClear,
                binding.redemptionSubmit, binding.redemptionRules, binding.redemptionHistory).forEach { it.isEnabled = !value }
            binding.redemptionSubmit.setText(if (value) R.string.redemption_submitting else R.string.redemption_submit)
            binding.redemptionSubmitLoading.isVisible = value
            sheet.setCancelable(!value)
            sheet.setCanceledOnTouchOutside(!value)
            sheet.behavior.isDraggable = !value
            sheet.behavior.isHideable = !value
        }

        fun submit() {
            if (busy || closed) return
            val code = RedemptionCode.normalize(input.text.toString())
            input.setText(code)
            input.setSelection(input.length())
            if (!RedemptionCode.valid(code)) {
                PmMessage.warning(activity, R.string.redemption_invalid, dialog = sheet)
                return
            }
            hideKeyboard()
            val owner = repository.owner()
            if (owner == null) {
                // 登录 Activity 返回时原 Sheet 和输入仍在，不会自动提交。
                LoginActivity.start(activity)
                return
            }
            setBusy(true)
            submitJob = activity.lifecycleScope.launch {
                try {
                    val reward = repository.redeem(owner, code)
                    if (closed || repository.owner() != owner) return@launch
                    input.text?.clear()
                    val message = activity.getString(
                        if (reward.rewardType == "vip") R.string.redemption_success_vip else R.string.redemption_success_quota,
                        reward.rewardAmount,
                    )
                    val result = try {
                        repository.refreshAccount(owner)
                        message
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        activity.getString(R.string.redemption_refresh_failed, message)
                    }
                    if (!closed && repository.owner() == owner) PmMessage.success(activity, result, dialog = sheet)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!closed && repository.owner() == owner) {
                        PmMessage.error(activity, error.message ?: activity.getString(R.string.redemption_failed), dialog = sheet)
                    }
                } finally {
                    if (!closed) setBusy(false)
                }
            }
        }

        binding.redemptionPaste.setOnClickListener {
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            val text = runCatching {
                clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
            }.getOrDefault("")
            if (text.isBlank()) PmMessage.info(activity, R.string.redemption_clipboard_empty, dialog = sheet)
            else {
                input.setText(RedemptionCode.normalize(text))
                input.setSelection(input.length())
            }
        }
        fun updateInputActions(hasText: Boolean) {
            binding.redemptionClear.isVisible = hasText
            // 36dp per icon + 4dp outer margin + 4dp text clearance.
            val endPadding = ((if (hasText) 80 else 44) * activity.resources.displayMetrics.density + 0.5f).toInt()
            input.updatePaddingRelative(end = endPadding)
        }
        updateInputActions(!input.text.isNullOrEmpty())
        input.doAfterTextChanged { updateInputActions(!it.isNullOrEmpty()) }
        binding.redemptionClear.setOnClickListener { input.text?.clear() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        binding.redemptionSubmit.setOnClickListener { submit() }
        binding.redemptionRules.setOnClickListener {
            if (rules?.isShowing != true) {
                hideKeyboard()
                rules = RedemptionRulesBottomSheet.show(activity, repository) { rules = null }
            }
        }
        binding.redemptionHistory.setOnClickListener {
            hideKeyboard()
            val owner = repository.owner()
            if (owner == null) LoginActivity.start(activity)
            else if (history?.isShowing != true) {
                history = RedemptionHistorySheet.show(activity, repository, owner) { history = null }
            }
        }
        sheet.setContentView(binding.root)
        sheet.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = .85f) }
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { sheet.dismiss() }
        }
        activity.lifecycle.addObserver(observer)
        sheet.setOnDismissListener {
            closed = true
            submitJob?.cancel()
            rules?.dismiss()
            history?.dismiss()
            PmMessage.unregister(sheet)
            activity.lifecycle.removeObserver(observer)
            if (active[activity] === sheet) active.remove(activity)
            onDismiss?.invoke()
        }
        active[activity] = sheet
        binding.root.requestFocus()
        sheet.show()
        PmMessage.register(sheet)
    }

    private tailrec fun findActivity(context: Context): ComponentActivity? = when (context) {
        is ComponentActivity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun redemptionRepository(): RedemptionRepository
    }
}
