package cn.partialy.pm.librarysort

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import java.text.Collator
import java.util.Locale

internal enum class LibrarySortMode(val wire: String) {
    DEFAULT("default"), MANUAL("manual"), TITLE_ASC("title_asc"), TITLE_DESC("title_desc"),
    ARTIST_ASC("artist_asc"), ARTIST_DESC("artist_desc");

    companion object {
        fun parse(value: String?) = entries.firstOrNull { it.wire == value } ?: DEFAULT
    }
}

internal data class SortScope(val account: String, val key: String) {
    val synced get() = account.isNotBlank() && (key == FAVORITES || key.startsWith("local:"))

    fun songKey(song: SongInfo): String =
        if (song.type == SongType.LOCAL && key != FAVORITES) "local:${song.localSyncId ?: song.id}"
        else "${song.type.toCanonicalSource()}:${song.id}"

    companion object {
        const val FAVORITES = "favorites"
        fun library(group: String?) = SortScope("", if (group == null) "library" else "group:$group")
    }
}

internal data class LibrarySort(
    val scope: SortScope,
    val mode: LibrarySortMode = LibrarySortMode.DEFAULT,
    val revision: Long = 0,
    val positions: Map<String, Int> = emptyMap(),
) {
    fun songs(items: List<SongInfo>) = order(items, scope::songKey, { it.name }, { it.artist })

    fun <T> order(items: List<T>, key: (T) -> String, title: (T) -> String, artist: (T) -> String): List<T> {
        if (mode == LibrarySortMode.DEFAULT || items.size < 2) return items
        if (mode == LibrarySortMode.MANUAL) {
            // 新条目按原始顺序追加，已知条目保持手动位置。
            return items.sortedBy { positions[key(it)] ?: Int.MAX_VALUE }
        }
        val byArtist = mode == LibrarySortMode.ARTIST_ASC || mode == LibrarySortMode.ARTIST_DESC
        val descending = mode == LibrarySortMode.ARTIST_DESC || mode == LibrarySortMode.TITLE_DESC
        val primary = if (byArtist) artist else title
        val secondary = if (byArtist) title else artist
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.PRIMARY }
        return items.sortedWith { a, b ->
            val first = if (descending) collator.compare(primary(b).trim(), primary(a).trim())
                else collator.compare(primary(a).trim(), primary(b).trim())
            if (first != 0) first else {
                val second = collator.compare(secondary(a).trim(), secondary(b).trim())
                if (second != 0) second else key(a).compareTo(key(b))
            }
        }
    }
}
