package cn.partialy.pm.localmedia

import android.content.Context
import android.net.Uri
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskAvailability
import cn.partialy.pm.download.task.DownloadedMusicCatalog
import cn.partialy.pm.download.task.UriRepairJournal
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.qq.isValidQqSongMid
import cn.partialy.pm.ui.local.LocalTrackMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** 本地播放保留原引用，在线操作仅使用独立的原曲快照。 */
class LocalOnlineSongResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tags: LocalSourceTagResolver,
    private val downloads: DownloadedMusicCatalog,
) {
    internal data class LocalQualities(
        val format: String?,
        private val downloadedKeys: Set<String>,
        private val requestedKeys: Set<String>,
    ) {
        fun hasQuality(key: String): Boolean = comparableQualityKey(key) in downloadedKeys
        fun hasCompletedRequest(key: String): Boolean = comparableQualityKey(key) in requestedKeys
    }

    internal suspend fun resolve(song: SongInfo): SongInfo? {
        if (song.type != SongType.LOCAL) return song
        if (MusicSourceRuntime.isLocalMode() || !song.availableForPlayback) return null
        return withContext(Dispatchers.IO) {
            val reference = audioReference(song) ?: return@withContext null
            val tasks = downloads.completedTasks()
            val lease = DownloadReferenceLeases.read(context, reference) ?: return@withContext null
            lease.use {
                val before = LocalFileSignature.reference(context, reference)
                if (UriRepairJournal.hasUnresolved(context, reference) ||
                    !runCatching { DownloadReadAccess.openInput(context, reference).use { it.read() >= 0 } }.getOrDefault(false)
                ) return@withContext null

                val tag = tags.read(reference)
                val task = DownloadTaskAvailability.findCompleted(context, reference, tasks)
                val source = tag.source ?: task?.source
                val id = tag.songId ?: task?.songId
                if (source == null || id.isNullOrBlank() || tag.state == LocalSourceTagState.INVALID ||
                    !validOnlineId(source, id) || before != LocalFileSignature.reference(context, reference) ||
                    (tag.signature != null && tag.signature != before)
                ) return@withContext null
                val originalTask = task?.takeIf { it.matches(source, id) && downloads.isCurrentFile(it.id, it.finalReference.orEmpty()) }
                if (tag.state != LocalSourceTagState.PRESENT && originalTask == null) return@withContext null

                SongInfo(
                    id = originalTask?.songId ?: id,
                    type = source,
                    name = song.name,
                    artist = song.artist,
                    coverUrl = originalTask?.coverUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty(),
                    album = song.album,
                    duration = song.duration,
                    durationMs = song.durationMs,
                    musicServiceExtra = originalTask?.musicServiceExtra,
                    kgMixSongId = originalTask?.musicServiceExtra?.get("album_audio_id"),
                )
            }
        }
    }

    internal suspend fun localQualities(local: SongInfo, original: SongInfo): LocalQualities = withContext(Dispatchers.IO) {
        val reference = audioReference(local)
        val format = reference?.let { LocalTrackMetadata.probeGrade(context, it).grade?.label }
        val coroutine = currentCoroutineContext()
        val downloaded = mutableSetOf<String>()
        val requested = mutableSetOf<String>()
        for (task in downloads.completedTasks()) {
            coroutine.ensureActive()
            if (!task.matches(original.type, original.id)) continue
            val file = task.finalReference ?: continue
            val stat = DownloadTaskAvailability.stat(context, task)
            if (stat.availability != DownloadArtifactAvailability.AVAILABLE || stat.size == 0L ||
                !downloads.isCurrentFile(task.id, file)
            ) continue
            requested += comparableQualityKey(task.qualityKey)
            if (task.actualDownloadSource == null || task.actualDownloadSource == original.type) {
                downloaded += comparableQualityKey(task.actualDownloadQualityKey ?: task.qualityKey)
            }
        }
        LocalQualities(format, downloaded, requested)
    }

    private fun audioReference(song: SongInfo): String? {
        val reference = if (song.id.startsWith("file:")) Uri.parse(song.id).path ?: return null else song.id
        return reference.takeIf { DownloadReadAccess.isContent(it) || File(it).isAbsolute }
    }

    private fun DownloadTask.matches(type: SongType, id: String): Boolean =
        source == type && songId.equals(id, ignoreCase = type == SongType.KG || type == SongType.KGL)

    private fun validOnlineId(type: SongType, id: String): Boolean = when (type) {
        SongType.LOCAL -> false
        SongType.KG, SongType.KGL -> kgHash.matches(id)
        SongType.WY -> id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true
        SongType.QQ -> isValidQqSongMid(id) || (id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true)
        SongType.CLOUD -> cloudId.matches(id)
        else -> sourceId.matches(id)
    }

    private companion object {
        val kgHash = Regex("[A-Fa-f0-9]{32}")
        val cloudId = Regex("[A-Fa-f0-9]{8}(?:-[A-Fa-f0-9]{4}){3}-[A-Fa-f0-9]{12}")
        val sourceId = Regex("[A-Za-z0-9][A-Za-z0-9_.:=|-]{0,255}")

        fun comparableQualityKey(key: String): String = when (key) {
            "wy-br:128000" -> "wy-level:standard"
            "wy-br:192000" -> "wy-level:higher"
            "wy-br:320000" -> "wy-level:exhigh"
            "wy-br:999000" -> "wy-level:lossless"
            else -> key
        }
    }
}
