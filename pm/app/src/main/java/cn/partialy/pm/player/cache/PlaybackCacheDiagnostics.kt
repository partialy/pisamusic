package cn.partialy.pm.player.cache

import android.content.Context
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalSource

/** No URLs, credentials or file paths in cache diagnostics. */
internal object PlaybackCacheDiagnostics {
    fun record(context: Context, event: String, message: String, song: SongInfo? = null,
               quality: String? = null, key: String? = null, bytes: Long? = null) {
        runCatching {
            PmLoggerRuntime.getOrNull()?.info(
                category = LogCategory.PLAYBACK, eventName = event, message = message,
                source = song?.type?.toCanonicalSource(),
                outcome = "ok",
                fields = buildMap {
                    key?.let { put("cache_key", it.take(16)) }
                    quality?.let { put("quality_key", it.substringBefore("|ms=")) }
                    bytes?.let { put("cached_bytes", it) }
                },
                accountScope = PmLoggerRuntime.currentAccountScope(context),
            )
        }
    }
}
