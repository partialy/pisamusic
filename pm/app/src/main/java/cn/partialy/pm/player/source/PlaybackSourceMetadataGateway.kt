package cn.partialy.pm.player.source

import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.repository.KgRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

interface PlaybackSourceMetadataGateway {
    fun canFetchMetadata(source: SongType): Boolean

    fun routeFingerprint(source: SongType): String

    suspend fun fetchKrmAudio(mixSongId: String): Result<KgKrmAudioResponse>

    suspend fun searchKgForHash(keyword: String, limit: Int): Result<List<SearchSongInfo>>

    suspend fun fetchArtistDetail(authorId: String): Result<KgArtistDetailResponse>
}

@Singleton
class DefaultPlaybackSourceMetadataGateway @Inject constructor(
    private val kgRepository: KgRepository,
    private val configManager: ConfigManager,
) : PlaybackSourceMetadataGateway {

    override fun canFetchMetadata(source: SongType): Boolean {
        if (source != SongType.KG) return false
        if (configManager.isLocalMode()) return false
        if (!cn.partialy.pm.network.config.MusicSourceRuntime.can(source, cn.partialy.pm.network.config.MusicCapability.SEARCH)) return false
        return configManager.musicApiRouteTicket().mode == "direct" || configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl.isNotBlank()
    }

    override fun routeFingerprint(source: SongType): String {
        val kgBase = configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl
        return sha256Hex("metadata|${source.name}|$kgBase|${configManager.musicApiRouteTicket().cacheSuffix}")
    }

    override suspend fun fetchKrmAudio(mixSongId: String): Result<KgKrmAudioResponse> =
        kgRepository.getKrmAudio(albumAudioId = mixSongId)

    override suspend fun searchKgForHash(keyword: String, limit: Int): Result<List<SearchSongInfo>> =
        kgRepository.searchRawSongsForMetadata(keyword = keyword, pagesize = limit)
            .map { it.lists }

    override suspend fun fetchArtistDetail(authorId: String): Result<KgArtistDetailResponse> =
        kgRepository.getArtistDetail(authorId = authorId)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackSourceMetadataGatewayModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackSourceMetadataGateway(
        impl: DefaultPlaybackSourceMetadataGateway,
    ): PlaybackSourceMetadataGateway
}
