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
 * - locked：禁用并标注“需授权”；
 * - missing：禁用并标注“无此音质”；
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

        val rows = baseOptions.map { base ->
            val key = base.choice.toPlaybackQualityKey().lowercase()
            val value = (base.choice as? DownloadQualityChoice.KugouLite)?.quality?.lowercase().orEmpty()
            val dto: KgLiteQualityItemDto? = byKey[key] ?: byValue[value]
            val state = dto?.parsedState() ?: KgLiteQualityState.UNKNOWN

            if (!base.enabled) {
                // 本地访问策略已锁定的档位（如仅下载）仍以缺失优先提示，其余保留原锁定态。
                val mappedState = if (state == KgLiteQualityState.MISSING) KgLiteQualityState.MISSING else KgLiteQualityState.LOCKED
                val badgeRes = if (mappedState == KgLiteQualityState.MISSING) R.string.kgl_quality_state_missing else base.badgeRes
                return@map KgLiteQualityPanelRow(
                    option = base.copy(enabled = false, badgeRes = badgeRes, badgeText = null),
                    state = mappedState,
                )
            }

            when (state) {
                KgLiteQualityState.AVAILABLE -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = true, badgeRes = null, badgeText = null),
                    state = KgLiteQualityState.AVAILABLE,
                )
                KgLiteQualityState.LOCKED -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = false, badgeRes = R.string.kgl_quality_state_locked, badgeText = null),
                    state = KgLiteQualityState.LOCKED,
                )
                KgLiteQualityState.MISSING -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = false, badgeRes = R.string.kgl_quality_state_missing, badgeText = null),
                    state = KgLiteQualityState.MISSING,
                )
                KgLiteQualityState.UNKNOWN -> KgLiteQualityPanelRow(
                    option = base.copy(enabled = true, badgeRes = R.string.kgl_quality_state_unknown, badgeText = null),
                    state = KgLiteQualityState.UNKNOWN,
                )
            }
        }
        return KgLiteQualityPanelModel(rows = rows, fallbackUnknown = false)
    }
}
