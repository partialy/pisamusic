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

    @Test fun iconChangesRebuildLayoutAndContentDescriptionReusesLayout() {
        val iconItems = listOf(
            PmSegmentItem(id = "grid", iconRes = 101, contentDescription = "画廊视图"),
            PmSegmentItem(id = "list", iconRes = 102, contentDescription = "列表视图"),
        )
        assertTrue(sameSegmentLayout(
            iconItems,
            listOf(
                iconItems[0].copy(contentDescription = "封面画廊"),
                iconItems[1].copy(enabled = false),
            ),
        ))
        assertFalse(sameSegmentLayout(
            iconItems,
            listOf(iconItems[0].copy(iconRes = 103), iconItems[1]),
        ))
        assertFalse(sameSegmentLayout(
            iconItems,
            listOf(iconItems[0].copy(iconRes = null, label = "画廊"), iconItems[1]),
        ))
    }
}
