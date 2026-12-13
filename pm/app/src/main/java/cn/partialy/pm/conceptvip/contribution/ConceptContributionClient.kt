package cn.partialy.pm.conceptvip.contribution

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.crypto.SystemEncryptionInterceptor
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.concurrent.TimeUnit

/** Explicit contribution only. No auth or request-body logging interceptors. */
internal class ConceptContributionClient(context:Context,private val discovery:ServiceDiscoveryManager){
    private val context=context.applicationContext
    private val store=ConceptVipAccountStore(this.context)
    private interface Api {
        @GET suspend fun get(@Url url:String,@Header("Authorization") token:String,@Header("Cache-Control") cache:String="no-store"):Response<JsonObject>
        @POST suspend fun post(@Url url:String,@Header("Authorization") token:String,@Body body:JsonObject,@Header("Cache-Control") cache:String="no-store"):Response<JsonObject>
        @PUT suspend fun put(@Url url:String,@Header("Authorization") token:String,@Body body:JsonObject,@Header("Cache-Control") cache:String="no-store"):Response<JsonObject>
    }
    private val api=Retrofit.Builder().baseUrl("https://system.runtime.invalid/")
        .client(OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(30,TimeUnit.SECONDS).addInterceptor(SystemEncryptionInterceptor()).build())
        .addConverterFactory(GsonConverterFactory.create()).build().create(Api::class.java)
    private fun origin():String{
        val url=discovery.resolveApiUrl("/").toHttpUrl()
        check(url.isHttps&&url.username.isEmpty()&&url.password.isEmpty()){"投稿要求 HTTPS"}
        return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
    }
    private data class AuthSnapshot(val owner:ContributionOwner,val token:String)
    private fun snapshot():AuthSnapshot{
        val generation=AccountSessionStore.libraryGeneration
        val session=AccountSessionStore.read(context)
        val origin=origin()
        check(generation==AccountSessionStore.libraryGeneration){"当前账号已变更"}
        check(session.loggedIn&&session.token.isNotBlank()&&session.user.id.isNotBlank()){"请先登录 Pisa Music"}
        return AuthSnapshot(ContributionOwner(session.user.id,generation,origin),session.token)
    }
    private fun owner()=snapshot().owner
    private suspend fun request(o:ContributionOwner,path:String,body:JsonObject?):JsonObject=send(o,path,body,false)
    private suspend fun put(o:ContributionOwner,path:String,body:JsonObject):JsonObject=send(o,path,body,true)
    private suspend fun send(o:ContributionOwner,path:String,body:JsonObject?,isPut:Boolean):JsonObject{
        val auth=snapshot()
        check(auth.owner==o){"当前账号或服务已变更"}
        val token="Bearer "+auth.token
        val url=o.origin+"/api/music-credentials"+path
        val response=try{if(isPut)api.put(url,token,requireNotNull(body))else if(body==null)api.get(url,token)else api.post(url,token,body)}
            catch(c:CancellationException){throw c}
            catch(_:Exception){error("请求结果未确认，请先查询状态")}
        check(owner()==o){"当前账号或服务已变更"}
        if(response.code()==404&&path.startsWith("/submissions/"))throw MissingSubmission()
        if(path.endsWith("/sync")&&response.code() in setOf(400,403,404,409,422))throw SyncRejected()
        if(path.endsWith("/sync-consent")&&response.code()==409)error("服务端刷新正在执行或凭据版本已变更，请重新查询")
        val raw=response.body()?:if(response.code()==422&&path=="/contribute")runCatching{
            JsonParser.parseString(response.errorBody()?.string()).asJsonObject
        }.getOrNull()else null
        val data=raw?.get("data")?.takeIf{it.isJsonObject}?.asJsonObject
        val success=raw?.get("success")?.let{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean&&it.asBoolean}==true
        check(data!=null&&((response.isSuccessful&&success)||response.code()==422)){"投稿服务暂不可用或未获授权"}
        return data
    }
    private val flow=ConceptContributionFlow(::owner,{uid->store.read().firstOrNull{it.userid==uid}?:error("本地账号不存在")},::request,journal=ConceptContributionJournal(this.context),put=::put)
    suspend fun status(uid:String)=withContext(Dispatchers.IO){flow.status(uid)}
    suspend fun syncState(uid:String)=withContext(Dispatchers.IO){flow.syncState(uid)}
    suspend fun beginRenewal(uid:String,ticket:String)=withContext(Dispatchers.IO){flow.beginRenewal(uid,ticket)}
    suspend fun finishRenewal(context:RenewalContext,revision:String)=withContext(Dispatchers.IO){flow.finishRenewal(context,revision)}
    suspend fun retryRenewal(ticket:String)=withContext(Dispatchers.IO){flow.retryRenewal(ticket)}
    suspend fun prepareEnableSync(ticket:String)=withContext(Dispatchers.IO){flow.prepareEnableSync(ticket)}
    suspend fun enableSync(ticket:String)=withContext(Dispatchers.IO){flow.enableSync(ticket,true)}
    suspend fun revokeSync(id:String)=withContext(Dispatchers.IO){flow.revokeSync(id,true)}
    fun cancelRevoke(id:String)=flow.cancelRevoke(id)
    suspend fun beginAutoRenewal(uid:String)=withContext(Dispatchers.IO){flow.beginAutoRenewal(uid)}
    suspend fun retryPendingSyncIfAny(uid:String)=withContext(Dispatchers.IO){flow.retryPendingSyncIfAny(uid)}
    suspend fun prepare(uid:String,reauthorize:Boolean=false)=withContext(Dispatchers.IO){flow.prepare(uid,reauthorize)}
    suspend fun submit(id:String)=withContext(Dispatchers.IO){flow.submit(id,true)}
    fun cancel(id:String)=flow.cancel(id)
}
