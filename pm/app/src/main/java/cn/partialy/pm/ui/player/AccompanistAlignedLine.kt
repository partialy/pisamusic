package cn.partialy.pm.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import cn.partialy.pm.ui.player.lyricstyle.AccompanistLyricAlignment
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.calculateBalancedLines
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.calculateRowRenderData
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.calculateStaticLineLayout
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.drawLyricsLine
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.measureSyllablesAndDetermineAnimation
import com.mocharealm.accompanist.lyrics.ui.utils.isRtl
import kotlin.math.roundToInt

@Composable
internal fun AccompanistAlignedLine(
    line: ISyncedLine,
    alignment: AccompanistLyricAlignment,
    textStyle: TextStyle,
    measurer: TextMeasurer,
    color: Color,
    blendMode: BlendMode,
    currentPosition: () -> Int,
    secondaryText: String? = null,
    focused: Boolean = false,
    passed: Boolean = false,
) {
    val hasSecondary = !secondaryText.isNullOrBlank()
    val verticalPad = (textStyle.fontSize.value * 0.42f).coerceAtLeast(14f).dp
    val karaokeVerticalPad = (textStyle.fontSize.value * 0.34f).coerceAtLeast(11f).dp
    Column(Modifier.fillMaxWidth()) {
        when (line) {
            is SyncedLine -> BasicText(
                text = line.content,
                style = textStyle.copy(color = color, lineHeight = 1.24.em, textAlign = alignment.toTextAlign()),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = verticalPad, bottom = if (hasSecondary) 0.dp else verticalPad),
            )

            is KaraokeLine -> BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = karaokeVerticalPad, bottom = if (hasSecondary) 0.dp else karaokeVerticalPad),
            ) {
                val width = constraints.maxWidth.toFloat()
                if (width <= 0f) return@BoxWithConstraints
                val density = LocalDensity.current
                val style = textStyle.copy(textDirection = TextDirection.Content)
                val isRtl = remember(line) { line.syllables.any { it.content.isRtl() } }
                val (rows, height) = remember(line, style, density, width, alignment, measurer) {
                    val measured = measureSyllablesAndDetermineAnimation(
                        syllables = line.syllables,
                        textMeasurer = measurer,
                        style = style,
                        phoneticStyle = style,
                        isAccompanimentLine = line is KaraokeLine.AccompanimentKaraokeLine,
                        spaceWidth = measurer.measure(" ", style).size.width.toFloat(),
                    )
                    val wrapped = calculateBalancedLines(measured, width, measurer, style)
                    val lineHeight = measurer.measure("M", style).size.height.toFloat()
                    val positioned = calculateStaticLineLayout(
                        wrappedLines = wrapped,
                        isLineRightAligned = alignment == AccompanistLyricAlignment.RIGHT,
                        canvasWidth = width,
                        lineHeight = lineHeight,
                        phoneticHeight = 0f,
                        isRtl = isRtl,
                    )
                    val aligned = if (alignment == AccompanistLyricAlignment.CENTER) {
                        positioned.mapIndexed { index, row ->
                            val shift = Offset((width - wrapped[index].totalWidth) / 2f, 0f)
                            row.map { it.copy(position = it.position + shift, wordPivot = it.wordPivot + shift) }
                        }
                    } else {
                        positioned
                    }
                    val height = (lineHeight * wrapped.size).roundToInt() + 8
                    calculateRowRenderData(aligned, showPhonetic = false, density = density.density) to height
                }
                Canvas(Modifier.fillMaxWidth().height(with(density) { height.toDp() })) {
                    // 仅聚焦行读取每帧 currentPosition()，非聚焦行使用静态时间避免 120Hz 全屏重绘
                    val pos = if (focused) {
                        currentPosition()
                    } else if (passed) {
                        line.end
                    } else {
                        (line.start - 1).coerceAtLeast(0)
                    }
                    drawLyricsLine(rows, pos, color, blendMode, isRtl, showPhonetic = false)
                }
            }

            else -> Unit
        }

        if (hasSecondary) {
            AccompanistSecondaryLine(
                text = secondaryText!!,
                line = line,
                alignment = alignment,
                mainTextStyle = textStyle,
                color = color,
                focused = focused,
            )
        }
    }
}

@Composable
private fun AccompanistSecondaryLine(
    text: String,
    line: ISyncedLine,
    alignment: AccompanistLyricAlignment,
    mainTextStyle: TextStyle,
    color: Color,
    focused: Boolean,
) {
    val subFontSize = (mainTextStyle.fontSize.value - 1f).coerceAtLeast(11f).sp
    val topGap = (mainTextStyle.fontSize.value * 0.36f).coerceAtLeast(8f).dp
    val bottomGap = if (line is SyncedLine) 12.dp else 10.dp
    val subAlpha by animateFloatAsState(
        targetValue = if (focused) 0.88f else 0.48f,
        animationSpec = tween(260),
        label = "accompanist secondary alpha",
    )
    val subStyle = mainTextStyle.copy(
        color = color,
        fontSize = subFontSize,
        lineHeight = 1.35.em,
        textAlign = alignment.toTextAlign(),
        textDirection = TextDirection.Content,
    )

    // 对齐 Yixi 方案 A：副歌词纯透明柔和过渡，零每帧 Canvas / clipRect / 数组分配
    BasicText(
        text = text,
        style = subStyle,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = topGap, bottom = bottomGap)
            .graphicsLayer { alpha = subAlpha },
    )
}

private fun AccompanistLyricAlignment.toTextAlign(): TextAlign = when (this) {
    AccompanistLyricAlignment.LEFT -> TextAlign.Left
    AccompanistLyricAlignment.CENTER -> TextAlign.Center
    AccompanistLyricAlignment.RIGHT -> TextAlign.Right
}
