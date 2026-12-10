package cn.partialy.pm.ui.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmSegmentLayoutTest {
    private val items = listOf(PmSegmentItem("all", "全部"), PmSegmentItem("ready", "可导入"))

    @Test fun labelAndEnabledChangesReuseExistingLayout() {
        assertTrue(sameSegmentLayout(items, listOf(
            items[0].copy(label = "全部 128"),
            items[1].copy(enabled = false),
        )))
    }

    @Test fun differentOrderOrIdRebuildsLayout() {
        assertFalse(sameSegmentLayout(items, items.reversed()))
        assertFalse(sameSegmentLayout(items, listOf(items[0], items[1].copy(id = "other"))))
    }

    @Test fun differentSizeRebuildsLayout() {
        assertFalse(sameSegmentLayout(items, items.take(1)))
        assertTrue(sameSegmentLayout(emptyList(), emptyList()))
    }

    @Test fun changedTagStyleRebuildsLayout() {
        val colored = items[1].copy(tagStyle = PmSegmentTagStyle(1, 2, 3))
        assertFalse(sameSegmentLayout(items, listOf(items[0], colored)))
        assertTrue(sameSegmentLayout(listOf(items[0], colored), listOf(items[0], colored.copy(label = "新标签"))))
    }
}
