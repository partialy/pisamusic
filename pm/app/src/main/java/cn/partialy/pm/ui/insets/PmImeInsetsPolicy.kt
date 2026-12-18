package cn.partialy.pm.ui.insets

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 窗口级 IME 避让所有权模式：按窗口而非按业务页面归口。
 */
enum class PmImeWindowMode {
    /** Edge-to-Edge Activity 根容器拥有 IME 避让所有权。 */
    ROOT_IME_PADDING,

    /** 矮 / wrap_content BottomSheet：在 design_bottom_sheet 层协调回调，整卡随键盘平移。 */
    SHEET_WHOLE_TRANSLATE,

    /** 固定高 / 大高度 BottomSheet：接管 design_bottom_sheet 回调并按可用窗口约束高度，内部压缩滚动区。 */
    SHEET_INTERNAL_COMPRESS,

    /** 居中 WRAP_CONTENT 输入 Dialog：仅统一启用 SOFT_INPUT_ADJUST_RESIZE，沿用系统避让。 */
    DIALOG_SYSTEM_RESIZE,

    /** 仅观测并发布 IME 状态，不写入 padding 或 translationY。 */
    OBSERVE_ONLY,
}

/**
 * IME 动画驱动策略（同一遮挡路径二选一，禁止叠加）。
 */
enum class PmImeAnimationStrategy {
    /**
     * 延迟 Padding + 纯 translationY（零重排）：
     * 弹出期延迟应用根/内容 paddingBottom，逐帧仅移动目标 View；
     * onEnd 同帧落盘最终 paddingBottom 并清零控制器偏移；
     * 收起第 0 帧释放 paddingBottom 并同步施加当前帧偏移，再平滑滑回 0。
     */
    TRANSLATE_DEFERRED,

    /**
     * 逐帧更新 paddingBottom（对齐 Compose imePadding）：
     * 动画期间拦截 onApplyWindowInsets 终态跳变，onProgress 直接按实时 IME 高度推进。
     */
    ANIMATED_PADDING,

    /** 无逐帧动画，直接应用终态。 */
    NONE,
}

/**
 * 底部安全区 Padding 计算语义。
 */
enum class PmImePaddingMode {
    /** 仅补足 max(0, ime - nav)，导航栏由页面底栏自行处理。 */
    EXTRA_OVER_NAV,

    /** 同时拥有导航栏与 IME 避让所有权，底部补 max(nav, ime)。 */
    MAX_WITH_NAV,

    /** 不写入底部 padding。 */
    NONE,
}

/**
 * 参与 IME 联动的单个目标 View 角色。
 */
enum class PmImeTargetRole {
    /** 在 TRANSLATE_DEFERRED 下随实时 frameExtraIme 上移，onEnd 归零。 */
    FOLLOW_IME,

    /** 键盘可见时隐藏并阻断点击与无障碍焦点（仅用于已有隐藏行为的组件）。 */
    HIDE_ON_IME,

    /** 保持原样。 */
    NONE,
}

/**
 * 单窗口当前 IME 与底部安全区状态快照（单位均为同一窗口坐标系下的 px）。
 */
data class PmImeState(
    val navBottomPx: Int = 0,
    val imeBottomPx: Int = 0,
    val imeVisible: Boolean = false,
    val animating: Boolean = false,
    val currentImePx: Int = 0,
    val targetImePx: Int = 0,
    val currentExtraImePx: Int = 0,
    val targetExtraImePx: Int = 0,
    val occlusionPx: Int = 0,
    val windowMode: PmImeWindowMode = PmImeWindowMode.OBSERVE_ONLY,
)

/**
 * 状态机每帧/每事件产出的纯计算结果。
 */
data class PmImeFrameDecision(
    val rootPaddingBottomPx: Int,
    val targetTranslationYPx: Float,
    val hideTargets: Boolean,
    val state: PmImeState,
)

