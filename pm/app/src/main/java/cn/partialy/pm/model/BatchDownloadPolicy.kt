package cn.partialy.pm.model

/**
 * 客户端批量下载上限策略（由启动配置 bootstrap.batchDownload 下发）。
 *
 * - 未登录用户禁止批量下载（resolveMaxCount 返回 null）
 * - 已登录普通用户使用 [standardMax]（默认 10）
 * - 有效 VIP 按 [vipLevelMax] 匹配对应等级上限，未配置该等级时向下回落到不超过当前等级的最高档位，最终兜底 VIP 1（默认 100）
 */
data class BatchDownloadPolicy(
    val standardMax: Int = DEFAULT_STANDARD_MAX,
    val vipLevelMax: Map<Int, Int> = mapOf(1 to DEFAULT_VIP_MAX),
) {
    fun resolveMaxCount(
        loggedIn: Boolean,
        vipActive: Boolean,
        vipLevel: Int,
    ): Int? {
        if (!loggedIn) return null
        if (!vipActive) return standardMax.coerceIn(MIN_LIMIT, MAX_LIMIT)
        val normalizedLevel = vipLevel.coerceAtLeast(1)
        vipLevelMax[normalizedLevel]?.let { return it.coerceIn(MIN_LIMIT, MAX_LIMIT) }
        val fallbackTier = vipLevelMax.entries
            .filter { it.key <= normalizedLevel }
            .maxByOrNull { it.key }
            ?.value
            ?: vipLevelMax[1]
            ?: DEFAULT_VIP_MAX
        return fallbackTier.coerceIn(MIN_LIMIT, MAX_LIMIT)
    }

    companion object {
        const val DEFAULT_STANDARD_MAX = 10
        const val DEFAULT_VIP_MAX = 100
        const val MIN_LIMIT = 1
        const val MAX_LIMIT = 5000

        val DEFAULT = BatchDownloadPolicy()

        fun fromConfig(config: BootstrapBatchDownloadConfig?): BatchDownloadPolicy {
            if (config == null) return DEFAULT
            val standard = config.standardMax
                ?.takeIf { it in MIN_LIMIT..MAX_LIMIT }
                ?: DEFAULT_STANDARD_MAX
            val vipMap = linkedMapOf(1 to DEFAULT_VIP_MAX)
            config.vipLevelMax.orEmpty().forEach { (rawLevel, rawLimit) ->
                val level = rawLevel.trim().toIntOrNull() ?: return@forEach
                if (level in 1..1000 && rawLimit in MIN_LIMIT..MAX_LIMIT) {
                    vipMap[level] = rawLimit
                }
            }
            return BatchDownloadPolicy(
                standardMax = standard,
                vipLevelMax = vipMap,
            )
        }
    }
}
