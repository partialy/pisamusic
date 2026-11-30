package cn.partialy.pm.model

/**
 * item 级定时红点规则：红点显隐只依据本规则 + 当前时间，与入口承载的业务无关。
 * 服务端总是下发该字段；旧配置缺失时由 Gson 使用默认值兜底为 off。
 */
data class SidebarBadgeRuleDto(
    val mode: String = "off",
    val period: String = "daily",
    val startMinute: Int = 0,
    val endMinute: Int = 0,
)
