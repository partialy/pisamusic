package cn.partialy.pm.ui.mine

import android.view.View
import cn.partialy.pm.R
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle

/** 收藏歌单列表的紧凑菜单；收起卸载弹层后交由宿主导航。 */
internal class FavoritePlaylistMenu(
    private val anchor: View,
    private val onSearch: (() -> Unit)? = null,
    private val onMultiSelect: () -> Unit,
    private val onImport: () -> Unit,
) {
    private var popup: PmAnchoredPopupHandle? = null

    fun show() {
        val context = anchor.context
        val items = buildList {
            onSearch?.let { searchAction ->
                add(
                    PmAnchoredMenuItem(
                        title = context.getString(R.string.search),
                        iconRes = R.drawable.ic_search_24,
                        onClick = searchAction,
                    ),
                )
            }
            add(
                PmAnchoredMenuItem(
                    title = context.getString(R.string.favorite_playlists_multi_select),
                    iconRes = R.drawable.ic_list_check_24,
                    onClick = onMultiSelect,
                ),
            )
            add(
                PmAnchoredMenuItem(
                    title = context.getString(R.string.third_party_import_action),
                    iconRes = R.drawable.ic_add_24,
                    onClick = onImport,
                ),
            )
        }
        popup = PmAnchoredMenu.show(anchor, items)
    }

    fun dismiss() {
        popup?.dismissImmediate()
        popup = null
    }
}
