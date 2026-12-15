package cn.partialy.pm.network.credentialcontribution

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContributionLoginRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
    private val configManager: ConfigManager,
) {
    data class Owner(val id: String, val generation: Long)
    fun owner(): Owner? = AccountSessionStore.read(context).takeIf { it.loggedIn }
        ?.let { Owner(it.user.id, AccountSessionStore.libraryGeneration) }
    fun current(owner: Owner): Boolean = owner() == owner
    private fun token(owner: Owner): String {
        check(current(owner)) { "账号已变更，请重新登录" }
        return "Bearer " + AccountSessionStore.read(context).token
    }
    private suspend fun <T> request(owner: Owner, call: suspend (String) -> Response<ContributionLoginResponse<T>>): T {
        val response = call(token(owner))
        check(current(owner)) { "账号已变更，请重新登录" }
        val body = response.body()
        if (response.isSuccessful && body?.success == true) return body.data ?: error("服务响应为空")
        val reason = runCatching { JSONObject(response.errorBody()?.string().orEmpty()).optString("msg") }.getOrNull()
        error(reason?.takeIf { it.isNotBlank() } ?: body?.msg?.takeIf { it.isNotBlank() } ?: "请求失败，请稍后重试")
    }
    suspend fun capabilities(owner: Owner) = request(owner, api::getContributionLoginCapabilities)
    suspend fun start(owner: Owner, input: ContributionLoginStart) = request(owner) { api.startContributionLogin(it, input) }
    suspend fun poll(owner: Owner, id: String) = request(owner) { api.pollContributionLogin(it, id) }
    suspend fun send(owner: Owner, id: String, phone: String) = request(owner) { api.sendContributionLoginSms(it, id, ContributionLoginPhone(phone)) }
    suspend fun verify(owner: Owner, id: String, code: String, selectedUserid: String? = null) =
        request(owner) { api.verifyContributionLoginSms(it, id, ContributionLoginCode(code, selectedUserid)) }
    suspend fun cancel(owner: Owner, id: String) {
        if (!current(owner)) return
        try { api.cancelContributionLogin(token(owner), id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* 服务端 TTL 负责最终回收 */ }
    }
    suspend fun refreshIdentity(owner: Owner) {
        if (!current(owner)) return
        try {
            configManager.refreshAccountTokenSingleFlight(context, AccountSessionStore.read(context).token, owner.id, owner.generation)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* 下次账号刷新同步 */ }
    }
}
