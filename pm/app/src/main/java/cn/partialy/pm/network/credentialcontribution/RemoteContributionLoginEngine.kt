package cn.partialy.pm.network.credentialcontribution

import javax.inject.Inject
import javax.inject.Singleton

/** 远程 Server 登录引擎，包装现有 ContributionLoginRepository。 */
@Singleton
internal class RemoteContributionLoginEngine @Inject constructor(
    private val repo: ContributionLoginRepository,
) : ContributionLoginEngine {

    private fun ContributionLoginSession.asRemote(): ContributionLoginSession {
        val mergedCandidates = if (smsCandidates.isNotEmpty()) smsCandidates else candidates
        return copy(loginMode = "remote", smsCandidates = mergedCandidates)
    }

    override suspend fun start(
        owner: ContributionLoginRepository.Owner,
        input: ContributionLoginStart,
    ): ContributionLoginSession = repo.start(owner, input).asRemote()

    override suspend fun poll(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession = repo.poll(owner, sessionId).asRemote()

    override suspend fun sendSms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        phone: String,
    ): ContributionLoginSession = repo.send(owner, sessionId, phone).asRemote()

    override suspend fun verifySms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        code: String,
        selectedUserid: String?,
    ): ContributionLoginSession = repo.verify(owner, sessionId, code, selectedUserid).asRemote()

    override suspend fun cancel(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ) {
        repo.cancel(owner, sessionId)
    }
}
