package cn.partialy.pm.customsource.resolver

import android.content.Context
import cn.partialy.pm.customsource.CustomSourceManager
import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.model.*
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.metadata.LxPlaybackMetadataProvider
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.download.DownloadResolutionException
import cn.partialy.pm.download.DownloadFailureKind
import cn.partialy.pm.download.quota.DAILY_DOWNLOAD_LIMIT_EXCEEDED
import cn.partialy.pm.player.source.NoAvailableSourceException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class LocalResource(val url:String,val identity:String,val allowed:()->Boolean)
fun isLocalResourceIdentity(value:String?)=value?.matches(Regex("custom:[a-f0-9]{64}"))==true
fun canFallbackFromServer(error:Throwable):Boolean =
    GuestPlaybackQuotaException.find(error)?.exhausted==true ||
    (error is ConfigManager.ApiException && error.code==409 && error.errorKey in setOf(DAILY_DOWNLOAD_LIMIT_EXCEEDED,"DOWNLOAD_QUOTA_EXCEEDED")) ||
    NoAvailableSourceException.find(error)?.let{it.cause==null&&it.attempts.none{attempt->attempt.outcome in setOf("timeout","error","quality_changed_rejected")}}==true ||
    (error is DownloadResolutionException && error.kind==DownloadFailureKind.UNAVAILABLE)

/** Only confirmed no-resource responses permit a second Provider; a generic 502 is ambiguous. */
fun isExplicitNoMediaResponse(trace:cn.partialy.pm.fault.PlaybackRequestTrace?):Boolean {
    if(trace==null)return false
    val text=trace.errorMessage+" "+trace.responseBody
    return when(trace.responseCode){
        404->listOf("QQ 歌曲不存在或已下架","未找到对应的 QQ 歌曲信息","QQ 歌曲媒体标识缺失").any{text.contains(it)}
        502->listOf("没有可用的媒体链接","音源返回无效的媒体地址","音源刷新未返回可用链接").any{text.contains(it)}
        else->false
    }
}

@Singleton
class BusinessResourceRouting @Inject constructor(
    @ApplicationContext private val context:Context,
    private val manager:CustomSourceManager,
    private val metadata:LxPlaybackMetadataProvider,
    private val resolver:AuthorizedCustomSourceResolver,
){
    fun revision():Long=manager.snapshot().revision
    fun mode(song:SongInfo,purpose:ResourcePurpose):ProviderMode {
        if(!MusicSourceRuntime.isModuleEnabled("custom_source"))return ProviderMode.builtin
        if(song.isPersonalCloud||LxProtocolAdapter.platform(song.type.toCanonicalSource())==null)return ProviderMode.builtin
        val state=manager.snapshot()
        return if(state.enabled)state.modeFor(purpose)else ProviderMode.builtin
    }
    private fun quality(key:String):String?=when(key){
        "kg:128","wy-br:128000","wy-level:standard","kw:standard","qq:standard","migu:standard"->"128k"
        "kg:320","wy-br:320000","wy-level:exhigh","kw:exhigh","qq:high","migu:high"->"320k"
        "kg:flac","wy-level:lossless","kw:lossless","qq:lossless","migu:lossless"->"flac"
        "kg:high","wy-level:hires","kw:hires","qq:hires","migu:hires"->"flac24bit"
        else->null
    }
    suspend fun local(song:SongInfo,choice:DownloadQualityChoice,purpose:ResourcePurpose,lockedIdentity:String?=null):LocalResource? {
        val source=LxProtocolAdapter.platform(song.type.toCanonicalSource())
        val key=choice.toPlaybackQualityKey()
        val quality=quality(key)
        if(source==null||quality==null||song.isPersonalCloud){if(lockedIdentity!=null)throw ResourceResolveException("ROUTE_CHANGED");return null}
        val generation=AccountSessionStore.libraryGeneration
        fun allowed():Boolean{
            if(!MusicSourceRuntime.isModuleEnabled("custom_source"))return false
            if(generation!=AccountSessionStore.libraryGeneration||!song.availableForPlayback)return false
            val capability=if(purpose==ResourcePurpose.PLAY)MusicCapability.PLAY else MusicCapability.DOWNLOAD
            if(!MusicSourceRuntime.can(song.type,capability))return false
            val session=AccountSessionStore.read(context)
            val access=MusicQualityAccessState(session.loggedIn,session.vipActive)
            return if(purpose==ResourcePurpose.PLAY)MusicQualityAccessPolicy.isPlaybackChoiceAllowed(song.type,choice,access)
            else MusicQualityAccessPolicy.isChoiceAllowed(song.type,choice,access)
        }
        if(!allowed())throw ResourceResolveException("ACCESS_DENIED")
        fun identity(candidate:ResourceCandidate.Custom):String {
            val parts=listOf(candidate.id,candidate.sha256,song.type.toCanonicalSource(),song.id,key)
            return "custom:"+MessageDigest.getInstance("SHA-256").digest(parts.joinToString(""){"${it.length}:$it"}.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        }
        val candidates=CustomSourceCandidatePlanner.plan(manager.snapshot(),source,quality,true,purpose)
            .filterIsInstance<ResourceCandidate.Custom>().filter{lockedIdentity==null||identity(it)==lockedIdentity}
        if(candidates.isEmpty()){if(lockedIdentity!=null)throw ResourceResolveException("ROUTE_CHANGED");return null}
        val result=withTimeoutOrNull(CustomSourceLimits.TIMEOUT_MS){
            val request=try{metadata.prepare(song,quality)}catch(e:CancellationException){throw e}catch(e:Exception){
                if(!allowed())throw ResourceResolveException("ACCESS_DENIED")
                return@withTimeoutOrNull null
            }
            for(candidate in candidates){
                currentCoroutineContext().ensureActive()
                val current={
                    val state=manager.snapshot()
                    allowed()&&state.enabled&&state.modeFor(purpose)!=ProviderMode.builtin&&state.scripts.any{it.id==candidate.id&&it.sha256==candidate.sha256&&it.enabled}
                }
                try{
                    val url=resolver.resolve(candidate,request,CustomSourceLimits.TIMEOUT_MS,purpose){current()}
                    if(!current())throw ResourceResolveException("ROUTE_CHANGED")
                    return@withTimeoutOrNull LocalResource(url,identity(candidate),current)
                }catch(e:CancellationException){throw e}catch(e:Exception){
                    if(!allowed()||e.message in setOf("ACCESS_DENIED","AUTHORIZATION_REQUIRED"))throw ResourceResolveException("ACCESS_DENIED")
                }
            }
            null
        }
        if(result==null&&lockedIdentity!=null)throw ResourceResolveException("NO_RESOURCE")
        return result
    }
}
