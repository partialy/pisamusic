package cn.partialy.pm.model

data class AccountEmailCodeRequest(
    val email: String,
    val purpose: String,
)

data class AccountPhoneCodeRequest(
    val phone: String,
    val purpose: String,
)

data class AccountProfileEmailCodeRequest(
    val email: String,
)

data class AccountProfilePhoneCodeRequest(
    val phone: String,
)

data class AccountAvatarUploadTokenRequest(
    val fileName: String,
    val fileSize: Long,
    val mimeType: String? = null,
    val uploadProtocol: Int = 2,
)

data class AccountRegisterRequest(
    val email: String?,
    val username: String,
    val password: String,
    val code: String,
    val phone: String? = null,
)

data class AccountPasswordLoginRequest(
    val identifier: String,
    val password: String,
)

data class AccountCodeLoginRequest(
    val email: String?,
    val code: String,
    val phone: String? = null,
)

data class AccountPasswordResetRequest(
    val email: String?,
    val code: String,
    val newPassword: String,
    val phone: String? = null,
)

data class AccountPasswordResetResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountPasswordResetResult,
)

data class AccountPasswordResetResult(
    val updated: Boolean,
)

data class AccountProfileUpdateRequest(
    val username: String? = null,
    val email: String? = null,
    val code: String? = null,
    val avatarKey: String? = null,
    val phone: String? = null,
    val avatarSessionId: String? = null,
)

data class AccountAuthResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountAuthResult,
)

data class AccountMeResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountUser,
)

data class AccountEmailCodeResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountEmailCodeResult,
)

data class AccountAvatarUploadTokenResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountAvatarUploadToken,
)

data class AccountEmailCodeResult(
    val expiresAt: Long,
    val nextSendAt: Long,
)

data class AccountAvatarUploadToken(
    val method: String? = null,
    val sessionId: String? = null,
    val headers: Map<String, String>? = null,
    val provider: String,
    val uploadToken: String,
    val uploadUrl: String,
    val key: String,
    val bucket: String,
    val domain: String = "",
    val cdnDomain: String = "",
    val downloadUrl: String = "",
    val expiresAt: Long,
)

data class AccountAuthResult(
    val token: String,
    val expiresAt: Long,
    val user: AccountUser,
)

data class AccountUser(
    val id: String,
    val username: String,
    val email: String,
    val phone: String? = null,
    val avatar: String = "",
    val avatarKey: String = "default",
    val avatarUrl: String = "",
    val createdAt: Long = 0L,
    val lastLoginAt: Long? = null,
    val vip: Boolean = false,
    val vipExpiresAt: Long? = null,
    val vipLevel: Int = 1,
)
