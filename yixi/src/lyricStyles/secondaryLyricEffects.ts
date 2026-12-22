import type { LyricLine } from "../utils/common/LyricParser";
import { drawSoftMaskedRow, type SoftMaskBand } from "./defaultLyricDrawing";
import {
  applyEffectShadow,
  clampProgress,
  colorWithAlpha,
  drawHighlightLayers,
  smoothProgress,
  strokeEffectOutline,
} from "./lyricEffectDrawing";
import type { EffectFont, EffectGlyph, EffectLineLayout, LyricStyleEffectFrame } from "./lyricStyleEffects";
import {
  computeSecondarySweepCenter,
  measureFadeWidth,
  resolveDefaultUnlitColor,
} from "./lyricSweepMask";
import { getOceanWaveHeight } from "./oceanEffectDrawing";
import type { PlayerLyricStyleConfigMap, PlayerLyricStyleId } from "./playerLyricConfig";
import { buildWrappedLyricLayout, type WrappedLyricLayoutOptions } from "./wrappedLyricLayout";

export interface SecondaryVisualRow {
  text: string;
  x: number;
  baselineY: number;
  width: number;
  consumedWidth: number;
  glyphs: EffectGlyph[];
}

export interface SecondaryLyricLayout {
  layout: EffectLineLayout;
  rows: SecondaryVisualRow[];
  fadeWidth: number;
}

export interface SecondaryLyricFrame {
  ctx: CanvasRenderingContext2D;
  scratchCanvas: HTMLCanvasElement;
  secondaryLayout: SecondaryLyricLayout;
  font: EffectFont;
  progress: number;
  elapsedMs: number;
  wordMode: boolean;
  viewportWidth: number;
  padding: number;
  ratio: number;
  offsetX?: number;
  offsetY?: number;
}

const easeOutCubic = (value: number): number => {
  const t = clampProgress(value);
  return 1 - (1 - t) * (1 - t) * (1 - t);
};

/**
 * 依据主歌词当前时间与逐字/整句模式计算副歌词整体推进进度 [0, 1]。
 */
export function computeMainLineProgress(
  line: LyricLine,
  endTimeMs: number,
  positionMs: number,
  wordMode: boolean,
): number {
  if (wordMode && line.words.length > 1) {
    let totalWeight = 0;
    let sungWeight = 0;
    for (const word of line.words) {
      const weight = Math.max(1, word.word.length);
      totalWeight += weight;
      const start = Number(word.startTime || 0);
      const end = Math.max(start, Number(word.endTime || start));
      if (positionMs >= end) {
        sungWeight += weight;
      } else if (positionMs > start) {
        const dur = Math.max(1, end - start);
        sungWeight += weight * Math.min(1, (positionMs - start) / dur);
      }
    }
    return totalWeight > 0 ? clampProgress(sungWeight / totalWeight) : 0;
  }
  const startTime = Number(line.startTime || 0);
  const duration = Math.max(1, endTimeMs - startTime);
  return clampProgress((positionMs - startTime) / duration);
}

export function buildSecondaryWrappedLayout(
  ctx: CanvasRenderingContext2D,
  text: string,
  options: WrappedLyricLayoutOptions,
): SecondaryLyricLayout {
  const syntheticLine: LyricLine = {
    startTime: 0,
    endTime: 1000,
    words: [{ startTime: 0, endTime: 1000, word: text }],
  };
  const layout = buildWrappedLyricLayout(ctx, syntheticLine, options);
  const fadeWidth = measureFadeWidth(ctx, options.fontSize);

  const groups: EffectGlyph[][] = [];
  for (const glyph of layout.glyphs) {
    const current = groups[groups.length - 1];
    if (!current || Math.abs(current[0].y - glyph.y) > 0.5) {
      groups.push([glyph]);
    } else {
      current.push(glyph);
    }
  }

  let consumed = 0;
  const rows: SecondaryVisualRow[] = groups.map((glyphs) => {
    const first = glyphs[0];
    const last = glyphs[glyphs.length - 1];
    const x = first?.x ?? 0;
    const right = last ? last.x + last.width : x;
    const width = Math.max(0, right - x);
    const row: SecondaryVisualRow = {
      text: glyphs.map((g) => g.text).join(""),
      x,
      baselineY: first?.y ?? options.fontSize * 1.1,
      width,
      consumedWidth: consumed,
      glyphs,
    };
    consumed += width;
    return row;
  });

  return { layout, rows, fadeWidth };
}

