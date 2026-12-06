package cn.partialy.pm.network.cookie

import android.content.Context
import cn.partialy.pm.network.api.MusicCredentialContributeRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.TokenManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CredentialContributeOutcome {
    data class Success(val message: String) : CredentialContributeOutcome
    data class Duplicate(val message: String) : CredentialContributeOutcome
    data object LoginRequired : CredentialContributeOutcome
    data class Failure(val message: String) : CredentialContributeOutcome
}

@Singleton
class MusicCredentialContributionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val availabilityChecker: MusicCredentialAvailabilityChecker,
    private val systemApiService: SystemApiService,
    private val thirdPartyAccounts: ThirdPartyAccountsRepository,
    private val configManager: cn.partialy.pm.network.config.ConfigManager,
) {
    private val pendingKeys = java.util.concurrent.ConcurrentHashMap<String, String>()

    suspend fun contribute(source: String, expectedSessionKey: String? = null): CredentialContributeOutcome = withContext(Dispatchers.IO) {
        val generation = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(context)
        val token = TokenManager.getToken()?.trim().orEmpty().ifEmpty { session.token.trim() }
        if (!session.loggedIn || token.isEmpty()) {
            return@withContext CredentialContributeOutcome.LoginRequired
        }
        if (expectedSessionKey != null && thirdPartyAccounts.sessionKey(source) != expectedSessionKey) {
            return@withContext CredentialContributeOutcome.Failure("当前账号已变更，请重新投稿")
        }

        val actualSessionKey = thirdPartyAccounts.sessionKey(source)
        val check = availabilityChecker.contributionSnapshot(source)
        val valid = when (check) {
            is AvailabilityCheckResult.Valid -> check
            is AvailabilityCheckResult.Invalid -> return@withContext CredentialContributeOutcome.Failure(check.message)
            is AvailabilityCheckResult.NetworkError -> return@withContext CredentialContributeOutcome.Failure(check.message)
        }
        if (AccountSessionStore.libraryGeneration != generation ||
            (expectedSessionKey != null && thirdPartyAccounts.sessionKey(source) != expectedSessionKey)
        ) {
            return@withContext CredentialContributeOutcome.Failure("当前账号已变更，请重新投稿")
        }

        val retryScope = "$generation:$source:$actualSessionKey"
        val requestKey = pendingKeys.computeIfAbsent(retryScope) { java.util.UUID.randomUUID().toString() }
        val input = MusicCredentialContributeRequest(source, valid.cookie, valid.accountId, requestKey)
        try {
            val precheck = try {
                systemApiService.precheckMusicCredential("Bearer $token", input)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            if (precheck?.code() == 401) return@withContext CredentialContributeOutcome.LoginRequired
            if (precheck?.body()?.success == true) {
                when (precheck.body()?.data?.status) {
                    "no_vip" -> return@withContext CredentialContributeOutcome.Failure("检查到该账号未开通VIP，请更换，如有问题请反馈或联系作者。")
                    "expired" -> return@withContext CredentialContributeOutcome.Failure("当前账号登录已失效，请重新登录后再投稿")
                }
            }
            if (AccountSessionStore.libraryGeneration != generation || thirdPartyAccounts.sessionKey(source) != actualSessionKey) {
                return@withContext CredentialContributeOutcome.Failure("当前账号已变更，请重新投稿")
            }
            val response = systemApiService.contributeMusicCredential(
                authorization = "Bearer $token",
                body = input,
            )
            if (response.isSuccessful) {
                val body = response.body()
                if (body?.success == true) {
                    pendingKeys.remove(retryScope, requestKey)
                    try {
                        configManager.refreshAccountTokenSingleFlight(context, token, session.user.id, generation)
                    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { /* 下次刷新会同步 */ }
                    val data = body.data
                    val msg = when (data?.decision) {
                        "approved" -> if (data.enabled) "校验通过，投稿人身份已生效。" else data.reason ?: "校验通过，账号仍处于停用状态。"
                        "pending" -> "投稿成功，等待审核。"
                        else -> body.msg.takeIf { it.isNotBlank() && it != "ok" } ?: "投稿成功，等待审核。"
                    }
                    return@withContext CredentialContributeOutcome.Success(msg)
                }
                return@withContext CredentialContributeOutcome.Failure(
                    body?.msg?.takeIf { it.isNotBlank() } ?: "投稿失败，请稍后重试",
                )
            }

            if (response.code() == 401) {
                return@withContext CredentialContributeOutcome.LoginRequired
            }

            val errMsg = parseErrorMessage(response.errorBody()?.string())
            if (response.code() == 409) {
                return@withContext CredentialContributeOutcome.Duplicate(
                    errMsg ?: "请勿重复投稿，如需取消投稿请前往反馈提交",
                )
            }
            CredentialContributeOutcome.Failure(errMsg ?: "投稿失败，请稍后重试")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CredentialContributeOutcome.Failure("网络异常，投稿失败，请稍后重试")
        }
    }

    suspend fun mine(offset: Int = 0): cn.partialy.pm.network.api.MusicContributionList = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        check(session.loggedIn) { "请先登录 Pisa Music" }
        val response = systemApiService.getMyMusicContributions("Bearer ${session.token}", offset, 100)
        if (!response.success) error(response.msg.ifBlank { "查询投稿记录失败" })
        check(AccountSessionStore.read(context).user.id == session.user.id) { "当前账号已变更" }
        response.data ?: error("查询投稿记录失败")
    }

    suspend fun withdraw(id: String, expectedUserId: String) = withContext(Dispatchers.IO) {
        val generation = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(context)
        check(session.loggedIn && session.user.id == expectedUserId) { "当前账号已变更" }
        val response = systemApiService.withdrawMusicContribution("Bearer ${session.token}", id)
        if (!response.isSuccessful || response.body()?.success != true) error(parseErrorMessage(response.errorBody()?.string()) ?: "撤回投稿失败")
        try {
            configManager.refreshAccountTokenSingleFlight(context, session.token, session.user.id, generation)
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
    }

    private fun parseErrorMessage(raw: String?): String? = runCatching {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        JSONObject(text).optString("msg").trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}
