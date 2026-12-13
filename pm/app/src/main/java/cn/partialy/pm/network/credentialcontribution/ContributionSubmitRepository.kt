package cn.partialy.pm.network.credentialcontribution

import android.content.Context
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.network.api.MusicCredentialContributeResponse
import cn.partialy.pm.network.api.MusicCredentialDecision
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.crypto.SystemEncryptionInterceptor
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal interface ContributionSubmitGateway {
    suspend fun submit(
        owner: ContributionLoginRepository.Owner,
        source: String,
        cookie: String,
        consentVersion: String,
        idempotencyKey: String,
        updateCredentialId: String?,
    ): MusicCredentialDecision

    suspend fun querySubmission(
        owner: ContributionLoginRepository.Owner,
        id: String,
    ): MusicCredentialDecision?
}

/**
 * 萤火计划明确授权后的投稿提交仓库。
 * 独立 OkHttpClient 仅挂 SystemEncryptionInterceptor，严禁挂载日志/诊断拦截器。
 */
@Singleton
internal class ContributionSubmitRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val discovery: ServiceDiscoveryManager,
) : ContributionSubmitGateway {

    private interface Api {
        @POST
        suspend fun contribute(
            @Url url: String,
            @Header("Authorization") token: String,
            @Body body: JsonObject,
            @Header("Cache-Control") cache: String = "no-store",
        ): Response<MusicCredentialContributeResponse>

        @GET
        suspend fun submission(
            @Url url: String,
            @Header("Authorization") token: String,
            @Header("Cache-Control") cache: String = "no-store",
        ): Response<MusicCredentialContributeResponse>
    }

    private val gson = Gson()

    private val api: Api by lazy {
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(SystemEncryptionInterceptor())
            .build()
        Retrofit.Builder()
            .baseUrl("https://system.runtime.invalid/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(Api::class.java)
    }

    private fun origin(): String {
        val url = discovery.resolveApiUrl("/").toHttpUrl()
        check((url.isHttps || BuildConfig.DEBUG) && url.username.isEmpty() && url.password.isEmpty()) {
            "投稿要求安全的服务地址"
        }
        return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
    }

    private fun tokenFor(owner: ContributionLoginRepository.Owner): String {
        val generation = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(context)
        check(generation == owner.generation && session.loggedIn && session.user.id == owner.id && session.token.isNotBlank()) {
            "账号已变更，请重新登录"
        }
        return "Bearer ${session.token}"
    }

    override suspend fun submit(
        owner: ContributionLoginRepository.Owner,
        source: String,
        cookie: String,
        consentVersion: String,
        idempotencyKey: String,
        updateCredentialId: String?,
    ): MusicCredentialDecision = withContext(Dispatchers.IO) {
        val token = tokenFor(owner)
        val url = origin() + "/api/music-credentials/contribute"
        val body = JsonObject().apply {
            addProperty("source", source)
            addProperty("cookie", cookie)
            addProperty("loginMode", "client_login")
            addProperty("submissionSource", "pm")
            addProperty("clientFlow", "local_v1")
            addProperty("consentVersion", consentVersion)
            addProperty("consentAccepted", true)
            addProperty("idempotencyKey", idempotencyKey)
            if (!updateCredentialId.isNullOrBlank()) addProperty("updateCredentialId", updateCredentialId)
        }
        val response = try {
            api.contribute(url, token, body)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            throw SubmissionUncertainException("投稿请求结果未确认，请重试")
        }
        tokenFor(owner)
        if (response.isSuccessful && response.body()?.success == true) {
            return@withContext response.body()?.data ?: error("投稿响应为空")
        }
        if (response.code() == 422) {
            val parsed = runCatching {
                gson.fromJson(response.errorBody()?.string(), MusicCredentialContributeResponse::class.java)
            }.getOrNull()
            parsed?.data?.let { return@withContext it }
            error(parsed?.msg?.takeIf { it.isNotBlank() } ?: "授权或会员校验未通过")
        }
        val errMsg = runCatching {
            gson.fromJson(response.errorBody()?.string(), MusicCredentialContributeResponse::class.java)?.msg
        }.getOrNull()
        error(errMsg?.takeIf { it.isNotBlank() } ?: response.body()?.msg?.takeIf { it.isNotBlank() } ?: "投稿失败，请稍后重试")
    }

    override suspend fun querySubmission(
        owner: ContributionLoginRepository.Owner,
        id: String,
    ): MusicCredentialDecision? = withContext(Dispatchers.IO) {
        val token = tokenFor(owner)
        val url = origin() + "/api/music-credentials/submissions/" + id
        val response = try {
            api.submission(url, token)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            return@withContext null
        }
        tokenFor(owner)
        if (response.code() == 404) return@withContext null
        if (response.isSuccessful && response.body()?.success == true) {
            return@withContext response.body()?.data
        }
        null
    }
}

internal class SubmissionUncertainException(message: String) : IllegalStateException(message)
