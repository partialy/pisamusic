package cn.partialy.pm.ui.navigation

import android.view.View
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Test

class PmFragmentTransitionsTest {

    private val dummySpecA = object : PmFragmentTransitionSpec {
        override val enterDurationMs: Long = 180L
        override val exitDurationMs: Long = 160L
        override fun applyFrame(frontView: View, backView: View?, progress: Float, isPush: Boolean, containerWidthPx: Int) = Unit
        override fun resetView(view: View) = Unit
    }

    private val dummySpecB = object : PmFragmentTransitionSpec {
        override val enterDurationMs: Long = 240L
        override val exitDurationMs: Long = 200L
        override fun applyFrame(frontView: View, backView: View?, progress: Float, isPush: Boolean, containerWidthPx: Int) = Unit
        override fun resetView(view: View) = Unit
    }

    @After
    fun tearDown() {
        PmFragmentTransitions.defaultSpec = DefaultSlideFragmentTransitionSpec
        PmFragmentTransitions.clearOverrides()
    }

    @Test
    fun resolveUsesPriorityOrder() {
        assertSame(DefaultSlideFragmentTransitionSpec, PmFragmentTransitions.resolve("kg_playlist_detail"))

        PmFragmentTransitions.defaultSpec = dummySpecA
        assertSame(dummySpecA, PmFragmentTransitions.resolve("kg_playlist_detail"))

        PmFragmentTransitions.register("kg_playlist_detail", dummySpecB)
        assertSame(dummySpecB, PmFragmentTransitions.resolve("kg_playlist_detail"))
        assertSame(dummySpecA, PmFragmentTransitions.resolve("wy_playlist_detail"))

        val explicit = DefaultSlideFragmentTransitionSpec
        assertSame(explicit, PmFragmentTransitions.resolve("kg_playlist_detail", overrideSpec = explicit))

        PmFragmentTransitions.unregister("kg_playlist_detail")
        assertSame(dummySpecA, PmFragmentTransitions.resolve("kg_playlist_detail"))
    }
}
