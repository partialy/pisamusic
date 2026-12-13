package cn.partialy.pm.network.credentialcontribution

/**
 * 萤火计划登录引擎统一接口（本地官方直连 / 远程 Server 会话）。
 */
internal interface ContributionLoginEngine {
    suspend fun start(
        owner: ContributionLoginRepository.Owner,
        input: ContributionLoginStart,
    ): ContributionLoginSession

    suspend fun poll(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession

    suspend fun sendSms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        phone: String,
    ): ContributionLoginSession

    suspend fun verifySms(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
        code: String,
        selectedUserid: String? = null,
    ): ContributionLoginSession

    suspend fun retryDeviceRegistration(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession = error("当前模式不支持设备重试")

    suspend fun retrySubmit(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    ): ContributionLoginSession = error("当前模式不支持投稿重试")

    suspend fun cancel(
        owner: ContributionLoginRepository.Owner,
        sessionId: String,
    )
}
