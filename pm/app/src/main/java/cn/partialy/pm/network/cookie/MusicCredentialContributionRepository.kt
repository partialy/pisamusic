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
) {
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

        val check = availabilityChecker.check(source)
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

        try {
            val response = systemApiService.contributeMusicCredential(
                authorization = "Bearer $token",
                body = MusicCredentialContributeRequest(
                    source = source,
                    cookie = valid.cookie,
                    accountId = valid.accountId,
                ),
            )
            if (response.isSuccessful) {
                val body = response.body()
                if (body?.success == true) {
                    val msg = body.msg.takeIf { it.isNotBlank() && it != "ok" }
                        ?: "投稿成功，感谢您的贡献，奖励会审核通过后下发。"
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

    private fun parseErrorMessage(raw: String?): String? = runCatching {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        JSONObject(text).optString("msg").trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}
