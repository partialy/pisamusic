import type { LyricLine } from "../utils/common/LyricParser";
import type { EffectFont, EffectGlyph, EffectLineLayout } from "./lyricStyleEffects";
import {
  buildRowSweepTimeline,
  computeRowSweepCenter,
  computeV2GlyphLiftY,
  createRowSweepCursor,
  measureFadeWidth,
  resolveDefaultUnlitColor,
  type RowSweepCursor,
  type RowSweepTimeline,
} from "./lyricSweepMask";
import { buildWrappedLyricLayout, type WrappedLyricLayoutOptions } from "./wrappedLyricLayout";

export interface DefaultLyricStyleConfig {
  textColor: string;
  highlightColor: string;
}

export interface DefaultVisualRow {
  glyphs: EffectGlyph[];
  baselineY: number;
  left: number;
  right: number;
  timeline: RowSweepTimeline;
  cursor: RowSweepCursor;
}

export interface DefaultLyricLayout {
  layout: EffectLineLayout;
  rows: DefaultVisualRow[];
  fadeWidth: number;
}

export interface SoftMaskBand {
  left: number;
  top: number;
  width: number;
  height: number;
}

export function getDefaultLyricPadding(fontSize: number): number {
  return Math.ceil(Math.max(16, fontSize * 0.55));
}

export function buildDefaultLyricLayout(
  ctx: CanvasRenderingContext2D,
  line: LyricLine,
  options: WrappedLyricLayoutOptions,
): DefaultLyricLayout {
  const layout = buildWrappedLyricLayout(ctx, line, options);
  const fadeWidth = measureFadeWidth(ctx, options.fontSize);

  const rowGroups: EffectGlyph[][] = [];
  for (const glyph of layout.glyphs) {
    const current = rowGroups[rowGroups.length - 1];
    if (!current || Math.abs(current[0].y - glyph.y) > 0.5) {
      rowGroups.push([glyph]);
    } else {
      current.push(glyph);
    }
  }

  const rows: DefaultVisualRow[] = rowGroups.map((glyphs) => {
    let minLeft = Number.POSITIVE_INFINITY;
    let maxRight = Number.NEGATIVE_INFINITY;
    for (const glyph of glyphs) {
      if (glyph.x < minLeft) minLeft = glyph.x;
      if (glyph.x + glyph.width > maxRight) maxRight = glyph.x + glyph.width;
    }
    const left = Number.isFinite(minLeft) ? minLeft : 0;
    const right = Number.isFinite(maxRight) ? maxRight : 0;
    return {
      glyphs,
      baselineY: glyphs[0]?.y ?? options.fontSize * 1.1,
      left,
      right,
      timeline: buildRowSweepTimeline(glyphs, fadeWidth, left, right),
      cursor: createRowSweepCursor(),
    };
  });

  return { layout, rows, fadeWidth };
}

/**
 * 复用离屏 scratchCanvas 执行 `destination-in` 软边遮罩合成，避免直接擦除主画布底色层。
 */
export function drawSoftMaskedRow(
  ctx: CanvasRenderingContext2D,
  scratchCanvas: HTMLCanvasElement,
  padding: number,
  ratio: number,
  sweepCenter: number,
  fadeWidth: number,
  maskBand: SoftMaskBand,
  drawContent: (scratchCtx: CanvasRenderingContext2D) => void,
  offsetX = 0,
  offsetY = 0,
): void {
  const scratchCtx = scratchCanvas.getContext("2d");
  if (!scratchCtx) return;

  scratchCtx.save();
  scratchCtx.setTransform(1, 0, 0, 1, 0, 0);
  scratchCtx.globalCompositeOperation = "source-over";
  scratchCtx.clearRect(0, 0, scratchCanvas.width, scratchCanvas.height);
  scratchCtx.setTransform(
    ratio,
    0,
    0,
    ratio,
    (padding + offsetX) * ratio,
    (padding + offsetY) * ratio,
  );

  drawContent(scratchCtx);

  const half = Math.max(fadeWidth * 0.5, 0.5);
  const grad = scratchCtx.createLinearGradient(sweepCenter - half, 0, sweepCenter + half, 0);
  grad.addColorStop(0, "rgba(255, 255, 255, 1)");
  grad.addColorStop(1, "rgba(255, 255, 255, 0)");
  scratchCtx.globalCompositeOperation = "destination-in";
  scratchCtx.fillStyle = grad;
  scratchCtx.fillRect(maskBand.left, maskBand.top, maskBand.width, maskBand.height);
  scratchCtx.globalCompositeOperation = "source-over";
  scratchCtx.restore();

  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.drawImage(scratchCanvas, 0, 0);
  ctx.restore();
}

