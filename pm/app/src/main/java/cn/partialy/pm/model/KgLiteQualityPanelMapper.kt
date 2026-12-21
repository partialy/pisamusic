package cn.partialy.pm.model

import cn.partialy.pm.R
import cn.partialy.pm.network.api.KgLiteQualityItemDto
import cn.partialy.pm.network.api.KgLiteQualityState
import cn.partialy.pm.network.api.KgLiteSongQualitiesPayload

data class KgLiteQualityPanelRow(
    val option: DownloadQualityOption,
    val state: KgLiteQualityState,
)

data class KgLiteQualityPanelModel(
    val rows: List<KgLiteQualityPanelRow>,
    val fallbackUnknown: Boolean,
)

/**
 * 将按需查询返回的酷狗概念版音质四态 DTO 映射到播放音质选项列表：
 * - available：可选播放；
 * - locked：保留可点尝试，不展示角标；
 * - missing：直接过滤隐藏，不展示；
 * - unknown：保留可点尝试（由服务端取链最终裁决）并标注“状态未知”；
 * 接口失败时回落静态目录并统一标为 unknown。
 */
object KgLiteQualityPanelMapper {
    fun build(
        baseOptions: List<DownloadQualityOption>,
        payload: KgLiteSongQualitiesPayload?,
        queryFailed: Boolean,
    ): KgLiteQualityPanelModel {
        if (queryFailed || payload == null || payload.qualities.isEmpty()) {
            val fallbackRows = baseOptions.map { option ->
                KgLiteQualityPanelRow(
                    option = option.copy(
                        badgeRes = if (option.enabled) R.string.kgl_quality_state_unknown else option.badgeRes,
                        badgeText = null,
                    ),
                    state = KgLiteQualityState.UNKNOWN,
                )
            }
            return KgLiteQualityPanelModel(rows = fallbackRows, fallbackUnknown = true)
        }

        val byKey = payload.qualities.associateBy { it.key.trim().lowercase() }
        val byValue = payload.qualities.associateBy { it.value.trim().lowercase() }

        val rows = baseOptions.mapNotNull { base ->
            val key = base.choice.toPlaybackQualityKey().lowercase()
            val value = (base.choice as? DownloadQualityChoice.KugouLite)?.quality?.lowercase().orEmpty()
            val dto: KgLiteQualityItemDto? = byKey[key] ?: byValue[value]
            val state = dto?.parsedState() ?: KgLiteQualityState.UNKNOWN

            if (state == KgLiteQualityState.MISSING) {
                return@mapNotNull null
            }

            if (!base.enabled) {
                return@mapNotNull KgLiteQualityPanelRow(
                    option = base.copy(enabled = false, badgeRes = base.badgeRes, badgeText = null),
                    state = KgLiteQualityState.LOCKED,
                )
            }

            when (state) {
                KgLiteQualityState.AVAILABLE -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = true, badgeRes = null, badgeText = null),
                    state = KgLiteQualityState.AVAILABLE,
                )
                KgLiteQualityState.LOCKED -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = true, badgeRes = null, badgeText = null),
                    state = KgLiteQualityState.LOCKED,
                )
                KgLiteQualityState.UNKNOWN -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = true, badgeRes = R.string.kgl_quality_state_unknown, badgeText = null),
                    state = KgLiteQualityState.UNKNOWN,
                )
                KgLiteQualityState.MISSING -> null
            }
        }
        return KgLiteQualityPanelModel(rows = rows, fallbackUnknown = false)
    }
}
