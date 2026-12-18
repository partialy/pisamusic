package cn.partialy.pm.ui.imageeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmImageEditorMathTest {

    @Test
    fun clampCropRect_enforcesMinSizeAndUnitBounds() {
        val clamped = PmImageEditorMath.clampCropRect(
            NormalizedCropRect(left = -0.2f, top = 0.95f, right = 0.05f, bottom = 1.5f),
        )
        assertEquals(0f, clamped.left, 0.0001f)
        assertEquals(1f - PmImageEditorMath.MIN_CROP_FRACTION, clamped.top, 0.0001f)
        assertEquals(PmImageEditorMath.MIN_CROP_FRACTION, clamped.right, 0.0001f)
        assertEquals(1f, clamped.bottom, 0.0001f)
    }

    @Test
    fun adjustCropRect_moveKeepsDimensionsWithinBounds() {
        val start = NormalizedCropRect(0.2f, 0.3f, 0.6f, 0.7f)
        val moved = PmImageEditorMath.adjustCropRect(start, CropDragHandle.MOVE, dxNorm = 0.8f, dyNorm = -0.5f)
        assertEquals(0.6f, moved.left, 0.0001f)
        assertEquals(1.0f, moved.right, 0.0001f)
        assertEquals(0.0f, moved.top, 0.0001f)
        assertEquals(0.4f, moved.bottom, 0.0001f)
        assertFalse(moved.isFull)
    }

    @Test
    fun adjustCropRect_cornerDragNeverInvertsBox() {
        val start = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f)
        val dragged = PmImageEditorMath.adjustCropRect(start, CropDragHandle.TOP_LEFT, dxNorm = 0.9f, dyNorm = 0.9f)
        assertTrue(dragged.right - dragged.left >= PmImageEditorMath.MIN_CROP_FRACTION - 0.0001f)
        assertTrue(dragged.bottom - dragged.top >= PmImageEditorMath.MIN_CROP_FRACTION - 0.0001f)
    }

    @Test
    fun toPixelCropBounds_mapsToExactValidPixelDimensions() {
        val rect = NormalizedCropRect(0.25f, 0.5f, 0.75f, 1.0f)
        val bounds = PmImageEditorMath.toPixelCropBounds(rect, bitmapWidth = 1000, bitmapHeight = 800)
        assertEquals(250, bounds[0])
        assertEquals(400, bounds[1])
        assertEquals(500, bounds[2])
        assertEquals(400, bounds[3])
    }
}
