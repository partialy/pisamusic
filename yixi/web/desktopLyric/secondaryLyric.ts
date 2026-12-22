import type {
  DesktopLyricLine,
  DesktopLyricSecondaryMode,
} from "../../src/types/desktopLyric";
import { drawSoftMaskedRow, type SoftMaskBand } from "../../src/lyricStyles/defaultLyricDrawing";
import {
  computeSecondarySweepCenter,
  measureFadeWidth,
} from "../../src/lyricStyles/lyricSweepMask";
import type { EffectGlyph } from "../../src/lyricStyles/lyricStyleEffects";
import type { SecondaryLyricLayout } from "../../src/lyricStyles/secondaryLyricEffects";

export interface DualLineVerticalMetrics {
  mainBaselineY: number;
  subBaselineY: number;
  subSize: number;
}

export interface SecondaryLineStyle {
  baseColor: string;
  highlightColor: string;
  highlightColors?: string[];
}

export interface DrawDesktopSecondaryLineOptions {
  text: string;
  progress: number;
  baselineY: number;
  subSize: number;
  cssWidth: number;
  fontFamily: string;
  fontWeight: number;
  autoOutline: boolean;
  baseColor: string;
  highlightColor: string;
  highlightColors?: string[];
  alpha?: number;
  scale?: number;
  scratchCanvas?: HTMLCanvasElement | null;
  dpr?: number;
}

export interface LineProgressRun {
  x: number;
  width: number;
  startTimeMs: number;
  endTimeMs: number;
}

export function getSecondaryColorLuminance(color: string): number {
  if (!color || typeof color !== "string") return 1;
  let r = 255;
  let g = 255;
  let b = 255;

  const trimmed = color.trim();
  const hexMatch = trimmed.match(/^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})/i);
  if (hexMatch) {
    r = parseInt(hexMatch[1], 16);
    g = parseInt(hexMatch[2], 16);
    b = parseInt(hexMatch[3], 16);
  } else {
    const shortHex = trimmed.match(/^#([0-9a-f])([0-9a-f])([0-9a-f])/i);
    if (shortHex) {
      r = parseInt(shortHex[1] + shortHex[1], 16);
      g = parseInt(shortHex[2] + shortHex[2], 16);
      b = parseInt(shortHex[3] + shortHex[3], 16);
    } else {
      const rgbMatch = trimmed.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/i);
      if (rgbMatch) {
        r = parseInt(rgbMatch[1], 10);
        g = parseInt(rgbMatch[2], 10);
        b = parseInt(rgbMatch[3], 10);
      }
    }
  }

  return (0.299 * r + 0.587 * g + 0.114 * b) / 255;
}

export function getSecondaryCapabilities(lines: ReadonlyArray<DesktopLyricLine> | undefined | null): {
  hasTranslation: boolean;
  hasRomanization: boolean;
} {
  if (!Array.isArray(lines) || lines.length === 0) {
    return { hasTranslation: false, hasRomanization: false };
  }
  const hasTranslation = lines.some((line) => Boolean(line?.translatedText?.trim()));
  const hasRomanization = lines.some((line) => Boolean(line?.romanText?.trim()));
  return { hasTranslation, hasRomanization };
}

export function resolveEffectiveSecondaryMode(
  lines: ReadonlyArray<DesktopLyricLine> | undefined | null,
  preferred: DesktopLyricSecondaryMode,
): DesktopLyricSecondaryMode {
  if (preferred === "off") return "off";

  const { hasTranslation, hasRomanization } = getSecondaryCapabilities(lines);
  if (preferred === "translation") {
    return hasTranslation ? "translation" : hasRomanization ? "romanization" : "off";
  }
  return hasRomanization ? "romanization" : hasTranslation ? "translation" : "off";
}

export function getSecondaryText(
  lines: ReadonlyArray<DesktopLyricLine> | undefined | null,
  index: number,
  mode: DesktopLyricSecondaryMode,
): string {
  if (!Array.isArray(lines) || mode === "off" || index < 0 || index >= lines.length) return "";
  const line = lines[index];
  if (!line) return "";
  const raw = mode === "translation" ? line.translatedText : line.romanText;
  return typeof raw === "string" ? raw.trim() : "";
}

