package cn.partialy.pm.action

/**
 * 通用动作 UI 状态（由宿主与 PMDoc 渲染器共享，不感知具体业务动作）。
 */
data class PmActionUiState(
    val actionKey: String? = null,
    val status: String = STATUS_ENABLED,
    val label: String? = null,
    val executable: Boolean = true,
    val completedAt: Long? = null,
) {
    val isExecuting: Boolean get() = status == STATUS_EXECUTING
    val isCompleted: Boolean get() = status == STATUS_COMPLETED
    val isExpired: Boolean get() = status == STATUS_EXPIRED
    val isDisabled: Boolean get() = !executable || isExecuting || isCompleted || isExpired

    companion object {
        const val STATUS_ENABLED = "enabled"
        const val STATUS_EXECUTING = "executing"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_EXPIRED = "expired"
    }
}

/**
 * 通用动作状态解析器：
 * 优先按动作 URI 匹配服务端/本地动态状态；
 * 当旧版服务端未返回 actionStates 时，通过兼容逻辑为非导航有状态动作回退旧字段。
 */
object PmActionStateResolver {
    private val LEGACY_STATEFUL_OPERATIONS = setOf("appeal_20028")

    fun resolve(
        uri: String?,
        defaultLabel: String,
        actionStates: Map<String, PmActionUiState>,
        legacyStatus: String? = null,
        legacyLabel: String? = null,
    ): PmActionUiState {
        if (!uri.isNullOrBlank()) {
            actionStates[uri]?.let { state ->
                return state.copy(label = state.label?.takeIf { it.isNotBlank() } ?: defaultLabel)
            }
            if (actionStates.isEmpty() && legacyStatus == PmActionUiState.STATUS_COMPLETED) {
                val operation = runCatching { PmActionProtocol.parse(uri).operation }.getOrNull()
                if (operation in LEGACY_STATEFUL_OPERATIONS) {
                    return PmActionUiState(
                        status = PmActionUiState.STATUS_COMPLETED,
                        label = legacyLabel?.takeIf { it.isNotBlank() } ?: "已启用",
                        executable = false,
                    )
                }
            }
        }
        return PmActionUiState(
            status = PmActionUiState.STATUS_ENABLED,
            label = defaultLabel,
            executable = true,
        )
    }
}
