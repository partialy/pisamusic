package cn.partialy.pm.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.settings.CustomThemeEditorView
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerThemeEditorTabsTest {
    @Test
    fun allSixLabelsFitAndPagerContainsSixPages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (fontScale in listOf(1f, 1.3f, 2f)) {
                val base = instrumentation.targetContext
                val config = Configuration(base.resources.configuration).apply { this.fontScale = fontScale }
                val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_Pm)
                val editor = CustomThemeEditorView(context)
                try {
                    for (widthDp in listOf(320, 360)) {
                        val width = context.dp(widthDp)
                        val height = context.dp(640)
                        editor.measure(
                            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                        )
                        editor.layout(0, 0, width, height)
                        val views = editor.descendants().toList()
                        val pager = views.filterIsInstance<ViewPager2>().single()
                        assertEquals(6, pager.adapter?.itemCount)
                        val labels = listOf(
                            R.string.player_theme_editor_cat_bg, R.string.player_theme_editor_cat_cover,
                            R.string.player_theme_editor_cat_particles, R.string.player_theme_editor_cat_buttons,
                            R.string.player_theme_editor_cat_progress, R.string.player_theme_editor_cat_params,
                        )
                        labels.forEach { res ->
                            val label = views.filterIsInstance<TextView>().single { it.text.toString() == context.getString(res) }
                            val layout = requireNotNull(label.layout)
                            assertEquals(1, layout.lineCount)
                            assertEquals(label.text.length, layout.getLineEnd(0))
                            assertEquals(0, layout.getEllipsisCount(0))
                            assertTrue(label.width > 0)
                        }
                    }
                } finally {
                    editor.release()
                }
            }
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
