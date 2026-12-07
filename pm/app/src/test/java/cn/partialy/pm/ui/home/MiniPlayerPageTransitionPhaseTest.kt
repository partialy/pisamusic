package cn.partialy.pm.ui.home

import cn.partialy.pm.ui.home.MiniPlayerPageTransition.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerPageTransitionPhaseTest {
    @Test
    fun `quick playlist navigation settles unfinished search return before capturing new targets`() {
        var navTranslationY = 36f
        var glassTranslationY = 36f
        var resetCount = 0
        val accepted = Phase.ENTERING.prepareNavigation(resumed = true) {
            navTranslationY = 0f
            glassTranslationY = 0f
            resetCount++
        }

        assertTrue(accepted)
        assertEquals(1, resetCount)
        assertEquals(0f, navTranslationY, 0f)
        assertEquals(0f, glassTranslationY, 0f)
    }

    @Test
    fun `navigation while waiting for return window cancels pending entry first`() {
        var settled = false
        assertTrue(Phase.WAITING.prepareNavigation(resumed = true) { settled = true })
        assertTrue(settled)
    }

    @Test
    fun `duplicate navigation during exit is rejected without interrupting exit`() {
        for (phase in listOf(Phase.EXITING, Phase.EXITED)) {
            assertFalse(phase.prepareNavigation(resumed = true) {
                error("must not reset an outgoing transition")
            })
        }
    }

    @Test
    fun `idle navigation needs no reset`() {
        assertTrue(Phase.IDLE.prepareNavigation(resumed = true) {
            error("idle navigation should not reset")
        })
    }
}
