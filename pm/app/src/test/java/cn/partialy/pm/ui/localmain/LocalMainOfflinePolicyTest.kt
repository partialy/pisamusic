package cn.partialy.pm.ui.localmain

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMainOfflinePolicyTest {

    @Test
    fun `cloud capability is blocked in local mode except favorite and playlist`() {
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAY, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.DOWNLOAD, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.LYRICS, null, localMode = true))
        assertTrue(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.FAVORITE, null, localMode = true))
        assertTrue(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAYLIST, null, localMode = true))
    }

    @Test
    fun `online music sources cannot play download or fetch lyrics in local mode`() {
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.WY, MusicCapability.LYRICS, null, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.KG, "abc", null, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.CLOUD, "abc", null, localMode = true))
    }
}