/**
 * 纯 Kotlin IME 几何与策略计算（零 Android 框架依赖，便于 JVM 单测）。
 */
object PmImeInsetsPolicy {

    fun computeOcclusion(navBottomPx: Int, imeBottomPx: Int): Int {
        return max(navBottomPx.coerceAtLeast(0), imeBottomPx.coerceAtLeast(0))
    }

    fun computeExtraIme(navBottomPx: Int, imeBottomPx: Int): Int {
        return (imeBottomPx.coerceAtLeast(0) - navBottomPx.coerceAtLeast(0)).coerceAtLeast(0)
    }

    fun computeBaseBottomInset(paddingMode: PmImePaddingMode, navBottomPx: Int): Int {
        val nav = navBottomPx.coerceAtLeast(0)
        return when (paddingMode) {
            PmImePaddingMode.EXTRA_OVER_NAV -> 0
            PmImePaddingMode.MAX_WITH_NAV -> nav
            PmImePaddingMode.NONE -> 0
        }
    }

    fun computeTargetBottomInset(
        paddingMode: PmImePaddingMode,
        navBottomPx: Int,
        imeBottomPx: Int,
    ): Int {
        return when (paddingMode) {
            PmImePaddingMode.EXTRA_OVER_NAV -> computeExtraIme(navBottomPx, imeBottomPx)
            PmImePaddingMode.MAX_WITH_NAV -> computeOcclusion(navBottomPx, imeBottomPx)
            PmImePaddingMode.NONE -> 0
        }
    }

    fun computeTargetBottomPadding(
        initialBottomPaddingPx: Int,
        paddingMode: PmImePaddingMode,
        navBottomPx: Int,
        imeBottomPx: Int,
    ): Int {
        val baseInitial = initialBottomPaddingPx.coerceAtLeast(0)
        return baseInitial + computeTargetBottomInset(paddingMode, navBottomPx, imeBottomPx)
    }

    /**
     * 计算 TRANSLATE_DEFERRED 在当前帧需要施加给 FOLLOW_IME 目标的向上位移量（>= 0 px）。
     * 无论 EXTRA_OVER_NAV 还是 MAX_WITH_NAV，终态与基态底部 padding 的差值恒为 max(0, frameIme - nav)。
     */
    fun computeDeferredDeltaPx(
        paddingMode: PmImePaddingMode,
        navBottomPx: Int,
        frameImePx: Int,
    ): Int {
        return when (paddingMode) {
            PmImePaddingMode.EXTRA_OVER_NAV,
            PmImePaddingMode.MAX_WITH_NAV -> computeExtraIme(navBottomPx, frameImePx)
            PmImePaddingMode.NONE -> 0
        }
    }

    /**
     * 计算 Sheet 在当前可用窗口高度下的高度上限。
     * - 高 Sheet（内部已通过 MAX_WITH_NAV padding 避让 IME）：deductIme = false，仅扣除状态栏，
     *   避免外壳高度和内部 padding 双重扣除 IME。
     * - 矮 Sheet 或未扣内部 IME padding 的场景：deductIme = true 时扣除当前 IME，防止顶出屏幕。
     */
    fun computeSheetHeightLimitPx(
        windowHeightPx: Int,
        statusBarTopPx: Int,
        imeBottomPx: Int,
        fraction: Float,
        deductIme: Boolean = false,
    ): Int {
        val safeWindow = windowHeightPx.coerceAtLeast(0)
        val safeTop = statusBarTopPx.coerceAtLeast(0)
        val safeIme = if (deductIme) imeBottomPx.coerceAtLeast(0) else 0
        val usable = (safeWindow - safeTop - safeIme).coerceAtLeast(0)
        val clampedFraction = fraction.coerceIn(0f, 1f)
        val fractionalTarget = (safeWindow * clampedFraction).roundToInt()
        return minOf(usable, fractionalTarget)
    }

