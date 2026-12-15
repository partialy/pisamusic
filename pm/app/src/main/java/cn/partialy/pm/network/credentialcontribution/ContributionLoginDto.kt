package cn.partialy.pm.network.credentialcontribution

import cn.partialy.pm.network.api.MusicCredentialDecision
import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate

data class ContributionLoginResponse<T>(
    val success: Boolean = false,
    val code: Int = 0,
    val msg: String = "",
    val data: T? = null,
)

data class ContributionLoginCapabilities(
    val loginMode: String? = null,
    val sources: List<ContributionSourceCapability> = emptyList(),
    val consentVersion: String = "",
    val consentText: String = "",
    val rulesText: String? = null,
)

data class ContributionSourceCapability(
    val source: String,
    val qr: Boolean = false,
    val sms: Boolean = false,
    val clientLogin: Boolean = false,
    val loginModes: List<String> = emptyList(),
    val clientMethods: List<String> = emptyList(),
    val remoteMethods: List<String> = emptyList(),
    val defaultLoginMode: String? = null,
)

data class ContributionLoginStart(
    val source: String,
    val method: String,
    val consentVersion: String,
    val consentAccepted: Boolean = true,
    val updateCredentialId: String? = null,
)

data class ContributionLoginSession(
    val sessionId: String = "",
    val source: String = "",
    val method: String? = null,
    val loginMode: String = "remote",
    val state: String = "",
    val expiresAt: Long = 0,
    val qrImage: String? = null,
    val qrUrl: String? = null,
    val result: MusicCredentialDecision? = null,
    val reason: String? = null,
    val smsCandidates: List<SmsAccountCandidate> = emptyList(),
    val candidates: List<SmsAccountCandidate> = emptyList(),
    val cooldownUntil: Long = 0L,
    val canRetryDevice: Boolean = false,
    val canRetrySubmit: Boolean = false,
) {
    override fun toString() = "ContributionLoginSession(id=$sessionId, source=$source, mode=$loginMode, state=$state)"
}

data class ContributionLoginPhone(val phone: String)
data class ContributionLoginCode(
    val code: String,
    val selectedUserid: String? = null,
)
