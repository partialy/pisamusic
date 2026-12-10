package cn.partialy.pm.localmedia

import android.content.Context
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
class LocalMediaLyricFetcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyrics: LyricRepository,
    private val matches: LocalLyricMatchRepository,
) {
    suspend fun need(target: SongInfo, enabled: Boolean, preferWord: Boolean,
        refreshAuto: Boolean): LocalMediaLyricNeed {
        require(target.type == SongType.LOCAL)
        if (!enabled) return LocalMediaLyricNeed.NONE
        val record = matches.getStored(target)
        val current = lyrics.loadLyrics(target)
        return LocalMediaResourcePolicy.lyricNeed(current,
            manual = record?.method == LocalMediaMatchMethod.MANUAL,
            automatic = current.source == "local_auto",
            enabled = enabled, preferWord = preferWord, refreshAuto = refreshAuto)
    }

    /** 复用统一音源歌词入口；仅成功校验且身份未变化时才持久化。 */
    suspend fun fetchAndSave(target: SongInfo, source: SongInfo, need: LocalMediaLyricNeed,
        method: LocalMediaMatchMethod, score: Double?, signature: String,
        canCommit: () -> Boolean = { true }, onSaved: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        require(target.type == SongType.LOCAL && signature.isNotBlank())
        if (need == LocalMediaLyricNeed.NONE) return@withContext false
        val raw = lyrics.fetchMatchCandidate(source, directOnly = true) ?: return@withContext false
        if (!LocalMediaResourcePolicy.validLyric(raw, need, target.durationMs)) return@withContext false
        val job = currentCoroutineContext()
        job.ensureActive()
        val guard = {
            job.ensureActive()
            canCommit() && LocalFileSignature.reference(context, target.id) == signature
        }
        if (method == LocalMediaMatchMethod.MANUAL) matches.saveConfirmed(target, source, raw, signature, guard, onSaved)
        else matches.saveAutomatic(target, source, raw, method, score, signature, guard, onSaved)
    }
}
