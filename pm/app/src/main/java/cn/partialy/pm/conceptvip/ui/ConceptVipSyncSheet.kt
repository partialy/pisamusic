package cn.partialy.pm.conceptvip.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.contribution.ConceptContributionClient
import cn.partialy.pm.conceptvip.contribution.ConceptSyncStateView
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 概念会员萤火凭据同步 BottomSheet：
 * 支持查看同步状态、开启本机自动同步接管（PUT /sync-consent）、撤销授权、续登同步与重试原同步。
 */
internal object ConceptVipSyncSheet {

    fun show(
        activity: FragmentActivity,
        contribution: ConceptContributionClient,
        uid: String,
        initialView: ConceptSyncStateView,
        onStartRenewal: (ticket: String) -> Unit,
        onNotifyRenewal: (result: String) -> Unit,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        fun label(text: String, size: Float = 14f, secondary: Boolean = false, bold: Boolean = false) =
            TextView(activity).apply {
                this.text = text
                textSize = size
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (secondary) R.color.text_secondary else R.color.colorOnBgNormal,
                    )
                )
                setPadding(0, dp(3), 0, dp(3))
            }

        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)
        root.addView(label("凭据同步", size = 18f, bold = true))

        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body" }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        val state = initialView.state
        val revokeTicket = initialView.revokeTicket
        val enableTicket = initialView.enableTicket
        var ticketConsumed = false
        var busy = false

        val modeName = when (state.loginMode) {
            "client_login" -> "客户端"
            "server_login" -> "Server"
            else -> "未知"
        }
        body.addView(label("投稿登录方式：$modeName"))
        body.addView(label("刷新责任方：${if (state.refreshOwner == "client") "客户端（本机）" else "Server"}"))
        body.addView(label("自动同步：${if (state.autoSync) "已启用" else "未启用"}"))
        body.addView(label("当前凭据版本：${state.revision}", size = 13f, secondary = true))

        if (state.refreshOwner == "client") {
            body.addView(
                label("撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。", size = 12f, secondary = true)
            )
        } else {
            body.addView(
                label(
                    if (enableTicket != null) "当前由 Server 维护刷新任务。开启本机接管后将暂停 Server 刷新任务，由本机续票后自动同步。"
                    else "当前由 Server 维护刷新任务。",
                    size = 12f,
                    secondary = true,
                )
            )
        }

        if (initialView.pendingConflict) {
            body.addView(label("上一笔同步已停止，请核对状态后重新授权投稿。", size = 12f, secondary = true))
        } else if (initialView.pendingSync) {
            body.addView(label("上一笔同步结果未确认，只允许重试原请求。", size = 12f, secondary = true))
        }

        // 1. 开启本机自动同步（接管刷新）
        if (enableTicket != null) {
            val enableBtn = PmBottomSheet.createActionButton(
                activity,
                "开启本机自动同步（接管刷新）",
                PmBottomSheet.ButtonStyle.PRIMARY,
            ) {}
            enableBtn.setOnClickListener {
                if (busy) return@setOnClickListener
                busy = true
                enableBtn.isEnabled = false
                activity.lifecycleScope.launch {
                    try {
                        val consent = contribution.prepareEnableSync(enableTicket)
                        val confirmDialog = PmMinimalDialog.show(
                            activity,
                            title = "开启本机自动同步",
                            message = "开启后将暂停 Server 刷新任务，由本机续票后自动同步至 Pisa Music Server。\n\n${consent.consentText}",
                            cancelText = "取消",
                            confirmText = "同意并开启",
                            messageMaxHeightDp = 320,
                            onCancel = { busy = false; enableBtn.isEnabled = true },
                            onConfirm = {
                                activity.lifecycleScope.launch {
                                    try {
                                        contribution.enableSync(enableTicket)
                                        ticketConsumed = true
                                        PmMessage.success(activity, "已开启本机自动同步接管")
                                        dialog.dismiss()
                                    } catch (c: CancellationException) {
                                        throw c
                                    } catch (e: Exception) {
                                        PmMessage.warning(activity, e.message ?: "开启失败，请重试")
                                    } finally {
                                        busy = false
                                        enableBtn.isEnabled = true
                                    }
                                }
                            },
                        )
                        confirmDialog.setOnCancelListener { busy = false; enableBtn.isEnabled = true }
                    } catch (c: CancellationException) {
                        busy = false
                        enableBtn.isEnabled = true
                        throw c
                    } catch (e: Exception) {
                        busy = false
                        enableBtn.isEnabled = true
                        PmMessage.warning(activity, e.message ?: "无法获取授权说明")
                    }
                }
            }
            body.addView(enableBtn.apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) }
            })
        }

        // 2. 客户端接管下的续登/重试/撤销
        if (revokeTicket != null) {
            if (state.autoSync && !initialView.pendingSync) {
                body.addView(
                    PmBottomSheet.createActionButton(
                        activity,
                        "续登并同步",
                        PmBottomSheet.ButtonStyle.SECONDARY,
                    ) {
                        if (busy) return@createActionButton
                        ticketConsumed = true
                        dialog.dismiss()
                        onStartRenewal(revokeTicket)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) }
                    }
                )
            } else if (state.autoSync && initialView.pendingSync && !initialView.pendingConflict) {
                body.addView(
                    PmBottomSheet.createActionButton(
                        activity,
                        "重试原同步请求",
                        PmBottomSheet.ButtonStyle.SECONDARY,
                    ) {
                        if (busy) return@createActionButton
                        busy = true
                        activity.lifecycleScope.launch {
                            try {
                                val res = contribution.retryRenewal(revokeTicket)
                                ticketConsumed = true
                                dialog.dismiss()
                                onNotifyRenewal(res)
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Exception) {
                                PmMessage.warning(activity, "同步未确认，请重新查询状态")
                            } finally {
                                busy = false
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) }
                    }
                )
            }

            val revokeCheck = MaterialCheckBox(activity).apply {
                text = "确认停止客户端同步授权"
                setTextColor(ContextCompat.getColor(activity, R.color.colorOnBgNormal))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            }
            body.addView(revokeCheck)

            body.addView(
                PmBottomSheet.createActionButton(
                    activity,
                    "撤销客户端同步授权",
                    PmBottomSheet.ButtonStyle.WEAK,
                ) {
                    if (busy) return@createActionButton
                    if (!revokeCheck.isChecked) {
                        PmMessage.warning(activity, "请先勾选确认停止客户端同步授权")
                        return@createActionButton
                    }
                    busy = true
                    activity.lifecycleScope.launch {
                        try {
                            contribution.revokeSync(revokeTicket)
                            ticketConsumed = true
                            PmMessage.success(activity, "已撤销客户端同步授权")
                            dialog.dismiss()
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            PmMessage.warning(activity, "撤销未确认，请重新查询状态")
                        } finally {
                            busy = false
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(4) }
                }
            )
        }

        root.addView(
            PmBottomSheet.createActionButton(activity, "关闭", PmBottomSheet.ButtonStyle.SECONDARY) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) }
            }
        )

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }
        dialog.setOnDismissListener {
            if (!ticketConsumed) {
                revokeTicket?.let { contribution.cancelRevoke(it) }
                enableTicket?.let { contribution.cancelRevoke(it) }
            }
            onDismiss()
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
