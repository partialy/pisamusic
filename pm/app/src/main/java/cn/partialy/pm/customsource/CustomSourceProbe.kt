package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.model.CustomSourceLimits
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.runtime.IsolatedRuntimeClient
import cn.partialy.pm.customsource.runtime.LxRuntimeRequest
import cn.partialy.pm.customsource.runtime.RuntimeScheduler
import cn.partialy.pm.customsource.storage.CustomSourceStore
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.metadata.ExactSongMetadataRepository
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.repository.KgRepository
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.TimeSource

data class CustomSourceProbeAttempt(val elapsedMs: Long, val failure: String?)
data class CustomSourcePlatformProbe(val source: String, val attempts: List<CustomSourceProbeAttempt>)

/** 仅验证脚本能否返回合规格式的链接。探测请求不参与正式取链路由及熔断统计。 */
class CustomSourceProbe @Inject constructor(
    private val store: CustomSourceStore,
    private val runtime: IsolatedRuntimeClient,
    private val kg: KgRepository,
    private val exact: ExactSongMetadataRepository,
    private val music: MusicServiceRepository,
) {
    private data class Sample(val name: String, val artist: String, val ids: Map<String, String>)

    private val gson = Gson()
    private val samples = listOf(
        Sample("我好想你", "苏打绿", mapOf(
            "wy" to "2652647276", "kg" to "55FEA1927AC4D460F6EB3B9262AC9981",
            "tx" to "004Hy0mj2EEvtO", "mg" to "600930000001545267", "kw" to "5886465",
        )),
        Sample("海阔天空", "Beyond", mapOf(
            "wy" to "1357375695", "kg" to "C41E80A18D1448FA47086372999C7F43",
            "tx" to "001yS0N33yPm1B", "mg" to "600914000002771266", "kw" to "5886682",
        )),
        Sample("幻听", "许嵩", mapOf(
            "wy" to "167655", "kg" to "24F5E7555646965CD7D1A924452B3300",
            "tx" to "003MUDkf30pS5B", "mg" to "600928000000739579", "kw" to "1245780",
        )),
    )

    suspend fun run(record: CustomSourceRecord): List<CustomSourcePlatformProbe> {
        requireCurrent(record)
        val script = store.readCode(record.id)
        check(RuntimeScheduler.fingerprint(script) == record.sha256) { "ROUTE_CHANGED" }
        requireCurrent(record)
        val results = record.capabilities.distinctBy { it.source }.map { capability ->
            val quality = CustomSourceLimits.qualities.first { it in capability.qualities }
            val attempts = mutableListOf<CustomSourceProbeAttempt>()
            for (sample in samples.shuffled().take(2)) {
                requireCurrent(record)
                val request = requestFor(capability.source, quality, sample)
                requireCurrent(record)
                val started = TimeSource.Monotonic.markNow()
                val failure = try {
                    val result = runtime.run(script, request, network = true)
                    if (result.url.isNullOrBlank()) "未取得播放链接" else null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    when (CustomSourceErrors.runtimeCode(error)) {
                        "SCRIPT_TIMEOUT", "HTTP_TIMEOUT" -> "超时"
                        "HTTP_NETWORK_ERROR" -> "网络无法连接"
                        "INVALID_MEDIA_URL", "NO_RESOURCE" -> "未取得播放链接"
                        else -> CustomSourceErrors.describe(error).lineSequence().first()
                    }
                }
                requireCurrent(record)
                attempts += CustomSourceProbeAttempt(started.elapsedNow().inWholeMilliseconds, failure)
                if (failure == null) break
            }
            CustomSourcePlatformProbe(capability.source, attempts.toList())
        }
        return results
    }

    private fun requireCurrent(record: CustomSourceRecord) {
        check(store.snapshot().scripts.any { it.id == record.id && it.sha256 == record.sha256 }) { "ROUTE_CHANGED" }
    }

    private suspend fun requestFor(source: String, quality: String, sample: Sample): LxRuntimeRequest {
        val id = sample.ids.getValue(source)
        val info = mutableMapOf<String, Any?>(
            "source" to source, "name" to sample.name, "singer" to sample.artist, "albumName" to "",
        )
        when (source) {
            "kg" -> info["hash"] = id
            "mg" -> info["copyrightId"] = id
            else -> info["songmid"] = id
        }
        val fields = withTimeoutOrNull(3_000L) {
            try {
                lookupFields(source, id, sample.name, quality)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
        }.orEmpty()
        info.putAll(fields.filterKeys { it != "qualityHash" })
        val qualityInfo = mapOf("size" to null) + fields["qualityHash"]?.let { mapOf("hash" to it) }.orEmpty()
        info["types"] = listOf(qualityInfo + ("type" to quality))
        info["_types"] = mapOf(quality to qualityInfo)
        return LxRuntimeRequest(source, quality, gson.toJson(info))
    }

    private suspend fun lookupFields(source: String, id: String, name: String, quality: String): Map<String, String> {
        return when (source) {
            "kg" -> {
                if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH)) return emptyMap()
                val row = kg.searchRawSongsForMetadata(name, 20).getOrThrow().lists.firstOrNull { item ->
                    listOf(item.fileHash, item.hqFileHash, item.sqFileHash, item.resFileHash, item.superFileHash)
                        .any { it.equals(id, ignoreCase = true) }
                }
                val hash = when (quality) {
                    "128k" -> row?.fileHash
                    "320k" -> row?.hqFileHash
                    "flac" -> row?.sqFileHash
                    "flac24bit" -> row?.resFileHash
                    else -> null
                }
                mapOf("songmid" to row?.audioId, "qualityHash" to hash)
                    .filterValues { !it.isNullOrBlank() }.mapValues { (_, value) -> requireNotNull(value) }
            }
            "tx" -> exact.resolve(SongType.QQ, id, capability = MusicCapability.PLAY)
                .musicServiceExtra?.get("media_mid")?.let { mapOf("strMediaMid" to it) }.orEmpty()
            "mg" -> {
                val runtime = music.runtimeFor(MusicServiceSource.MIGU, MusicCapability.SEARCH) ?: return emptyMap()
                music.search(MusicServiceSource.MIGU, name, 1, 20, runtime).firstNotNullOfOrNull { row ->
                    val extra = row.toSongInfo().musicServiceExtra
                    extra?.get("song_id")?.takeIf { extra["copyright_id"] == id }
                }?.let { mapOf("songmid" to it) }.orEmpty()
            }
            else -> emptyMap()
        }
    }
}
