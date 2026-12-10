package cn.partialy.pm.ui.imageupload

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.network.cloudmusic.CloudMusicUploadRequestBody
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageUploadControllerTest {
    private fun source(width: Int, height: Int, noise: Boolean = false): ImageDecoder.Source {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            if (noise) {
                val random = Random(7)
                val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
                bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            } else {
                bitmap.eraseColor(0xFF2468AB.toInt())
            }
            val output = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            return ImageDecoder.createSource(ByteBuffer.wrap(output.toByteArray()))
        } finally {
            bitmap.recycle()
        }
    }

    private fun bounds(bytes: ByteArray): BitmapFactory.Options =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        }

    @Test fun avatarReencodesAndMeetsSizeBudget() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = ImageUploadController.prepare(context, "avatar", ImageUploadController.Policy.AVATAR) {
            source(1600, 1200, noise = true)
        }
        assertEquals("avatar.webp", result.fileName)
        assertEquals("image/webp", result.mimeType)
        assertTrue(result.bytes.size <= 300 * 1024)
        val info = bounds(result.bytes)
        assertEquals("image/webp", info.outMimeType)
        assertTrue(maxOf(info.outWidth, info.outHeight) <= 1024)
        assertTrue(kotlin.math.abs(info.outWidth.toDouble() / info.outHeight - 4.0 / 3.0) < 0.02)
    }

    @Test fun playlistRemainsJpegAndSmallImagesAreNotEnlarged() {
        val bytes = ImageUploadController.encode(source(80, 48), ImageUploadController.Policy.PLAYLIST_COVER)
        val info = bounds(bytes)
        assertEquals("image/jpeg", info.outMimeType)
        assertEquals(80, info.outWidth)
        assertEquals(48, info.outHeight)
        assertTrue(bytes.size <= 500 * 1024)
    }

    @Test fun feedbackHonorsStricterServerBudget() {
        val bytes = ImageUploadController.encode(source(800, 600, noise = true), ImageUploadController.Policy.FEEDBACK, 32 * 1024L)
        assertTrue(bytes.size <= 32 * 1024)
        assertEquals("image/webp", bounds(bytes).outMimeType)
    }

    @Test fun malformedOrImpossibleImageFails() {
        assertTrue(runCatching {
            ImageUploadController.encode(ImageDecoder.createSource(ByteBuffer.wrap(byteArrayOf(1, 2, 3))),
                ImageUploadController.Policy.AVATAR)
        }.isFailure)
        assertTrue(runCatching {
            ImageUploadController.encode(source(16, 16), ImageUploadController.Policy.FEEDBACK, 1)
        }.isFailure)
    }

    @Test fun preparedCoverRequestBodyUsesExactlyTheCompressedBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = ImageUploadController.encode(source(240, 180), ImageUploadController.Policy.SUBMISSION_COVER)
        val request = CloudMusicUploadRequestBody(
            contentResolver = context.contentResolver,
            uri = Uri.parse("content://invalid.example/never-read"),
            size = bytes.size.toLong(),
            mediaType = "image/webp".toMediaType(),
            preparedBytes = bytes,
        )
        val sink = Buffer()
        request.writeTo(sink)
        assertEquals(bytes.size.toLong(), request.contentLength())
        assertArrayEquals(bytes, sink.readByteArray())
    }
}
