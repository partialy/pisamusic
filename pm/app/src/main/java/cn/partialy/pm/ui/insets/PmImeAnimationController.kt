package cn.partialy.pm.ui.insets

import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import java.util.IdentityHashMap
import java.util.WeakHashMap

/**
 * 参与 IME 动画同步的目标 View 声明。
 *
 * @param view 目标 View
 * @param role 跟随上移 / 隐藏 / 不处理
 * @param hideVisibility 仅在 [PmImeTargetRole.HIDE_ON_IME] 时生效，默认 [View.GONE]
 * @param maxUpwardPx 可选上移幅度上限（px），例如矮 Sheet 防止顶出状态栏
 */
data class PmImeTarget(
    val view: View,
    val role: PmImeTargetRole = PmImeTargetRole.FOLLOW_IME,
    val hideVisibility: Int = View.GONE,
    val maxUpwardPx: (() -> Int)? = null,
)

/**
 * 状态监听订阅句柄，调用 [dispose] 注销监听。
 */
fun interface PmImeSubscription {
    fun dispose()
}

/**
 * 绑定句柄：支持增量更新目标、查询当前 IME 状态、订阅状态变化与幂等释放。
 */
interface PmImeBindingHandle {
    val currentState: PmImeState
    fun updateTargets(targets: List<PmImeTarget>)
    fun addStateListener(listener: (PmImeState) -> Unit): PmImeSubscription
    fun requestApplyInsets()
    fun dispose()
}

/**
 * 单窗口/单根 View 唯一的 IME Insets 与动画控制器。
 *
 * 关键保证：
 * 1. 在同一个 [root] 上先注册 OnApplyWindowInsetsListener、再注册 WindowInsetsAnimationCompat.Callback，
 *    避免 API 29 Impl21 代理监听被后续覆盖。
 * 2. 使用 DISPATCH_MODE_CONTINUE_ON_SUBTREE，替换 Material 1.12.0 BottomSheetDialog 默认的
 *    InsetsAnimationCallback(DISPATCH_MODE_STOP) 截断。
 * 3. 目标 View 的 translationY 按差值增量施加，释放时仅归还控制器偏移，不覆盖业务动画。
 * 4. 重复 bind 幂等；基于首次记录的 initialBottomPadding 计算，不重复累计导航栏或键盘高度。
 */
