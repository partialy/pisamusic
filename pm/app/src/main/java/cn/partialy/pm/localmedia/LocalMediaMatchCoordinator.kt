package cn.partialy.pm.localmedia

import android.content.Context
import cn.partialy.pm.download.CoverRateLimitException
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalSongStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class LocalMediaMatchCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val songs: LocalSongStore,
    private val tasks: LocalMediaMatchTaskStore,
    private val sources: LocalMediaSourceResolver,
    private val lyrics: LocalMediaLyricFetcher,
    private val covers: LocalMediaCoverRepository,
    private val coverFetcher: LocalMediaCoverFetcher,
) {
    private val drainLock = Mutex()

    /** One bounded Worker invocation, at most three songs/requests in parallel, even across generations. */
    internal suspend fun drain(id: String, generation: Long): LocalMediaDrainResult = withContext(Dispatchers.IO) {
        drainLock.withLock {
            if (!tasks.begin(id, generation)) return@withLock LocalMediaDrainResult.DONE
            val job = tasks.getJob(id) ?: return@withLock LocalMediaDrainResult.DONE
            try {
                withTimeoutOrNull(6 * 60_000L) {
                    coroutineScope {
                        List(LocalMediaTaskPolicy.CONCURRENCY) {
                            async {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val item = tasks.claim(id, generation) ?: break
                                    process(job, item)
                                }
                            }
                        }.awaitAll()
                    }
                }
                tasks.finishOrWait(id, generation)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { tasks.releaseInterrupted(id, generation) }
                throw e
            }
        }
    }

    private suspend fun process(job: LocalMediaMatchJob, claimed: LocalMediaMatchItem) {
        val started = android.os.SystemClock.elapsedRealtime()
        var item = claimed
        var lyric = item.lyric
        var cover = item.cover
        val coroutine = currentCoroutineContext()
        fun guard(): Boolean {
            coroutine.ensureActive()
            return tasks.canCommit(item) && songs.queryTrackById(item.recordId)?.song?.id?.let {
                LocalMediaIndexDbStore.mediaKey(cn.partialy.pm.model.SongType.LOCAL, it) == item.songKey
            } == true
        }
        fun checkpoint(): Boolean = tasks.update(item, lyric = lyric, cover = cover)
        fun fail(code: String) {
            if (!lyric.done) lyric = LocalMediaResourceState.FAILED
            if (!cover.done) cover = LocalMediaResourceState.FAILED
            tasks.update(item, lyric = lyric, cover = cover, state = LocalMediaTaskPolicy.finalState(lyric, cover), error = code)
        }
        try {
            val track = songs.queryTrackById(item.recordId)
            if (track == null || LocalMediaIndexDbStore.mediaKey(track.song.type, track.song.id) != item.songKey) {
                fail("FILE_CHANGED"); return
            }
            val target = track.song
            val signature = LocalFileSignature.reference(context, track.reference)
            if (signature == null) { fail("FILE_UNREADABLE"); return }
            if (item.signature != null && item.signature != signature) { fail("FILE_CHANGED"); return }
            item = item.copy(signature = signature)
            if (!checkpoint()) return
            val chosen = tasks.chosenCandidate(item)
            val need = if (lyric.done) LocalMediaLyricNeed.NONE else lyrics.need(target, job.options.lyrics,
                job.options.preferWord, job.options.refreshAuto)
            if (!lyric.done && need == LocalMediaLyricNeed.NONE) lyric = LocalMediaResourceState.SKIPPED
            if (!cover.done && (!job.options.covers || !covers.needsCover(target, job.options.refreshAuto))) {
                cover = LocalMediaResourceState.SKIPPED
            }
            if (!checkpoint()) return
            if (lyric.done && cover.done) {
                tasks.update(item, lyric = lyric, cover = cover, state = LocalMediaTaskPolicy.finalState(lyric, cover))
                return
            }

            val attemptedLyrics = hashSetOf<String>()
            val attemptedCovers = hashSetOf<String>()
            fun sourceKey(song: SongInfo) = song.type.name + ":" +
                if (song.type == cn.partialy.pm.model.SongType.KG) song.id.lowercase(java.util.Locale.ROOT) else song.id
            suspend fun attemptResource(block: suspend () -> Boolean): Boolean {
                return try { block() } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    coroutine.ensureActive()
                    if (isLocalMediaRetryable(e) || e is android.database.sqlite.SQLiteException || isStorageFull(e)) throw e
                    false
                }
            }
            suspend fun apply(source: SongInfo, method: LocalMediaMatchMethod, score: Double?, tryLyric: Boolean, tryCover: Boolean) {
                if (!guard()) return
                val key = sourceKey(source)
                if (tryLyric && !lyric.done && need != LocalMediaLyricNeed.NONE && attemptedLyrics.add(key)) {
                    if (attemptResource { lyrics.fetchAndSave(target, source, need, method, score, signature, ::guard) {
                        tasks.markResourceSaved(item, true)
                        tasks.recordMatch(item,source,method,score,LocalMediaResourceState.SUCCESS,cover)
                    } }) {
                        lyric = LocalMediaResourceState.SUCCESS
                        checkpoint()
                    }
                }
                if (tryCover && !cover.done && source.coverUrl.isNotBlank() && attemptedCovers.add(key)) {
                    if (attemptResource { coverFetcher.fetchAndSave(target, source, method, signature, ::guard) {
                        tasks.markResourceSaved(item, false)
                        tasks.recordMatch(item,source,method,score,lyric,LocalMediaResourceState.SUCCESS)
                    } }) {
                        cover = LocalMediaResourceState.SUCCESS
                        checkpoint()
                    }
                }
            }

            var noCandidate = false
            if (chosen != null) {
                apply(chosen, LocalMediaMatchMethod.MANUAL, null, true, true)
            } else {
                val tag = sources.tag(track)
                if (tag.state == LocalSourceTagState.UNREADABLE || tag.state == LocalSourceTagState.UNKNOWN) {
                    fail("FILE_UNREADABLE"); return
                }
                // 标签直接取歌词；仅缺封面才调用精确详情，不为歌词强制增加详情请求。
                val tagged = sources.taggedSong(target, tag)
                if (tagged != null) {
                    apply(tagged, LocalMediaMatchMethod.TAG, null, true, false)
                    if (!cover.done) {
                        sources.exact(target, tag)?.let { apply(it, LocalMediaMatchMethod.TAG, null, !lyric.done, true) }
                    }
                }
                if (!lyric.done || !cover.done) {
                    when (val match = sources.searchKg(track)) {
                        is LocalMediaMatchResult.Matched -> apply(match.candidate.song, match.method,
                            match.candidate.score, true, true)
                        is LocalMediaMatchResult.NeedsConfirmation -> {
                            // 原音源已经保存的资源不参与候选确认。
                            if (!lyric.done) lyric = LocalMediaResourceState.WAITING_CONFIRMATION
                            if (!cover.done) cover = LocalMediaResourceState.WAITING_CONFIRMATION
                            tasks.saveCandidates(item, match.candidates, lyric, cover)
                            return
                        }
                        LocalMediaMatchResult.NotFound -> noCandidate = true
                    }
                }
            }
            if (!guard()) return
            if (LocalFileSignature.reference(context, track.reference) != signature) { fail("FILE_CHANGED"); return }
            // 手动匹配或外部刷新可能在取图取词期间完成；重新判断而非报错/覆盖。
            if (!lyric.done && lyrics.need(target, job.options.lyrics, job.options.preferWord,
                    job.options.refreshAuto) == LocalMediaLyricNeed.NONE) lyric = LocalMediaResourceState.SKIPPED
            if (!cover.done && !covers.needsCover(target, job.options.refreshAuto)) cover = LocalMediaResourceState.SKIPPED
            val error = when {
                noCandidate && (!lyric.done || !cover.done) -> "NO_CANDIDATE"
                !lyric.done && !cover.done -> "LYRIC_AND_COVER_NOT_FOUND"
                !lyric.done -> if (need == LocalMediaLyricNeed.WORD) "WORD_LYRIC_NOT_FOUND" else "LYRIC_NOT_FOUND"
                !cover.done -> "COVER_NOT_FOUND"
                else -> null
            }
            if (error != null) fail(error)
            else tasks.update(item, lyric = lyric, cover = cover, state = LocalMediaTaskPolicy.finalState(lyric, cover))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coroutine.ensureActive()
            if (!tasks.canCommit(item)) return
            if (isStorageFull(e)) {
                tasks.update(item, lyric = lyric, cover = cover, error = "STORAGE_FULL")
                tasks.pauseForStorage(item.jobId, item.generation)
                return
            }
            if (isLocalMediaRetryable(e) && item.attempt < LocalMediaTaskPolicy.MAX_RETRIES) {
                val now = System.currentTimeMillis()
                val retryAfter = generateSequence(e as Throwable) { it.cause?.takeIf { c -> c !== it } }.take(8)
                    .mapNotNull { when(it) {
                        is CoverRateLimitException -> it.retryAfter
                        is retrofit2.HttpException -> it.response()?.headers()?.get("Retry-After")
                        else -> null
                    } }.firstOrNull()?.let { retryAfterMillis(it, now) } ?: 0
                tasks.update(item, lyric = lyric, cover = cover, state = LocalMediaItemState.PENDING,
                    error = "NETWORK_RETRY", attempt = item.attempt + 1,
                    retryAt = LocalMediaTaskPolicy.retryAt(now, item.attempt, retryAfter))
            } else fail(when {
                e is LocalMediaSourceUnavailable -> "SOURCE_UNAVAILABLE"
                isLocalMediaRetryable(e) -> "NETWORK_FAILED"
                else -> "MATCH_FAILED"
            })
        } finally {
            // Only stable status/error, never song title, raw local path, lyrics, upstream URL or throwable.
            runCatching {
                val result = tasks.getItem(item.jobId,item.recordId)
                if (result != null && result.generation == item.generation) {
                    cn.partialy.pm.logging.PmLoggerRuntime.getOrNull()?.log(
                        category = cn.partialy.pm.logging.LogCategory.SOURCE_MATCH,
                        level = cn.partialy.pm.logging.LogLevel.INFO,
                        eventName = "local_media_match_item",
                        fields = mapOf("job_id" to item.jobId,"lyric_state" to result.lyric.name,
                            "cover_state" to result.cover.name,"attempt" to result.attempt),
                        outcome = result.state.name,
                        durationMs = android.os.SystemClock.elapsedRealtime() - started,
                        errorCode = result.error)
                }
            }
        }
    }

    private fun isStorageFull(error: Throwable): Boolean =
        generateSequence(error) { it.cause?.takeIf { c -> c !== it } }.take(8).any {
            it is android.database.sqlite.SQLiteFullException ||
                (it is IOException && (it.message.orEmpty().contains("ENOSPC", true) ||
                    it.message.orEmpty().contains("No space left", true)))
        }
}

internal fun retryAfterMillis(value: String, now: Long): Long {
    val seconds = value.trim().toLongOrNull()
    if (seconds != null) return seconds.coerceIn(0, 86_400) * 1000
    return runCatching {
        val timestamp = java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
        (timestamp - now).coerceIn(0, 86_400_000L)
    }.getOrDefault(0L)
}
