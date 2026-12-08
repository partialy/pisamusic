package cn.partialy.pm.nfc.hardware

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import cn.partialy.pm.nfc.protocol.NfcActionProtocol

object NfcTagWriter {
    sealed interface Outcome {
        data object Success : Outcome
        data object VerifyAgain : Outcome
        data class ConfirmOverwrite(val uid: ByteArray, val original: ByteArray) : Outcome
    }

    fun message(uri: String, packageName: String): NdefMessage {
        requireNotNull(NfcActionProtocol.parse(uri))
        return NdefMessage(arrayOf(NdefRecord.createUri(uri), NdefRecord.createApplicationRecord(packageName)))
    }

    /** 在 Reader Mode 回调的 IO 协程执行；同一标签确认后才允许覆盖。 */
    fun write(tag: Tag, message: NdefMessage, confirmed: Outcome.ConfirmOverwrite?, verifyOnly: Boolean = false): Outcome {
        val expected = message.toByteArray()
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.connect()
            try {
                val old = ndef.ndefMessage
                if (old?.toByteArray()?.contentEquals(expected) == true) return Outcome.Success
                check(!verifyOnly) { "回读不一致，请重新写入" }
                check(ndef.isWritable) { "标签只读，请更换可写标签" }
                check(ndef.maxSize >= expected.size) { "标签容量不足，需要 ${expected.size} 字节" }
                if (old != null && old.records.any { it.tnf != NdefRecord.TNF_EMPTY }) {
                    val original = old.toByteArray()
                    if (confirmed == null || !confirmed.uid.contentEquals(tag.id) || !confirmed.original.contentEquals(original)) {
                        return Outcome.ConfirmOverwrite(tag.id.copyOf(), original)
                    }
                } else if (confirmed != null) {
                    check(confirmed.uid.contentEquals(tag.id)) { "请靠近刚才确认的标签" }
                }
                ndef.writeNdefMessage(message)
                check(ndef.ndefMessage?.toByteArray()?.contentEquals(expected) == true) { "回读校验失败，请重新写入" }
                return Outcome.Success
            } finally { runCatching { ndef.close() } }
        }
        check(!verifyOnly) { "请重新靠近已格式化的标签进行回读" }
        check(confirmed == null) { "请靠近刚才确认的标签" }
        val formatable = NdefFormatable.get(tag) ?: error("当前标签不支持 NDEF 写入")
        formatable.connect()
        try { formatable.format(message) } finally { runCatching { formatable.close() } }
        // 格式化后的 Tag 技术列表可能仍然是旧快照，必须再次检测 NDEF 并回读。
        return Outcome.VerifyAgain
    }

    fun read(tag: Tag): String {
        val ndef = Ndef.get(tag) ?: error("当前标签没有 NDEF 内容")
        ndef.connect()
        try {
            val uri = ndef.ndefMessage?.records?.firstOrNull()?.toUri()?.toString()
                ?: error("标签没有音乐协议")
            check(NfcActionProtocol.parse(uri) != null) { "不是 PM 音乐贴纸" }
            return uri
        } finally { runCatching { ndef.close() } }
    }
}
