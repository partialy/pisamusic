package cn.partialy.pm.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AudioContainerSnifferTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test fun detectsCommonAudioContainers() {
        assertEquals("flac", AudioContainerSniffer.sniffBytes("fLaC\u0000\u0000\u0000\u0022".toByteArray()).extension)
        val mp4 = byteArrayOf(0, 0, 0, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte())
        assertEquals("m4a", AudioContainerSniffer.sniffBytes(mp4).extension)

        val ogg = "OggS".toByteArray() + ByteArray(32)
        assertEquals("ogg", AudioContainerSniffer.sniffBytes(ogg).extension)

        val opus = ByteArray(36).apply {
            "OggS".toByteArray().copyInto(this, 0)
            "OpusHead".toByteArray().copyInto(this, 28)
        }
        assertEquals("opus", AudioContainerSniffer.sniffBytes(opus).extension)

        val wav = "RIFF\u0024\u0000\u0000\u0000WAVE".toByteArray()
        assertEquals("wav", AudioContainerSniffer.sniffBytes(wav).extension)

        val id3Mp3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 4, 0, 0, 0, 0, 0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        assertEquals("mp3", AudioContainerSniffer.sniffBytes(id3Mp3).extension)

        val id3WrappedFlac = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 2, 0, 0, 'f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())
        assertEquals("flac", AudioContainerSniffer.sniffBytes(id3WrappedFlac).extension)
    }

    @Test fun detectsRawMpegFramesWithoutId3() {
        // MPEG1 Layer III, 128 kbps, 44100 Hz, no padding -> 417 bytes per frame
        val frameHeader = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        val rawMp3 = ByteArray(417 * 2)
        frameHeader.copyInto(rawMp3, 0)
        frameHeader.copyInto(rawMp3, 417)
        val sniffed = AudioContainerSniffer.sniffBytes(rawMp3)
        assertFalse(sniffed.isNonAudioPayload)
        assertEquals("mp3", sniffed.extension)
    }

    @Test fun flagsHtmlXmlAndJsonAsNonAudioPayloads() {
        val html = AudioContainerSniffer.sniffBytes("  \n<!DOCTYPE html><html><body>403</body></html>".toByteArray())
        assertTrue(html.isNonAudioPayload)
        assertNull(html.extension)

        val json = AudioContainerSniffer.sniffBytes("{\"code\":403,\"msg\":\"forbidden\"}".toByteArray())
        assertTrue(json.isNonAudioPayload)
        assertNull(json.extension)

        val xml = AudioContainerSniffer.sniffBytes("<?xml version=\"1.0\"?><Error><Code>AccessDenied</Code></Error>".toByteArray())
        assertTrue(xml.isNonAudioPayload)
        assertNull(xml.extension)
    }

    @Test fun rejectsNonAudioContentTypesAndAllowsAudioOrOctetStream() {
        assertTrue(AudioContainerSniffer.isNonAudioContentType("text/html; charset=utf-8"))
        assertTrue(AudioContainerSniffer.isNonAudioContentType("application/json"))
        assertTrue(AudioContainerSniffer.isNonAudioContentType("application/xml"))
        assertTrue(AudioContainerSniffer.isNonAudioContentType("image/jpeg"))
        assertFalse(AudioContainerSniffer.isNonAudioContentType("audio/mpeg"))
        assertFalse(AudioContainerSniffer.isNonAudioContentType("audio/mp4"))
        assertFalse(AudioContainerSniffer.isNonAudioContentType("application/octet-stream"))
        assertFalse(AudioContainerSniffer.isNonAudioContentType(null))
    }

    @Test fun strategy1ResolvesSafeExtensionCorrectionAndRespectsConflicts() {
        val dir = tempFolder.newFolder("task_1")
        val original = File(dir, "Song - Artist.flac")

        val corrected = DownloadTransferKernel.resolveCorrectedTarget(dir, original, "m4a")
        assertEquals(File(dir, "Song - Artist.m4a"), corrected)

        // Same extension keeps original
        assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, "flac"))

        // Conflicting sibling file prevents overwrite
        File(dir, "Song - Artist.m4a").writeText("occupied")
        assertEquals(original, DownloadTransferKernel.resolveCorrectedTarget(dir, original, "m4a"))
    }
}
