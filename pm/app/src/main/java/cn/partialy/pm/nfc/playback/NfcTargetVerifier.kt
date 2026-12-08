package cn.partialy.pm.nfc.playback

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import javax.inject.Inject

class NfcTargetVerifier @Inject constructor(private val resolver: NfcSongResolver) {
    suspend fun verify(action: NfcAction.PlaySong): SongInfo {
        val decoded = NfcActionProtocol.parse(NfcActionProtocol.build(action)) as? NfcAction.PlaySong
            ?: error("NFC 协议校验失败")
        return resolver.resolve(decoded, fresh = true)
    }
}
