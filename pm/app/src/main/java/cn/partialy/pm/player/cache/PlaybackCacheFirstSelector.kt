package cn.partialy.pm.player.cache

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource

/** Pure selection: no network, no temporary URL, no TTL dependence. */
internal object PlaybackCacheFirstSelector {
    data class Hit(val song: SongInfo, val qualityKey: String, val mapped: Boolean)

    fun select(
        origin: SongInfo,
        requestedKey: String,
        excluded: Set<String>,
        targets: List<SongType>,
        allowed: (SongInfo, String) -> Boolean,
        ready: (SongInfo, String) -> Boolean,
        mappings: () -> List<PlaybackCacheCatalogCandidate>,
        variants: () -> List<PlaybackCacheCatalogCandidate>,
        onOriginalMiss: () -> Unit = {},
    ): Hit? {
        fun hit(song: SongInfo, key: String, mapped: Boolean): Hit? {
            if (!song.availableForPlayback || "${song.type.toCanonicalSource()}_${song.id}" in excluded ||
                !allowed(song,key)) return null
            // A preview is not interchangeable with a full song.
            if (mapped && key.substringBefore("|ms=").substringAfterLast(':') == "preview" &&
                requestedKey.substringBefore("|ms=").substringAfterLast(':') != "preview") return null
            return if (ready(song,key)) Hit(song,key,mapped) else null
        }
        hit(origin,requestedKey,false)?.let { return it }
        onOriginalMiss()
        val saved=mappings()
        for(row in saved) {
            if(row.song.type==origin.type && row.song.id==origin.id)
                hit(origin,row.identity.qualityKey,true)?.let { return it }
        }
        if(requestedKey.substringBefore("|ms=")=="auto") {
            for(row in variants()) {
                if (row.song.type == origin.type &&
                    row.identity.songId == CacheIdentity.normalizeSongId(origin.type.toCanonicalSource(), origin.id) &&
                    row.identity.qualityKey.substringBefore("|ms=")!="auto")
                    hit(origin,row.identity.qualityKey,true)?.let { return it }
            }
        }
        for(target in targets) {
            for(row in saved) {
                if(row.song.type==target)
                    hit(row.song,row.identity.qualityKey,true)?.let { return it }
            }
        }
        return null
    }
}
