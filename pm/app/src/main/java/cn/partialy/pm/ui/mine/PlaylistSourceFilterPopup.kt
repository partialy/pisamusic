package cn.partialy.pm.ui.mine

import android.view.View
import android.widget.ImageView
import cn.partialy.pm.R
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption

/** 导入与管理歌单共用的来源筛选菜单。 */
object PlaylistSourceFilterPopup {
    fun show(
        anchor: View,
        arrowView: ImageView? = null,
        selected: ThirdPartySourceFilter,
        counts: Map<ThirdPartySourceFilter, Int>,
        onSelected: (ThirdPartySourceFilter) -> Unit,
    ): PmAnchoredPopupHandle {
        val context = anchor.context
        val options = ThirdPartySourceFilter.values().map { filter ->
            val tagBinder: ((android.widget.TextView) -> Unit)? = when (filter) {
                ThirdPartySourceFilter.ALL -> null
                ThirdPartySourceFilter.KG -> { tv -> SongSourceTagBinder.bind(tv, SongType.KG) }
                ThirdPartySourceFilter.WY -> { tv -> SongSourceTagBinder.bind(tv, SongType.WY) }
                ThirdPartySourceFilter.QQ -> { tv -> SongSourceTagBinder.bind(tv, SongType.QQ) }
            }
            PmAnchoredSelectOption(
                value = filter,
                label = context.getString(
                    R.string.third_party_import_source_option_format,
                    context.getString(labelRes(filter)),
                    counts[filter] ?: 0,
                ),
                bindLeadingTag = tagBinder,
            )
        }
        val anchorWidthDp = (anchor.width / context.resources.displayMetrics.density).toInt()
        return PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = selected,
            arrowView = arrowView,
            minWidthDp = anchorWidthDp.coerceAtLeast(132),
            maxWidthDp = 200,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 40,
            onSelected = onSelected,
        )
    }

    fun labelRes(filter: ThirdPartySourceFilter): Int = when (filter) {
        ThirdPartySourceFilter.ALL -> R.string.third_party_import_source_all
        ThirdPartySourceFilter.KG -> R.string.third_party_import_source_kg
        ThirdPartySourceFilter.WY -> R.string.third_party_import_source_wy
        ThirdPartySourceFilter.QQ -> R.string.third_party_import_source_qq
    }
}