    /**
     * 独立完整坐标系窗口（如 PmMessageHost）计算可用安全高度，避免重复扣除导航栏。
     */
    fun computeUsableWindowHeightPx(
        windowHeightPx: Int,
        topInsetPx: Int,
        navBottomPx: Int,
        imeBottomPx: Int,
    ): Int {
        val bottomOcclusion = computeOcclusion(navBottomPx, imeBottomPx)
        return (windowHeightPx.coerceAtLeast(0) - topInsetPx.coerceAtLeast(0) - bottomOcclusion)
            .coerceAtLeast(0)
    }

    fun defaultPaddingMode(windowMode: PmImeWindowMode): PmImePaddingMode = when (windowMode) {
        PmImeWindowMode.ROOT_IME_PADDING -> PmImePaddingMode.EXTRA_OVER_NAV
        PmImeWindowMode.SHEET_WHOLE_TRANSLATE -> PmImePaddingMode.MAX_WITH_NAV
        PmImeWindowMode.SHEET_INTERNAL_COMPRESS -> PmImePaddingMode.MAX_WITH_NAV
        PmImeWindowMode.DIALOG_SYSTEM_RESIZE -> PmImePaddingMode.NONE
        PmImeWindowMode.OBSERVE_ONLY -> PmImePaddingMode.NONE
    }

    fun defaultStrategy(windowMode: PmImeWindowMode): PmImeAnimationStrategy = when (windowMode) {
        PmImeWindowMode.ROOT_IME_PADDING -> PmImeAnimationStrategy.ANIMATED_PADDING
        PmImeWindowMode.SHEET_WHOLE_TRANSLATE -> PmImeAnimationStrategy.ANIMATED_PADDING
        PmImeWindowMode.SHEET_INTERNAL_COMPRESS -> PmImeAnimationStrategy.ANIMATED_PADDING
        PmImeWindowMode.DIALOG_SYSTEM_RESIZE -> PmImeAnimationStrategy.NONE
        PmImeWindowMode.OBSERVE_ONLY -> PmImeAnimationStrategy.NONE
    }
}

/**
 * 纯 Kotlin IME 动画状态机：
 * 统一处理双策略、动画代次隔离、反向/打断续接、零动画终态和浮动键盘（visible=true 且 bottom=0）。
 */
