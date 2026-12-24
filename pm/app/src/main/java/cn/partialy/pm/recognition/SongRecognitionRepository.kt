package cn.partialy.pm.recognition

import android.util.Base64
import cn.partialy.pm.network.api.SystemApiService
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class SongRecognitionRepository @Inject constructor(
    private val systemApiService: SystemApiService,
    private val historyStore: SongRecognitionHistoryStore,
) {
    suspend fun matchPcm(pcmBytes: ByteArray, mode: String): AudioMatchResultDto = withContext(Dispatchers.IO) {
        val encoded = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val response = systemApiService.matchAudio(AudioMatchRequest(pcmBase64 = encoded, mode = mode))
        if (!response.success && response.code != 0) {
            throw IllegalStateException(response.msg?.takeIf { it.isNotBlank() } ?: "听歌识曲请求失败")
        }
        response.data ?: AudioMatchResultDto()
    }

    fun listHistory(): List<SongRecognitionHistoryItem> = historyStore.list()

    fun saveHitToHistory(track: AudioMatchTrackDto): List<SongRecognitionHistoryItem> = historyStore.record(track)

    fun removeHistoryItem(recordId: String): List<SongRecognitionHistoryItem> = historyStore.remove(recordId)

    fun clearHistory(): List<SongRecognitionHistoryItem> = historyStore.clear()
}
