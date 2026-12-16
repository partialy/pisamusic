package cn.partialy.pm.im

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImAttachmentHelperTest {

    @Test
    fun defaultPolicy_allowsAnyExtensionWithinSizeLimit() {
        val policy = ImAttachmentPolicyDto()
        assertEquals(ImAttachmentHelper.DEFAULT_IMAGE_MAX_SIZE_BYTES, policy.imageMaxSizeBytes)
        assertEquals(ImAttachmentHelper.DEFAULT_FILE_MAX_SIZE_BYTES, policy.fileMaxSizeBytes)
        assertNull(ImAttachmentHelper.validateAttachment(ImMessageType.FILE, "tool.exe", "application/octet-stream", 1024L, policy))
        assertNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "pic.jpg", "image/jpeg", 2048L, policy))
    }

    @Test
    fun blacklistAndWhitelist_matchJpgJpegAliasesAndSizeLimits() {
        val black = ImAttachmentPolicyDto(
            imageMaxSizeBytes = 5L * 1024 * 1024,
            fileMaxSizeBytes = 20L * 1024 * 1024,
            filterMode = ImAttachmentFilterMode.BLACKLIST,
            filterTypes = listOf(".EXE", "jpg"),
        )
        assertNotNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "photo.jpeg", "image/jpeg", 1024L, black))
        assertNotNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "a.webp", "image/webp", 6L * 1024 * 1024, black))
        assertNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "a.webp", "image/webp", 1024L, black))

        val emptyWhite = black.copy(filterMode = ImAttachmentFilterMode.WHITELIST, filterTypes = emptyList())
        assertNotNull(ImAttachmentHelper.validateAttachment(ImMessageType.FILE, "doc.pdf", "application/pdf", 1024L, emptyWhite))

        val white = black.copy(filterMode = ImAttachmentFilterMode.WHITELIST, filterTypes = listOf("jpg", "pdf"))
        assertNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "a.jpeg", "image/jpeg", 1024L, white))
        assertNull(ImAttachmentHelper.validateAttachment(ImMessageType.FILE, "doc.pdf", "application/pdf", 1024L, white))
        assertNotNull(ImAttachmentHelper.validateAttachment(ImMessageType.IMAGE, "a.png", "image/png", 1024L, white))
    }

    @Test
    fun compressionSkipRule_skipsOriginalGifSmallOrWebpDisallowed() {
        val defaultPolicy = ImAttachmentPolicyDto()
        assertTrue(ImAttachmentHelper.shouldSkipImageCompression("jpg", "image/jpeg", 1024 * 1024L, true, defaultPolicy))
        assertTrue(ImAttachmentHelper.shouldSkipImageCompression("gif", "image/gif", 1024 * 1024L, false, defaultPolicy))
        assertTrue(ImAttachmentHelper.shouldSkipImageCompression("png", "image/png", 150 * 1024L, false, defaultPolicy))
        assertFalse(ImAttachmentHelper.shouldSkipImageCompression("png", "image/png", 800 * 1024L, false, defaultPolicy))

        val blockWebp = ImAttachmentPolicyDto(filterMode = ImAttachmentFilterMode.BLACKLIST, filterTypes = listOf("webp"))
        assertTrue(ImAttachmentHelper.shouldSkipImageCompression("png", "image/png", 800 * 1024L, false, blockWebp))
    }

    @Test
    fun formatFileSize_outputsReadableUnits() {
        assertEquals("512 B", ImAttachmentHelper.formatFileSize(512L))
        assertEquals("10 KB", ImAttachmentHelper.formatFileSize(10 * 1024L))
        assertEquals("2.50 MB", ImAttachmentHelper.formatFileSize((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.00 GB", ImAttachmentHelper.formatFileSize(1024L * 1024 * 1024))
    }
}
