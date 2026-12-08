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
    fun allSevenLabelsFitWithoutEditorPager() {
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
                        assertTrue(views.none { it is ViewPager2 })
                        val labels = listOf(
                            R.string.player_theme_editor_cat_bg, R.string.player_theme_editor_cat_cover,
                            R.string.player_theme_editor_cat_particles, R.string.player_theme_editor_cat_icons, R.string.player_theme_editor_cat_buttons,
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
                        val columns = labels.map { res ->
                            val label = views.filterIsInstance<TextView>().single { it.text.toString() == context.getString(res) }
                            (label.parent as View).parent as ViewGroup
                        }.distinct()
                        assertEquals(2, columns.size)
                        columns.forEach { column ->
                            val last = column.getChildAt(column.childCount - 1)
                            assertEquals(column.height, last.bottom)
                            for (index in 1 until column.childCount) {
                                assertEquals(context.dp(4), column.getChildAt(index).top - column.getChildAt(index - 1).bottom)
                            }
                        }
                    }
                } finally {
                    editor.release()
                }
            }
        }
    }

    @Test
    fun switchesBetweenSideColumnsAndBottomRowsWithoutReplacingButtons() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Pm)
            val editor = CustomThemeEditorView(context)
            try {
                fun layoutAt(heightDp: Int) {
                    val width = context.dp(360)
                    val height = context.dp(heightDp)
                    editor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    editor.layout(0, 0, width, height)
                }
                val labels = listOf(
                    R.string.player_theme_editor_cat_bg, R.string.player_theme_editor_cat_cover,
                    R.string.player_theme_editor_cat_particles, R.string.player_theme_editor_cat_icons,
                    R.string.player_theme_editor_cat_buttons, R.string.player_theme_editor_cat_progress,
                    R.string.player_theme_editor_cat_params,
                )
                fun buttons() = labels.map { res ->
                    editor.descendants().filterIsInstance<TextView>()
                        .single { it.text.toString() == context.getString(res) }.parent as View
                }
                fun groups(buttons: List<View>) = buttons.map { it.parent as android.widget.LinearLayout }.distinct()
                layoutAt(640)
                val initialButtons = buttons()
                assertEquals(listOf(4, 3), groups(initialButtons).map { it.childCount })
                assertTrue(groups(initialButtons).all { it.orientation == android.widget.LinearLayout.VERTICAL })

                layoutAt(900)
                assertEquals(initialButtons, buttons())
                val rows = groups(initialButtons)
                assertEquals(listOf(5, 2), rows.map { it.childCount })
                assertTrue(rows.all { it.orientation == android.widget.LinearLayout.HORIZONTAL })
                val preview = editor.descendants().first { it.javaClass.simpleName == "ThemeLivePreviewCanvasView" }
                val frame = preview.parent as View
                val workbench = frame.parent as View
                assertEquals(0, frame.top)
                val grid = rows.first().parent as View
                assertTrue(workbench.bottom <= grid.top)

                layoutAt(640)
                assertEquals(initialButtons, buttons())
                assertEquals(listOf(4, 3), groups(initialButtons).map { it.childCount })
            } finally {
                editor.release()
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
