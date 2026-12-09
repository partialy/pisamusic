package cn.partialy.pm.ui.dialog

import android.graphics.Typeface
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemArtistPickerRowBinding
import cn.partialy.pm.model.ArtistKey
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.ArtistSummary
import cn.partialy.pm.ui.artist.label
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import coil.load

object ArtistPickerBottomSheet {

    fun show(
        activity: FragmentActivity,
        title: String,
        artists: List<ArtistRef>,
        selected: (ArtistRef) -> Unit,
    ) = showSummaries(
        activity = activity,
        title = title,
        candidates = artists.distinctBy { it.key }.map { ArtistSummary(it) },
        currentKey = null,
        selected = selected,
    )

    fun showSummaries(
        activity: FragmentActivity,
        title: String,
        candidates: List<ArtistSummary>,
        currentKey: ArtistKey? = null,
        selected: (ArtistRef) -> Unit,
    ) {
        val unique = candidates.distinctBy { it.ref.key }
        if (unique.isEmpty() || activity.isFinishing || activity.isDestroyed) return

        val dialog = PmBottomSheet.createDialog(activity)
        val inflater = LayoutInflater.from(activity)
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()

        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        root.addView(inflater.inflate(R.layout.include_pm_bottom_sheet_handle, root, false))
        root.addView(
            TextView(activity).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTextColor(ContextCompat.getColor(activity, R.color.search_text_primary))
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(2), dp(6), dp(2), dp(12))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val scroll = ScrollView(activity).apply {
            tag = "pm_sheet_body"
            isFillViewport = false
            overScrollMode = ScrollView.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        var chosen: ArtistRef? = null
        unique.forEachIndexed { idx, candidate ->
            val rowBinding = ItemArtistPickerRowBinding.inflate(inflater, rows, false)
            val isCurrent = currentKey != null && candidate.ref.key == currentKey
            rowBinding.pickerName.text = candidate.ref.name
            SongSourceTagBinder.bind(rowBinding.pickerSourceTag, candidate.ref.key.source)
            rowBinding.pickerCurrentBadge.isVisible = isCurrent
            val stats = candidate.stats.label().ifBlank { candidate.aliases.joinToString(" / ") }
            rowBinding.pickerStats.text = stats
            rowBinding.pickerStats.isVisible = stats.isNotBlank()
            rowBinding.pickerAvatar.load(candidate.ref.avatarUrl?.replace("{size}", "240")) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
            if (isCurrent) {
                rowBinding.root.setBackgroundResource(R.drawable.bg_artist_picker_row_selected)
            }
            AnchoredPressHelper.attach(rowBinding.root, pressedScale = 0.985f, pressedAlpha = 0.9f)
            rowBinding.root.setOnClickListener {
                chosen = candidate.ref
                dialog.dismiss()
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(4)
            }
            rows.addView(rowBinding.root, lp)
        }

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.76f) }
        dialog.setOnDismissListener { chosen?.let(selected) }
        dialog.show()
        PmMessage.register(dialog)
    }
}
