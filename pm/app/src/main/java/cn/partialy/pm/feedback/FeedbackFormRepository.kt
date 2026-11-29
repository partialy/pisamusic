package cn.partialy.pm.feedback

import cn.partialy.pm.model.FeedbackFormConfigDto
import cn.partialy.pm.model.FeedbackFormTypeOptionDto
import cn.partialy.pm.network.api.SystemApiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 反馈表单配置仓库：内存缓存 + 进入页面异步刷新 + 默认值兜底。
 * 提交被服务端判定为参数越界时调用 [refresh] 强制刷新一次再重试。
 */
@Singleton
class FeedbackFormRepository @Inject constructor(
    private val systemApiService: SystemApiService,
) {
    private val mutex = Mutex()
    private val _config = MutableStateFlow(DEFAULT_CONFIG)
    val config: StateFlow<FeedbackFormConfigDto> = _config.asStateFlow()

    fun current(): FeedbackFormConfigDto = _config.value

    suspend fun refresh(): FeedbackFormConfigDto = withContext(Dispatchers.IO) {
        mutex.withLock {
            val remote = runCatching { systemApiService.getFeedbackFormConfig() }.getOrNull()
            val data = remote?.data?.takeIf { remote.success && remote.code == 0 }
            if (data != null) {
                _config.value = normalize(data)
            }
            _config.value
        }
    }

    private fun normalize(raw: FeedbackFormConfigDto): FeedbackFormConfigDto {
        val types = raw.types
            ?.mapNotNull { item ->
                val value = item.value.trim()
                if (value.isEmpty()) return@mapNotNull null
                FeedbackFormTypeOptionDto(
                    value = value,
                    label = item.label.trim().ifEmpty { value },
                    hint = item.hint.trim(),
                )
            }
            .orEmpty()
        return FeedbackFormConfigDto(
            types = types.ifEmpty { DEFAULT_CONFIG.types },
            // 越界值一律回落默认，保证表单永远可用
            maxDescriptionLength = raw.maxDescriptionLength.takeIf { it in 1..2000 }
                ?: DEFAULT_CONFIG.maxDescriptionLength,
            maxImageBytes = raw.maxImageBytes.takeIf { it in MIN_IMAGE_BYTES..MAX_IMAGE_BYTES }
                ?: DEFAULT_CONFIG.maxImageBytes,
            maxImages = raw.maxImages.takeIf { it in 1..10 } ?: DEFAULT_CONFIG.maxImages,
        )
    }

    companion object {
        private const val MIN_IMAGE_BYTES = 1024 * 1024
        private const val MAX_IMAGE_BYTES = 20 * 1024 * 1024

        /** 与服务端默认配置一致，用于配置接口不可用时兜底 */
        val DEFAULT_CONFIG = FeedbackFormConfigDto(
            types = listOf(
                FeedbackFormTypeOptionDto("bug", "功能异常", "播放中断、崩溃、卡顿等问题，请尽量说明出现场景"),
                FeedbackFormTypeOptionDto("suggestion", "功能建议", "希望新增或改进的功能，欢迎描述使用场景"),
                FeedbackFormTypeOptionDto("account", "账号问题", "登录、同步、会员权限等账号相关问题"),
                FeedbackFormTypeOptionDto("other", "其他问题", "以上都不符合时选择，请尽量描述清楚"),
            ),
            maxDescriptionLength = 500,
            maxImageBytes = 5 * 1024 * 1024,
            maxImages = 3,
        )
    }
}
