package cn.partialy.pm.utils.localdata

internal data class LocalSongPage<T>(
    val items: List<T>,
    val nextOffset: Int?,
    val identities: Set<String>,
)

/** 旧库可能存在同一播放引用的多条记录，按原顺序保留第一次出现。 */
internal fun <T> readLocalSongPage(
    limit: Int,
    offset: Int,
    identities: Set<String>,
    readRows: (offset: Int, limit: Int) -> List<Pair<String, T>>,
): LocalSongPage<T> {
    val seen = identities.toMutableSet()
    val result = ArrayList<T>(limit)
    var next = offset
    while (true) {
        val rows = readRows(next, limit + 1)
        for ((identity, item) in rows) {
            if (identity !in seen && result.size == limit) {
                return LocalSongPage(result, next, seen)
            }
            next++
            if (seen.add(identity)) result.add(item)
        }
        if (rows.size <= limit) return LocalSongPage(result, null, seen)
    }
}