class PmImeAnimationStateMachine(
    initialBottomPaddingPx: Int,
    windowMode: PmImeWindowMode,
    paddingMode: PmImePaddingMode = PmImeInsetsPolicy.defaultPaddingMode(windowMode),
    strategy: PmImeAnimationStrategy = PmImeInsetsPolicy.defaultStrategy(windowMode),
) {
    var initialBottomPaddingPx: Int = initialBottomPaddingPx.coerceAtLeast(0)
        private set
    var windowMode: PmImeWindowMode = windowMode
        private set
    var paddingMode: PmImePaddingMode = paddingMode
        private set
    var strategy: PmImeAnimationStrategy = strategy
        private set

    var generation: Long = 0L
        private set
    var isAnimating: Boolean = false
        private set

    private var awaitingStart: Boolean = false
    private var navBottomPx: Int = 0
    private var targetImeBottomPx: Int = 0
    private var targetImeVisible: Boolean = false
    private var startVisualImePx: Int = 0
    private var currentVisualImePx: Int = 0
    private var lastAppliedPaddingBottomPx: Int = this.initialBottomPaddingPx
    private var lastAppliedTranslationYPx: Float = 0f

    fun reconfigure(
        windowMode: PmImeWindowMode = this.windowMode,
        paddingMode: PmImePaddingMode = this.paddingMode,
        strategy: PmImeAnimationStrategy = this.strategy,
        initialBottomPaddingPx: Int = this.initialBottomPaddingPx,
    ): PmImeFrameDecision {
        this.windowMode = windowMode
        this.paddingMode = paddingMode
        this.strategy = strategy
        this.initialBottomPaddingPx = initialBottomPaddingPx.coerceAtLeast(0)
        if (!isAnimating) {
            return buildSteadyDecision()
        }
        return buildProgressDecision(currentVisualImePx, targetImeVisible)
    }

    /**
     * 响应系统 onApplyWindowInsets：
     * - 动画期间仅记录终态目标，拦截 padding 跳变；
     * - 非动画态（含关闭系统动画、硬件/浮动键盘、首次 attach）直接应用终态。
     */
    fun onApplyWindowInsets(
        navBottomPx: Int,
        imeBottomPx: Int,
        imeVisible: Boolean,
    ): PmImeFrameDecision {
        this.navBottomPx = navBottomPx.coerceAtLeast(0)
        this.targetImeBottomPx = imeBottomPx.coerceAtLeast(0)
        this.targetImeVisible = imeVisible

        if (isAnimating && strategy != PmImeAnimationStrategy.NONE) {
            // 动画期间拦截终态跳变，维持当前视觉态等待 onStart/onProgress 驱动。
            return PmImeFrameDecision(
                rootPaddingBottomPx = lastAppliedPaddingBottomPx,
                targetTranslationYPx = lastAppliedTranslationYPx,
                hideTargets = targetImeVisible,
                state = snapshotState(animating = true),
            )
        }

        currentVisualImePx = this.targetImeBottomPx
        return buildSteadyDecision()
    }

    /**
     * 响应 WindowInsetsAnimationCompat.Callback.onPrepare。
     * 返回本轮动画代次；非 IME 动画返回 null。
     */
    fun onPrepare(hasImeTypeMask: Boolean): Long? {
        if (!hasImeTypeMask) return null
        generation += 1L
        // 若正在动画中被打断反向，从当前实时视觉位置继续，避免从旧终点跳变。
        startVisualImePx = currentVisualImePx
        isAnimating = true
        awaitingStart = true
        return generation
    }

    /**
     * 响应 WindowInsetsAnimationCompat.Callback.onStart。
     * - TRANSLATE_DEFERRED：弹出延后根 padding；收起第 0 帧释放根 padding 并同步施加当前帧位移，零闪跳。
     * - ANIMATED_PADDING：锁定起始帧 padding，等待 onProgress 逐帧推进。
     */
    fun onStart(
        animationGeneration: Long,
        navBottomPx: Int = this.navBottomPx,
        targetImeBottomPx: Int = this.targetImeBottomPx,
        targetImeVisible: Boolean = this.targetImeVisible,
    ): PmImeFrameDecision? {
        if (animationGeneration != generation) return null
        this.navBottomPx = navBottomPx.coerceAtLeast(0)
        this.targetImeBottomPx = targetImeBottomPx.coerceAtLeast(0)
        this.targetImeVisible = targetImeVisible
        awaitingStart = false

        if (strategy == PmImeAnimationStrategy.NONE) {
            currentVisualImePx = this.targetImeBottomPx
            return buildSteadyDecision(animating = true)
        }

        return buildProgressDecision(startVisualImePx, this.targetImeVisible)
    }

    /**
     * 响应 WindowInsetsAnimationCompat.Callback.onProgress。
     */
    fun onProgress(
        animationGeneration: Long,
        navBottomPx: Int,
        frameImeBottomPx: Int,
        imeVisible: Boolean = targetImeVisible,
    ): PmImeFrameDecision? {
        if (animationGeneration != generation) return null
        this.navBottomPx = navBottomPx.coerceAtLeast(0)
        val clampedFrameIme = frameImeBottomPx.coerceAtLeast(0)
        currentVisualImePx = clampedFrameIme
        awaitingStart = false

        if (strategy == PmImeAnimationStrategy.NONE) {
            return buildSteadyDecision(animating = true)
        }

        return buildProgressDecision(clampedFrameIme, imeVisible)
    }

    /**
     * 响应 WindowInsetsAnimationCompat.Callback.onEnd。
     * 旧动画代次结束时直接忽略，防止清理掉新动画状态。
     */
    fun onEnd(animationGeneration: Long): PmImeFrameDecision? {
        if (animationGeneration != generation) return null
        isAnimating = false
        awaitingStart = false
        currentVisualImePx = targetImeBottomPx
        return buildSteadyDecision(animating = false)
    }

    /**
     * 视图 detach 或控制器 dispose 时的安全复位。
     */
    fun resetToSteady(): PmImeFrameDecision {
        generation += 1L
        isAnimating = false
        awaitingStart = false
        currentVisualImePx = targetImeBottomPx
        return buildSteadyDecision(animating = false)
    }

    fun currentState(): PmImeState = snapshotState(animating = isAnimating)

    private fun buildProgressDecision(frameImePx: Int, visible: Boolean): PmImeFrameDecision {
        val basePadding = initialBottomPaddingPx.coerceAtLeast(0) +
            PmImeInsetsPolicy.computeBaseBottomInset(paddingMode, navBottomPx)
        val rootPadding: Int
        val translationY: Float
        when (strategy) {
            PmImeAnimationStrategy.TRANSLATE_DEFERRED -> {
                rootPadding = basePadding
                translationY = -PmImeInsetsPolicy
                    .computeDeferredDeltaPx(paddingMode, navBottomPx, frameImePx)
                    .toFloat()
            }
            PmImeAnimationStrategy.ANIMATED_PADDING -> {
                rootPadding = PmImeInsetsPolicy.computeTargetBottomPadding(
                    initialBottomPaddingPx = initialBottomPaddingPx,
                    paddingMode = paddingMode,
                    navBottomPx = navBottomPx,
                    imeBottomPx = frameImePx,
                )
                translationY = 0f
            }
            PmImeAnimationStrategy.NONE -> {
                rootPadding = PmImeInsetsPolicy.computeTargetBottomPadding(
                    initialBottomPaddingPx = initialBottomPaddingPx,
                    paddingMode = paddingMode,
                    navBottomPx = navBottomPx,
                    imeBottomPx = targetImeBottomPx,
                )
                translationY = 0f
            }
        }
        lastAppliedPaddingBottomPx = rootPadding
        lastAppliedTranslationYPx = translationY
        return PmImeFrameDecision(
            rootPaddingBottomPx = rootPadding,
            targetTranslationYPx = translationY,
            hideTargets = visible,
            state = snapshotState(animating = true),
        )
    }

    private fun buildSteadyDecision(animating: Boolean = false): PmImeFrameDecision {
        val finalPadding = PmImeInsetsPolicy.computeTargetBottomPadding(
            initialBottomPaddingPx = initialBottomPaddingPx,
            paddingMode = paddingMode,
            navBottomPx = navBottomPx,
            imeBottomPx = targetImeBottomPx,
        )
        lastAppliedPaddingBottomPx = finalPadding
        lastAppliedTranslationYPx = 0f
        return PmImeFrameDecision(
            rootPaddingBottomPx = finalPadding,
            targetTranslationYPx = 0f,
            hideTargets = targetImeVisible,
            state = snapshotState(animating = animating),
        )
    }

    private fun snapshotState(animating: Boolean): PmImeState {
        val visualIme = if (animating) currentVisualImePx else targetImeBottomPx
        return PmImeState(
            navBottomPx = navBottomPx,
            imeBottomPx = targetImeBottomPx,
            imeVisible = targetImeVisible,
            animating = animating,
            currentImePx = visualIme,
            targetImePx = targetImeBottomPx,
            currentExtraImePx = PmImeInsetsPolicy.computeExtraIme(navBottomPx, visualIme),
            targetExtraImePx = PmImeInsetsPolicy.computeExtraIme(navBottomPx, targetImeBottomPx),
            occlusionPx = PmImeInsetsPolicy.computeOcclusion(navBottomPx, visualIme),
            windowMode = windowMode,
        )
    }
}
