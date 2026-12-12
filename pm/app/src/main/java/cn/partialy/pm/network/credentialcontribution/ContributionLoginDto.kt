package cn.partialy.pm.network.credentialcontribution

import cn.partialy.pm.network.api.MusicCredentialDecision

data class ContributionLoginResponse<T>(
    val success: Boolean = false,
    val code: Int = 0,
    val msg: String = "",
    val data: T? = null,
)

data class ContributionLoginCapabilities(
    val sources: List<ContributionSourceCapability> = emptyList(),
    val consentVersion: String = "",
    val consentText: String = "",
    val rulesText: String? = null,
)

data class ContributionSourceCapability(
    val source: String, val qr: Boolean = false, val sms: Boolean = false,
    val clientLogin: Boolean? = null, val loginModes: List<String>? = null, val defaultLoginMode: String? = null,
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
    val state: String = "",
    val expiresAt: Long = 0,
    val qrImage: String? = null,
    val result: MusicCredentialDecision? = null,
    val reason: String? = null,
)
data class ContributionLoginPhone(val phone: String)
data class ContributionLoginCode(val code: String)