export function computeDualLineVerticalMetrics(
  cssHeight: number,
  mainSize: number,
  hasSecondary: boolean,
): DualLineVerticalMetrics {
  if (!hasSecondary) {
    return {
      mainBaselineY: Math.round(cssHeight / 2 + mainSize * 0.35),
      subBaselineY: 0,
      subSize: 0,
    };
  }

  const targetSubSize = Math.max(10, mainSize - 1);
  const targetGap = Math.max(12, Math.round(mainSize * 0.36));
  const minPadding = 12;
  const usableHeight = Math.max(24, cssHeight - minPadding);

  let gap = targetGap;
  let subSize = targetSubSize;
  if (mainSize + gap + subSize > usableHeight) {
    gap = Math.max(8, Math.min(targetGap, usableHeight - mainSize - targetSubSize));
    subSize = Math.max(10, Math.min(targetSubSize, usableHeight - mainSize - gap));
  }

  const totalHeight = mainSize + gap + subSize;
  const top = Math.max(4, (cssHeight - totalHeight) / 2);

  return {
    mainBaselineY: Math.round(top + mainSize * 0.82),
    subBaselineY: Math.round(top + mainSize + gap + subSize * 0.82),
    subSize,
  };
}

export function computeAlignedLineProgress(
  runs: ReadonlyArray<LineProgressRun>,
  startTimeMs: number,
  endTimeMs: number,
  totalWidth: number,
  posMs: number,
  isWordMode: boolean,
): number {
  if (posMs <= startTimeMs) return 0;
  if (posMs >= endTimeMs) return 1;

  if (!isWordMode || totalWidth <= 0 || runs.length === 0) {
    return Math.max(0, Math.min(1, (posMs - startTimeMs) / Math.max(1, endTimeMs - startTimeMs)));
  }

  let completedX = 0;
  for (const run of runs) {
    if (posMs >= run.endTimeMs) {
      completedX = run.x + run.width;
    } else if (posMs >= run.startTimeMs) {
      const progress = (posMs - run.startTimeMs) / Math.max(1, run.endTimeMs - run.startTimeMs);
      const currentX = run.x + run.width * Math.max(0, Math.min(1, progress));
      return Math.max(0, Math.min(1, currentX / totalWidth));
    } else {
      break;
    }
  }

  return Math.max(0, Math.min(1, completedX / totalWidth));
}

/**
 * 构建桌面端单行副歌词缓存布局（坐标以 (0, 0) 为基准，供 secondaryLyricEffects 共享渲染器直接复用）。
 */
export function buildDesktopSecondaryLayout(
  ctx: CanvasRenderingContext2D | null,
  text: string,
  subSize: number,
  fontFamily: string,
  fontWeight: number,
): SecondaryLyricLayout {
  const safeText = typeof text === "string" ? text : "";
  if (!safeText) {
    return {
      layout: { glyphs: [], runs: [], totalWidth: 0, width: 0, height: subSize },
      rows: [],
      fadeWidth: Math.max(subSize * 0.6, 8),
    };
  }
  const measure = (value: string): number => {
    if (!ctx) return value.length * (subSize * 0.6);
    ctx.font = `${fontWeight} ${subSize}px "${fontFamily}", sans-serif`;
    return ctx.measureText(value).width;
  };
  const totalWidth = measure(safeText);
  const chars = Array.from(safeText);
  const rawWidths = chars.map((ch) => measure(ch));
  const rawSum = rawWidths.reduce((acc, w) => acc + w, 0) || 1;
  const scale = totalWidth > 0 ? totalWidth / rawSum : 1;
  const glyphs: EffectGlyph[] = [];
  let cursorX = 0;
  for (let i = 0; i < chars.length; i++) {
    const width = rawWidths[i] * scale;
    glyphs.push({
      text: chars[i],
      x: cursorX,
      y: 0,
      width,
      logicalX: cursorX,
      startTimeMs: 0,
      endTimeMs: 1000,
    });
    cursorX += width;
  }
  const fadeWidth = ctx ? measureFadeWidth(ctx, subSize) : Math.max(subSize * 0.6, 8);
  return {
    layout: {
      glyphs,
      runs: [
        {
          text: safeText,
          x: 0,
          y: 0,
          width: totalWidth,
          logicalX: 0,
          startTimeMs: 0,
          endTimeMs: 1000,
        },
      ],
      totalWidth,
      width: totalWidth,
      height: subSize * 1.45,
    },
    rows: [
      {
        text: safeText,
        x: 0,
        baselineY: 0,
        width: totalWidth,
        consumedWidth: 0,
        glyphs,
      },
    ],
    fadeWidth,
  };
}

function strokeSecondaryOutline(
  ctx: CanvasRenderingContext2D,
  referenceColor: string,
  text: string,
  x: number,
  y: number,
  subSize: number,
): void {
  const lum = getSecondaryColorLuminance(referenceColor);
  ctx.strokeStyle = lum > 0.5 ? "rgba(0, 0, 0, 0.62)" : "rgba(255, 255, 255, 0.52)";
  ctx.lineWidth = Math.max(1.5, Math.min(3, subSize * 0.05));
  ctx.lineJoin = "round";
  ctx.miterLimit = 2;
  ctx.strokeText(text, x, y);
}

