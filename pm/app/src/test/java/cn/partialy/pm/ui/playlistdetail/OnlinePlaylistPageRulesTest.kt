package cn.partialy.pm.ui.playlistdetail

import org.junit.Assert.assertEquals
import org.junit.Test

class OnlinePlaylistPageRulesTest {
    @Test fun copyrightFilteredShortAndEmptyPagesAreComplete() {
        assertEquals(OnlinePlaylistPageOutcome.COMPLETE, onlinePlaylistPageOutcome(320, 312, 12, 30))
        assertEquals(OnlinePlaylistPageOutcome.COMPLETE, onlinePlaylistPageOutcome(320, 300, 0, 30))
        assertEquals(OnlinePlaylistPageOutcome.COMPLETE, onlinePlaylistPageOutcome(-1, 0, 0, 30))
    }
    @Test fun fullPageNeverStopsAtDeclaredTotal() {
        assertEquals(OnlinePlaylistPageOutcome.CONTINUE, onlinePlaylistPageOutcome(60, 60, 30, 30))
        assertEquals(OnlinePlaylistPageOutcome.CONTINUE, onlinePlaylistPageOutcome(10, 30, 30, 30))
    }
    @Test fun repeatedOrInvalidPageStopsWithWarning() {
        assertEquals(OnlinePlaylistPageOutcome.FAILED, onlinePlaylistPageOutcome(60, 60, 30, 30, repeatedPage = true))
        assertEquals(OnlinePlaylistPageOutcome.FAILED, onlinePlaylistPageOutcome(60, 31, 31, 30))
        assertEquals(OnlinePlaylistPageOutcome.FAILED, onlinePlaylistPageOutcome(60, 0, 30, 30))
    }
}
