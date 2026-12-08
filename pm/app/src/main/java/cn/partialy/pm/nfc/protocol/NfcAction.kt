package cn.partialy.pm.nfc.protocol

sealed interface NfcAction {
    data class PlaySong(val source: String, val id: String, val songname: String? = null) : NfcAction
    data class PlayPlaylist(val source: String, val id: String) : NfcAction
    data object PlayFavorites : NfcAction
}
