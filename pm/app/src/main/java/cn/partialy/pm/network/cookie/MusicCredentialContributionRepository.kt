package cn.partialy.pm.network.cookie

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicCredentialContributionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val systemApiService: SystemApiService,
    private val configManager: cn.partialy.pm.network.config.ConfigManager,
) {
    // Null explicitly means the old server has not exposed the leaderboard yet.
    suspend fun leaderboard(): cn.partialy.pm.network.api.MusicContributionLeaderboard? = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        val generation = AccountSessionStore.libraryGeneration
        check(session.loggedIn) { "请先登录 Pisa Music" }
        val modern = systemApiService.getContributionLeaderboardV2("Bearer ${session.token}")
        val response = if (modern.code() == 404) systemApiService.getContributionLeaderboard("Bearer ${session.token}") else modern
        check(AccountSessionStore.libraryGeneration == generation && AccountSessionStore.read(context).user.id == session.user.id) { "当前账号已变更" }
        if (response.code() == 404) return@withContext null
        val body = response.body()
        if (!response.isSuccessful || body?.success != true) error("查询贡献榜失败")
        body.data ?: error("查询贡献榜失败")
    }

    /**
     * 发现页「萤火计划 Top 3」卡片专用：允许游客匿名获取脱敏排行榜，已登录时附带 Token 获取个人排名与差值。
     */
    suspend fun publicLeaderboard(): cn.partialy.pm.network.api.MusicContributionLeaderboard? = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        val authHeader = session.token.takeIf { session.loggedIn && it.isNotBlank() }?.let { "Bearer $it" }
        val response = systemApiService.getContributionLeaderboardV2(authHeader)
        if (response.code() == 404 || response.code() == 401) return@withContext null
        val body = response.body()
        if (!response.isSuccessful || body?.success != true) return@withContext null
        body.data
    }

    suspend fun mine(offset: Int = 0): cn.partialy.pm.network.api.MusicContributionList = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        val generation = AccountSessionStore.libraryGeneration
        check(session.loggedIn) { "请先登录 Pisa Music" }
        val response = systemApiService.getMyMusicContributions("Bearer ${session.token}", offset, 100)
        if (!response.success) error(response.msg.ifBlank { "查询投稿记录失败" })
        check(AccountSessionStore.libraryGeneration == generation && AccountSessionStore.read(context).user.id == session.user.id) { "当前账号已变更" }
        response.data ?: error("查询投稿记录失败")
    }

    suspend fun rewards(offset: Int = 0, source: String? = null): cn.partialy.pm.network.api.MusicContributionRewardPage = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        val generation = AccountSessionStore.libraryGeneration
        check(session.loggedIn) { "请先登录 Pisa Music" }
        val response = systemApiService.getMyContributionRewards("Bearer ${session.token}", offset, 20, source)
        check(AccountSessionStore.libraryGeneration == generation && AccountSessionStore.read(context).user.id == session.user.id) { "当前账号已变更" }
        if (!response.success) error(response.msg.ifBlank { "查询奖励记录失败" })
        response.data ?: error("查询奖励记录失败")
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