export function getSecondaryEffectPadding(
  styleId: PlayerLyricStyleId,
  styles: PlayerLyricStyleConfigMap,
  fontSize: number,
): number {
  switch (styleId) {
    case "bounce":
      return Math.ceil(
        20 + styles.bounce.jumpHeight * 0.55 + fontSize * Math.max(0, styles.bounce.jumpScale - 1) * 0.55,
      );
    case "spotlight":
      return Math.ceil(
        24 + styles.spotlight.blurIntensity * 2 + fontSize * Math.max(0, styles.spotlight.activeScale - 1) * 0.55,
      );
    case "ink":
      return Math.ceil(16 + styles.ink.liftOffset * 0.65);
    case "ocean":
      return Math.ceil(20 + styles.ocean.jumpHeight * 0.52 + fontSize * 0.1);
    case "neon":
    case "typewriter":
      return Math.ceil(Math.max(16, fontSize * 0.5));
    default:
      return Math.ceil(Math.max(12, fontSize * 0.45));
  }
}

export function resolveSecondaryStaticColor(
  styleId: PlayerLyricStyleId,
  styles: PlayerLyricStyleConfigMap,
  active: boolean,
): string {
  switch (styleId) {
    case "typewriter":
      return active ? styles.typewriter.textColor : colorWithAlpha(styles.typewriter.textColor, 0.45);
    case "ink":
      return active ? styles.ink.highlightStartColor : styles.ink.unlitColor;
    case "bounce":
      return active ? styles.bounce.sungColor : styles.bounce.unlitColor;
    case "spotlight":
      return active ? styles.spotlight.sungColor : styles.spotlight.unlitColor;
    case "neon":
      return active ? styles.neon.colorMid : styles.neon.unlitColor;
    case "ocean":
      return active ? styles.ocean.sungColor : styles.ocean.unlitColor;
    default:
      return active ? styles.default.highlightColor : styles.default.textColor;
  }
}

function toEffectFrame(frame: SecondaryLyricFrame): LyricStyleEffectFrame {
  return {
    ctx: frame.ctx,
    layout: frame.secondaryLayout.layout,
    font: frame.font,
    positionMs: 0,
    elapsedMs: frame.elapsedMs,
    durationMs: 1000,
    wordMode: frame.wordMode,
    viewportWidth: frame.viewportWidth,
    variant: "player",
  };
}

