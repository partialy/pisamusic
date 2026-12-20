package cn.partialy.pm.ui.im

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.im.ImUserDetailDto
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 作者端聊天页「用户详情」底部弹窗：展示用户名、手机号、邮箱、用户 ID，每行独立一键复制。
 */
object ImUserDetailBottomSheet {
    fun show(
        activity: FragmentActivity,
        fallbackUserId: String,
        fallbackDisplayName: String,
        loadDetail: suspend () -> ImUserDetailDto,
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(0, 0, 0, dp(20))
        }

        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        val primaryColor = ContextCompat.getColor(activity, R.color.im_text_primary)
        val secondaryColor = ContextCompat.getColor(activity, R.color.im_text_secondary)
        val tertiaryColor = ContextCompat.getColor(activity, R.color.im_text_tertiary)
        val accentColor = MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary, primaryColor)
        val cardBgColor = ContextCompat.getColor(activity, R.color.im_input_field_bg)
        val hairlineColor = ContextCompat.getColor(activity, R.color.im_hairline)

        val headerBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(14))
        }
        val titleView = TextView(activity).apply {
            text = activity.getString(R.string.im_chat_user_detail_title)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryColor)
        }
        val subtitleView = TextView(activity).apply {
            text = fallbackDisplayName.ifBlank { fallbackUserId }
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(secondaryColor)
            setPadding(0, dp(2), 0, 0)
            visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        headerBox.addView(titleView)
        headerBox.addView(subtitleView)
        root.addView(
            headerBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val contentContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        root.addView(
            contentContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        fun copyField(label: String, value: String) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
            PmMessage.success(activity, activity.getString(R.string.im_chat_user_detail_copied, label))
        }

        fun renderLoading() {
            contentContainer.removeAllViews()
            val wrap = LinearLayout(activity).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(28), 0, dp(28))
            }
            wrap.addView(PmLoadingAnimationView(activity), LinearLayout.LayoutParams(dp(36), dp(36)))
            contentContainer.addView(
                wrap,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        var loadJob: Job? = null

        fun renderRows(detail: ImUserDetailDto) {
            if (detail.displayName.isNotBlank()) {
                subtitleView.text = detail.displayName
                subtitleView.visibility = View.VISIBLE
            }
            contentContainer.removeAllViews()

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(cardBgColor)
                    cornerRadius = dp(14).toFloat()
                }
            }

            val rows = listOf(
                Triple(activity.getString(R.string.im_chat_user_detail_username), detail.username.trim(), false),
                Triple(activity.getString(R.string.im_chat_user_detail_phone), detail.phone?.trim().orEmpty(), false),
                Triple(activity.getString(R.string.im_chat_user_detail_email), detail.email.trim(), false),
                Triple(
                    activity.getString(R.string.im_chat_user_detail_uid),
                    detail.userId.trim().ifBlank { fallbackUserId },
                    true,
                ),
            )

            val unboundText = activity.getString(R.string.im_chat_user_detail_unbound)
            rows.forEachIndexed { index, (label, value, isMono) ->
                if (index > 0) {
                    val divider = View(activity).apply { setBackgroundColor(hairlineColor) }
                    card.addView(
                        divider,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                            marginEnd = dp(16)
                        },
                    )
                }

                val rowView = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(13), dp(10), dp(13))
                }

                val textColumn = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val labelView = TextView(activity).apply {
                    text = label
                    textSize = 12f
                    setTextColor(secondaryColor)
                }
                val valueView = TextView(activity).apply {
                    text = value.ifBlank { unboundText }
                    textSize = if (isMono) 13f else 14.5f
                    typeface = if (isMono) Typeface.MONOSPACE else Typeface.DEFAULT
                    setTextColor(if (value.isNotBlank()) primaryColor else tertiaryColor)
                    setPadding(0, dp(3), 0, 0)
                }
                textColumn.addView(labelView)
                textColumn.addView(valueView)
                rowView.addView(
                    textColumn,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )

                if (value.isNotBlank()) {
                    val rippleOut = TypedValue()
                    activity.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleOut, true)
                    val copyBtn = ImageView(activity).apply {
                        setImageResource(R.drawable.ic_copy_24)
                        setColorFilter(secondaryColor)
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        setBackgroundResource(rippleOut.resourceId)
                        contentDescription = label
                        setOnClickListener { copyField(label, value) }
                    }
                    rowView.addView(copyBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
                }

                card.addView(
                    rowView,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }

            contentContainer.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        lateinit var startFetch: () -> Unit
        fun renderError(message: String) {
            contentContainer.removeAllViews()
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(12), dp(20), dp(12), dp(20))
            }
            val msgView = TextView(activity).apply {
                text = message.ifBlank { activity.getString(R.string.im_chat_user_detail_load_failed) }
                textSize = 13.5f
                setTextColor(secondaryColor)
                gravity = Gravity.CENTER
            }
            val retryBtn = TextView(activity).apply {
                text = activity.getString(R.string.im_chat_user_detail_retry)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentColor)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setOnClickListener { startFetch() }
            }
            box.addView(msgView)
            box.addView(retryBtn)
            contentContainer.addView(
                box,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        startFetch = {
            loadJob?.cancel()
            renderLoading()
            loadJob = activity.lifecycleScope.launch {
                runCatching { loadDetail() }
                    .onSuccess { detail ->
                        if (dialog.isShowing) renderRows(detail)
                    }
                    .onFailure { ex ->
                        if (dialog.isShowing) {
                            renderError(ex.message ?: activity.getString(R.string.im_chat_user_detail_load_failed))
                        }
                    }
            }
        }

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.72f)
        }
        dialog.setOnDismissListener {
            loadJob?.cancel()
            loadJob = null
        }
        dialog.show()
        PmMessage.register(dialog)
        startFetch()
        return dialog
    }
}
