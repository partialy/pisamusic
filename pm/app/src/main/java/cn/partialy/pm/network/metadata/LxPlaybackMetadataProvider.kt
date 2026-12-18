package cn.partialy.pm.network.metadata

import cn.partialy.pm.customsource.protocol.LxMetadataFacts
import cn.partialy.pm.customsource.protocol.LxMusicInfoAdapter
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.customsource.protocol.LxTrackFacts
import cn.partialy.pm.customsource.runtime.LxRuntimeRequest
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.repository.SongDownloadQualityRepository
import com.google.gson.GsonBuilder
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/** Uses existing metadata APIs only. This does not request an audio URL or grant playback permission. */
@Singleton
class LxPlaybackMetadataProvider @Inject constructor(
    private val kg:KgRepository,
    private val kw:KwRepository,
    private val qualities:SongDownloadQualityRepository,
    private val exact:ExactSongMetadataRepository,
    private val config:ConfigManager,
) {
    private val gson=GsonBuilder().serializeNulls().create()
    private fun checkAccess(song:SongInfo,capability:MusicCapability){
        check(!config.isLocalMode()&&song.availableForPlayback&&!song.isPersonalCloud&&MusicSourceRuntime.can(song.type,MusicCapability.PLAY)&&MusicSourceRuntime.can(song.type,capability)){"ACCESS_DENIED"}
    }
    private fun facts(song:SongInfo)=LxTrackFacts(
        source=song.type.toCanonicalSource(),id=song.id,name=song.name,singer=song.artist,
        album=song.album,durationMs=song.durationMs?.takeIf{it>0}?:song.duration?.takeIf{it>0}?.toLong()?.times(1000),
        coverUrl=song.coverUrl,extra=song.musicServiceExtra,qualityFacts=emptyList(),
    )
    suspend fun prepare(song:SongInfo,quality:String):LxRuntimeRequest {
        val source=LxProtocolAdapter.platform(song.type.toCanonicalSource())?:error("SOURCE_UNSUPPORTED")
        checkAccess(song,MusicCapability.PLAY)
        val evidence=try{
            when(song.type){
                SongType.KG->{
                    checkAccess(song,MusicCapability.SEARCH)
                    val name=song.name.trim().takeIf{it.isNotEmpty()}?:error("METADATA_INCOMPLETE")
                    val rows=kg.searchRawSongsForMetadata(name,20).getOrThrow().lists
                    val matched=rows.filter{song.kgMixSongId.isNullOrBlank()||it.mixSongId==song.kgMixSongId}
                    LxMetadataFacts.kg(facts(song),matched.map{gson.toJsonTree(it).asJsonObject})
                }
                SongType.WY,SongType.QQ->{
                    checkAccess(song,MusicCapability.QUALITY)
                    val current=if(song.type==SongType.QQ&&song.musicServiceExtra?.get("media_mid").isNullOrBlank()){
                        exact.resolve(song.type,song.id,song.name,MusicCapability.PLAY).also{
                            check(it.id==song.id){"METADATA_INCOMPLETE"}
                        }
                    }else song
                    LxMetadataFacts.dynamic(facts(current),qualities.query(current).values.toList())
                }
                SongType.KW->{
                    checkAccess(song,MusicCapability.SEARCH)
                    check(config.getRuntimeBootstrapState().musicSources?.kuwo?.legacySearch!=false){"ACCESS_DENIED"}
                    val rows=kw.search(song.name,1,20).getOrThrow().list
                    LxMetadataFacts.kw(facts(song),rows.map{gson.toJsonTree(it).asJsonObject})
                }
                // No verified per-song MG quality facts in the existing client response.
                else->error("METADATA_INCOMPLETE")
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){throw IllegalStateException(if(e.message=="ACCESS_DENIED")"ACCESS_DENIED" else "METADATA_INCOMPLETE")}
        checkAccess(song,MusicCapability.PLAY)
        return LxRuntimeRequest(source,quality,gson.toJson(LxMusicInfoAdapter.build(evidence,quality)))
    }
}
