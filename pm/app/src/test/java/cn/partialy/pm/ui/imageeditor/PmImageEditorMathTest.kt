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

    @Test
    fun initialCropRect_centeredWithLockedAspectRatio() {
        val squareOnWide = PmImageEditorMath.initialCropRect(imageAspect = 2f, targetAspect = 1f)
        assertEquals(0.25f, squareOnWide.left, 0.0001f)
        assertEquals(0.75f, squareOnWide.right, 0.0001f)
        assertEquals(0f, squareOnWide.top, 0.0001f)
        assertEquals(1f, squareOnWide.bottom, 0.0001f)

        val wideOnPortrait = PmImageEditorMath.initialCropRect(imageAspect = 0.5f, targetAspect = 16f / 9f)
        assertEquals(0f, wideOnPortrait.left, 0.0001f)
        assertEquals(1f, wideOnPortrait.right, 0.0001f)
        val pixelRatio = (wideOnPortrait.width * 0.5f) / wideOnPortrait.height
        assertEquals(16f / 9f, pixelRatio, 0.001f)
    }

    @Test
    fun adjustCropRect_lockedAspectMaintainsRatioAcrossCornerAndEdgeDrags() {
        val imageAspect = 2f
        val targetAspect = 1f
        val start = PmImageEditorMath.initialCropRect(imageAspect, targetAspect)
        val cornerResized = PmImageEditorMath.adjustCropRect(
            start = start,
            handle = CropDragHandle.BOTTOM_RIGHT,
            dxNorm = -0.15f,
            dyNorm = -0.05f,
            imageAspect = imageAspect,
            lockedAspect = targetAspect,
        )
        assertEquals(targetAspect, (cornerResized.width * imageAspect) / cornerResized.height, 0.001f)

        val edgeResized = PmImageEditorMath.adjustCropRect(
            start = start,
            handle = CropDragHandle.RIGHT,
            dxNorm = -0.1f,
            dyNorm = 0f,
            imageAspect = imageAspect,
            lockedAspect = targetAspect,
        )
        assertEquals(targetAspect, (edgeResized.width * imageAspect) / edgeResized.height, 0.001f)

        val ultraWide = PmImageEditorMath.initialCropRect(imageAspect = 4000f / 300f, targetAspect = 1f)
        val moved = PmImageEditorMath.adjustCropRect(ultraWide, CropDragHandle.MOVE, dxNorm = 0.2f, dyNorm = 0f)
        assertEquals(ultraWide.width, moved.width, 0.0001f)
        val bounds = PmImageEditorMath.toPixelCropBounds(moved, bitmapWidth = 4000, bitmapHeight = 300)
        assertEquals(300, bounds[2])
        assertEquals(300, bounds[3])
    }

    @Test
    fun lockedSquareOnExtremeImageStaysSquareAfterMoving() {
        for ((width, height) in listOf(2048 to 20, 20 to 2048, 2048 to 1)) {
            val aspect = width.toFloat() / height
            val start = PmImageEditorMath.initialCropRect(aspect, 1f)
            val moved = PmImageEditorMath.adjustCropRect(start, CropDragHandle.MOVE, 0.15f, 0.15f, aspect, 1f)
            val bounds = PmImageEditorMath.toPixelCropBounds(moved, width, height, 1f)
            assertEquals(bounds[2], bounds[3])
            assertTrue(bounds[0] + bounds[2] <= width)
            assertTrue(bounds[1] + bounds[3] <= height)
        }
    }

    @Test
    fun historyRestoresGeometryAndLimitsUndoWithoutLosingEarlierEdits() {
        val crop = PmImageEditOperation.Crop(NormalizedCropRect(0.2f, 0f, 0.8f, 1f), 1f)
        val first = PmImageEditHistory(fingerprint = "source").append(crop)
        var history = first
        repeat(20) { history = history.append(PmImageEditOperation.Rotate) }
        repeat(20) { history = history.undo() }
        assertEquals(listOf(crop), history.operations)
        assertFalse(history.canUndo)
        assertEquals("source", history.reset().fingerprint)
        assertFalse(history.reset().isEdited)
    }
}