export function drawDesktopSecondaryLine(
  ctx: CanvasRenderingContext2D,
  options: DrawDesktopSecondaryLineOptions,
): void {
  const {
    text,
    progress,
    baselineY,
    subSize,
    cssWidth,
    fontFamily,
    fontWeight,
    autoOutline,
    baseColor,
    highlightColor,
    highlightColors,
    alpha = 1,
    scale = 1,
    scratchCanvas,
    dpr = 1,
  } = options;

  if (!text || subSize <= 0 || alpha <= 0.01) return;

  const clampedProgress = Math.max(0, Math.min(1, progress));
  const horizontalMargin = 16;

  ctx.save();
  ctx.globalAlpha *= Math.max(0, Math.min(1, alpha));
  ctx.font = `${fontWeight} ${subSize}px "${fontFamily}", sans-serif`;
  ctx.textBaseline = "alphabetic";
  ctx.textAlign = "left";

  const subWidth = ctx.measureText(text).width;
  const availableWidth = Math.max(10, cssWidth - horizontalMargin * 2);
  const drawX =
    subWidth <= availableWidth
      ? (cssWidth - subWidth) / 2
      : horizontalMargin - (subWidth - availableWidth) * clampedProgress;

  if (scale !== 1) {
    const centerX = cssWidth / 2;
    ctx.translate(centerX, baselineY);
    ctx.scale(scale, scale);
    ctx.translate(-centerX, -baselineY);
  }

  if (autoOutline) {
    strokeSecondaryOutline(ctx, baseColor, text, drawX, baselineY, subSize);
  } else {
    ctx.shadowColor = "rgba(0, 0, 0, 0.35)";
    ctx.shadowBlur = 4;
    ctx.shadowOffsetX = 0;
    ctx.shadowOffsetY = 2;
  }

  ctx.fillStyle = baseColor;
  ctx.fillText(text, drawX, baselineY);

  if (clampedProgress > 0 && subWidth > 0) {
    const palette = Array.isArray(highlightColors) ? highlightColors.filter(Boolean) : [];
    const primaryHighlight = palette[0] || highlightColor;
    const drawHighlight = (targetCtx: CanvasRenderingContext2D) => {
      targetCtx.font = `${fontWeight} ${subSize}px "${fontFamily}", sans-serif`;
      targetCtx.textBaseline = "alphabetic";
      targetCtx.textAlign = "left";
      targetCtx.shadowColor = "transparent";
      targetCtx.shadowBlur = 0;
      if (autoOutline) {
        strokeSecondaryOutline(targetCtx, primaryHighlight, text, drawX, baselineY, subSize);
      }
      if (palette.length >= 2) {
        const grad = targetCtx.createLinearGradient(
          drawX,
          0,
          Math.max(drawX + 1, drawX + subWidth),
          0,
        );
        palette.forEach((color, idx) => {
          grad.addColorStop(idx / (palette.length - 1), color);
        });
        targetCtx.fillStyle = grad;
      } else {
        targetCtx.fillStyle = highlightColor;
      }
      targetCtx.fillText(text, drawX, baselineY);
    };

    const fadeWidth = measureFadeWidth(ctx, subSize);
    if (scratchCanvas && scratchCanvas.width > 0 && scratchCanvas.height > 0 && clampedProgress < 1) {
      const sweepCenter = drawX + computeSecondarySweepCenter(clampedProgress, subWidth, fadeWidth);
      const padX = Math.max(fadeWidth * 0.6, subSize * 0.5);
      const band: SoftMaskBand = {
        left: drawX - padX,
        top: baselineY - subSize * 1.5,
        width: subWidth + padX * 2,
        height: subSize * 2.5,
      };
      const prevAlpha = ctx.globalAlpha;
      ctx.save();
      ctx.globalAlpha = prevAlpha;
      drawSoftMaskedRow(ctx, scratchCanvas, 0, dpr, sweepCenter, fadeWidth, band, drawHighlight);
      ctx.restore();
    } else {
      ctx.save();
      ctx.beginPath();
      ctx.rect(
        drawX - 2,
        baselineY - subSize * 1.5,
        subWidth * clampedProgress + 2,
        subSize * 2.5,
      );
      ctx.clip();
      drawHighlight(ctx);
      ctx.restore();
    }
  }

  ctx.restore();
}
