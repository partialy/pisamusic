package cn.partialy.pm.librarysort

import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LibrarySortController(private val activity: ComponentActivity) {
    val store = LibrarySortStore(activity)
    var current: LibrarySort? = null
    var saving = false
        private set
    private var popup: PmAnchoredPopupHandle? = null

    fun show(anchor: View, keys: suspend () -> List<String>) {
        val state = current ?: return
        if (saving) return
        val options = LibrarySortMode.entries.map { mode ->
            val label = when (mode) {
                LibrarySortMode.DEFAULT -> R.string.library_sort_default
                LibrarySortMode.MANUAL -> R.string.library_sort_manual
                LibrarySortMode.TITLE_ASC -> R.string.library_sort_song_asc
                LibrarySortMode.TITLE_DESC -> R.string.library_sort_song_desc
                LibrarySortMode.ARTIST_ASC -> R.string.library_sort_artist_asc
                LibrarySortMode.ARTIST_DESC -> R.string.library_sort_artist_desc
            }
            PmAnchoredSelectOption(mode, activity.getString(label))
        }
        popup = PmAnchoredSelect.show(
            anchor = anchor, options = options, selectedValue = state.mode,
            minWidthDp = 124, maxWidthDp = 188, horizontalAlign = PmAnchoredHorizontalAlign.END,
            onSelected = { mode ->
                if (mode != state.mode && state == current) {
                    save(state, mode, initialKeys = keys)
                }
            },
        )
    }

    fun dismiss() = popup?.dismissImmediate()

    fun syncButton(button: ImageView, inactiveColorRes: Int = R.color.search_text_secondary, enabled: Boolean = true) {
        val active = current?.mode != null && current?.mode != LibrarySortMode.DEFAULT
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.42f
        button.isSelected = active
        button.imageTintList = ColorStateList.valueOf(
            activity.getColor(if (active) R.color.search_brand else inactiveColorRes),
        )
    }

    fun save(
        state: LibrarySort,
        mode: LibrarySortMode,
        keys: List<String>? = null,
        failed: () -> Unit = {},
        initialKeys: (suspend () -> List<String>)? = null,
    ) {
        if (saving || state != current) return
        saving = true
        activity.lifecycleScope.launch {
            try {
                // 松手后立即返回也要完成此次 SQLite 事务。
                withContext(NonCancellable) {
                    val order = if (keys == null && mode == LibrarySortMode.MANUAL && state.positions.isEmpty()) {
                        initialKeys?.invoke()
                    } else keys
                    store.save(state, mode, order)
                }
            } catch (_: Exception) {
                if (!activity.isDestroyed) {
                    failed()
                    PmMessage.warning(activity, R.string.library_sort_failed)
                }
            } finally {
                saving = false
            }
        }
    }
}
