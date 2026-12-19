package cn.partialy.pm.im

import cn.partialy.pm.ui.im.ImChatPanelMode
import cn.partialy.pm.ui.im.ImChatPanelToggleAction
import cn.partialy.pm.ui.im.ImChatTrayPolicy
import cn.partialy.pm.ui.insets.PmImeState
import cn.partialy.pm.ui.insets.PmImeWindowMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImChatTrayPolicyTest {

    private fun imeState(
        nav: Int = 66,
        currentIme: Int = 0,
        targetIme: Int = 0,
        visible: Boolean = false,
        animating: Boolean = false,
    ) = PmImeState(
        navBottomPx = nav,
        imeBottomPx = targetIme,
        imeVisible = visible,
        animating = animating,
        currentImePx = currentIme,
        targetImePx = targetIme,
        currentExtraImePx = (currentIme - nav).coerceAtLeast(0),
        targetExtraImePx = (targetIme - nav).coerceAtLeast(0),
        occlusionPx = maxOf(nav, currentIme),
        windowMode = PmImeWindowMode.ROOT_IME_PADDING,
    )

    @Test
    fun closingKeyboardFrames_neverPolluteSavedKeyboardHeight() {
        val policy = ImChatTrayPolicy(defaultPanelExtraHeightPx = 900, minValidImeExtraHeightPx = 450)
        policy.onSystemBars(navBottomPx = 66)

        // 1. 键盘稳态打开到 880px -> 正确持久化 880px
        val opened = policy.onImeState(imeState(nav = 66, currentIme = 880, targetIme = 880, visible = true, animating = false))
        assertEquals(880, opened.trayHeightPx)
        assertEquals(880, opened.persistedImeHeightPx)
        assertEquals(880, policy.resolvedPanelHeightPx())

        // 2. 键盘收起动画中间帧（例如落到 520px）-> 绝不可覆盖 savedImeHeightPx
        val closingMid = policy.onImeState(imeState(nav = 66, currentIme = 520, targetIme = 0, visible = false, animating = true))
        assertEquals(520, closingMid.trayHeightPx)
        assertNull(closingMid.persistedImeHeightPx)
        assertEquals(880, policy.resolvedPanelHeightPx())

        // 3. 键盘完全收起 -> 托盘回到 navBottomPx(66)，记忆高度仍为 880px
        val closed = policy.onImeState(imeState(nav = 66, currentIme = 0, targetIme = 0, visible = false, animating = false))
        assertEquals(66, closed.trayHeightPx)
        assertEquals(880, policy.resolvedPanelHeightPx())
    }

    @Test
    fun panelOpenToKeyboardCover_keepsTrayHeightConstantWithZeroJump() {
        val policy = ImChatTrayPolicy(
            defaultPanelExtraHeightPx = 900,
            minValidImeExtraHeightPx = 450,
            initialSavedImeHeightPx = 880,
        )
        policy.onSystemBars(navBottomPx = 66)

        // 1. 无键盘状态下打开加号面板，动画推到 880px
        assertEquals(ImChatPanelToggleAction.OPEN_ANIMATED, policy.onTogglePanel(ImChatPanelMode.MORE))
        assertEquals(880, policy.onPanelAnimationFrame(880))
        assertEquals(ImChatPanelMode.MORE, policy.activePanel)

        // 2. 点击输入框，键盘从 0 升到 880px：全程托盘高度锁死 880px，零挤压零跳动
        policy.onInputTouchedWhilePanelOpen()
        for (frameIme in listOf(0, 220, 560, 820)) {
            val effect = policy.onImeState(imeState(nav = 66, currentIme = frameIme, targetIme = 880, visible = true, animating = true))
            assertEquals(880, effect.trayHeightPx)
            assertTrue(effect.shouldResetPlusRotation)
            assertFalse(effect.shouldHidePanelVisuals)
            assertEquals(ImChatPanelMode.MORE, policy.activePanel)
        }

        // 3. 键盘升起到位（onEnd）：静默隐藏底层面板，托盘仍保持 880px
        val settled = policy.onImeState(imeState(nav = 66, currentIme = 880, targetIme = 880, visible = true, animating = false))
        assertEquals(880, settled.trayHeightPx)
        assertTrue(settled.shouldHidePanelVisuals)
        assertEquals(ImChatPanelMode.NONE, policy.activePanel)
        assertEquals(0, policy.animatedPanelHeightPx)
    }

    @Test
    fun keyboardOpenToPanelReveal_keepsTrayHeightConstantWhileImeSlidesDown() {
        val policy = ImChatTrayPolicy(
            defaultPanelExtraHeightPx = 900,
            minValidImeExtraHeightPx = 450,
            initialSavedImeHeightPx = 880,
        )
        policy.onImeState(imeState(nav = 66, currentIme = 880, targetIme = 880, visible = true, animating = false))

        // 1. 键盘打开状态下点击表情按钮 -> 立即底层就位 880px 并隐藏键盘
        assertEquals(ImChatPanelToggleAction.OPEN_UNDER_IME_HIDE, policy.onTogglePanel(ImChatPanelMode.EMOJI))
        assertEquals(880, policy.currentTrayHeightPx())
        assertEquals(ImChatPanelMode.EMOJI, policy.activePanel)

        // 2. 隐藏指令发出前若收到一条残留的 imeVisible=true，不得误关面板
        val stale = policy.onImeState(imeState(nav = 66, currentIme = 880, targetIme = 880, visible = true, animating = false))
        assertFalse(stale.shouldHidePanelVisuals)
        assertEquals(ImChatPanelMode.EMOJI, policy.activePanel)
        assertEquals(880, stale.trayHeightPx)

        // 3. 键盘逐帧下落 880 -> 400 -> 0：托盘恒为 880px，输入框与消息列表纹丝不动
        for (frameIme in listOf(700, 350, 0)) {
            val eff = policy.onImeState(
                imeState(nav = 66, currentIme = frameIme, targetIme = 0, visible = false, animating = frameIme > 0),
            )
            assertEquals(880, eff.trayHeightPx)
            assertFalse(eff.shouldHidePanelVisuals)
            assertEquals(ImChatPanelMode.EMOJI, policy.activePanel)
        }

        // 4. 在表情面板状态下切加号面板 -> 原地切换内容，不重启动画
        assertEquals(ImChatPanelToggleAction.SWITCH_CONTENT, policy.onTogglePanel(ImChatPanelMode.MORE))
        assertEquals(ImChatPanelMode.MORE, policy.activePanel)
        assertEquals(880, policy.currentTrayHeightPx())

        // 5. 再次点击加号 -> 动画关闭回 66px
        assertEquals(ImChatPanelToggleAction.CLOSE_ANIMATED, policy.onTogglePanel(ImChatPanelMode.MORE))
        assertEquals(66, policy.onPanelClosed())
        assertEquals(ImChatPanelMode.NONE, policy.activePanel)
    }
}
