package cn.partialy.pm.nfc.protocol

import org.junit.Assert.*
import org.junit.Test

class NfcActionProtocolTest {
    @Test fun roundTrip() {
        val actions = listOf(
            NfcAction.PlaySong("kg", "C41E80A18D1448FA47086372999C7F43"),
            NfcAction.PlaySong("kg-lite", "C41E80A18D1448FA47086372999C7F43"),
            NfcAction.PlaySong("wy", "1357374736"),
            NfcAction.PlaySong("qq", "001yS0N33yPm1B"),
            NfcAction.PlaySong("kw", "5886682", "海阔天空 + &"),
            NfcAction.PlayPlaylist("kg", "collection_3_1863870844_4_0"),
            NfcAction.PlayFavorites,
        )
        for (action in actions) assertEquals(action, NfcActionProtocol.parse(NfcActionProtocol.build(action)))
    }

    @Test fun rejectsInvalidInputs() {
        listOf(
            "pm://action/play_song?source=wy&id=1",
            "pm://action/nfc/play_song?source=kw&id=1",
            "pm://action/nfc/play_song?source=wy&id=1&songname=x",
            "pm://action/nfc/play_song?source=wy&id=1&id=2",
            "pm://action/nfc/play_song?source=local&id=1",
            "pm://action/nfc/play_song?source=kw&id=1&songname=%FF",
            "pm://action/nfc/play_song?source=kw&id=1&songname=%00",
            "pm://action/nfc/play_favorites?x=1",
            "pm://action/nfc/play_favorites#x",
            "pm://action/nfc/play_favorites/",
            "pm://action/nfc/play_song?source=kw&id=1&songname=" + "a".repeat(600),
        ).forEach { assertNull(it, NfcActionProtocol.parse(it)) }
    }
}
