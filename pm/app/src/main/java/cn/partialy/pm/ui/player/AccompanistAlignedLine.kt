package cn.partialy.pm.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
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
) {
    val hasSecondary = !secondaryText.isNullOrBlank()
    Column(Modifier.fillMaxWidth()) {
        when (line) {
            is SyncedLine -> BasicText(
                text = line.content,
                style = textStyle.copy(color = color, lineHeight = 1.2.em, textAlign = alignment.toTextAlign()),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp, bottom = if (hasSecondary) 0.dp else 12.dp),
            )

            is KaraokeLine -> BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = if (hasSecondary) 0.dp else 8.dp),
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
                    drawLyricsLine(rows, currentPosition(), color, blendMode, isRtl, showPhonetic = false)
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
                measurer = measurer,
                color = color,
                blendMode = blendMode,
                focused = focused,
                currentPosition = currentPosition,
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
    measurer: TextMeasurer,
    color: Color,
    blendMode: BlendMode,
    focused: Boolean,
    currentPosition: () -> Int,
) {
    val subFontSize = (mainTextStyle.fontSize.value - 1f).coerceAtLeast(11f).sp
    val topGap = (mainTextStyle.fontSize.value * 0.36f).coerceAtLeast(8f).dp
    val bottomGap = if (line is SyncedLine) 12.dp else 10.dp
    val subStyle = mainTextStyle.copy(
        fontSize = subFontSize,
        lineHeight = 1.35.em,
        textAlign = alignment.toTextAlign(),
        textDirection = TextDirection.Content,
    )

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = topGap, bottom = bottomGap),
    ) {
        val maxWidthPx = constraints.maxWidth
        if (maxWidthPx <= 0) return@BoxWithConstraints
        val density = LocalDensity.current
        val layoutResult = remember(text, subStyle, maxWidthPx, measurer) {
            measurer.measure(
                text = AnnotatedString(text),
                style = subStyle,
                constraints = Constraints(maxWidth = maxWidthPx),
            )
        }
        val heightDp = with(density) { layoutResult.size.height.toDp() }
        val unlitColor = color.copy(alpha = color.alpha * 0.48f)

        Canvas(Modifier.fillMaxWidth().height(heightDp)) {
            drawText(
                textLayoutResult = layoutResult,
                color = unlitColor,
                blendMode = blendMode,
            )
            if (!focused) return@Canvas

            val progress = computeLineProgress(line, currentPosition())
            if (progress <= 0f) return@Canvas

            val lineCount = layoutResult.lineCount
            var totalWidth = 0f
            val lineWidths = FloatArray(lineCount) { i ->
                val w = (layoutResult.getLineRight(i) - layoutResult.getLineLeft(i)).coerceAtLeast(0f)
                totalWidth += w
                w
            }
            val targetSung = totalWidth * progress
            var consumed = 0f
            for (i in 0 until lineCount) {
                val lw = lineWidths[i]
                val segSung = (targetSung - consumed).coerceIn(0f, lw)
                if (segSung > 0.5f) {
                    val left = layoutResult.getLineLeft(i)
                    clipRect(
                        left = left,
                        top = layoutResult.getLineTop(i),
                        right = left + segSung,
                        bottom = layoutResult.getLineBottom(i),
                    ) {
                        drawText(
                            textLayoutResult = layoutResult,
                            color = color,
                            blendMode = blendMode,
                        )
                    }
                }
                consumed += lw
            }
        }
    }
}

private fun AccompanistLyricAlignment.toTextAlign(): TextAlign = when (this) {
    AccompanistLyricAlignment.LEFT -> TextAlign.Left
    AccompanistLyricAlignment.CENTER -> TextAlign.Center
    AccompanistLyricAlignment.RIGHT -> TextAlign.Right
}

private fun computeLineProgress(line: ISyncedLine, posMs: Int): Float = when (line) {
    is KaraokeLine -> {
        var totalWeight = 0f
        var sungWeight = 0f
        for (syllable in line.syllables) {
            val weight = syllable.content.length.coerceAtLeast(1).toFloat()
            totalWeight += weight
            when {
                posMs >= syllable.end -> sungWeight += weight
                posMs > syllable.start -> {
                    val dur = (syllable.end - syllable.start).coerceAtLeast(1)
                    sungWeight += weight * ((posMs - syllable.start).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            }
        }
        if (totalWeight > 0f) (sungWeight / totalWeight).coerceIn(0f, 1f) else 0f
    }
    else -> {
        val dur = (line.end - line.start).coerceAtLeast(1)
        ((posMs - line.start).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    }
}