function applyDefaultShadow(ctx: CanvasRenderingContext2D, font: EffectFont): void {
  if (!font.shadowEnabled) {
    ctx.shadowColor = "transparent";
    ctx.shadowBlur = 0;
    ctx.shadowOffsetX = 0;
    ctx.shadowOffsetY = 0;
    return;
  }
  ctx.shadowColor = "rgba(0, 0, 0, 0.18)";
  ctx.shadowBlur = 10;
  ctx.shadowOffsetX = 0;
  ctx.shadowOffsetY = 2;
}

function drawDefaultRowGlyphs(
  ctx: CanvasRenderingContext2D,
  glyphs: ReadonlyArray<EffectGlyph>,
  color: string,
  font: EffectFont,
  positionMs: number,
  maxLiftPx: number,
  applyLift: boolean,
): void {
  ctx.save();
  ctx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  ctx.textAlign = "left";
  ctx.textBaseline = "alphabetic";
  ctx.fillStyle = color;
  applyDefaultShadow(ctx, font);
  for (const glyph of glyphs) {
    const liftY = applyLift ? computeV2GlyphLiftY(positionMs, glyph.startTimeMs, maxLiftPx) : 0;
    ctx.fillText(glyph.text, glyph.x, glyph.y + liftY);
  }
  ctx.restore();
}

export function drawDefaultV2Lyric(
  ctx: CanvasRenderingContext2D,
  scratchCanvas: HTMLCanvasElement,
  lyricLayout: DefaultLyricLayout,
  config: DefaultLyricStyleConfig,
  font: EffectFont,
  positionMs: number,
  padding: number,
  ratio: number,
): void {
  const { rows } = lyricLayout;
  if (rows.length === 0) return;

  const unlitColor = resolveDefaultUnlitColor(config.textColor, config.highlightColor);
  const highlightColor = config.highlightColor;
  const maxLiftPx = Math.min(3.2, Math.max(1.5, font.fontSize * 0.06));

  for (const row of rows) {
    const { timeline } = row;
    if (timeline.starts.length === 0) {
      drawDefaultRowGlyphs(ctx, row.glyphs, unlitColor, font, positionMs, maxLiftPx, false);
      continue;
    }

    if (positionMs <= timeline.rowStartMs) {
      drawDefaultRowGlyphs(ctx, row.glyphs, unlitColor, font, positionMs, maxLiftPx, false);
      continue;
    }

    if (positionMs >= timeline.rowEndMs) {
      drawDefaultRowGlyphs(ctx, row.glyphs, highlightColor, font, positionMs, maxLiftPx, true);
      continue;
    }

    drawDefaultRowGlyphs(ctx, row.glyphs, unlitColor, font, positionMs, maxLiftPx, true);

    const sweepCenter = computeRowSweepCenter(timeline, positionMs, row.cursor);
    const padX = Math.max(timeline.fadeWidth * 0.6, font.fontSize);
    const band: SoftMaskBand = {
      left: timeline.rowLeft - padX,
      top: row.baselineY - font.fontSize * 1.5,
      width: (timeline.rowRight - timeline.rowLeft) + padX * 2,
      height: font.fontSize * 2.3,
    };

    drawSoftMaskedRow(
      ctx,
      scratchCanvas,
      padding,
      ratio,
      sweepCenter,
      timeline.fadeWidth,
      band,
      (scratchCtx) => {
        drawDefaultRowGlyphs(scratchCtx, row.glyphs, highlightColor, font, positionMs, maxLiftPx, true);
      },
    );
  }
}