function applySecondaryShadow(ctx: CanvasRenderingContext2D, font: EffectFont): void {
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

function drawV2SecondarySweep(
  styles: PlayerLyricStyleConfigMap,
  frame: SecondaryLyricFrame,
): void {
  const { ctx, scratchCanvas, secondaryLayout, font, progress, padding, ratio } = frame;
  const { rows, layout, fadeWidth } = secondaryLayout;
  if (rows.length === 0) return;

  const baseColor = resolveDefaultUnlitColor(styles.default.textColor, styles.default.highlightColor);
  const highlightColor = styles.default.highlightColor;
  const globalScanX = computeSecondarySweepCenter(progress, layout.totalWidth, fadeWidth);
  const halfFade = fadeWidth * 0.5;
  const maxLiftPx = Math.max(1, Math.min(2, font.fontSize * 0.045));
  const liftSpan = Math.max(fadeWidth * 1.4, 16);

  const drawRowGlyphs = (targetCtx: CanvasRenderingContext2D, row: SecondaryVisualRow, color: string) => {
    targetCtx.save();
    targetCtx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
    targetCtx.textAlign = "left";
    targetCtx.textBaseline = "alphabetic";
    targetCtx.fillStyle = color;
    applySecondaryShadow(targetCtx, font);
    for (const glyph of row.glyphs) {
      const passed = clampProgress((globalScanX - glyph.logicalX) / liftSpan);
      const rem = 1 - passed;
      const liftY = -maxLiftPx * (1 - rem * rem);
      strokeEffectOutline(targetCtx, font, color, glyph.text, glyph.x, glyph.y + liftY);
      targetCtx.fillText(glyph.text, glyph.x, glyph.y + liftY);
    }
    targetCtx.restore();
  };

  for (const row of rows) {
    const localScanX = globalScanX - row.consumedWidth;
    if (localScanX <= -halfFade) {
      drawRowGlyphs(ctx, row, baseColor);
    } else if (localScanX >= row.width + halfFade) {
      drawRowGlyphs(ctx, row, highlightColor);
    } else {
      drawRowGlyphs(ctx, row, baseColor);
      const padX = Math.max(halfFade, font.fontSize * 0.5);
      const band: SoftMaskBand = {
        left: row.x - padX,
        top: row.baselineY - font.fontSize * 1.5,
        width: row.width + padX * 2,
        height: font.fontSize * 2.2,
      };
      drawSoftMaskedRow(
        ctx,
        scratchCanvas,
        padding,
        ratio,
        row.x + localScanX,
        fadeWidth,
        band,
        (scratchCtx) => drawRowGlyphs(scratchCtx, row, highlightColor),
        frame.offsetX ?? 0,
        frame.offsetY ?? 0,
      );
    }
  }
}

function drawSecondaryTypewriter(
  style: PlayerLyricStyleConfigMap["typewriter"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, secondaryLayout, font, progress, elapsedMs, wordMode } = frame;
  const glyphs = secondaryLayout.layout.glyphs;
  const count = glyphs.length;
  if (count === 0) return;

  const revealMs = Math.max(100, style.lineRevealDurationMs);
  const effective = wordMode ? clampProgress(progress) : clampProgress(elapsedMs / revealMs);
  const cursorPos = effective * count;
  const latestIndex = Math.min(count - 1, Math.floor(cursorPos));
  const midHeight = font.fontSize * 0.35;
  const effectFrame = toEffectFrame(frame);

  for (let i = 0; i <= latestIndex; i += 1) {
    const glyph = glyphs[i];
    const pop = easeOutCubic(cursorPos - i);
    const active = i === latestIndex ? clampProgress(1 - pop * 0.5) : 0;
    const scale = 0.9 + 0.1 * pop;
    const offsetY = (1 - pop) * 3;
    const baseWithPop = colorWithAlpha(style.textColor, pop);
    const glowWithPop = colorWithAlpha(style.latestGlowColor, pop);

    ctx.save();
    ctx.translate(glyph.x + glyph.width * 0.5, glyph.y - midHeight + offsetY);
    ctx.scale(scale, scale);
    drawHighlightLayers(
      effectFrame,
      glyph.text,
      -glyph.width * 0.5,
      midHeight,
      baseWithPop,
      baseWithPop,
      glowWithPop,
      1,
      active,
      style.latestGlowColor,
      7,
    );
    ctx.restore();
  }

  const cursorFade = effective >= 1 ? 1 - smoothProgress((elapsedMs - revealMs) / 160) : 1;
  if (style.showCursor && cursorFade > 0.01 && latestIndex >= 0) {
    const last = glyphs[latestIndex];
    const anchorX = last.x + last.width + 2.5;
    const anchorY = last.y;
    const cursorH = Math.max(10, font.fontSize * 0.84);
    const cursorW = 1.8;
    const blink = 0.25 + 0.75 * (0.5 + 0.5 * Math.cos((elapsedMs / 750) * Math.PI * 2));
    const alpha = clampProgress(cursorFade * blink);
    const top = anchorY - cursorH * 0.84;

    ctx.save();
    ctx.fillStyle = colorWithAlpha(style.latestGlowColor, alpha);
    applyEffectShadow(ctx, font, colorWithAlpha(style.latestGlowColor, alpha), 6);
    ctx.beginPath();
    ctx.roundRect(anchorX, top, cursorW, cursorH, cursorW * 0.5);
    ctx.fill();
    ctx.restore();
  }
}

function drawSecondaryInk(
  style: PlayerLyricStyleConfigMap["ink"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, secondaryLayout, font, progress, elapsedMs, wordMode } = frame;
  const { rows, layout } = secondaryLayout;
  if (rows.length === 0) return;

  const featherPx = Math.max(4, style.featherWidth * 0.85);
  const liftPx = style.liftOffset * 0.65;
  const totalW = layout.totalWidth;
  const effective = wordMode
    ? clampProgress(progress)
    : clampProgress(elapsedMs / Math.max(150, style.lineSweepDurationMs));
  const scanX = -featherPx + (totalW + featherPx * 2) * effective;

  for (const row of rows) {
    const localScanX = scanX - row.consumedWidth;
    const gradStart = row.x + localScanX - featherPx;
    const gradEnd = row.x + localScanX + featherPx;
    const gradient = ctx.createLinearGradient(gradStart, 0, gradEnd, 0);
    gradient.addColorStop(0, style.highlightStartColor);
    gradient.addColorStop(0.55, style.highlightTipColor);
    gradient.addColorStop(1, style.unlitColor);

    const rowLift =
      liftPx > 0 && localScanX > 0 && localScanX < row.width
        ? -liftPx * Math.sin(Math.PI * clampProgress(localScanX / Math.max(1, row.width)))
        : 0;

    ctx.save();
    strokeEffectOutline(ctx, font, style.highlightStartColor, row.text, row.x, row.baselineY + rowLift);
    ctx.fillStyle = gradient;
    applySecondaryShadow(ctx, font);
    ctx.fillText(row.text, row.x, row.baselineY + rowLift);
    ctx.restore();
  }
}

function drawSecondaryBounce(
  style: PlayerLyricStyleConfigMap["bounce"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, secondaryLayout, font, progress, elapsedMs, wordMode } = frame;
  const glyphs = secondaryLayout.layout.glyphs;
  const count = glyphs.length;
  if (count === 0) return;

  const jumpPx = style.jumpHeight * 0.55;
  const midHeight = font.fontSize * 0.35;
  const activePos = clampProgress(progress) * count;
  const effectFrame = toEffectFrame(frame);

  glyphs.forEach((glyph, i) => {
    let offsetY = 0;
    let scale = 1;
    let sung = 1;
    let active = 0;

    if (wordMode) {
      const p = clampProgress(activePos - i);
      sung = smoothProgress(p);
      if (p > 0 && p < 1) {
        const arc = Math.sin(Math.PI * p);
        offsetY = -jumpPx * arc;
        scale = 1 + (style.jumpScale - 1) * 0.55 * arc;
        active = arc * arc;
      }
    } else {
      const local = elapsedMs - i * 28;
      if (local > 0 && local < 400) {
        const arc = Math.sin(Math.PI * (local / 400));
        offsetY = -jumpPx * 0.8 * arc;
        scale = 1 + (style.jumpScale - 1) * 0.45 * arc;
        active = arc * arc;
      }
    }

    ctx.save();
    ctx.translate(glyph.x + glyph.width * 0.5, glyph.y - midHeight + offsetY);
    if (scale !== 1) ctx.scale(scale, scale);
    drawHighlightLayers(
      effectFrame,
      glyph.text,
      -glyph.width * 0.5,
      midHeight,
      style.unlitColor,
      style.sungColor,
      style.activeColor,
      sung,
      active,
      style.activeColor,
      8,
    );
    ctx.restore();
  });
}

function drawSecondarySpotlight(
  style: PlayerLyricStyleConfigMap["spotlight"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, secondaryLayout, font, progress, elapsedMs } = frame;
  const glyphs = secondaryLayout.layout.glyphs;
  const count = glyphs.length;
  if (count === 0) return;

  const focusIn = smoothProgress(elapsedMs / 340);
  if (focusIn <= 0.02) return;

  const midHeight = font.fontSize * 0.35;
  const beamPos = clampProgress(progress) * count;
  const effectFrame = toEffectFrame(frame);

  glyphs.forEach((glyph, i) => {
    const local = clampProgress(beamPos - i);
    const sung = smoothProgress(local);
    const dist = Math.abs(i + 0.5 - beamPos);
    const active = dist < 1.5 ? 0.5 * (1 + Math.cos((Math.PI * dist) / 1.5)) : 0;
    const scale = 1 + (style.activeScale - 1) * 0.55 * active;
    const alphaFactor = focusIn * (1 - sung * (1 - active) * 0.08);

    ctx.save();
    ctx.translate(glyph.x + glyph.width * 0.5, glyph.y - midHeight);
    if (scale !== 1) ctx.scale(scale, scale);
    drawHighlightLayers(
      effectFrame,
      glyph.text,
      -glyph.width * 0.5,
      midHeight,
      colorWithAlpha(style.unlitColor, alphaFactor),
      colorWithAlpha(style.sungColor, alphaFactor),
      colorWithAlpha(style.activeColor, alphaFactor),
      sung,
      active,
      style.glowColor,
      10,
    );
    ctx.restore();
  });
}

function drawSecondaryNeon(
  style: PlayerLyricStyleConfigMap["neon"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, scratchCanvas, secondaryLayout, font, progress, elapsedMs, wordMode, padding, ratio } = frame;
  const { rows, layout, fadeWidth } = secondaryLayout;
  if (rows.length === 0) return;

  ctx.save();
  ctx.fillStyle = style.unlitColor;
  applySecondaryShadow(ctx, font);
  for (const row of rows) {
    strokeEffectOutline(ctx, font, style.unlitColor, row.text, row.x, row.baselineY);
    ctx.fillText(row.text, row.x, row.baselineY);
  }
  ctx.restore();

  const revealMs = Math.max(120, style.lineRevealDurationMs);
  const lineP = clampProgress(elapsedMs / revealMs);
  const effective = wordMode ? clampProgress(progress) : lineP;
  if (effective <= 0.005) return;

  const totalW = layout.totalWidth;
  const globalScanX = computeSecondarySweepCenter(effective, totalW, fadeWidth);
  const halfFade = fadeWidth * 0.5;
  const flowShift = wordMode || lineP >= 1 ? elapsedMs * 0.07 * style.flowSpeed : 0;
  const cycleW = Math.max(140, totalW);
  const modShift = ((flowShift % cycleW) + cycleW) % cycleW;

  const drawNeonRow = (targetCtx: CanvasRenderingContext2D, row: SecondaryVisualRow, localScanX: number) => {
    targetCtx.save();
    targetCtx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
    targetCtx.textAlign = "left";
    targetCtx.textBaseline = "alphabetic";

    const gradStart = row.x - row.consumedWidth - modShift;
    const gradient = targetCtx.createLinearGradient(gradStart, 0, gradStart + cycleW * 2, 0);
    [
      style.colorStart,
      style.colorMid,
      style.colorEnd,
      style.colorStart,
      style.colorMid,
      style.colorEnd,
      style.colorStart,
    ].forEach((color, idx) => {
      gradient.addColorStop([0, 0.166, 0.333, 0.5, 0.666, 0.833, 1][idx], color);
    });

    strokeEffectOutline(targetCtx, font, style.colorMid, row.text, row.x, row.baselineY);
    applyEffectShadow(targetCtx, font, colorWithAlpha(style.colorMid, 0.52), 7);
    targetCtx.fillStyle = gradient;
    targetCtx.fillText(row.text, row.x, row.baselineY);

    if (effective < 0.995 && localScanX >= 0 && localScanX <= row.width) {
      const tipX = row.x + localScanX;
      const tip = targetCtx.createLinearGradient(tipX - 15, 0, tipX + 2, 0);
      tip.addColorStop(0, "rgba(255, 255, 255, 0)");
      tip.addColorStop(1, "rgba(255, 255, 255, 0.92)");
      applyEffectShadow(targetCtx, font, undefined, 0);
      targetCtx.fillStyle = tip;
      targetCtx.fillText(row.text, row.x, row.baselineY);
    }
    targetCtx.restore();
  };

  for (const row of rows) {
    const localScanX = globalScanX - row.consumedWidth;
    if (localScanX <= -halfFade) continue;
    if (localScanX >= row.width + halfFade) {
      drawNeonRow(ctx, row, localScanX);
      continue;
    }
    const padX = Math.max(halfFade, font.fontSize * 0.5);
    const band: SoftMaskBand = {
      left: row.x - padX,
      top: row.baselineY - font.fontSize * 1.5,
      width: row.width + padX * 2,
      height: font.fontSize * 2.2,
    };
    drawSoftMaskedRow(
      ctx,
      scratchCanvas,
      padding,
      ratio,
      row.x + localScanX,
      fadeWidth,
      band,
      (scratchCtx) => drawNeonRow(scratchCtx, row, localScanX),
      frame.offsetX ?? 0,
      frame.offsetY ?? 0,
    );
  }
}

function drawSecondaryOcean(
  style: PlayerLyricStyleConfigMap["ocean"],
  frame: SecondaryLyricFrame,
): void {
  const { ctx, secondaryLayout, font, progress, elapsedMs, wordMode } = frame;
  const glyphs = secondaryLayout.layout.glyphs;
  const count = glyphs.length;
  if (count === 0) return;

  const jumpPx = style.jumpHeight * 0.52;
  const midHeight = font.fontSize * 0.35;
  const effectFrame = toEffectFrame(frame);

  let waveIndex: number;
  let litLimit: number;
  if (wordMode) {
    const p = clampProgress(progress);
    waveIndex = -1.5 + (count + 2.5) * p;
    litLimit = p * count;
  } else {
    const sweepMs = Math.max(950, count * 95);
    const cycleMs = sweepMs + 480;
    const phase = ((elapsedMs % cycleMs) + cycleMs) % cycleMs;
    waveIndex = phase <= sweepMs ? -1.8 + (count + 3.2) * (phase / sweepMs) : count + 2;
    litLimit = elapsedMs >= sweepMs ? count + 2 : -1.8 + (count + 3.2) * (elapsedMs / sweepMs);
  }

  glyphs.forEach((glyph, i) => {
    const d = i - waveIndex;
    const h = getOceanWaveHeight(d);
    const offsetY = -jumpPx * h;
    const scale = 1 + 0.08 * h;
    const tilt = style.swayEnabled && Math.abs(d) < 2 ? Math.sin((Math.PI * d) / 2) * 0.055 : 0;
    const sung = clampProgress(litLimit - i + 0.65);
    const active = h * 0.8;

    ctx.save();
    ctx.translate(glyph.x + glyph.width * 0.5, glyph.y - midHeight + offsetY);
    if (tilt !== 0) ctx.rotate(tilt);
    if (scale !== 1) ctx.scale(scale, scale);
    drawHighlightLayers(
      effectFrame,
      glyph.text,
      -glyph.width * 0.5,
      midHeight,
      style.unlitColor,
      style.sungColor,
      style.crestColor,
      sung,
      active,
      style.glowColor,
      4 + 6 * h,
    );
    ctx.restore();
  });
}

export function drawSecondaryLyricEffect(
  styleId: PlayerLyricStyleId,
  styles: PlayerLyricStyleConfigMap,
  frame: SecondaryLyricFrame,
): void {
  if (!frame.secondaryLayout.layout.glyphs.length) return;
  const { ctx, font } = frame;
  ctx.save();
  ctx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  ctx.textAlign = "left";
  ctx.textBaseline = "alphabetic";
  try {
    switch (styleId) {
      case "typewriter":
        drawSecondaryTypewriter(styles.typewriter, frame);
        break;
      case "ink":
        drawSecondaryInk(styles.ink, frame);
        break;
      case "bounce":
        drawSecondaryBounce(styles.bounce, frame);
        break;
      case "spotlight":
        drawSecondarySpotlight(styles.spotlight, frame);
        break;
      case "neon":
        drawSecondaryNeon(styles.neon, frame);
        break;
      case "ocean":
        drawSecondaryOcean(styles.ocean, frame);
        break;
      default:
        drawV2SecondarySweep(styles, frame);
        break;
    }
  } finally {
    ctx.restore();
  }
}
