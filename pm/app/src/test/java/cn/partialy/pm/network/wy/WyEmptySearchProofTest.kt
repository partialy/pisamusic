package cn.partialy.pm.network.wy

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class WyEmptySearchProofTest {
    private fun parse(json: String) = Gson().fromJson(json, WyCloudSearchResponse::class.java)
    @Test fun explicitSongEmptyOnly() {
        assertTrue(parse("""{"code":200,"result":{"songCount":0,"songs":[]}}""").isConfirmedEmptySongSearch())
        assertFalse(parse("""{"code":200,"result":{"songs":[]}}""").isConfirmedEmptySongSearch())
        assertFalse(parse("""{"code":200,"result":{"songCount":0}}""").isConfirmedEmptySongSearch())
        assertFalse(parse("""{"code":403,"result":{"songCount":0,"songs":[]}}""").isConfirmedEmptySongSearch())
    }
    @Test fun explicitPlaylistEmptyOnly() {
        assertTrue(parse("""{"code":200,"result":{"playlistCount":0,"playlists":[]}}""").isConfirmedEmptyPlaylistSearch())
        assertFalse(parse("""{"code":200,"result":{"playlistCount":1,"playlists":[]}}""").isConfirmedEmptyPlaylistSearch())
        assertFalse(parse("""{"result":{"playlistCount":0,"playlists":[]}}""").isConfirmedEmptyPlaylistSearch())
    }
}
