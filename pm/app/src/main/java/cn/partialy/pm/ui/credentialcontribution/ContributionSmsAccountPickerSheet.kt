package cn.partialy.pm.ui.credentialcontribution

import android.graphics.Typeface
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 萤火本地短信登录多账号选择 BottomSheet（error_code 34175）。
 */
internal object ContributionSmsAccountPickerSheet {
    fun show(
        activity: AppCompatActivity,
        candidates: List<SmsAccountCandidate>,
        onSelected: (String) -> Unit,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(10), dp(20), dp(16))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        root.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.contribution_picker_title)
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(activity, R.color.colorOnBgNormal))
                setPadding(0, dp(4), 0, dp(4))
            },
        )
        root.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.contribution_picker_subtitle)
                textSize = 13f
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                setPadding(0, 0, 0, dp(10))
            },
        )

        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body" }
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        var picked = false
        candidates.forEach { candidate ->
            val label = if (candidate.nickname.isNotBlank()) {
                "${candidate.nickname}（UID ${candidate.userid}）"
            } else {
                "UID ${candidate.userid}"
            }
            list.addView(
                PmBottomSheet.createActionButton(
                    activity,
                    label,
                    PmBottomSheet.ButtonStyle.SECONDARY,
                ) {
                    if (picked) return@createActionButton
                    picked = true
                    dialog.dismiss()
                    onSelected(candidate.userid)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) }
                },
            )
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        root.addView(
            PmBottomSheet.createActionButton(
                activity,
                "取消",
                PmBottomSheet.ButtonStyle.WEAK,
            ) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) }
            },
        )

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.75f) }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
