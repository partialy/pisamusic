package cn.partialy.pm.ui.dialog

import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.ui.widget.PmSheetLayout
import cn.partialy.pm.ui.message.PmMessage
import coil.load
import coil.transform.CircleCropTransformation

object ArtistPickerBottomSheet {
    fun show(activity: FragmentActivity, title: String, artists: List<ArtistRef>, selected: (ArtistRef) -> Unit) {
        if (artists.isEmpty() || activity.isFinishing || activity.isDestroyed) return
        val dialog = PmBottomSheet.createDialog(activity)
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.color.home_page_bg)
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        root.addView(LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, false))
        root.addView(TextView(activity).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(10))
        })
        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body"; isFillViewport = false }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        var chosen: ArtistRef? = null
        artists.distinctBy { it.key }.forEach { artist ->
            val row = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                minimumHeight = dp(56)
                isClickable = true
            }
            val avatar = ImageView(activity)
            avatar.load(artist.avatarUrl?.replace("{size}", "240")) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                transformations(CircleCropTransformation())
            }
            row.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
            row.addView(TextView(activity).apply { text = artist.name; textSize = 15f; setPadding(dp(12), 0, 0, 0) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener { chosen = artist; dialog.dismiss() }
            rows.addView(row)
        }
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.75f) }
        dialog.setOnDismissListener { chosen?.let(selected) }
        dialog.show()
        PmMessage.register(dialog)
    }
}
