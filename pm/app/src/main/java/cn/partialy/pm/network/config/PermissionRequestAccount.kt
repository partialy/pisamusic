package cn.partialy.pm.network.config

internal data class PermissionRequestAccount(
    val generation: Long,
    val userId: String?,
    val token: String?,
) {
    fun shouldPurgeKlAuto(
        current: PermissionRequestAccount,
        confirmedUserId: String?,
        klAutoEnabled: Boolean?,
    ): Boolean = this == current && token != null && userId != null &&
        userId == confirmedUserId && klAutoEnabled == false
}
