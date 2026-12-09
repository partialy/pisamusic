package cn.partialy.pm.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DownloadTransferKernelTest {

    @Test fun correctsExtensionWithinSameDirectoryWhenNoCollision() {
        val dir = Files.createTempDirectory("kernel-correct").toFile()
        try {
            val original = File(dir, "稻香 - 周杰伦.flac")
            val corrected = DownloadTransferKernel.resolveCorrectedTarget(dir, original, "m4a")
            assertEquals("稻香 - 周杰伦.m4a", corrected.name)
            assertEquals(dir.canonicalFile, corrected.parentFile?.canonicalFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun keepsOriginalTargetWhenCollisionExistsOrExtensionUnsupported() {
        val dir = Files.createTempDirectory("kernel-collision").toFile()
        try {
            val original = File(dir, "track.flac")
            File(dir, "track.m4a").writeBytes(byteArrayOf(1, 2, 3))
            assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, "m4a"))
            assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, "flac"))
            assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, "html"))
            assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, null))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun inspectReportsNonAudioPayloadAndEmptyFile() {
        val dir = Files.createTempDirectory("verifier-inspect").toFile()
        try {
            val empty = File(dir, "empty.mp3").apply { createNewFile() }
            val emptyResult = AudioMetadataVerifier.inspect(empty)
            assertFalse(emptyResult.readable)
            assertEquals("empty_or_missing", emptyResult.failureReason)

            val html = File(dir, "fake.flac").apply { writeText("<html><body>Access Denied</body></html>") }
            val htmlResult = AudioMetadataVerifier.inspect(html)
            assertFalse(htmlResult.readable)
            assertEquals("non_audio_payload", htmlResult.failureReason)
        } finally {
            dir.deleteRecursively()
        }
    }
}