class PmImeAnimationController private constructor(
    private val root: View,
    private var paddingTarget: View,
    windowMode: PmImeWindowMode,
    paddingMode: PmImePaddingMode,
    strategy: PmImeAnimationStrategy,
) {
    private class TargetRuntimeState(
        var appliedTranslationY: Float = 0f,
        var hiddenByController: Boolean = false,
        var savedVisibility: Int = View.VISIBLE,
        var savedClickable: Boolean = true,
        var savedFocusable: Int = View.FOCUSABLE_AUTO,
        var savedImportantForAccessibility: Int = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO,
    )

    private val initialBottomPaddingPx: Int = resolveInitialBottomPadding(paddingTarget)
    private var requestedStrategy: PmImeAnimationStrategy = strategy
    private val stateMachine = PmImeAnimationStateMachine(
        initialBottomPaddingPx = initialBottomPaddingPx,
        windowMode = windowMode,
        paddingMode = paddingMode,
        strategy = resolveEffectiveStrategy(strategy, emptyList()),
    )

    private var targets: List<PmImeTarget> = emptyList()
    private val targetStates = WeakHashMap<View, TargetRuntimeState>()
    private val stateListeners = LinkedHashSet<(PmImeState) -> Unit>()
    private var onSystemBarsChanged: ((Insets) -> Unit)? = null
    private var onInsetsApplied: ((WindowInsetsCompat, PmImeState) -> Unit)? = null
    private var onFrameUpdate: ((PmImeState) -> Unit)? = null

    private val animationGenerations = IdentityHashMap<WindowInsetsAnimationCompat, Long>()
    private var latestRawInsets: WindowInsetsCompat? = null
    private var disposed: Boolean = false
    private var autoDisposeOnDetach: Boolean = false

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (!disposed) {
                ViewCompat.requestApplyInsets(v)
            }
        }

        override fun onViewDetachedFromWindow(v: View) {
            if (disposed) return
            if (autoDisposeOnDetach) {
                dispose()
            } else {
                // 视图临时 detach（如 Fragment/ViewPager 切换）时归零本控制器偏移，保留监听待重连。
                animationGenerations.clear()
                val decision = stateMachine.resetToSteady()
                applyDecision(decision, notifyFrame = false)
            }
        }
    }

    private val animationCallback = object : WindowInsetsAnimationCompat.Callback(
        DISPATCH_MODE_CONTINUE_ON_SUBTREE,
    ) {
        override fun onPrepare(animation: WindowInsetsAnimationCompat) {
            if (disposed) return
            val hasIme = (animation.typeMask and WindowInsetsCompat.Type.ime()) != 0
            val gen = stateMachine.onPrepare(hasIme) ?: return
            animationGenerations[animation] = gen
        }

        override fun onStart(
            animation: WindowInsetsAnimationCompat,
            bounds: WindowInsetsAnimationCompat.BoundsCompat,
        ): WindowInsetsAnimationCompat.BoundsCompat {
            if (disposed) return bounds
            val hasIme = (animation.typeMask and WindowInsetsCompat.Type.ime()) != 0
            if (!hasIme) return bounds
            val gen = animationGenerations[animation]
                ?: stateMachine.onPrepare(true)?.also { animationGenerations[animation] = it }
                ?: return bounds
            val decision = stateMachine.onStart(gen)
            if (decision != null) {
                applyDecision(decision, notifyFrame = true)
            }
            return bounds
        }

        override fun onProgress(
            insets: WindowInsetsCompat,
            runningAnimations: MutableList<WindowInsetsAnimationCompat>,
        ): WindowInsetsCompat {
            if (disposed) return insets
            val latestGen = runningAnimations
                .asSequence()
                .filter { (it.typeMask and WindowInsetsCompat.Type.ime()) != 0 }
                .mapNotNull { animationGenerations[it] }
                .maxOrNull()
                ?: return insets
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val frameIme = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val decision = stateMachine.onProgress(
                animationGeneration = latestGen,
                navBottomPx = navBottom,
                frameImeBottomPx = frameIme,
                imeVisible = imeVisible,
            )
            if (decision != null) {
                applyDecision(decision, notifyFrame = true)
            }
            return insets
        }

        override fun onEnd(animation: WindowInsetsAnimationCompat) {
            if (disposed) return
            val hasIme = (animation.typeMask and WindowInsetsCompat.Type.ime()) != 0
            val gen = animationGenerations.remove(animation)
            if (!hasIme || gen == null) return
            val decision = stateMachine.onEnd(gen) ?: return
            applyDecision(decision, notifyFrame = true)
        }
    }

    init {
        installListeners()
    }

    val currentState: PmImeState
        get() = stateMachine.currentState()

    private fun installListeners() {
        root.setTag(R.id.tag_pm_ime_animation_controller, this)
        reinstallWindowInsetsListeners()
        root.addOnAttachStateChangeListener(attachListener)
    }

    private fun reinstallWindowInsetsListeners() {
        // 严格顺序：先挂 OnApplyWindowInsetsListener，再挂 WindowInsetsAnimationCompat.Callback，
        // 保证 API 29 Impl21 代理正确包装既有 listener，且可完整夺回 Material BottomSheetBehavior 覆写的监听。
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            handleApplyWindowInsets(insets)
        }
        ViewCompat.setWindowInsetsAnimationCallback(root, animationCallback)
    }

    private fun handleApplyWindowInsets(insets: WindowInsetsCompat): WindowInsetsCompat {
        if (disposed) return insets
        latestRawInsets = insets
        val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())

        val decision = stateMachine.onApplyWindowInsets(
            navBottomPx = navBottom,
            imeBottomPx = imeBottom,
            imeVisible = imeVisible,
        )
        applyDecision(decision, notifyFrame = false)
        onSystemBarsChanged?.invoke(systemBars)
        onInsetsApplied?.invoke(insets, decision.state)
        return insets
    }

    private fun reconfigure(
        paddingTarget: View,
        windowMode: PmImeWindowMode,
        paddingMode: PmImePaddingMode,
        strategy: PmImeAnimationStrategy,
        targets: List<PmImeTarget>,
        autoDisposeOnDetach: Boolean,
        onSystemBarsChanged: ((Insets) -> Unit)?,
        onInsetsApplied: ((WindowInsetsCompat, PmImeState) -> Unit)?,
        onFrameUpdate: ((PmImeState) -> Unit)?,
    ) {
        if (disposed) {
            disposed = false
            installListeners()
        } else {
            // 成对重挂 OnApplyWindowInsetsListener 与 WindowInsetsAnimationCompat.Callback，
            // 防止 Material 1.12.0 BottomSheetBehavior.onLayoutChild 覆写任一回调导致状态机失联。
            reinstallWindowInsetsListeners()
        }
        val targetChanged = this.paddingTarget !== paddingTarget
        this.paddingTarget = paddingTarget
        val nextInitialBottomPadding = if (targetChanged) {
            resolveInitialBottomPadding(paddingTarget)
        } else {
            stateMachine.initialBottomPaddingPx
        }
        this.requestedStrategy = strategy
        this.autoDisposeOnDetach = autoDisposeOnDetach
        this.onSystemBarsChanged = onSystemBarsChanged
        this.onInsetsApplied = onInsetsApplied
        this.onFrameUpdate = onFrameUpdate

        updateTargetsInternal(targets)
        val effectiveStrategy = resolveEffectiveStrategy(strategy, this.targets)
        val decision = stateMachine.reconfigure(
            windowMode = windowMode,
            paddingMode = paddingMode,
            strategy = effectiveStrategy,
            initialBottomPaddingPx = nextInitialBottomPadding,
        )
        applyDecision(decision, notifyFrame = false)
        latestRawInsets?.let { raw ->
            onSystemBarsChanged?.invoke(raw.getInsets(WindowInsetsCompat.Type.systemBars()))
            onInsetsApplied?.invoke(raw, decision.state)
        }
    }

    private fun updateTargetsInternal(newTargets: List<PmImeTarget>) {
        val newViews = newTargets.mapTo(HashSet()) { it.view }
        // 释放已移除目标上由本控制器施加的偏移与隐藏状态。
        for (old in targets) {
            if (old.view !in newViews) {
                restoreTargetState(old.view)
            }
        }
        targets = newTargets.toList()
        val effectiveStrategy = resolveEffectiveStrategy(requestedStrategy, targets)
        if (effectiveStrategy != stateMachine.strategy) {
            val decision = stateMachine.reconfigure(strategy = effectiveStrategy)
            applyDecision(decision, notifyFrame = false)
        }
    }

    private fun applyDecision(decision: PmImeFrameDecision, notifyFrame: Boolean) {
        if (stateMachine.paddingMode != PmImePaddingMode.NONE) {
            if (paddingTarget.paddingBottom != decision.rootPaddingBottomPx) {
                paddingTarget.updatePadding(bottom = decision.rootPaddingBottomPx)
            }
        }

        for (target in targets) {
            when (target.role) {
                PmImeTargetRole.FOLLOW_IME -> {
                    val desired = clampUpwardOffset(decision.targetTranslationYPx, target.maxUpwardPx)
                    applyDeltaTranslationY(target.view, desired)
                }
                PmImeTargetRole.HIDE_ON_IME -> {
                    applyHideState(target, decision.hideTargets)
                }
                PmImeTargetRole.NONE -> Unit
            }
        }

        if (notifyFrame) {
            onFrameUpdate?.invoke(decision.state)
        }
        if (stateListeners.isNotEmpty()) {
            val snapshot = stateListeners.toList()
            for (listener in snapshot) {
                listener(decision.state)
            }
        }
    }

    private fun clampUpwardOffset(translationYPx: Float, maxUpwardPx: (() -> Int)?): Float {
        if (maxUpwardPx == null || translationYPx >= 0f) return translationYPx
        val limit = maxUpwardPx().coerceAtLeast(0).toFloat()
        return translationYPx.coerceAtLeast(-limit)
    }

    private fun applyDeltaTranslationY(view: View, desiredOffset: Float) {
        val runtime = targetStates.getOrPut(view) { TargetRuntimeState() }
        val delta = desiredOffset - runtime.appliedTranslationY
        if (delta != 0f) {
            view.translationY += delta
            runtime.appliedTranslationY = desiredOffset
        }
    }

    private fun applyHideState(target: PmImeTarget, shouldHide: Boolean) {
        val view = target.view
        val runtime = targetStates.getOrPut(view) { TargetRuntimeState() }
        if (shouldHide && !runtime.hiddenByController) {
            runtime.savedVisibility = view.visibility
            runtime.savedClickable = view.isClickable
            runtime.savedFocusable = view.focusable
            runtime.savedImportantForAccessibility = view.importantForAccessibility
            runtime.hiddenByController = true
            view.visibility = target.hideVisibility
            view.isClickable = false
            view.focusable = View.NOT_FOCUSABLE
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else if (!shouldHide && runtime.hiddenByController) {
            view.visibility = runtime.savedVisibility
            view.isClickable = runtime.savedClickable
            view.focusable = runtime.savedFocusable
            view.importantForAccessibility = runtime.savedImportantForAccessibility
            runtime.hiddenByController = false
        }
    }

    private fun restoreTargetState(view: View) {
        val runtime = targetStates.remove(view) ?: return
        if (runtime.appliedTranslationY != 0f) {
            view.translationY -= runtime.appliedTranslationY
            runtime.appliedTranslationY = 0f
        }
        if (runtime.hiddenByController) {
            view.visibility = runtime.savedVisibility
            view.isClickable = runtime.savedClickable
            view.focusable = runtime.savedFocusable
            view.importantForAccessibility = runtime.savedImportantForAccessibility
            runtime.hiddenByController = false
        }
    }

    fun addStateListener(listener: (PmImeState) -> Unit): PmImeSubscription {
        stateListeners.add(listener)
        listener(currentState)
        return PmImeSubscription {
            stateListeners.remove(listener)
        }
    }

    fun requestApplyInsets() {
        if (!disposed) {
            root.requestApplyInsetsWhenAttached()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        animationGenerations.clear()
        for (target in targets) {
            restoreTargetState(target.view)
        }
        targets = emptyList()
        targetStates.clear()
        stateListeners.clear()
        onSystemBarsChanged = null
        onInsetsApplied = null
        onFrameUpdate = null
        root.removeOnAttachStateChangeListener(attachListener)
        ViewCompat.setWindowInsetsAnimationCallback(root, null)
        ViewCompat.setOnApplyWindowInsetsListener(root, null)
        if (root.getTag(R.id.tag_pm_ime_animation_controller) === this) {
            root.setTag(R.id.tag_pm_ime_animation_controller, null)
        }
    }

    private fun createHandle(): PmImeBindingHandle = object : PmImeBindingHandle {
        override val currentState: PmImeState
            get() = this@PmImeAnimationController.currentState

        override fun updateTargets(targets: List<PmImeTarget>) {
            if (!disposed) {
                updateTargetsInternal(targets)
            }
        }

        override fun addStateListener(listener: (PmImeState) -> Unit): PmImeSubscription {
            return this@PmImeAnimationController.addStateListener(listener)
        }

        override fun requestApplyInsets() {
            this@PmImeAnimationController.requestApplyInsets()
        }

        override fun dispose() {
            this@PmImeAnimationController.dispose()
        }
    }

    companion object {
        /**
         * 绑定或幂等更新指定 [root] 的 IME Insets 动画控制器。
         *
         * 若使用 [PmImeAnimationStrategy.TRANSLATE_DEFERRED] 但未提供任何 [PmImeTargetRole.FOLLOW_IME] 目标，
         * 会自动安全回落到 [PmImeAnimationStrategy.ANIMATED_PADDING]，避免底栏停滞后突跳。
         */
        fun bind(
            root: View,
            paddingTarget: View = root,
            windowMode: PmImeWindowMode,
            paddingMode: PmImePaddingMode = PmImeInsetsPolicy.defaultPaddingMode(windowMode),
            strategy: PmImeAnimationStrategy = PmImeInsetsPolicy.defaultStrategy(windowMode),
            targets: List<PmImeTarget> = emptyList(),
            autoDisposeOnDetach: Boolean = false,
            onSystemBarsChanged: ((Insets) -> Unit)? = null,
            onInsetsApplied: ((WindowInsetsCompat, PmImeState) -> Unit)? = null,
            onFrameUpdate: ((PmImeState) -> Unit)? = null,
        ): PmImeBindingHandle {
            val existing = root.getTag(R.id.tag_pm_ime_animation_controller) as? PmImeAnimationController
            val controller = if (existing != null) {
                existing.reconfigure(
                    paddingTarget = paddingTarget,
                    windowMode = windowMode,
                    paddingMode = paddingMode,
                    strategy = strategy,
                    targets = targets,
                    autoDisposeOnDetach = autoDisposeOnDetach,
                    onSystemBarsChanged = onSystemBarsChanged,
                    onInsetsApplied = onInsetsApplied,
                    onFrameUpdate = onFrameUpdate,
                )
                existing
            } else {
                PmImeAnimationController(
                    root = root,
                    paddingTarget = paddingTarget,
                    windowMode = windowMode,
                    paddingMode = paddingMode,
                    strategy = strategy,
                ).also { created ->
                    created.reconfigure(
                        paddingTarget = paddingTarget,
                        windowMode = windowMode,
                        paddingMode = paddingMode,
                        strategy = strategy,
                        targets = targets,
                        autoDisposeOnDetach = autoDisposeOnDetach,
                        onSystemBarsChanged = onSystemBarsChanged,
                        onInsetsApplied = onInsetsApplied,
                        onFrameUpdate = onFrameUpdate,
                    )
                }
            }
            controller.requestApplyInsets()
            return controller.createHandle()
        }

        /**
         * 从任意子 View 向上查找所属窗口已注册的控制器，供消息宿主/特殊预览只读订阅。
         */
        fun find(view: View?): PmImeAnimationController? {
            var current: View? = view
            while (current != null) {
                val controller = current.getTag(R.id.tag_pm_ime_animation_controller) as? PmImeAnimationController
                if (controller != null && !controller.disposed) {
                    return controller
                }
                current = current.parent as? View
            }
            return null
        }

        /**
         * 只读订阅窗口 IME 状态：若祖先已有控制器则直接复用订阅，否则在 [hostRoot] 注册 OBSERVE_ONLY 控制器。
         */
        fun observe(
            hostRoot: View,
            listener: (PmImeState) -> Unit,
        ): PmImeSubscription {
            val existing = find(hostRoot)
            if (existing != null) {
                return existing.addStateListener(listener)
            }
            val handle = bind(
                root = hostRoot,
                windowMode = PmImeWindowMode.OBSERVE_ONLY,
                paddingMode = PmImePaddingMode.NONE,
                strategy = PmImeAnimationStrategy.NONE,
                autoDisposeOnDetach = false,
            )
            val sub = handle.addStateListener(listener)
            return PmImeSubscription {
                sub.dispose()
                handle.dispose()
            }
        }

        private fun resolveInitialBottomPadding(view: View): Int {
            val cached = view.getTag(R.id.tag_pm_ime_initial_padding_bottom) as? Int
            if (cached != null) return cached
            val initial = view.paddingBottom
            view.setTag(R.id.tag_pm_ime_initial_padding_bottom, initial)
            return initial
        }

        private fun resolveEffectiveStrategy(
            requested: PmImeAnimationStrategy,
            targets: List<PmImeTarget>,
        ): PmImeAnimationStrategy {
            if (requested == PmImeAnimationStrategy.TRANSLATE_DEFERRED &&
                targets.none { it.role == PmImeTargetRole.FOLLOW_IME }
            ) {
                return PmImeAnimationStrategy.ANIMATED_PADDING
            }
            return requested
        }
    }
}
