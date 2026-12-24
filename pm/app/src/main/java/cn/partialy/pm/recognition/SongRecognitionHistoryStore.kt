package cn.partialy.pm.recognition

import android.content.Context
import cn.partialy.pm.utils.localdata.AppConfigStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 听歌识曲本地历史仓库（基于通用 AppConfigStore，最多保留最近 50 条）。
 */
@Singleton
class SongRecognitionHistoryStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store = AppConfigStore.shared(context)
    private val gson = Gson()
    private val listType = object : TypeToken<List<SongRecognitionHistoryItem>>() {}.type

    fun list(): List<SongRecognitionHistoryItem> {
        val raw = store.read(KEY_HISTORY)?.valueJson ?: return emptyList()
        return runCatching {
            gson.fromJson<List<SongRecognitionHistoryItem>>(raw, listType).orEmpty()
        }.getOrDefault(emptyList())
    }

    fun record(track: AudioMatchTrackDto): List<SongRecognitionHistoryItem> {
        val existing = list().filterNot {
            it.track.source.equals(track.source, ignoreCase = true) &&
                it.track.id.equals(track.id, ignoreCase = true)
        }
        val nextItem = SongRecognitionHistoryItem(
            recordId = UUID.randomUUID().toString(),
            recognizedAt = System.currentTimeMillis(),
            track = track,
        )
        val merged = (listOf(nextItem) + existing).take(MAX_ITEMS)
        save(merged)
        return merged
    }

    fun remove(recordId: String): List<SongRecognitionHistoryItem> {
        val next = list().filterNot { it.recordId == recordId }
        save(next)
        return next
    }

    fun clear(): List<SongRecognitionHistoryItem> {
        store.delete(KEY_HISTORY)
        return emptyList()
    }

    private fun save(items: List<SongRecognitionHistoryItem>) {
        store.write(
            key = KEY_HISTORY,
            valueJson = gson.toJson(items),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
    }

    companion object {
        private const val NAMESPACE = "song_recognition"
        private const val KEY_HISTORY = "song_recognition.history_v1"
        const val MAX_ITEMS = 50
    }
}
