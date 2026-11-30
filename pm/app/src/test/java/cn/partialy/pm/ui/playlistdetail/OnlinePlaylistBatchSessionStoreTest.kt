package cn.partialy.pm.ui.playlistdetail

import cn.partialy.pm.model.SongType
import org.junit.Assert.*
import org.junit.Test

class OnlinePlaylistBatchSessionStoreTest {
    @Test fun completeEmptySnapshotIsNotMissingAndCannotBeReadAsAnotherPlaylist() {
        val token = OnlinePlaylistBatchSessionStore.put(emptyList(), SongType.FIVESING, "abc")
        assertEquals(emptyList<cn.partialy.pm.model.SongInfo>(), OnlinePlaylistBatchSessionStore.getComplete(token, SongType.FIVESING, "abc"))
        assertNull(OnlinePlaylistBatchSessionStore.getComplete(token, SongType.FIVESING, "different"))
        assertNull(OnlinePlaylistBatchSessionStore.getComplete(token, SongType.JAMENDO, "abc"))
        assertNull(OnlinePlaylistBatchSessionStore.getComplete("missing", SongType.FIVESING, "abc"))
        val seed = OnlinePlaylistBatchSessionStore.put(emptyList())
        assertNull(OnlinePlaylistBatchSessionStore.getComplete(seed, SongType.FIVESING, "abc"))
    }
}
