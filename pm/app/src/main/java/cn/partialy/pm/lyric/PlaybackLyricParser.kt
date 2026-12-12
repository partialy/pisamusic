package cn.partialy.pm.lyric

internal enum class PlaybackLyricParser {
    DEFAULT,
    KG,
    WY,
    QQ;

    fun reparse(content: LyricContent): LyricContent? {
        if (this == DEFAULT) return content
        val raw = content.rawLyric ?: RawLyric(content.rawText, content.format, content.source)
        if (raw.text.isBlank()) return null
        if (this == QQ && raw.source != QQLyricParser.SOURCE_V2 && raw.source != QQLyricParser.SOURCE_LEGACY) {
            val lines = QQLyricParser.parseWordLyrics(raw.text)
            if (lines.isEmpty()) return null
            return LyricContent(
                rawText = raw.text,
                format = LyricFormat.YRC,
                source = raw.source,
                lines = SecondaryLyricAligner.attachSecondaryLrc(lines, raw.translatedText, raw.romanText),
                rawLyric = raw,
            )
        }
        // QQ 在线逐字歌词已归一化为 YRC。
        val format = if (this == KG) LyricFormat.KRC else LyricFormat.YRC
        return LyricParser.parseContent(raw.copy(text = raw.text.removePrefix("\uFEFF"), format = format))
            .takeIf { it.hasLyrics }
    }
}
