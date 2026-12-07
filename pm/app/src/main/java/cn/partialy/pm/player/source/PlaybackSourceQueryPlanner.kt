package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo

class PlaybackSourceQueryPlanner(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
) {
    fun planQueries(
        originSong: SongInfo,
        metadata: TrackMatchMetadata?,
    ): List<String> {
        val queries = LinkedHashSet<String>()
        val normFallback = normalizer.normalizeTitle(originSong.name)

        val primaryTitle = metadata?.primaryTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: normFallback.lowConfidenceCore
            ?: normFallback.baseTitle.ifBlank { originSong.name.trim() }

        val firstArtist = metadata?.artists?.firstOrNull()?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractFirstRawArtist(originSong.artist)

        if (primaryTitle.isNotBlank()) {
            val q1 = listOf(primaryTitle, firstArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
            if (q1.isNotBlank()) queries.add(q1)
        }

        // 第 2 条查询：优先可信译名 + 第一歌手；其次仅核心标题（与第 1 条实质不同且去重）
        val aliasTitle = metadata?.titleAliases?.firstOrNull { it.isNotBlank() }?.trim()
        if (!aliasTitle.isNullOrBlank()) {
            val qAlias = listOf(aliasTitle, firstArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
            if (qAlias.isNotBlank() && !isSubstantivelySame(qAlias, queries)) {
                queries.add(qAlias)
            }
        }

        if (queries.size < MAX_QUERIES && primaryTitle.isNotBlank()) {
            if (!isSubstantivelySame(primaryTitle, queries)) {
                queries.add(primaryTitle)
            }
        }

        if (queries.isEmpty()) {
            val fallback = listOf(originSong.name.trim(), originSong.artist.trim())
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .trim()
            if (fallback.isNotBlank()) queries.add(fallback)
        }

        return queries.take(MAX_QUERIES)
    }

    private fun extractFirstRawArtist(rawArtist: String): String {
        val trimmed = rawArtist.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(Regex("""\s*[、/,;；&×]\s*"""))
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?: trimmed
    }

    private fun isSubstantivelySame(candidate: String, existing: Collection<String>): Boolean {
        val candKey = normalizer.cleanTokensText(candidate)
        return existing.any { normalizer.cleanTokensText(it) == candKey }
    }

    companion object {
        const val MAX_QUERIES = 2
    }
}
