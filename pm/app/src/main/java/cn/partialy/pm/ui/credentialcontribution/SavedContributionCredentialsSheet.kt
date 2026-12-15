package cn.partialy.pm.ui.credentialcontribution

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
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.credentialcontribution.SavedContributionCredentialView
import cn.partialy.pm.network.credentialcontribution.SavedContributionStatus
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.widget.PmSheetLayout
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 本机已保存的萤火计划投稿凭据列表弹窗。
 */
internal class SavedContributionCredentialsSheet(
    private val activity: ComponentActivity,
    private val authModel: CredentialContributionViewModel,
    private val onResubmitted: () -> Unit,
) {
    private var dialog: BottomSheetDialog? = null
    private var collectJob: Job? = null

    fun show() {
        if (dialog?.isShowing == true) return
        val bsDialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        val handle = LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, false)
        root.addView(handle)

        val titleView = TextView(activity).apply {
            text = "本机已保存凭据"
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(titleView)

        val emptyView = TextView(activity).apply {
            text = "暂无已保存的账号凭据\n使用本地登录投稿后会自动保存到本机"
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(32), dp(12), dp(36))
            isVisible = false
        }
        root.addView(emptyView)

        val adapter = SavedCredentialAdapter(
            onResubmit = { item -> handleResubmit(item) },
            onDelete = { item -> confirmDelete(item) },
        )

        val recyclerView = RecyclerView(activity).apply {
            tag = "pm_sheet_body"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            layoutManager = LinearLayoutManager(activity)
            this.adapter = adapter
            isNestedScrollingEnabled = true
        }
        root.addView(recyclerView)

        bsDialog.setContentView(root)
        PmBottomSheet.configureExpanded(bsDialog, maxHeightFraction = 0.78f)
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        collectJob?.cancel()
        collectJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                authModel.savedCredentials.collect { list ->
                    adapter.submitList(list)
                    emptyView.isVisible = list.isEmpty()
                    recyclerView.isVisible = list.isNotEmpty()
                }
            }
        }

        bsDialog.setOnDismissListener {
            collectJob?.cancel()
            collectJob = null
            dialog = null
        }

        dialog = bsDialog
        bsDialog.show()
    }

    private fun handleResubmit(item: SavedContributionCredentialView) {
        if (activity.isFinishing || activity.isDestroyed) return
        val loading = PmLoadingDialog.show(activity, "正在重新投稿…", timeoutMs = null)
        activity.lifecycleScope.launch {
            val result = try {
                authModel.resubmitSavedCredential(item.id)
            } finally {
                if (loading.isShowing) loading.dismiss()
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (result.success) {
                onResubmitted()
                val title = if (result.decision?.decision == "pending") "已提交等待校验" else "投稿成功"
                PmMinimalDialog.show(
                    context = activity,
                    title = title,
                    message = "投稿成功，凭据已保存到本机，可前往右上角查看",
                    confirmText = "知道了",
                    singleButton = true,
                )
            } else {
                val reasonText = result.reason?.takeIf { it.isNotBlank() } ?: "校验失败"
                PmMinimalDialog.show(
                    context = activity,
                    title = "校验未通过",
                    message = "$reasonText\n\n当前账号凭据已保存到本机，可在右上角重新发起",
                    confirmText = "知道了",
                    singleButton = true,
                )
            }
        }
    }

    private fun confirmDelete(item: SavedContributionCredentialView) {
        val label = item.nickname.takeIf { it.isNotBlank() } ?: item.accountId.ifBlank { item.source.uppercase() }
        PmMinimalDialog.show(
            context = activity,
            title = "删除本机凭据",
            message = "确定删除「$label」的本机保存凭据吗？删除后需重新登录。",
            cancelText = "取消",
            confirmText = "删除",
            confirmColor = ContextCompat.getColor(activity, R.color.pm_dialog_danger),
            onConfirm = {
                authModel.deleteSavedCredential(item.id)
            },
        )
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private class SavedCredentialAdapter(
        private val onResubmit: (SavedContributionCredentialView) -> Unit,
        private val onDelete: (SavedContributionCredentialView) -> Unit,
    ) : ListAdapter<SavedContributionCredentialView, SavedCredentialAdapter.Holder>(Diff) {

        private val dateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

            val cardBg = GradientDrawable().apply {
                setColor(ContextCompat.getColor(ctx, R.color.firefly_card_start))
                setStroke(dp(1), ContextCompat.getColor(ctx, R.color.firefly_stroke))
                cornerRadius = dp(12).toFloat()
            }

            val row = LinearLayout(ctx).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(8)
                }
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg
                setPadding(dp(12), dp(10), dp(10), dp(10))
            }

            // 左侧：头像
            val avatar = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginEnd = dp(10)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            row.addView(avatar)

            // 左侧文字区：昵称 + 音源标签 / 账号 ID
            val leftCol = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                orientation = LinearLayout.VERTICAL
            }
            val nameRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val nicknameView = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val sourceTag = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(6)
                }
            }
            nameRow.addView(nicknameView)
            nameRow.addView(sourceTag)

            val accountIdView = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            leftCol.addView(nameRow)
            leftCol.addView(accountIdView)
            row.addView(leftCol)

            // 右侧：投稿状态 + 添加时间
            val statusCol = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = dp(8)
                }
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            val statusView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.END
            }
            val timeView = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.END
                setPadding(0, dp(2), 0, 0)
            }
            statusCol.addView(statusView)
            statusCol.addView(timeView)
            row.addView(statusCol)

            // 最右侧：重新投稿 + 删除
            val actionCol = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val resubmitBtn = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }
            val deleteBtn = TextView(ctx).apply {
                text = "删除"
                setTextColor(ContextCompat.getColor(ctx, R.color.pm_dialog_danger))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(4), dp(6))
            }
            actionCol.addView(resubmitBtn)
            actionCol.addView(deleteBtn)
            row.addView(actionCol)

            return Holder(
                root = row,
                avatar = avatar,
                nickname = nicknameView,
                sourceTag = sourceTag,
                accountId = accountIdView,
                statusView = statusView,
                timeView = timeView,
                resubmitBtn = resubmitBtn,
                deleteBtn = deleteBtn,
            )
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = getItem(position)
            val ctx = holder.root.context
            fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

            val fallbackRes = R.drawable.bg_comment_avatar_placeholder
            val url = item.avatarUrl.trim()
            holder.avatar.load(url.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: fallbackRes) {
                transformations(CircleCropTransformation())
                placeholder(fallbackRes)
                error(fallbackRes)
                fallback(fallbackRes)
            }

            holder.nickname.text = item.nickname.takeIf { it.isNotBlank() } ?: "未知用户"
            SongSourceTagBinder.bind(
                tagView = holder.sourceTag,
                type = mapSourceToSongType(item.source),
                accountStatus = true,
            )
            holder.sourceTag.text = sourceTagLabel(item.source)
            holder.sourceTag.setPadding(dp(4), dp(1), dp(4), dp(1))
            holder.sourceTag.layoutParams = (holder.sourceTag.layoutParams as LinearLayout.LayoutParams).apply {
                width = ViewGroup.LayoutParams.WRAP_CONTENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            holder.accountId.text = "ID: ${item.accountId.ifBlank { "-" }}"

            when (item.status) {
                SavedContributionStatus.SUBMITTED -> {
                    holder.statusView.text = "已投稿"
                    holder.statusView.setTextColor(ContextCompat.getColor(ctx, R.color.firefly_accent))
                }
                SavedContributionStatus.FAILED -> {
                    holder.statusView.text = "校验失败"
                    holder.statusView.setTextColor(ContextCompat.getColor(ctx, R.color.pm_dialog_danger))
                }
                SavedContributionStatus.UNKNOWN -> {
                    holder.statusView.text = "待重试"
                    holder.statusView.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                }
            }
            holder.timeView.text = dateFormat.format(Date(item.addedAt))

            val isSubmitted = item.status == SavedContributionStatus.SUBMITTED
            val btnBg = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                if (isSubmitted) {
                    setColor(ContextCompat.getColor(ctx, R.color.firefly_soft))
                } else {
                    setColor(ContextCompat.getColor(ctx, R.color.firefly_button))
                }
            }
            holder.resubmitBtn.background = btnBg
            if (isSubmitted) {
                holder.resubmitBtn.text = "已投稿"
                holder.resubmitBtn.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                holder.resubmitBtn.isEnabled = false
                holder.resubmitBtn.setOnClickListener(null)
            } else {
                holder.resubmitBtn.text = "重新投稿"
                holder.resubmitBtn.setTextColor(ContextCompat.getColor(ctx, android.R.color.white))
                holder.resubmitBtn.isEnabled = true
                holder.resubmitBtn.setOnClickListener { onResubmit(item) }
            }

            holder.deleteBtn.setOnClickListener { onDelete(item) }
        }

        private fun mapSourceToSongType(source: String): SongType = when (source.lowercase()) {
            "kg" -> SongType.KG
            "kg-lite", "kgl" -> SongType.KGL
            "wy" -> SongType.WY
            "qq" -> SongType.QQ
            else -> SongType.KG
        }

        private fun sourceTagLabel(source: String): String = when (source.lowercase()) {
            "kg" -> "KG"
            "kg-lite", "kgl" -> "KL"
            "wy" -> "WY"
            "qq" -> "QQ"
            else -> source.uppercase()
        }

        private class Holder(
            val root: View,
            val avatar: ImageView,
            val nickname: TextView,
            val sourceTag: TextView,
            val accountId: TextView,
            val statusView: TextView,
            val timeView: TextView,
            val resubmitBtn: TextView,
            val deleteBtn: TextView,
        ) : RecyclerView.ViewHolder(root)

        private object Diff : DiffUtil.ItemCallback<SavedContributionCredentialView>() {
            override fun areItemsTheSame(oldItem: SavedContributionCredentialView, newItem: SavedContributionCredentialView): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: SavedContributionCredentialView, newItem: SavedContributionCredentialView): Boolean =
                oldItem == newItem
        }
    }
}
