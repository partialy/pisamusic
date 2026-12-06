package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceStateStoreTest {

    @Test
    fun `stale generation commit is rejected and song change resets state`() {
        val store = PlaybackSourceStateStore()
        val gen1 = store.clearForSongChange()
        val gen2 = store.clearForSongChange()

        val stale = ActivePlaybackSourceState(
            mediaId = "KG_1",
            generation = gen1,
            originalSource = SongType.KG,
            actualSource = SongType.KW,
            actualQualityKey = "kw:standard",
            isSwitched = true,
        )
        assertFalse(store.commit(stale))
        assertNull(store.activeSource.value)

        val valid = stale.copy(generation = gen2)
        assertTrue(store.commit(valid))
        assertEquals(valid, store.activeSource.value)
        assertTrue(store.isCurrentSongSwitched("KG_1"))

        store.clearForSongChange()
        assertNull(store.activeSource.value)
        assertFalse(store.isCurrentSongSwitched("KG_1"))
    }

    @Test
    fun `listen together active flag updates cleanly`() {
        val store = PlaybackSourceStateStore()
        assertFalse(store.isListenTogetherActive)
        store.setListenTogetherActive(true)
        assertTrue(store.isListenTogetherActive)
        store.setListenTogetherActive(false)
        assertFalse(store.isListenTogetherActive)
    }
}
