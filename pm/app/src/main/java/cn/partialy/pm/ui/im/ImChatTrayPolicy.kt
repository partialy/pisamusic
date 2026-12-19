package cn.partialy.pm.ui.im

import cn.partialy.pm.ui.insets.PmImeState

enum class ImChatPanelMode {
    NONE,
    MORE,
    EMOJI,
}

enum class ImChatPanelToggleAction {
    OPEN_ANIMATED,
    OPEN_UNDER_IME_HIDE,
    SWITCH_CONTENT,
    CLOSE_ANIMATED,
}

data class ImChatTrayImeEffect(
    val trayHeightPx: Int,
    val persistedImeHeightPx: Int? = null,
    val shouldResetPlusRotation: Boolean = false,
    val shouldHidePanelVisuals: Boolean = false,
)

/**
 * 聊天底部统一托盘（IME 占位 + 表情/加号等高面板）纯 Kotlin 状态机：
 *
 * 1. 托盘总高度恒为 `max(navBottomPx, visualImePx, animatedPanelHeightPx)`，杜绝面板与键盘高度叠加挤压；
 * 2. 仅在系统键盘稳态打开（`imeVisible && !animating` 且超过最小有效高度阈值）时记录键盘高度，
 *    彻底杜绝收起过程中的中间帧污染面板高度；
 * 3. 面板已展开时点击输入框弹键盘：锁定托盘高度不变，待键盘升起覆盖完成后静默隐藏面板内容；
 * 4. 键盘已弹出时切面板：立即将目标面板以等高就位并请求收起键盘，键盘下落期间托盘不动，自然露出面板。
 */
class ImChatTrayPolicy(
    private val defaultPanelExtraHeightPx: Int,
    private val minValidImeExtraHeightPx: Int,
    initialSavedImeHeightPx: Int = 0,
) {
    var navBottomPx: Int = 0
        private set
    var visualImePx: Int = 0
        private set
    var imeVisible: Boolean = false
        private set
    var imeAnimating: Boolean = false
        private set
    var savedImeHeightPx: Int = initialSavedImeHeightPx.coerceAtLeast(0)
        private set
    var activePanel: ImChatPanelMode = ImChatPanelMode.NONE
        private set
    var animatedPanelHeightPx: Int = 0
        private set

    private var hidingImeForPanel: Boolean = false
    private var awaitingImeToCoverPanel: Boolean = false

    fun resolvedPanelHeightPx(): Int {
        val minValid = navBottomPx + minValidImeExtraHeightPx
        return if (savedImeHeightPx >= minValid) {
            savedImeHeightPx
        } else {
            navBottomPx + defaultPanelExtraHeightPx
        }
    }

    fun currentTrayHeightPx(): Int = maxOf(navBottomPx, visualImePx, animatedPanelHeightPx)

    fun onSystemBars(navBottomPx: Int): Int {
        this.navBottomPx = navBottomPx.coerceAtLeast(0)
        if (activePanel != ImChatPanelMode.NONE && animatedPanelHeightPx > 0) {
            // 若导航栏变化且面板已稳态展开，维持不低于目标高度
            val target = resolvedPanelHeightPx()
            if (animatedPanelHeightPx < target && !awaitingImeToCoverPanel) {
                animatedPanelHeightPx = target
            }
        }
        return currentTrayHeightPx()
    }

    fun onInputTouchedWhilePanelOpen() {
        if (activePanel != ImChatPanelMode.NONE) {
            hidingImeForPanel = false
            awaitingImeToCoverPanel = true
        }
    }

    fun onTogglePanel(target: ImChatPanelMode): ImChatPanelToggleAction {
        require(target != ImChatPanelMode.NONE)
        if (activePanel == target) {
            hidingImeForPanel = false
            awaitingImeToCoverPanel = false
            return ImChatPanelToggleAction.CLOSE_ANIMATED
        }
        if (imeVisible) {
            // 键盘当前打开：立即在底层等高摆好面板，再让键盘平滑退场露出面板
            activePanel = target
            awaitingImeToCoverPanel = false
            hidingImeForPanel = true
            animatedPanelHeightPx = maxOf(visualImePx, resolvedPanelHeightPx())
            return ImChatPanelToggleAction.OPEN_UNDER_IME_HIDE
        }
        if (activePanel != ImChatPanelMode.NONE) {
            // 两个面板之间原地切换内容
            activePanel = target
            awaitingImeToCoverPanel = false
            hidingImeForPanel = false
            return ImChatPanelToggleAction.SWITCH_CONTENT
        }
        // 键盘和面板均未打开：执行与键盘等高的展开动画
        activePanel = target
        awaitingImeToCoverPanel = false
        hidingImeForPanel = false
        return ImChatPanelToggleAction.OPEN_ANIMATED
    }

    fun onPanelAnimationFrame(heightPx: Int): Int {
        animatedPanelHeightPx = heightPx.coerceAtLeast(0)
        return currentTrayHeightPx()
    }

    fun onPanelClosed(): Int {
        activePanel = ImChatPanelMode.NONE
        animatedPanelHeightPx = 0
        hidingImeForPanel = false
        awaitingImeToCoverPanel = false
        return currentTrayHeightPx()
    }

    fun onImeState(state: PmImeState): ImChatTrayImeEffect {
        navBottomPx = state.navBottomPx.coerceAtLeast(0)
        imeVisible = state.imeVisible
        imeAnimating = state.animating
        visualImePx = if (state.animating) {
            state.currentImePx.coerceAtLeast(0)
        } else {
            state.targetImePx.coerceAtLeast(0)
        }

        // 仅在键盘完全展开稳态下记录真实高度，防止收起过程帧污染面板高度
        var persistedHeight: Int? = null
        val minValid = navBottomPx + minValidImeExtraHeightPx
        if (state.imeVisible && !state.animating && state.targetImePx >= minValid) {
            if (savedImeHeightPx != state.targetImePx) {
                savedImeHeightPx = state.targetImePx
                persistedHeight = savedImeHeightPx
            }
        }

        if (!state.imeVisible) {
            // 键盘已开始或完成收起：释放键盘切面板保护标记
            hidingImeForPanel = false
        }

        var resetPlus = false
        var hidePanelVisuals = false

        if (state.imeVisible && activePanel != ImChatPanelMode.NONE && !hidingImeForPanel) {
            // 面板展开期间键盘升起：保持托盘高度不动让键盘覆盖，并将 × 旋回 +
            if (!awaitingImeToCoverPanel) {
                awaitingImeToCoverPanel = true
            }
            resetPlus = true
            if (!state.animating) {
                // 键盘已完全覆盖面板区：静默隐藏底层面板内容，零跳动
                activePanel = ImChatPanelMode.NONE
                animatedPanelHeightPx = 0
                awaitingImeToCoverPanel = false
                hidePanelVisuals = true
            }
        }

        return ImChatTrayImeEffect(
            trayHeightPx = currentTrayHeightPx(),
            persistedImeHeightPx = persistedHeight,
            shouldResetPlusRotation = resetPlus,
            shouldHidePanelVisuals = hidePanelVisuals,
        )
    }
}
