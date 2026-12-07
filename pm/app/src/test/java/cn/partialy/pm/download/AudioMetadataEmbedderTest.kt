package cn.partialy.pm.download

import cn.partialy.pm.utils.AudioMetadataEmbedder
import cn.partialy.pm.utils.AudioSourceTag
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class AudioMetadataEmbedderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun mp3EmbedWithBomLyricsAndCoverSucceedsAndWritesId3v23() {
        val mp3 = createMinimalMp3("daoxiang.mp3")
        val bomLyrics = "\uFEFF[00:00.00]周杰伦 - 稻香\r\n[00:09.47]作词：周杰伦\r\n"
        val cover = minimalJpeg(320, 320)

        val warning = AudioMetadataEmbedder.embedSafely(
            file = mp3,
            title = "\uFEFF稻香",
            artist = "周杰伦",
            album = "魔杰座",
            lyric = bomLyrics,
            coverBytes = cover,
            sourceInfo = "kg:8909e1809908cd8e3bf6cf85d98b93f0",
        )

        assertNull(warning)
        val after = AudioFileIO.read(mp3)
        assertTrue(after.tag is ID3v23Tag)
        assertEquals("稻香", after.tag.getFirst(FieldKey.TITLE))
        assertEquals("周杰伦", after.tag.getFirst(FieldKey.ARTIST))
        assertEquals("魔杰座", after.tag.getFirst(FieldKey.ALBUM))
        assertEquals("[00:00.00]周杰伦 - 稻香\n[00:09.47]作词：周杰伦", after.tag.getFirst(FieldKey.LYRICS))
        assertEquals("kg:8909e1809908cd8e3bf6cf85d98b93f0", AudioSourceTag.read(after.tag))
        val art = after.tag.firstArtwork
        assertNotNull(art)
        assertEquals("image/jpeg", art.mimeType)
        assertTrue(art.binaryData.isNotEmpty())
    }

    @Test fun mp3ReplacesExistingDescribedUsltFrameAndConvertsId3v24ToId3v23() {
        val mp3 = createMinimalMp3("v24_with_uslt.mp3")
        val initAudio = AudioFileIO.read(mp3)
        val v24 = ID3v24Tag()
        val oldUslt = v24.createFrame("USLT")
        oldUslt.body = FrameBodyUSLT(1.toByte(), "eng", "old-desc", "legacy lyrics")
        v24.setField(oldUslt)
        initAudio.tag = v24
        initAudio.commit()

        val warning = AudioMetadataEmbedder.embedSafely(
            file = mp3,
            title = "新标题",
            artist = "新歌手",
            album = "新专辑",
            lyric = "[00:01.00]全新歌词",
            coverBytes = minimalJpeg(500, 500),
            sourceInfo = "wy:123456",
        )

        assertNull(warning)
        val after = AudioFileIO.read(mp3)
        assertTrue(after.tag is ID3v23Tag)
        assertEquals("[00:01.00]全新歌词", after.tag.getFirst(FieldKey.LYRICS))
        assertEquals("wy:123456", AudioSourceTag.read(after.tag))
        assertNotNull(after.tag.firstArtwork)
    }

    @Test fun flacEmbedWithBomLyricsAndJpegCoverSucceeds() {
        val flac = createMinimalFlac("sample.flac")
        val warning = AudioMetadataEmbedder.embedSafely(
            file = flac,
            title = "烟花易冷",
            artist = "周杰伦",
            album = "跨时代",
            lyric = "\uFEFF[00:00.00]烟花易冷\r\n[00:10.00]繁华声遁入空门",
            coverBytes = minimalJpeg(640, 640),
            sourceInfo = "kg:abc123",
        )

        assertNull(warning)
        val after = AudioFileIO.read(flac)
        val flacTag = after.tag as FlacTag
        assertEquals("烟花易冷", flacTag.getFirst(FieldKey.TITLE))
        assertEquals("[00:00.00]烟花易冷\n[00:10.00]繁华声遁入空门", flacTag.getFirst(FieldKey.LYRICS))
        assertEquals("kg:abc123", AudioSourceTag.read(flacTag))
        assertEquals(1, flacTag.images.size)
        assertEquals("image/jpeg", flacTag.images.first().mimeType)
        assertEquals(640, flacTag.images.first().width)
        assertEquals(640, flacTag.images.first().height)
    }

    @Test fun sanitizeTextRemovesBomAndCarriageReturns() {
        assertEquals(
            "[00:00.00]稻香\n[00:05.00]还记得",
            AudioMetadataEmbedder.sanitizeText("\uFEFF[00:00.00]稻香\r\n[00:05.00]还记得\r\n"),
        )
        assertEquals("歌名", AudioMetadataEmbedder.sanitizeText("\uFFFE歌名 "))
    }

    private fun createMinimalMp3(name: String): File {
        val file = temp.newFile(name)
        val out = ByteArrayOutputStream()
        val frame = ByteArray(417)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFB.toByte()
        frame[2] = 0x90.toByte()
        frame[3] = 0x00.toByte()
        repeat(20) { out.write(frame) }
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun createMinimalFlac(name: String): File {
        val file = temp.newFile(name)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        out.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22))
        val streamInfo = ByteArray(34)
        streamInfo[0] = 0x10; streamInfo[1] = 0x00
        streamInfo[2] = 0x10; streamInfo[3] = 0x00
        streamInfo[10] = 0x0A
        streamInfo[11] = 0xC4.toByte()
        streamInfo[12] = 0x42
        streamInfo[13] = 0xF0.toByte()
        streamInfo[16] = 0xAC.toByte()
        streamInfo[17] = 0x44
        out.write(streamInfo)
        out.write(ByteArray(256) { 0xFF.toByte() })
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun minimalJpeg(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(byteArrayOf(
            0xFF.toByte(), 0xC0.toByte(),
            0x00, 0x0B,
            0x08,
            ((height shr 8) and 0xFF).toByte(), (height and 0xFF).toByte(),
            ((width shr 8) and 0xFF).toByte(), (width and 0xFF).toByte(),
            0x01, 0x01, 0x11, 0x00,
        ))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }
}
