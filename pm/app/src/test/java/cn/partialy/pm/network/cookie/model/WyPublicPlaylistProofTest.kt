package cn.partialy.pm.network.cookie.model

import org.junit.Assert.*
import org.junit.Test

class WyPublicPlaylistProofTest {
    private val playlist = WyPlaylistDetailAuthority(id = 15, trackCount = 3,
        trackIds = listOf(1L, 2L, 3L).map { WyPlaylistAuthorityTrack(it) }, privacy = 0, cloudTrackCount = 0)
    private val response = WyPlaylistTrackAllResponse(code = 200,
        songs = listOf(2L, 3L).map { WyPlaylistTrackSong(id = it) })
    private fun proof(p: WyPlaylistDetailAuthority = playlist, id: String = "15", offset: Int = 1,
        page: WyPlaylistTrackAllResponse = response) =
        WyPlaylistDetailAuthorityResponse(200, p).provesPublicPage(id, 2, offset, page)

    @Test fun exactPublicPage() {
        assertTrue(proof())
        assertFalse(proof(id = "16"))
        assertFalse(proof(offset = 0))
        assertFalse(proof(page = response.copy(songs = response.songs?.reversed())))
    }

    @Test fun rejectPrivateUnknownOrIncomplete() {
        assertFalse(proof(playlist.copy(privacy = 10)))
        assertFalse(proof(playlist.copy(privacy = null)))
        assertFalse(proof(playlist.copy(cloudTrackCount = 1)))
        assertFalse(proof(playlist.copy(cloudTrackCount = null)))
        assertFalse(proof(playlist.copy(trackCount = 4)))
        assertFalse(proof(page = response.copy(code = 403)))
    }
}
