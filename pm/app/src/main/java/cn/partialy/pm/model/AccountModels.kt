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

data class AccountPasswordChangeRequest(
    val currentPassword: String,
    val newPassword: String,
)

data class AccountPasswordUpdateResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AccountPasswordUpdateResult,
)

data class AccountPasswordUpdateResult(
    val updated: Boolean,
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

data class ContributorGrowth(
    val level: Int = 1,
    val levelName: String = "",
    val growthValue: Double = 0.0,
    val totalRequestCount: Long = 0,
    val totalDownloadsEarned: Long = 0,
    val currentLevelGrowth: Double = 0.0,
    val nextLevelGrowth: Double? = null,
    val nextLevel: Int? = null,
    val remainingGrowth: Double = 0.0,
    val progress: Double = 0.0,
    val maxLevel: Int = 1,
    val isMaxLevel: Boolean = false,
    val lastSettledAt: Long? = null,
    val recheckHour: Int? = null,
)

data class AccountUser(
    val id: String,
    val username: String,
    val nickname: String = "",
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
    val isContributor: Boolean = false,
    val gender: String? = null,
    val birthday: String? = null,
    val bio: String? = null,
    val usernameChangesRemainingToday: Int = 5,
    val contributorGrowth: ContributorGrowth? = null,
) {
    val displayName: String
        get() = nickname.trim().ifBlank { username.trim() }
}

object AccountUsernamePolicy {
    private val pattern = Regex("^[A-Za-z0-9_\\-\\u4e00-\\u9fa5]{2,32}$")
    private val elevenDigits = Regex("^\\d{11}$")

    fun validateLoginUsername(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return "登录名不能为空"
        if (value.contains('@')) return "登录名不能包含 @ 符号"
        if (elevenDigits.matches(value)) return "登录名不能为纯 11 位数字"
        if (!pattern.matches(value)) return "登录名需为 2-32 位中文、字母、数字、下划线或短横线"
        return null
    }
}
