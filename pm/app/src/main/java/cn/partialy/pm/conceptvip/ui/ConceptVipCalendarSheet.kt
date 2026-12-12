package cn.partialy.pm.conceptvip.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.checkin.ConceptVipDailyRecord
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * 概念会员月历与领取记录 BottomSheet：
 * 展示 7 列月历网格、打卡天数统计、单日领取详情，并支持从官方接口同步历史补缺。
 */
internal object ConceptVipCalendarSheet {

    fun show(
        activity: FragmentActivity,
        service: ConceptVipService,
        account: ConceptVipAccountView,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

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
            }

        val titleName = account.nickname.ifBlank { "概念版账号" }
        root.addView(label("$titleName · 领取日历", size = 18f, bold = true).apply {
            setPadding(0, dp(4), 0, dp(2))
        })

        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body" }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        val statsText = label("正在加载领取记录...", size = 13f, secondary = true).apply {
            setPadding(0, dp(2), 0, dp(8))
        }
        body.addView(statsText)

        var currentMonth = YearMonth.from(ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()))
        var selectedDay = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
        var currentRecords: Map<String, ConceptVipDailyRecord> = emptyMap()

        val navRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        val monthTitle = label("", size = 16f, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val gridContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val detailText = label("点击日期查看当日领取详情", size = 13f, secondary = true).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(activity, R.color.pm_sheet_secondary_button_bg))
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }

        fun updateDetail(dayStr: String) {
            selectedDay = dayStr
            val rec = currentRecords[dayStr]
            detailText.text = when {
                rec == null -> "$dayStr · 暂无本地领取记录"
                rec.success -> "$dayStr · 已成功领取\n${rec.summary}"
                else -> "$dayStr · 未完全成功\n${rec.summary}"
            }
        }

        fun renderGrid() {
            monthTitle.text = "${currentMonth.year} 年 ${currentMonth.monthValue} 月"
            val successCount = currentRecords.values.count { it.success }
            statsText.text = "本月成功领取 $successCount 天（北京时间 · 绿=成功 / 红=失败）"

            gridContainer.removeAllViews()
            val weekRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { w ->
                weekRow.addView(
                    label(w, size = 12f, secondary = true).apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                )
            }
            gridContainer.addView(weekRow)

            val firstDow = currentMonth.atDay(1).dayOfWeek.value
            val totalDays = currentMonth.lengthOfMonth()
            val todayStr = ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
            val primaryColor = ContextCompat.getColor(activity, R.color.primary)
            val textNormal = ContextCompat.getColor(activity, R.color.colorOnBgNormal)
            val textSecondary = ContextCompat.getColor(activity, R.color.text_secondary)
            val mutedBg = ContextCompat.getColor(activity, R.color.pm_sheet_secondary_button_bg)

            var dayNum = 1
            val leadingBlanks = firstDow - 1
            val totalCells = ((leadingBlanks + totalDays + 6) / 7) * 7
            var row: LinearLayout? = null
            for (cell in 0 until totalCells) {
                if (cell % 7 == 0) {
                    row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
                    }
                    gridContainer.addView(row)
                }
                val cellView = TextView(activity).apply {
                    gravity = Gravity.CENTER
                    textSize = 13f
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        marginStart = dp(2)
                        marginEnd = dp(2)
                    }
                }
                if (cell < leadingBlanks || dayNum > totalDays) {
                    cellView.text = ""
                } else {
                    val d = dayNum++
                    val dayStr = currentMonth.atDay(d).toString()
                    val rec = currentRecords[dayStr]
                    val isToday = dayStr == todayStr
                    val isSelected = dayStr == selectedDay
                    cellView.text = d.toString()
                    val bgColor = when {
                        rec?.success == true -> Color.parseColor("#2610B981")
                        rec != null -> Color.parseColor("#26EF4444")
                        isToday -> Color.parseColor("#1F0077FF")
                        else -> mutedBg
                    }
                    val fgColor = when {
                        rec?.success == true -> Color.parseColor("#10B981")
                        rec != null -> Color.parseColor("#EF4444")
                        isToday -> primaryColor
                        else -> if (dayStr > todayStr) textSecondary else textNormal
                    }
                    cellView.setTextColor(fgColor)
                    if (isToday || rec?.success == true) {
                        cellView.setTypeface(cellView.typeface, android.graphics.Typeface.BOLD)
                    }
                    cellView.background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(bgColor)
                        if (isSelected) setStroke(dp(1), primaryColor)
                    }
                    cellView.setOnClickListener {
                        updateDetail(dayStr)
                        renderGrid()
                    }
                }
                row?.addView(cellView)
            }
            if (selectedDay.startsWith(currentMonth.toString())) {
                updateDetail(selectedDay)
            } else {
                updateDetail(currentMonth.atDay(1).toString())
            }
        }

        fun loadMonth() {
            activity.lifecycleScope.launch {
                try {
                    val list = service.queryMonthRecords(account.userid, currentMonth)
                    currentRecords = list.associateBy { it.day }
                    renderGrid()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    statsText.text = "领取记录加载失败"
                }
            }
        }

        val prevBtn = PmBottomSheet.createActionButton(activity, "上月", PmBottomSheet.ButtonStyle.SECONDARY) {
            currentMonth = currentMonth.minusMonths(1)
            loadMonth()
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(72), dp(36)) }
        val nextBtn = PmBottomSheet.createActionButton(activity, "下月", PmBottomSheet.ButtonStyle.SECONDARY) {
            currentMonth = currentMonth.plusMonths(1)
            loadMonth()
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(72), dp(36)) }
        navRow.addView(prevBtn)
        navRow.addView(monthTitle)
        navRow.addView(nextBtn)
        body.addView(navRow)
        body.addView(gridContainer)
        body.addView(detailText)

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        lateinit var syncBtn: TextView
        syncBtn = PmBottomSheet.createActionButton(activity, "同步官方记录", PmBottomSheet.ButtonStyle.PRIMARY) {
            syncBtn.isEnabled = false
            syncBtn.text = "同步中..."
            val nowMonth = YearMonth.from(ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()))
            val target = if (currentMonth == nowMonth) null else currentMonth
            activity.lifecycleScope.launch {
                try {
                    val added = service.syncMonthRecords(account.userid, target)
                    loadMonth()
                    PmMessage.success(
                        activity,
                        if (added > 0) "已从官方同步补齐 $added 条记录" else "已刷新，无新增记录",
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    PmMessage.warning(activity, "同步官方记录失败，请稍后重试")
                } finally {
                    syncBtn.isEnabled = true
                    syncBtn.text = "同步官方记录"
                }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f) }
        val closeBtn = PmBottomSheet.createActionButton(activity, "关闭", PmBottomSheet.ButtonStyle.SECONDARY) {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(96), dp(44)).apply { marginStart = dp(10) } }
        footer.addView(syncBtn)
        footer.addView(closeBtn)
        root.addView(footer)

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.9f) }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        PmMessage.register(dialog)
        loadMonth()
        return dialog
    }
}
