package cn.partialy.pm.ui.guide

import android.view.View
import androidx.annotation.ColorInt

/** 高亮镂空形状。 */
sealed interface GuideShape {
    data object Circle : GuideShape
    data object Rect : GuideShape
    data class RoundedRect(val radiusDp: Float = 16f) : GuideShape
    data object Pill : GuideShape
}

/** 提示卡片相对目标区域的摆放策略。 */
enum class GuidePlacement {
    Above,
    Below,
    Left,
    Right,
    Auto,
}

/** 遮罩层手势策略。 */
enum class GuideInteraction {
    /** 仅提示卡片可交互，遮罩与高亮目标全部拦截。 */
    BlockAll,
    /** 高亮目标区域透传真实手势（点击、拖动、长按），其他区域拦截。 */
    PassThroughTarget,
}

/** 引导展示频次策略。 */
sealed interface GuideShowPolicy {
    /** 永久仅展示一次。 */
    data object Once : GuideShowPolicy
    /** 指定版本键仅展示一次。 */
    data class OncePerVersion(val versionKey: String) : GuideShowPolicy
    /** 手动触发模式，不校验也不写入持久化完成记录（如开发者预览）。 */
    data object Manual : GuideShowPolicy
}

/** 引导关闭原因，用于区分“永久完成”与“临时中断”。 */
enum class GuideDismissReason(val marksCompleted: Boolean) {
    ConfirmButton(true),
    CloseButton(true),
    BackPressed(true),
    CompletedExternally(true),
    HostPaused(false),
    HostDestroyed(false),
    Replaced(false),
    TargetUnavailable(false),
}

/** 单个真实 View 高亮目标定义。 */
data class GuideTarget(
    val view: View,
    val shape: GuideShape = GuideShape.RoundedRect(),
    val paddingDp: Float = 4f,
    @param:ColorInt val strokeColor: Int? = null,
    val strokeWidthDp: Float = 1.5f,
)

/**
 * 聚焦式功能引导配置。
 * V1 以单步骤为主，同时预留 [stepIndex]/[totalSteps] 以便后续扩展多步骤引导流。
 */
data class FeatureGuideSpec(
    val id: String,
    val title: CharSequence,
    val message: CharSequence,
    val targets: List<GuideTarget>,
    val placement: GuidePlacement = GuidePlacement.Auto,
    val interaction: GuideInteraction = GuideInteraction.BlockAll,
    val showPolicy: GuideShowPolicy = GuideShowPolicy.Once,
    val confirmText: CharSequence? = null,
    val showCloseButton: Boolean = true,
    /** 自定义遮罩透明度（0f..1f）；为空时使用主题默认 70% 暗色遮罩。 */
    val scrimAlpha: Float? = null,
    val stepIndex: Int = 0,
    val totalSteps: Int = 1,
    val onDismiss: ((GuideDismissReason) -> Unit)? = null,
)

/** 正在展示或排队中的功能引导句柄。 */
interface FeatureGuideHandle {
    fun dismiss()
    fun isShowing(): Boolean
}
