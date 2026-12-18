package cn.partialy.pm.ui.insets

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PmImeAnimationControllerTest {

    @Test
    fun extraOverNavAppliesTerminalPaddingWithoutAccumulationOnRebind() = onMain { context ->
        val root = FrameLayout(context).apply { setPadding(0, 0, 0, 16) }
        val handle = PmImeAnimationController.bind(
            root = root,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )

        val opened = insets(navBottom = 48, imeBottom = 300, imeVisible = true)
        ViewCompat.dispatchApplyWindowInsets(root, opened)
        assertEquals(16 + (300 - 48), root.paddingBottom)
        assertTrue(handle.currentState.imeVisible)
        assertEquals(252, handle.currentState.currentExtraImePx)

        // 重复绑定并再次分发 Insets，不得累计初始 padding 或重复扣减
        PmImeAnimationController.bind(
            root = root,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )
        ViewCompat.dispatchApplyWindowInsets(root, opened)
        assertEquals(16 + (300 - 48), root.paddingBottom)

        val closed = insets(navBottom = 48, imeBottom = 0, imeVisible = false)
        ViewCompat.dispatchApplyWindowInsets(root, closed)
        assertEquals(16, root.paddingBottom)
        assertFalse(handle.currentState.imeVisible)

        handle.dispose()
    }

    @Test
    fun maxWithNavPreservesChildInsetsDispatch() = onMain { context ->
        val root = FrameLayout(context).apply { setPadding(0, 0, 0, 12) }
        val child = View(context)
        root.addView(child)

        var childObservedNavBottom = -1
        ViewCompat.setOnApplyWindowInsetsListener(child) { _, windowInsets ->
            childObservedNavBottom = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            windowInsets
        }

        val handle = PmImeAnimationController.bind(
            root = root,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 48, imeBottom = 0, imeVisible = false))
        assertEquals(12 + 48, root.paddingBottom)
        assertEquals(48, childObservedNavBottom)

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 48, imeBottom = 320, imeVisible = true))
        assertEquals(12 + 320, root.paddingBottom)
        assertEquals(48, childObservedNavBottom)

        handle.dispose()
    }

    @Test
    fun deferredTargetBindingPreservesBusinessTranslationAndCleansUpOnDispose() = onMain { context ->
        val root = FrameLayout(context)
        val bottomBar = View(context).apply { translationY = 18f }
        root.addView(bottomBar)

        val handle = PmImeAnimationController.bind(
            root = root,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(bottomBar, PmImeTargetRole.FOLLOW_IME)),
        )

        assertNotNull(PmImeAnimationController.find(bottomBar))

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 40, imeBottom = 260, imeVisible = true))
        // 非动画态直接落盘终态 padding，不覆写业务自身的 translationY
        assertEquals(220, root.paddingBottom)
        assertEquals(18f, bottomBar.translationY, 0.01f)

        handle.updateTargets(emptyList())
        assertEquals(18f, bottomBar.translationY, 0.01f)

        handle.dispose()
        assertNull(PmImeAnimationController.find(root))
        assertNull(PmImeAnimationController.find(bottomBar))
        assertEquals(18f, bottomBar.translationY, 0.01f)
    }

    @Test
    fun observeOnlyPublishesStateWithoutMutatingLayoutAndSupportsUnsubscribe() = onMain { context ->
        val root = FrameLayout(context).apply { setPadding(0, 0, 0, 24) }
        val received = mutableListOf<PmImeState>()
        val subscription = PmImeAnimationController.observe(root) { state ->
            received += state
        }

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 44, imeBottom = 280, imeVisible = true))
        assertEquals(24, root.paddingBottom)
        assertEquals(44, received.last().navBottomPx)
        assertEquals(280, received.last().imeBottomPx)
        assertTrue(received.last().imeVisible)

        val countBeforeDispose = received.size
        subscription.dispose()
        assertNull(PmImeAnimationController.find(root))

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 44, imeBottom = 0, imeVisible = false))
        assertEquals(countBeforeDispose, received.size)
    }

    @Test
    fun rebindReclaimsOverwrittenInsetsListenerAndRefreshesPaddingTargetBaseline() = onMain { context ->
        val root = FrameLayout(context)
        val contentA = FrameLayout(context).apply { setPadding(0, 0, 0, 10) }
        val contentB = FrameLayout(context).apply { setPadding(0, 0, 0, 26) }
        root.addView(contentA)
        root.addView(contentB)

        val handle = PmImeAnimationController.bind(
            root = root,
            paddingTarget = contentA,
            windowMode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )

        // 模拟 Material BottomSheetBehavior 覆写 OnApplyWindowInsetsListener
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets -> windowInsets }

        // 幂等重绑并切换 paddingTarget，应夺回监听并按新目标初始 padding 计算
        PmImeAnimationController.bind(
            root = root,
            paddingTarget = contentB,
            windowMode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )

        ViewCompat.dispatchApplyWindowInsets(root, insets(navBottom = 48, imeBottom = 320, imeVisible = true))
        assertEquals(26 + 320, contentB.paddingBottom)
        assertTrue(handle.currentState.imeVisible)

        handle.dispose()
    }

    private fun insets(navBottom: Int, imeBottom: Int, imeVisible: Boolean): WindowInsetsCompat {
        return WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .setVisible(WindowInsetsCompat.Type.ime(), imeVisible)
            .build()
    }

    private fun onMain(block: (Context) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            block(ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Pm))
        }
    }
}
