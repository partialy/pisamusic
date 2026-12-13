package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongType
import cn.partialy.pm.logging.trace.withPlaybackDiagnosticScope
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

interface PlaybackSourceSearchGateway {
    fun canSearchAndPlay(source: SongType): Boolean

    fun routeFingerprint(source: SongType): String

    suspend fun search(
        source: SongType,
        keyword: String,
        limit: Int,
    ): List<PlaybackMatchCandidate>
}

@Singleton
class DefaultPlaybackSourceSearchGateway @Inject constructor(
    private val songSearchRepository: SongSearchRepository,
    private val musicServiceRepository: MusicServiceRepository,
    private val configManager: ConfigManager,
) : PlaybackSourceSearchGateway {

    override fun canSearchAndPlay(source: SongType): Boolean {
        val runtime = configManager.getRuntimeBootstrapState()
        val localMode = configManager.isLocalMode()
        if (localMode) return false
        if (!MusicSourceRuntime.can(source, MusicCapability.PLAY, runtime, localMode)) return false
        return resolveSearchSource(source, runtime) != null
    }

    override fun routeFingerprint(source: SongType): String {
        val runtime = configManager.getRuntimeBootstrapState()
        val searchSource = resolveSearchSource(source, runtime)
        val msBase = if (source == SongType.KGL) MusicSourceRuntime.kgLiteServiceBaseUrl(runtime).orEmpty()
        else MusicServiceSource.forSongType(source)
            ?.let { musicServiceRepository.runtimeFor(it, MusicCapability.PLAY)?.endpoints?.msBaseUrl }
            .orEmpty()
        return sha256Hex("${source.name}|${searchSource?.name.orEmpty()}|$msBase")
    }

    override suspend fun search(
        source: SongType,
        keyword: String,
        limit: Int,
    ): List<PlaybackMatchCandidate> = withPlaybackDiagnosticScope("source_search", source.name) {
        val runtime = configManager.getRuntimeBootstrapState()
        val searchSource = resolveSearchSource(source, runtime) ?: return@withPlaybackDiagnosticScope emptyList()
        val serviceRuntime = searchSource.musicServiceSource?.let {
            musicServiceRepository.runtimeFor(it, MusicCapability.SEARCH)
        }
        val page = songSearchRepository.page(
            source = searchSource,
            keyword = keyword,
            page = 1,
            limit = limit,
            runtime = serviceRuntime,
            preview = true,
        )
        val routeId = routeFingerprint(source)
        page.rows.mapIndexed { index, row ->
            PlaybackMatchCandidate(
                stableId = row.stableId,
                source = row.source,
                playRef = row.playRef,
                title = row.title,
                artist = row.artist,
                durationSec = row.durationSec,
                album = row.album,
                musicServiceExtra = row.musicServiceExtra,
                routeIdentity = routeId,
                searchIndex = index,
                durationMs = row.durationMs,
                structuredArtists = row.structuredArtists,
            )
        }
    }

    private fun resolveSearchSource(
        source: SongType,
        runtime: ConfigManager.RuntimeBootstrapState,
    ): SearchSource? {
        return when (source) {
            SongType.KGL -> SearchSource.KGL.takeIf { MusicSourceRuntime.can(source, MusicCapability.SEARCH, runtime) }
            SongType.KW -> {
                if (musicServiceRepository.runtimeFor(MusicServiceSource.KUWO, MusicCapability.SEARCH) != null) {
                    SearchSource.KUWO_MUSIC_SERVICE
                } else {
                    null
                }
            }
            SongType.WY -> {
                if (MusicSourceRuntime.can(SongType.WY, MusicCapability.SEARCH, runtime, false)) {
                    SearchSource.WY
                } else {
                    null
                }
            }
            SongType.QQ -> {
                if (musicServiceRepository.runtimeFor(MusicServiceSource.QQ, MusicCapability.SEARCH) != null) {
                    SearchSource.QQ
                } else {
                    null
                }
            }
            else -> null
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackSourceSearchModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackSourceSearchGateway(
        impl: DefaultPlaybackSourceSearchGateway,
    ): PlaybackSourceSearchGateway
}
