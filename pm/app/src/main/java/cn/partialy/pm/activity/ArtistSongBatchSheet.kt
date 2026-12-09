package cn.partialy.pm.activity

import android.view.LayoutInflater
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.widget.PmSheetLayout

internal object ArtistSongBatchSheet {
    fun show(activity: FragmentActivity, songs: List<SongInfo>, selected: SongInfo?, download: (List<SongInfo>) -> Unit) {
        val dialog = PmBottomSheet.createDialog(activity)
        fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
        val root = PmSheetLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(16)); setBackgroundResource(R.color.home_page_bg) }
        root.addView(LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, false))
        root.addView(TextView(activity).apply { text = "多选歌曲"; textSize = 18f; setPadding(0,dp(12),0,dp(8)) })
        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body" }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows); root.addView(scroll, LinearLayout.LayoutParams(-1,-2))
        val boxes = songs.map { song ->
            CheckBox(activity).apply { text = song.name + " · " + song.artist; isChecked = selected?.let { it.type == song.type && it.id == song.id } == true; minHeight = dp(48); rows.addView(this) }
        }
        val all = CheckBox(activity).apply { text = "全选"; setOnCheckedChangeListener { _, checked -> boxes.forEach { it.isChecked = checked } } }
        root.addView(all)
        root.addView(TextView(activity).apply {
            text = "批量下载"; gravity = android.view.Gravity.CENTER; setTextColor(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.bg_pm_artist_primary_action); minHeight = dp(44)
            setOnClickListener { val chosen = songs.filterIndexed { index, _ -> boxes[index].isChecked }; dialog.dismiss(); download(chosen) }
        }, LinearLayout.LayoutParams(-1,dp(44)))
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.82f) }
        dialog.show()
    }
}
