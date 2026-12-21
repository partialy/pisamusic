package cn.partialy.pm.ui.player

import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.sp
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.AccompanistLyricConfig
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeAlignment
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal class AccompanistLyricsHost(private val view: ComposeView, private val preview: Boolean = false) {
    private var document by mutableStateOf<SyncedLyrics?>(null)
    private var secondaryTexts by mutableStateOf<List<String?>>(emptyList())
    private var renderingEnabled by mutableStateOf(false)
    private var playbackRunning by mutableStateOf(false)
    private var positionMs by mutableIntStateOf(0)
    private var styleConfig by mutableStateOf(AccompanistLyricConfig())
    private var contentInstalled = false
    private var sourceLines: List<LyricLine>? = null
    private var useWordTiming = false
    private var secondaryMode = SecondaryLyricMode.TRANSLATION

    var readPositionMs: (() -> Long)? = null
    var onSeek: ((Long) -> Unit)? = null
    var suppressLineTap: (() -> Boolean)? = null

    fun bind(
        lines: List<LyricLine>?,
        useWordTiming: Boolean,
        config: AccompanistLyricConfig,
        secondaryMode: SecondaryLyricMode = this.secondaryMode,
    ): Boolean {
        val linesChanged = sourceLines !== lines || this.useWordTiming != useWordTiming
        val modeChanged = this.secondaryMode != secondaryMode
        if (linesChanged) {
            sourceLines = lines
            this.useWordTiming = useWordTiming
            document = lines?.toAccompanistLyrics(useWordTiming)
        }
        if (linesChanged || modeChanged) {
            this.secondaryMode = secondaryMode
            secondaryTexts = lines?.buildSecondaryTexts(secondaryMode).orEmpty()
        }
        styleConfig = config
        val hasLyrics = document != null
        view.visibility = if (hasLyrics) View.VISIBLE else View.GONE
        installContentIfActive()
        return hasLyrics
    }

    fun setRenderingActive(active: Boolean) {
        renderingEnabled = active
        if (active) {
            readPositionMs?.invoke()?.let(::updatePosition)
        }
        installContentIfActive()
    }

    fun setPlaying(isPlaying: Boolean) {
        playbackRunning = isPlaying
    }

    fun updatePosition(position: Long) {
        positionMs = position.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    fun release() {
        renderingEnabled = false
        readPositionMs = null
        onSeek = null
        if (contentInstalled) view.disposeComposition()
    }

    private fun installContentIfActive() {
        if (contentInstalled || !renderingEnabled || document == null) return
        contentInstalled = true
        view.setContent {
            val lyrics = document
            if (renderingEnabled && lyrics != null) {
                // 逐字模式按显示帧读毫秒进度；纯 LRC 逐行模式按行边界 delay 唤醒，避免 120Hz 空转且不漏切首句
                val hasKaraoke = lyrics.lines.any { it is KaraokeLine }
                LaunchedEffect(playbackRunning, lyrics, hasKaraoke) {
                    if (!playbackRunning) return@LaunchedEffect
                    if (hasKaraoke) {
                        while (isActive) {
                            withFrameNanos { readPositionMs?.invoke()?.let(::updatePosition) }
                        }
                    } else {
                        while (isActive) {
                            val currentPos = readPositionMs?.invoke() ?: positionMs.toLong()
                            updatePosition(currentPos)
                            var nextBoundary = Long.MAX_VALUE
                            for (line in lyrics.lines) {
                                val start = line.start.toLong()
                                if (start > currentPos && start < nextBoundary) {
                                    nextBoundary = start
                                    break
                                }
                            }
                            val waitMs = if (nextBoundary == Long.MAX_VALUE) {
                                250L
                            } else {
                                ((nextBoundary - currentPos).coerceAtLeast(1L) + 4L).coerceIn(16L, 250L)
                            }
                            delay(waitMs)
                        }
                    }
                }
                key(lyrics) {
                    val config = styleConfig
                    val activeFont by LyricFontManager.getInstance(view.context).activeTypeface.collectAsState()
                    val textStyle = TextStyle(
                        fontSize = (config.fontSizeSp * if (preview) 24f / 34f else 1f).sp,
                        fontWeight = if (config.bold) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = activeFont.composeFontFamily,
                        textMotion = TextMotion.Animated,
                    )
                    AccompanistLyricsViewport(
                        lyrics = lyrics,
                        secondaryTexts = secondaryTexts,
                        config = config,
                        textStyle = textStyle,
                        currentPosition = { positionMs },
                        onSeek = { onSeek?.invoke(it.toLong()) },
                        suppressTap = { suppressLineTap?.invoke() == true },
                    )
                }
            }
        }
    }
}

private fun List<LyricLine>.buildSecondaryTexts(preferred: SecondaryLyricMode): List<String?> {
    val effective = LyricParser.resolveEffectiveSecondaryMode(this, preferred)
    if (effective == SecondaryLyricMode.OFF) return mapNotNull { line ->
        if (line.lineText.isBlank()) null else null
    }
    return mapNotNull { line ->
        if (line.lineText.isBlank()) return@mapNotNull null
        line.secondaryText(effective)
    }
}

private fun List<LyricLine>.toAccompanistLyrics(useWordTiming: Boolean): SyncedLyrics? {
    val lines = mapNotNull { line ->
        val lineText = line.lineText
        if (lineText.isBlank()) return@mapNotNull null
        val start = line.startTime.coerceIn(0L, Int.MAX_VALUE.toLong() - 1).toInt()
        val end = line.endTime.coerceIn(start.toLong() + 1, Int.MAX_VALUE.toLong()).toInt()
        if (useWordTiming && line.hasWordTiming) {
            val syllables = line.words.map { word ->
                val wordStart = word.startTime.coerceIn(start.toLong(), end.toLong() - 1).toInt()
                val wordEnd = word.endTime.coerceIn(wordStart.toLong() + 1, end.toLong()).toInt()
                KaraokeSyllable(word.word, wordStart, wordEnd)
            }
            KaraokeLine.MainKaraokeLine(syllables, null, KaraokeAlignment.Unspecified, start, end)
        } else {
            SyncedLine(lineText, null, start, end)
        }
    }
    return if (lines.isEmpty()) null else SyncedLyrics(lines)
}
