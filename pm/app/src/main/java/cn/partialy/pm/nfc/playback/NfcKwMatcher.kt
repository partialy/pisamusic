package cn.partialy.pm.nfc.playback

import cn.partialy.pm.network.kw.KwSearchItem

internal object NfcKwMatcher {
    fun find(rows: List<KwSearchItem>, id: String): KwSearchItem? =
        rows.take(20).firstOrNull { it.id.toString() == id }
}
