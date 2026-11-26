package cn.partialy.pm.network.musicservice

import cn.partialy.pm.fault.PlaybackDiagnosticRequest
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException

enum class MusicServiceSource(
    val platform: String,
    val wireSource: String,
    val songType: SongType,
) {
    KUWO("kw", "kuwo", SongType.KW),
    QQ("qq", "qq", SongType.QQ),
}

@Singleton
class MusicServiceRepository @Inject constructor(
    private val api: MusicServiceApi,
    private val configManager: ConfigManager,
) {
    fun runtimeFor(source: MusicServiceSource): ConfigManager.RuntimeBootstrapState? {
        val snapshot = configManager.getRuntimeBootstrapState()
        return snapshot.takeIf { !configManager.isLocalMode() && source.platform in it.musicServiceSources }
    }

    suspend fun search(
        source: MusicServiceSource,
        keyword: String,
        page: Int,
        limit: Int,
        runtime: ConfigManager.RuntimeBootstrapState,
    ): List<SearchTrackRow> {
        require(keyword.isNotBlank() && page in 1..10_000 && limit in 1..200)
        require(!configManager.isLocalMode() && source.platform in runtime.musicServiceSources)
        val songs = api.search(runtime, source.platform, keyword.trim(), page, limit).checkedData().orEmpty()
        val rows = songs.mapNotNull { it.toSearchTrackRow(source) }
        if (songs.isNotEmpty() && rows.isEmpty()) {
            throw MusicServiceException("music-service 歌曲数据格式无效")
        }
        return rows
    }

    suspend fun getUrl(
        source: MusicServiceSource,
        songId: String,
        quality: String?,
        runtime: ConfigManager.RuntimeBootstrapState,
        diagnostic: PlaybackDiagnosticRequest? = null,
    ): String {
        val id = songId.trim()
        require(id.isNotBlank() && !configManager.isLocalMode() && source.platform in runtime.musicServiceSources)
        val path = if (quality == null) "api/v1/lib/song/url" else "api/v1/lib/song/url/quality"
        val request = MusicServiceUrlRequest(
            platform = source.platform,
            song = MusicServiceSongRef(
                id = id,
                source = source.wireSource,
                extra = if (source == MusicServiceSource.QQ) mapOf("songmid" to id) else null,
            ),
            quality = if (source == MusicServiceSource.KUWO && quality == "exhigh") "high" else quality,
        )
        val url = api.getUrl(path, runtime, request, diagnostic?.traceId, diagnostic?.methodName).checkedData()
        return url?.takeIf { it.toHttpUrlOrNull() != null }
            ?: throw MusicServiceException("music-service 未返回有效播放地址")
    }

    suspend fun listQualities(source: MusicServiceSource): List<MusicServiceQuality> {
        val runtime = runtimeFor(source) ?: return emptyList()
        return api.listQualities(runtime, source.platform).checkedData().orEmpty()
            .filter { !it.value.isNullOrBlank() && !it.label.isNullOrBlank() && !it.format.isNullOrBlank() }
    }
}

private fun MusicServiceSong.toSearchTrackRow(source: MusicServiceSource): SearchTrackRow? {
    if (this.source != source.wireSource || name.isNullOrBlank()) return null
    val sourceId = when (source) {
        MusicServiceSource.KUWO -> extra?.rid
        MusicServiceSource.QQ -> extra?.songmid
    }
    val playId = sourceId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        ?: id?.trim()?.takeIf { it.isNotEmpty() && it != "0" && (source != MusicServiceSource.QQ || !it.all(Char::isDigit)) }
        ?: return null
    return SearchTrackRow(
        stableId = "${source.platform}_$playId",
        title = name,
        artist = artist.orEmpty(),
        coverUrl = cover?.trim()?.takeIf { it.toHttpUrlOrNull() != null }.orEmpty(),
        durationSec = duration?.takeIf { it > 0 },
        source = source.songType,
        playRef = playId,
        album = album,
        showKuwoMusicServiceLabel = source == MusicServiceSource.KUWO,
    )
}

internal class MusicServiceException(message: String) : IllegalStateException(message)

private fun <T> MusicServiceResponse<T>.checkedData(): T? {
    if (code != 0 || success != true) throw MusicServiceException("music-service 请求失败（${code ?: "响应格式无效"}）")
    return data
}

internal fun Throwable.canFallbackFromMusicService(): Boolean = when (this) {
    is SocketTimeoutException, is SocketException, is UnknownHostException -> true
    is HttpException -> code() in 500..599
    else -> false
}
