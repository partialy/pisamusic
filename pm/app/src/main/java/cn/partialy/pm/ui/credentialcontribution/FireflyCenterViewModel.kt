package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.network.api.*
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.MusicCredentialContributionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class FireflyCenterState(
    val user: AccountUser? = null,
    val ranks: List<MusicContributionRank> = emptyList(),
    val leaderboardUnavailable: Boolean = false,
    val leaderboardLimit: Int = 10,
    val leaderboardEnabled: Boolean = true,
    val rankGap: Long? = null,
    val accounts: List<MusicContributionAccount> = emptyList(),
    val submissions: List<MusicContributionSubmission> = emptyList(),
    val summary: MusicContributionSummary? = null,
    val rewards: List<MusicContributionReward> = emptyList(),
    val rewardFilter: String = "",
    val leaderboardLoading: Boolean = false,
    val mineLoading: Boolean = false,
    val rewardsLoading: Boolean = false,
    val mineHasMore: Boolean = false,
    val rewardsHasMore: Boolean = false,
    val leaderboardError: Boolean = false,
    val mineError: Boolean = false,
    val rewardsError: Boolean = false,
    val actionMessage: String? = null,
    val actionFailed: Boolean = false,
)

@HiltViewModel
internal class FireflyCenterViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MusicCredentialContributionRepository,
    private val configManager: ConfigManager,
) : ViewModel() {
    private val mutable = MutableStateFlow(FireflyCenterState())
    val state = mutable.asStateFlow()
    private var epoch = 0L
    private var generation = -1L
    private var userId = ""
    private var mineOffset = 0
    private var rewardOffset = 0
    private var rewardEpoch = 0L
    private var rewardJob: Job? = null
    private var jobs = mutableListOf<Job>()
    private var withdrawJob: Job? = null
    private val accountListener: () -> Unit = { viewModelScope.launch { refresh() } }

    init { AccountSessionStore.onLibraryAccountChanged(accountListener) }

    fun refresh() {
        val session = AccountSessionStore.read(context)
        val nextGeneration = AccountSessionStore.libraryGeneration
        val sameAccount = generation == nextGeneration && userId == session.user.id
        generation = nextGeneration
        userId = session.user.id
        epoch++
        jobs.forEach { it.cancel() }
        jobs.clear()
        if (!sameAccount) withdrawJob?.cancel()
        mineOffset = 0
        rewardOffset = 0
        rewardEpoch++
        rewardJob?.cancel()
        val filter = if (sameAccount) mutable.value.rewardFilter else ""
        mutable.value = FireflyCenterState(
            user = session.user.takeIf { session.loggedIn },
            rewardFilter = filter,
            leaderboardLoading = session.loggedIn,
            mineLoading = session.loggedIn,
            rewardsLoading = session.loggedIn,
        )
        if (!session.loggedIn) return
        val requestEpoch = epoch
        val requestGeneration = generation
        val requestUser = userId
        track {
            try {
                val user = configManager.getAccountMe(session.token)
                synchronized(AccountSessionStore.libraryBoundary) {
                    if (current(requestEpoch) && AccountSessionStore.libraryGeneration == requestGeneration && user.id == requestUser) {
                        AccountSessionStore.updateUser(context, user)
                        mutable.update { it.copy(user = user) }
                    }
                }
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) { /* Preserve the current-account snapshot if the refresh fails. */ }
        }
        track {
            try {
                val result = repository.leaderboard()
                if (current(requestEpoch)) mutable.update {
                    it.copy(ranks = result?.list.orEmpty().filter { item -> item.rank in 1..(result?.limit ?: 10).coerceIn(1,100) }.distinctBy { item -> item.rank }.sortedBy { item -> item.rank },
                        leaderboardUnavailable = result == null, leaderboardLoading = false,
                        leaderboardLimit = (result?.limit ?: 10).coerceIn(1,100), leaderboardEnabled = result?.enabled != false, rankGap = result?.rankGap)
                }
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) {
                if (current(requestEpoch)) mutable.update { it.copy(leaderboardLoading = false, leaderboardError = true) }
            }
        }
        loadMine(requestEpoch, 0)
        loadRewards(requestEpoch, 0)
    }

    fun loadMoreMine() {
        if (mutable.value.mineLoading || !mutable.value.mineHasMore) return
        mutable.update { it.copy(mineLoading = true, mineError = false) }
        loadMine(epoch, mineOffset)
    }

    fun loadMoreRewards() {
        if (mutable.value.rewardsLoading || !mutable.value.rewardsHasMore) return
        mutable.update { it.copy(rewardsLoading = true, rewardsError = false) }
        loadRewards(epoch, rewardOffset)
    }

    fun selectRewardSource(source: String) {
        if (source !in setOf("", "kg", "kg-lite", "wy", "qq") || source == mutable.value.rewardFilter) return
        rewardJob?.cancel()
        rewardEpoch++
        rewardOffset = 0
        mutable.update { it.copy(rewardFilter = source, rewards = emptyList(), rewardsLoading = it.user != null, rewardsError = false, rewardsHasMore = false) }
        if (mutable.value.user != null) loadRewards(epoch, 0)
    }

    fun withdraw(id: String) {
        if (withdrawJob?.isActive == true || mutable.value.user == null) return
        val requestUser = userId
        val requestGeneration = generation
        withdrawJob = viewModelScope.launch {
            try {
                repository.withdraw(id, requestUser)
                if (generation == requestGeneration && AccountSessionStore.libraryGeneration == requestGeneration && userId == requestUser) {
                    refresh()
                    mutable.update { it.copy(actionMessage = "投稿已撤回", actionFailed = false) }
                }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                if (generation == requestGeneration && AccountSessionStore.libraryGeneration == requestGeneration && userId == requestUser) {
                    mutable.update { it.copy(actionMessage = e.message ?: "撤回失败", actionFailed = true) }
                }
            }
        }
    }

    fun consumeActionMessage() { mutable.update { it.copy(actionMessage = null) } }

    private fun loadMine(requestEpoch: Long, offset: Int) = track {
        try {
            val data = repository.mine(offset)
            if (current(requestEpoch)) {
                mineOffset = offset + 100
                mutable.update {
                    it.copy(accounts = (it.accounts + data.list).distinctBy { item -> item.id },
                        submissions = (it.submissions + data.submissions).distinctBy { item -> item.submissionId },
                        summary = data.summary ?: it.summary,
                        mineLoading = false, mineHasMore = data.hasMore || (data.submissionsHasMore ?: (data.submissions.size >= 100)))
                }
            }
        } catch (c: CancellationException) { throw c }
        catch (_: Exception) {
            if (current(requestEpoch)) mutable.update { it.copy(mineLoading = false, mineError = true) }
        }
    }

    private fun loadRewards(requestEpoch: Long, offset: Int) {
        val filterEpoch = rewardEpoch
        val filter = mutable.value.rewardFilter
        rewardJob = viewModelScope.launch {
            try {
                val data = repository.rewards(offset, filter.takeIf { it.isNotBlank() })
                if (current(requestEpoch) && filterEpoch == rewardEpoch) {
                    rewardOffset = data.offset + data.limit.coerceAtLeast(1)
                    mutable.update {
                        it.copy(rewards = (it.rewards + data.list).distinctBy { item -> item.credentialId to item.dayKey },
                            rewardsLoading = false, rewardsHasMore = data.hasMore)
                    }
                }
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) {
                if (current(requestEpoch) && filterEpoch == rewardEpoch) mutable.update { it.copy(rewardsLoading = false, rewardsError = true) }
            }
        }
    }

    private fun current(requestEpoch: Long) =
        requestEpoch == epoch && AccountSessionStore.libraryGeneration == generation &&
            AccountSessionStore.read(context).user.id == userId

    private fun track(block: suspend () -> Unit) {
        jobs.removeAll { it.isCompleted }
        jobs += viewModelScope.launch { block() }
    }

    override fun onCleared() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
        super.onCleared()
    }
}
