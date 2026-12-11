package cn.partialy.pm.network.cookie

import cn.partialy.pm.network.cookie.model.WyAccountResponse
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AvailabilityCheckResult {
    data class Valid(val cookie: String, val accountId: String? = null) : AvailabilityCheckResult
    data class Invalid(val message: String) : AvailabilityCheckResult
    data class NetworkError(val message: String) : AvailabilityCheckResult
}

@Singleton
class MusicCredentialAvailabilityChecker @Inject constructor(
    private val cookieManager: MusicCookieManager,
    private val kugouCookieRepository: KugouCookieRepository,
    private val wyCookieRepository: WyCookieRepository,
    private val qqSessionStore: QqMusicSessionStore,
    private val qqAccountRepository: QqAccountRepository,
    private val webSessionStore: WebMusicSessionStore,
) {
    private val gson = Gson()
    private val client = OkHttpClient.Builder().diagnostic("credential_check")
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun check(source: String): AvailabilityCheckResult = withContext(Dispatchers.IO) {
        when (source.lowercase()) {
            MusicCookieManager.SOURCE_KG -> checkKg()
            MusicCookieManager.SOURCE_WY -> checkWy()
            WebMusicLoginSource.QQ.sourceKey -> checkQq()
            WebMusicLoginSource.MIGU.sourceKey -> checkMigu()
            WebMusicLoginSource.FIVESING.sourceKey -> checkFivesing()
            WebMusicLoginSource.QIANQIAN.sourceKey -> checkQianqian()
            else -> AvailabilityCheckResult.Invalid("暂不支持该音源投稿")
        }
    }

    fun contributionSnapshot(source: String): AvailabilityCheckResult {
        val candidate = when (source.lowercase()) {
            MusicCookieManager.SOURCE_KG -> cookieManager.snapshot(MusicCookieManager.SOURCE_KG).let {
                if (ThirdPartyCookiePolicy.extractValidKgCredentials(it.cookie) != null) AvailabilityCheckResult.Valid(it.cookie, it.profile?.userId) else null
            }
            MusicCookieManager.SOURCE_WY -> cookieManager.snapshot(MusicCookieManager.SOURCE_WY).let {
                if (ThirdPartyCookiePolicy.extractValidWyMusicU(it.cookie) != null) AvailabilityCheckResult.Valid(it.cookie, it.profile?.userId) else null
            }
            WebMusicLoginSource.QQ.sourceKey -> qqSessionStore.snapshot().second?.let { AvailabilityCheckResult.Valid(it.cookie, it.userId) }
            else -> WebMusicLoginSource.entries.firstOrNull { it.sourceKey == source }?.let { webSessionStore.read(it) }?.let { AvailabilityCheckResult.Valid(it.cookie, it.userId) }
        }
        return candidate ?: AvailabilityCheckResult.Invalid("当前账号未登录或凭证无效，请重新登录")
    }

    private suspend fun checkKg(): AvailabilityCheckResult {
        val snapshot = cookieManager.snapshot(MusicCookieManager.SOURCE_KG)
        if (ThirdPartyCookiePolicy.extractValidKgCredentials(snapshot.cookie) == null) {
            return AvailabilityCheckResult.Invalid("当前账号未登录或凭证无效，请重新登录")
        }
        return runCatching {
            val response = kugouCookieRepository.getUserDetailRaw(session = snapshot)
            when {
                response.code == 502 -> AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                !response.isSuccessful -> AvailabilityCheckResult.NetworkError("账号可用性检查失败，请稍后重试")
                else -> {
                    val json = runCatching { JSONObject(response.body) }.getOrNull()
                    val status = json?.optInt("status", -1) ?: -1
                    val errCode = json?.optInt("error_code", 0) ?: 0
                    val dataObj = json?.optJSONObject("data")
                    val uid = dataObj?.optString("userid")?.trim().orEmpty()
                    if (status == 1 && errCode == 0) {
                        AvailabilityCheckResult.Valid(snapshot.cookie, uid.ifBlank { snapshot.profile?.userId })
                    } else {
                        AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                    }
                }
            }
        }.getOrElse {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        }
    }

    private suspend fun checkWy(): AvailabilityCheckResult {
        val snapshot = cookieManager.snapshot(MusicCookieManager.SOURCE_WY)
        if (ThirdPartyCookiePolicy.extractValidWyMusicU(snapshot.cookie) == null) {
            return AvailabilityCheckResult.Invalid("当前账号未登录或凭证无效，请重新登录")
        }
        return runCatching {
            val response = wyCookieRepository.getAccountRaw(snapshot)
            if (!response.isSuccessful) {
                return@runCatching AvailabilityCheckResult.NetworkError("账号可用性检查失败，请稍后重试")
            }
            val account = gson.fromJson(response.body, WyAccountResponse::class.java)
            val uid = account?.takeIf { it.code == 200 }?.let { wyCookieRepository.resolveUid(it) }?.takeIf { it > 0 }
            if (uid != null) {
                AvailabilityCheckResult.Valid(snapshot.cookie, uid.toString())
            } else {
                AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
            }
        }.getOrElse {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        }
    }

    private suspend fun checkQq(): AvailabilityCheckResult {
        val (attempt, candidate) = qqSessionStore.snapshot()
        val session = candidate ?: return AvailabilityCheckResult.Invalid("当前账号未登录，请先登录")
        return try {
            val expired = qqAccountRepository.isExpired(session)
            when {
                !qqSessionStore.isCurrent(attempt) -> AvailabilityCheckResult.Invalid("当前账号已变更，请重新投稿")
                expired -> AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                else -> AvailabilityCheckResult.Valid(session.cookie, session.userId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        }
    }

    private fun checkMigu(): AvailabilityCheckResult {
        val session = webSessionStore.read(WebMusicLoginSource.MIGU)
            ?: return AvailabilityCheckResult.Invalid("当前账号未登录，请先登录")
        return runCatching {
            val req = Request.Builder()
                .url("https://music.migu.cn/v3/api/my/info")
                .header("Cookie", session.cookie)
                .header("Referer", "https://music.migu.cn/")
                .header("User-Agent", WebMusicLoginPolicy.DESKTOP_USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code in 300..399 || resp.code == 401 || resp.code == 403) {
                    return@use AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                }
                if (!resp.isSuccessful) return@use AvailabilityCheckResult.NetworkError("账号可用性检查失败，请稍后重试")
                val json = JSONObject(resp.body?.string().orEmpty())
                val codeText = json.opt("code")?.toString()?.trim().orEmpty()
                val userObj = json.optJSONObject("user") ?: json.optJSONObject("userInfo") ?: json.optJSONObject("data")
                val uid = userObj?.optString("uid")?.takeIf { it.isNotBlank() }
                    ?: userObj?.optString("userId")?.takeIf { it.isNotBlank() }
                    ?: session.userId.takeIf { it.isNotBlank() }
                val okCode = codeText in setOf("000000", "0", "200") || json.optBoolean("success", false)
                if (okCode && userObj != null && (uid != null || userObj.optString("nickname").isNotBlank())) {
                    AvailabilityCheckResult.Valid(session.cookie, uid)
                } else {
                    AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                }
            }
        }.getOrElse {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        }
    }

    private fun checkFivesing(): AvailabilityCheckResult {
        val session = webSessionStore.read(WebMusicLoginSource.FIVESING)
            ?: return AvailabilityCheckResult.Invalid("当前账号未登录，请先登录")
        val endpoints = listOf(
            "https://5sing.kugou.com/service/api/user/get",
            "https://5sing.kugou.com/login/getuserinfo",
        )
        var lastNetworkError = false
        for (url in endpoints) {
            val result = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Cookie", session.cookie)
                    .header("Referer", "https://5sing.kugou.com/")
                    .header("User-Agent", WebMusicLoginPolicy.DESKTOP_USER_AGENT)
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@use null
                    if (resp.code in 300..399 || resp.code == 401 || resp.code == 403) {
                        return@use AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                    }
                    if (!resp.isSuccessful) {
                        lastNetworkError = true
                        return@use null
                    }
                    val text = resp.body?.string().orEmpty().trim()
                    if (!text.startsWith("{")) {
                        return@use AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                    }
                    val json = JSONObject(text)
                    val data = json.optJSONObject("data") ?: json
                    val uid = listOf("userid", "userId", "id", "ID")
                        .firstNotNullOfOrNull { k -> data.opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "0" && it != "null" } }
                    val successFlag = json.optBoolean("success", false) ||
                        json.optInt("code", -1) in setOf(0, 200) ||
                        json.optInt("status", -1) == 1 ||
                        json.optBoolean("isLogin", false)
                    if (successFlag && uid != null) {
                        AvailabilityCheckResult.Valid(session.cookie, uid)
                    } else {
                        AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                    }
                }
            }.getOrElse {
                lastNetworkError = true
                null
            }
            if (result != null) return result
        }
        return if (lastNetworkError) {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        } else {
            AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
        }
    }

    private fun checkQianqian(): AvailabilityCheckResult {
        val session = webSessionStore.read(WebMusicLoginSource.QIANQIAN)
            ?: return AvailabilityCheckResult.Invalid("当前账号未登录，请先登录")
        val accessToken = session.cookie.split("; ")
            .firstOrNull { it.startsWith("access_token=") }
            ?.substringAfter("access_token=")
            ?.trim()
            .orEmpty()
        return runCatching {
            val builder = Request.Builder()
                .url("https://music.91q.com/v1/account/info")
                .header("Cookie", session.cookie)
                .header("Referer", "https://music.91q.com/")
                .header("User-Agent", WebMusicLoginPolicy.DESKTOP_USER_AGENT)
                .get()
            if (accessToken.isNotEmpty()) {
                builder.header("Authorization", "access_token $accessToken")
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (resp.code in 300..399 || resp.code == 401 || resp.code == 403) {
                    return@use AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                }
                if (!resp.isSuccessful) return@use AvailabilityCheckResult.NetworkError("账号可用性检查失败，请稍后重试")
                val json = JSONObject(resp.body?.string().orEmpty())
                val ok = json.optBoolean("state", false) ||
                    json.optInt("errno", -1) == 0 ||
                    json.optInt("code", -1) == 200
                val data = json.optJSONObject("data")
                val uid = data?.let { d ->
                    listOf("uid", "userid", "id")
                        .firstNotNullOfOrNull { k -> d.opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "0" && it != "null" } }
                } ?: session.userId.takeIf { it.isNotBlank() }
                if (ok && data != null && (uid != null || data.optString("nickname").isNotBlank())) {
                    AvailabilityCheckResult.Valid(session.cookie, uid)
                } else {
                    AvailabilityCheckResult.Invalid("当前账号登录已失效，请重新登录后再投稿")
                }
            }
        }.getOrElse {
            AvailabilityCheckResult.NetworkError("网络异常，账号可用性检查失败，请稍后重试")
        }
    }
}
