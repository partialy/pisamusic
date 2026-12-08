package cn.partialy.pm.nfc.protocol

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object NfcActionProtocol {
    const val MAX_BYTES = 512
    private const val PREFIX = "pm://action/nfc/"
    private val sources = setOf("kg", "wy", "qq", "kw")
    private val positiveId = Regex("[1-9][0-9]{0,18}")
    private val hash = Regex("[a-fA-F0-9]{32}")
    private val qqId = Regex("[A-Za-z0-9]{1,32}")
    private val kgList = Regex("[A-Za-z0-9_-]{1,128}")

    fun parse(raw: String): NfcAction? = try {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        require(raw.startsWith(PREFIX))
        val uri = URI(raw)
        require(uri.scheme == "pm" && uri.rawAuthority == "action" && uri.rawFragment == null)
        val params = linkedMapOf<String, String>()
        uri.rawQuery?.let { query ->
            require(query.isNotEmpty())
            for (part in query.split('&')) {
                val pos = part.indexOf('=')
                require(pos > 0)
                val key = part.substring(0, pos)
                require(key in setOf("source", "id", "songname") && key !in params)
                params[key] = decode(part.substring(pos + 1))
            }
        }
        val action = when (uri.rawPath) {
            "/nfc/play_song" -> {
                val source = requireNotNull(params["source"])
                require(params.keys == if (source == "kw") setOf("source", "id", "songname") else setOf("source", "id"))
                NfcAction.PlaySong(source, requireNotNull(params["id"]), params["songname"])
            }
            "/nfc/play_playlist" -> {
                require(params.keys == setOf("source", "id"))
                NfcAction.PlayPlaylist(requireNotNull(params["source"]), requireNotNull(params["id"]))
            }
            "/nfc/play_favorites" -> {
                require(params.isEmpty() && uri.rawQuery == null)
                NfcAction.PlayFavorites
            }
            else -> error("Unsupported NFC action")
        }
        require(valid(action))
        action
    } catch (_: Exception) { null }

    fun build(action: NfcAction): String {
        require(valid(action)) { "无效的 NFC 音乐目标" }
        val result = PREFIX + when (action) {
            is NfcAction.PlaySong -> "play_song?source=${action.source}&id=${encode(action.id)}" +
                (action.songname?.let { "&songname=${encode(it)}" } ?: "")
            is NfcAction.PlayPlaylist -> "play_playlist?source=${action.source}&id=${encode(action.id)}"
            NfcAction.PlayFavorites -> "play_favorites"
        }
        require(result.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "NFC 协议内容过长" }
        return result
    }

    private fun valid(action: NfcAction): Boolean = when (action) {
        is NfcAction.PlaySong -> action.source in sources && when (action.source) {
            "kg" -> hash.matches(action.id) && action.songname == null
            "wy" -> positiveId.matches(action.id) && action.songname == null
            "qq" -> qqId.matches(action.id) && action.songname == null
            "kw" -> positiveId.matches(action.id) && action.songname?.let {
                it.isNotBlank() && it.length <= 200 && it.none(Char::isISOControl)
            } == true
            else -> false
        }
        is NfcAction.PlayPlaylist -> action.source in sources &&
            if (action.source == "kg") kgList.matches(action.id) else positiveId.matches(action.id)
        NfcAction.PlayFavorites -> true
    }

    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 255
            if (b in 65..90 || b in 97..122 || b in 48..57 || b in listOf(45, 46, 95, 126)) append(b.toChar())
            else append('%').append(b.toString(16).uppercase().padStart(2, '0'))
        }
    }

    private fun decode(value: String): String {
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%') {
                require(i + 2 < value.length)
                bytes.write(value.substring(i + 1, i + 3).toInt(16))
                i += 3
            } else {
                require(c.code in 33..126 && c != '+')
                bytes.write(c.code)
                i++
            }
        }
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }
}
