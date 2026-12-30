package cn.partialy.pm.lyric

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.localmedia.LocalFileSignature
import cn.partialy.pm.localmedia.LocalMediaMatchMethod
import cn.partialy.pm.network.config.MusicSourceRuntime
import android.content.Context
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.cloudmusic.CloudMusicRepository
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskAvailability
import cn.partialy.pm.download.task.DownloadTaskRepository
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LyricRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaIndexDb: LocalMediaIndexDbStore,
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
    private val cloudMusicRepository: CloudMusicRepository,
    private val musicServiceRepository: MusicServiceRepository,
    private val downloadTaskRepository: DownloadTaskRepository,
    private val native: cn.partialy.pm.network.nativeapi.NativeMusicClient,
    private val qqNative: QqNativeClient,
    private val configManager: ConfigManager,
) {
    private val remoteLoads = LyricRequestCoalescer<LyricContent>()

    suspend fun loadLyrics(song: SongInfo): LyricContent = withContext(Dispatchers.IO) {
        if (song.type != SongType.LOCAL) {
            mediaIndexDb.getLocalLyricMatch(song)?.raw?.let(::validMatch)?.let { return@withContext it }
        }
        when {
            song.type == SongType.LOCAL -> loadLocalLyrics(song)
            !MusicSourceRuntime.can(song.type, MusicCapability.LYRICS) -> if (song.type == SongType.QQ) readBestRemoteCache(song) ?: LyricContent.noLyrics() else LyricContent.noLyrics()
            else -> remoteLoads.run("${song.type}_${song.id}") { loadRemoteLyrics(song) }
        }
    }

    private suspend fun loadLocalLyrics(song: SongInfo): LyricContent {
        val signature = LocalFileSignature.reference(context, song.id)
        val record = mediaIndexDb.getLocalLyricMatch(song)
        val matched = record?.takeIf {
            (it.method == LocalMediaMatchMethod.MANUAL && it.fileSignature == null) ||
                (it.fileSignature != null && it.fileSignature == signature)
        }?.let { validMatch(it.raw) }
        if (record?.method == LocalMediaMatchMethod.MANUAL && matched != null) return matched

        val download = DownloadTaskAvailability.findCompleted(context, song.id, downloadTaskRepository.tasks.value)
        // 同目录歌词可以独立于音频修改，每次装载都先检查。
        val sibling = readSiblingLyrics(song, download)
        if (sibling?.hasWordTiming == true) return sibling

        readIndexedWordLyrics(song, publishedOnly = true)?.let { return it }
        download?.finalReference?.takeIf { it != song.id }?.let { reference ->
            readIndexedWordLyrics(song.copy(id = reference), publishedOnly = true)?.let { return it }
        }

        val cached = mediaIndexDb.getLocalSourceLyric(song)
        val canReadSiblings = sibling?.hasLyrics == true || LocalLyricFileAccess.hasKnownParent(context, song.id)
        val cachedEmbedded = cached?.takeIf {
            signature != null && it.fileSignature == signature &&
                (it.source == "embedded" || it.lyric == LocalMediaIndexDbStore.LYRIC_VALUE_NONE)
        }
        val embedded = when {
            cachedEmbedded == null -> {
                val fresh = readEmbeddedLyrics(song)
                // 这个负缓存只表示当前音频没有内嵌词。外置歌词在缓存之前检查。
                if (signature != null && LocalFileSignature.reference(context, song.id) == signature &&
                    (fresh != null || cached == null || cached.source == "embedded" || cached.source == "none" ||
                        (canReadSiblings && cached.source.startsWith("sibling_")))
                ) {
                    mediaIndexDb.upsertLocalSourceLyric(
                        song, fresh?.rawText ?: LocalMediaIndexDbStore.LYRIC_VALUE_NONE,
                        fresh?.source ?: "none", signature,
                    )
                }
                fresh
            }
            cachedEmbedded.lyric == LocalMediaIndexDbStore.LYRIC_VALUE_NONE -> null
            else -> parseCachedLyrics(song, cachedEmbedded.lyric, cachedEmbedded.source).takeIf { it.hasLyrics }
        }

        if (embedded?.hasWordTiming == true) return embedded
        if (matched?.hasWordTiming == true) return matched
        if (sibling?.hasLyrics == true) return sibling
        if (embedded != null) return embedded

        if (!canReadSiblings) readIndexedWordLyrics(song)?.let { return it }
        if (cached != null && cached.source != "embedded" && cached.source != "none" &&
            (!canReadSiblings || !cached.source.startsWith("sibling_")) &&
            (cached.fileSignature == null || cached.fileSignature == signature)
        ) {
            parseCachedLyrics(song, cached.lyric, cached.source).takeIf { it.hasLyrics }?.let { return it }
        }
        readLegacyLocalCache(song)?.let { return it }
        return matched ?: sibling ?: LyricContent.noLyrics()
    }

    private fun readIndexedWordLyrics(song: SongInfo, publishedOnly: Boolean = false): LyricContent? {
        val entry = mediaIndexDb.getWordLyricIndex(song) ?: return null
        if (publishedOnly && !entry.source.startsWith("download_") && !entry.source.startsWith("repair_")) return null
        val parsed = LyricParser.parseBest(entry.lyric, source = entry.source)
        return parsed.takeIf { it.hasWordTiming }
    }

    private fun readEmbeddedLyrics(song: SongInfo): LyricContent? {
        val text = LocalLyricFileAccess.embeddedText(context, song.id)
        return LyricParser.parseBest(text, source = "embedded").takeIf { it.hasLyrics }
    }

    private fun readSiblingLyrics(song: SongInfo, download: DownloadTask?): LyricContent? {
        var lineLyrics: LyricContent? = null
        var unparsed: LyricContent? = null
        val candidates = listOf(
            SiblingLyricCandidate("krc", LyricFormat.KRC),
            SiblingLyricCandidate("yrc", LyricFormat.YRC),
            SiblingLyricCandidate("lrc", LyricFormat.LRC),
            SiblingLyricCandidate("txt", LyricFormat.NONE),
        )
        for (candidate in candidates) {
            if (lineLyrics != null && (candidate.format == LyricFormat.LRC || candidate.format == LyricFormat.NONE)) break
            val text = LocalLyricFileAccess.siblingText(context, song.id, candidate.extension, download)
            if (text.isBlank()) continue

            val source = "sibling_${candidate.extension}"
            val content = if (candidate.format == LyricFormat.NONE) {
                parsePlainText(text, source)
            } else {
                LyricParser.parseContent(RawLyric(text, candidate.format, source))
            }
            if (!content.hasLyrics) {
                if (unparsed == null) unparsed = content.takeIf { it.rawLyric != null }
                continue
            }

            if (content.hasWordTiming) return content
            if (lineLyrics == null) lineLyrics = content
        }
        return lineLyrics ?: unparsed
    }

    private fun readIndexedLyrics(song: SongInfo): LyricContent? {
        val entry = mediaIndexDb.getLyricIndex(song) ?: return null
        val content = parseCachedLyrics(song, entry.lyric, entry.source)
        return content.takeIf { it.hasLyrics }
    }

    private fun readLegacyLocalCache(song: SongInfo): LyricContent? {
        val text = try {
            val cacheFile = LocalLyricFileAccess.cacheFile(context, song.id)
            if (cacheFile.exists()) cacheFile.readText() else ""
        } catch (_: Exception) {
            ""
        }.trim()
        val content = parseCachedLyrics(song, text, source = "legacy_file")
        if (!content.hasLyrics) return null
        mediaIndexDb.upsertLyric(song, text, source = content.source)
        return content
    }

    private suspend fun loadRemoteLyrics(song: SongInfo): LyricContent {
        val cached = readBestRemoteCache(song)
        if (song.type == SongType.QQ) {
            if (cached?.source == QQLyricParser.SOURCE_V2) return cached
            val fetched = fetchRemoteLyrics(song)
            return if (fetched.hasLyrics) fetched else cached ?: fetched
        }
        val needsWyUpgrade = song.type == SongType.WY && cached != null && !cached.source.endsWith(WY_V2_SOURCE_SUFFIX)
        if (cached?.hasWordTiming == true && !needsWyUpgrade) return cached
        if (cached != null && MusicServiceSource.forSongType(song.type) != null) return cached

        val fetched = fetchRemoteLyrics(song)
        if (fetched.hasLyrics) return fetched

        return cached ?: fetched
    }

    private fun readBestRemoteCache(song: SongInfo): LyricContent? {
        val indexed = readIndexedLyrics(song)
        if (indexed?.hasWordTiming == true) return indexed

        val legacy = readLegacyRemoteCache(song)
        return indexed ?: legacy
    }

    private fun readLegacyRemoteCache(song: SongInfo): LyricContent? {
        if (MusicServiceSource.forSongType(song.type) != null) return null
        val cacheFile = File(context.cacheDir, "${song.type.name}_${song.id}")
        if (!cacheFile.exists()) return null
        val text = runCatching { cacheFile.readText() }.getOrDefault("").trim()
        val content = parseCachedLyrics(song, text, source = "legacy_file")
        if (!content.hasLyrics) return null
        mediaIndexDb.upsertLyric(song, text, source = content.source)
        return content
    }

    private fun parseCachedLyrics(song: SongInfo, text: String, source: String): LyricContent {
        decodeCachedBundle(song, text, source)?.let { bundled ->
            val parsed = LyricParser.parseContent(bundled)
            return if (parsed.hasLyrics) parsed else LyricContent.noLyrics()
        }
        if (song.type == SongType.QQ && source != QQLyricParser.SOURCE_V2 && source != QQLyricParser.SOURCE_LEGACY) {
            return QQLyricParser.legacy(text)?.let(LyricParser::parseContent) ?: LyricContent.noLyrics()
        }
        val parsed = LyricParser.parseBest(text, source)
        return if (song.type == SongType.CLOUD && !parsed.hasLyrics) {
            parsePlainText(text, source = "cloud_txt")
        } else {
            parsed
        }
    }

    suspend fun fetchLyricVariants(song: SongInfo, directOnly: Boolean = false): LyricVariants {
        val type = song.type
        if (type !in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)) {
            val raw = when (type) {
                SongType.KW, SongType.SODA, SongType.MIGU, SongType.FIVESING, SongType.JOOX -> musicServiceRepository.getLyrics(song)
                else -> null
            } ?: return LyricVariants.EMPTY
            return if (raw.format == LyricFormat.KRC || raw.format == LyricFormat.YRC) {
                LyricVariants(word = raw)
            } else {
                LyricVariants(line = raw)
            }
        }
        val ticket = configManager.musicApiRouteTicket()
        val canonical = type.toCanonicalSource()
        val decision = MusicApiRoutePolicy.decide(ticket, canonical, MusicApiOperation.LYRICS, directOnly)
        logMusicApiRoute(ticket, canonical, MusicApiOperation.LYRICS, decision.route, protocolSource = decision.protocolSource)
        if (decision.route == MusicApiRoute.DIRECT) {
            val result = when (type) {
                SongType.KG, SongType.KGL, SongType.WY -> native.lyricVariants(song, decision.cacheNamespace)
                SongType.QQ -> {
                    val raw = qqNative.lyrics(song, decision.cacheNamespace) ?: return LyricVariants.EMPTY.also {
                        if (!directOnly) configManager.requireMusicApiRouteCurrent(ticket)
                    }
                    if (raw.format == LyricFormat.YRC) {
                        val lineText = QQLyricParser.toLrc(LyricParser.parseContent(raw).lines)
                        LyricVariants(word = raw, line = lineText.takeIf { it.isNotBlank() }?.let { raw.copy(text = it, format = LyricFormat.LRC) })
                    } else {
                        LyricVariants(line = raw)
                    }
                }
                else -> LyricVariants.EMPTY
            }
            if (!directOnly) configManager.requireMusicApiRouteCurrent(ticket)
            return result
        }
        val result = when (type) {
            SongType.KG, SongType.KGL -> kgRepository.getLyricVariants(song.id).getOrNull() ?: LyricVariants.EMPTY
            SongType.WY -> song.id.toLongOrNull()?.let { wyRepository.getLyricVariants(it).getOrNull() } ?: LyricVariants.EMPTY
            SongType.QQ -> {
                val raw = musicServiceRepository.getLyrics(song) ?: return LyricVariants.EMPTY.also {
                    configManager.requireMusicApiRouteCurrent(ticket)
                }
                if (raw.format == LyricFormat.YRC) {
                    val lineText = QQLyricParser.toLrc(LyricParser.parseContent(raw).lines)
                    LyricVariants(word = raw, line = lineText.takeIf { it.isNotBlank() }?.let { raw.copy(text = it, format = LyricFormat.LRC) })
                } else {
                    LyricVariants(line = raw)
                }
            }
            else -> LyricVariants.EMPTY
        }
        configManager.requireMusicApiRouteCurrent(ticket)
        return result
    }

    private suspend fun requestRawLyrics(song: SongInfo, directOnly: Boolean = false): RawLyric? {
        if (song.type in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)) {
            val variants = fetchLyricVariants(song, directOnly)
            return variants.word ?: variants.line
        }
        return when (song.type) {
            SongType.KW, SongType.SODA, SongType.MIGU, SongType.FIVESING, SongType.JOOX -> musicServiceRepository.getLyrics(song)
            else -> null
        }
    }
    suspend fun fetchMatchCandidate(song: SongInfo, directOnly: Boolean = false): RawLyric? = withContext(Dispatchers.IO) {
        if (song.type == SongType.LOCAL || !MusicSourceRuntime.can(song.type, MusicCapability.LYRICS)) return@withContext null
        val raw = requestRawLyrics(song, directOnly) ?: return@withContext null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        raw.takeIf { validMatch(it) != null }
    }
    private suspend fun fetchRemoteLyrics(song: SongInfo): LyricContent {
        if (song.type == SongType.CLOUD) return fetchCloudLyrics(song)
        val raw = try { requestRawLyrics(song) } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null } ?: return LyricContent.noLyrics()
        val cacheSource = if (song.type == SongType.WY) "${raw.source}$WY_V2_SOURCE_SUFFIX" else raw.source
        val content = LyricParser.parseContent(raw.copy(source = cacheSource))
        if (content.hasLyrics) {
            runCatching {
                val cachedText = encodeCacheText(song, raw)
                if (MusicServiceSource.forSongType(song.type) == null) File(context.cacheDir, "${song.type.name}_${song.id}").writeText(cachedText)
                mediaIndexDb.upsertLyric(song, cachedText, source = cacheSource)
            }
        }
        return content
    }

    private fun encodeCacheText(song: SongInfo, raw: RawLyric): String {
        val hasSecondary = !raw.translatedText.isNullOrBlank() || !raw.romanText.isNullOrBlank()
        if (song.type != SongType.WY && !hasSecondary) return raw.text
        val bundle = WyLyricCacheBundle(
            format = raw.format.name,
            text = raw.text,
            translatedText = raw.translatedText,
            romanText = raw.romanText,
        )
        return WY_CACHE_BUNDLE_PREFIX + cacheGson.toJson(bundle)
    }

    private fun decodeCachedBundle(song: SongInfo, stored: String, source: String): RawLyric? {
        if (!stored.startsWith(WY_CACHE_BUNDLE_PREFIX)) return null
        val json = stored.removePrefix(WY_CACHE_BUNDLE_PREFIX)
        return runCatching {
            val bundle = cacheGson.fromJson(json, WyLyricCacheBundle::class.java) ?: return null
            val format = runCatching { LyricFormat.valueOf(bundle.format) }.getOrDefault(LyricFormat.LRC)
            val resolvedSource = if (song.type == SongType.WY && !source.endsWith(WY_V2_SOURCE_SUFFIX)) {
                "$source$WY_V2_SOURCE_SUFFIX"
            } else {
                source
            }
            RawLyric(
                text = bundle.text,
                format = format,
                source = resolvedSource,
                translatedText = bundle.translatedText,
                romanText = bundle.romanText,
            )
        }.getOrNull()
    }

    private suspend fun fetchCloudLyrics(song: SongInfo): LyricContent {
        if (!song.playable) return LyricContent.noLyrics()
        return try {
            val resource = cloudMusicRepository.getLyricsResource(song.id)
            val text = cloudMusicRepository.fetchLyricsText(resource).trim()
            if (text.isBlank()) return LyricContent.noLyrics()
            // 旧资源可能把纯文本标成 LRC，或把带时间轴歌词标成 TXT；以内容为准。
            val timed = LyricParser.parseBest(text, source = "cloud")
            val content = if (timed.hasLyrics) timed else parsePlainText(text, source = "cloud_txt")
            if (content.hasLyrics) {
                runCatching {
                    File(context.cacheDir, "${song.type.name}_${song.id}").writeText(text)
                    mediaIndexDb.upsertLyric(song, text, source = content.source)
                }
            }
            content
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            LyricContent.noLyrics()
        }
    }

    /** 纯文本歌词没有时间轴，按行合成稳定的 5 秒区间以复用现有歌词组件。 */
    private fun parsePlainText(text: String, source: String): LyricContent {
        val lines = text.lineSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .mapIndexed { index, line ->
                val start = index * CLOUD_TEXT_LINE_DURATION_MS
                val end = start + CLOUD_TEXT_LINE_DURATION_MS
                LyricLine(
                    words = listOf(LyricWord(start, end, line)),
                    startTime = start,
                    endTime = end,
                )
            }
            .toList()
        return if (lines.isEmpty()) {
            LyricContent.noLyrics()
        } else {
            LyricContent(
                rawText = text,
                format = LyricFormat.NONE,
                source = source,
                lines = lines,
            )
        }
    }

    private companion object {
        const val CLOUD_TEXT_LINE_DURATION_MS = 5_000L
        const val WY_CACHE_BUNDLE_PREFIX = "PM_WY_LYRIC_V1:"
        const val WY_V2_SOURCE_SUFFIX = "_v2"
        val cacheGson = Gson()
    }

    private data class WyLyricCacheBundle(
        val format: String,
        val text: String,
        val translatedText: String? = null,
        val romanText: String? = null,
    )

    private data class SiblingLyricCandidate(
        val extension: String,
        val format: LyricFormat,
    )
}
