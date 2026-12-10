package cn.partialy.pm.network.redemption

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class RedemptionRequest(val code: String)
data class RedemptionReward(val rewardType: String, val rewardAmount: Long)
data class RedemptionResponse(val code: Int, val msg: String, val success: Boolean, val data: RedemptionReward?)

data class RedemptionHistoryItem(val id: String, val code: String, val rewardType: String, val rewardAmount: Long, val createdAt: Long)
data class RedemptionHistoryPage(val list: List<RedemptionHistoryItem>, val total: Int, val offset: Int, val limit: Int, val hasMore: Boolean)
data class RedemptionHistoryResponse(val code: Int, val msg: String, val success: Boolean, val data: RedemptionHistoryPage?)

object RedemptionCode {
    fun normalize(raw: String): String = raw.trim().uppercase(Locale.ROOT)
    fun valid(code: String): Boolean = Regex("^[A-Z0-9_-]{4,32}$").matches(code)
}

@Singleton
class RedemptionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
    private val config: ConfigManager,
) {
    data class Owner(val id: String, val generation: Long)
    fun owner(): Owner? = AccountSessionStore.read(context).takeIf { it.loggedIn }
        ?.let { Owner(it.user.id, AccountSessionStore.libraryGeneration) }

    private fun session(expected: Owner): AccountSessionStore.Session {
        check(owner() == expected) { "账号状态已变更，请重新确认" }
        return AccountSessionStore.read(context)
    }

    suspend fun redeem(expected: Owner, raw: String): RedemptionReward = withContext(Dispatchers.IO) {
        val code = RedemptionCode.normalize(raw)
        require(RedemptionCode.valid(code)) { "兑换码格式不正确" }
        var token = session(expected).token
        var response = api.redeemCode("Bearer $token", RedemptionRequest(code))
        session(expected)
        if (response.code() == 401 || response.body()?.code == 401) {
            config.refreshAccountTokenSingleFlight(context, token, expected.id, expected.generation, clearOnAuthExpired = true)
            token = session(expected).token
            response = api.redeemCode("Bearer $token", RedemptionRequest(code))
            session(expected)
        }
        val body = response.body()
        if (response.isSuccessful && body?.success == true && body.code == 0) {
            return@withContext body.data ?: error("兑换结果为空，请检查账号权益")
        }
        val reason = runCatching { JSONObject(response.errorBody()?.string().orEmpty()).optString("msg") }.getOrNull()
        error(reason?.takeIf { it.isNotBlank() } ?: body?.msg?.takeIf { it.isNotBlank() } ?: "兑换失败，请稍后重试")
    }

    suspend fun refreshAccount(expected: Owner) {
        session(expected)
        config.refreshAccountTokenSingleFlight(context, null, expected.id, expected.generation)
    }

    suspend fun getHistory(expected: Owner, offset: Int, limit: Int = 20): RedemptionHistoryPage = withContext(Dispatchers.IO) {
        var token = session(expected).token
        suspend fun send() = api.getRedemptionHistory("Bearer $token", offset.coerceAtLeast(0), limit.coerceIn(1, 100))
        var response = send()
        session(expected)
        if (response.code() == 401 || response.body()?.code == 401) {
            config.refreshAccountTokenSingleFlight(context, token, expected.id, expected.generation, clearOnAuthExpired = true)
            token = session(expected).token
            response = send()
            session(expected)
        }
        val body = response.body()
        if (response.isSuccessful && body?.success == true && body.code == 0 && body.data != null) body.data
        else error(body?.msg?.takeIf { it.isNotBlank() } ?: "加载兑换记录失败")
    }

    suspend fun getRules(): String = withContext(Dispatchers.IO) {
        val item = config.getDynamicConfigInfo("redeem_rule")
        if (item.id == "redeem_rule" && item.type == "html") item.content else ""
    }
}
