package cn.partialy.pm.network.personalcloud

import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.SongCoverUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalCloudCoverTest {
    private val album = "http://imge.kugou.com/stdmusic/{size}/20191114/20191114151341289942.jpg"
    private val avatar = "http://singerimg.kugou.com/uploadpic/softhead/{size}/20260729/20260729212241409680.jpg"

    @Test fun albumCoverTakesPriorityAndRetainsSizeTemplate() {
        val raw = PersonalCloudFormatters.resolveKgCover(album, sequenceOf(avatar))
        assertEquals(album, raw)
        assertEquals(album.replace("{size}", "120"), SongCoverUrl.getSongCover(SongType.KG, raw, 120))
        assertEquals(album.replace("{size}", "720"), SongCoverUrl.getSongCover(SongType.KG, raw, 720))
    }

    @Test fun firstValidAuthorAvatarIsUsedIfAlbumCoverIsMissingOrInvalid() {
        for (missing in listOf(null, "", "null", "file:///private.jpg")) {
            val raw = PersonalCloudFormatters.resolveKgCover(missing, sequenceOf(null, "", "null", "invalid", avatar))
            assertEquals(avatar, raw)
            assertEquals(avatar.replace("{size}", "120"), SongCoverUrl.getSongCover(SongType.KG, raw, 120))
        }
    }

    @Test fun unmatchedSongsKeepDefaultCoverBehavior() {
        assertEquals("", PersonalCloudFormatters.resolveKgCover(null, emptySequence()))
        assertEquals("", PersonalCloudFormatters.resolveKgCover("null", sequenceOf("null", "file:///private.jpg")))
    }
}
