package cn.partialy.pm.network.roam

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.player.source.PlaybackSourceNormalizer

/**
 * 跨批最近已见歌曲 FIFO 历史池，防止「换一批」短时间撞车。
 */
internal class RoamRecentHistoryPool(
    private val maxSize: Int = DEFAULT_MAX_SIZE,
) {
    private val order = ArrayDeque<String>()
    private val seen = HashSet<String>()

    @Synchronized
    fun contains(key: String): Boolean = key in seen

    @Synchronized
    fun recordAll(keys: Iterable<String>) {
        if (maxSize <= 0) return
        keys.forEach { key ->
            if (key.isBlank() || key in seen) return@forEach
            while (order.size >= maxSize) {
                val evicted = order.removeFirst()
                seen.remove(evicted)
            }
            order.addLast(key)
            seen.add(key)
        }
    }

    @Synchronized
    fun clear() {
        order.clear()
        seen.clear()
    }

    @Synchronized
    fun size(): Int = order.size

    companion object {
        const val DEFAULT_MAX_SIZE = 300
    }
}

/**
 * 随听三源混搭穿插与跨源同歌去重器。
 */
internal class RoamBatchDeduplicator(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
    private val historyPool: RoamRecentHistoryPool = RoamRecentHistoryPool(),
) {
    fun filterBatch(
        candidates: List<SongInfo>,
        existingKeys: MutableSet<String>,
        existingSignatures: MutableSet<String>,
        ignoreHistory: Boolean = false,
        limit: Int,
    ): List<SongInfo> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val accepted = ArrayList<SongInfo>(minOf(candidates.size, limit))
        for (song in candidates) {
            if (accepted.size >= limit) break
            if (!song.availableForPlayback || song.id.isBlank()) continue
            val key = songIdentityKey(song)
            if (!ignoreHistory && historyPool.contains(key)) continue
            if (key in existingKeys) continue
            val signature = crossSourceSignature(song, normalizer)
            if (signature != null && signature in existingSignatures) continue
            existingKeys.add(key)
            if (signature != null) existingSignatures.add(signature)
            accepted.add(song)
        }
        return accepted
    }

    companion object {
        /** 按 1:1:1 轮询穿插各音源候选列表。 */
        fun interleaveSources(buckets: List<List<SongInfo>>): List<SongInfo> {
            val nonEmpty = buckets.filter { it.isNotEmpty() }
            if (nonEmpty.isEmpty()) return emptyList()
            val maxLen = nonEmpty.maxOf { it.size }
            val result = ArrayList<SongInfo>(nonEmpty.sumOf { it.size })
            for (index in 0 until maxLen) {
                for (bucket in nonEmpty) {
                    if (index < bucket.size) {
                        result.add(bucket[index])
                    }
                }
            }
            return result
        }

        /** 规范化「歌名 + 首位歌手」用于跨源同歌去重；任一为空时返回 null 避免误杀。 */
        fun crossSourceSignature(
            song: SongInfo,
            normalizer: PlaybackSourceNormalizer,
        ): String? {
            val baseTitle = normalizer.normalizeTitle(song.name).baseTitle
            if (baseTitle.isBlank()) return null
            val firstArtist = normalizer.normalizeArtists(song.artist).firstOrNull().orEmpty()
            if (firstArtist.isBlank()) return null
            return "$baseTitle|$firstArtist"
        }
    }
}
