package cn.partialy.pm.network.nativeapi.auth

/** 短信登录多账号候选（34175）。 */
internal data class SmsAccountCandidate(
    val userid: String,
    val nickname: String,
)

internal sealed interface NativeAuthError {
    data class Network(val message: String) : NativeAuthError
    data class RiskControl(val message: String) : NativeAuthError
    data class Expired(val message: String) : NativeAuthError
    data class Rejected(val message: String) : NativeAuthError
}
