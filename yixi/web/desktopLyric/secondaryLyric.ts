import type {
  DesktopLyricLine,
  DesktopLyricSecondaryMode,
} from "../../src/types/desktopLyric";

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
    ctx.save();
    ctx.beginPath();
    ctx.rect(
      drawX - 2,
      baselineY - subSize * 1.5,
      subWidth * clampedProgress + 2,
      subSize * 2.5,
    );
    ctx.clip();

    ctx.shadowColor = "transparent";
    ctx.shadowBlur = 0;

    const palette = Array.isArray(highlightColors) ? highlightColors.filter(Boolean) : [];
    const primaryHighlight = palette[0] || highlightColor;
    if (autoOutline) {
      strokeSecondaryOutline(ctx, primaryHighlight, text, drawX, baselineY, subSize);
    }

    if (palette.length >= 2) {
      const grad = ctx.createLinearGradient(drawX, 0, Math.max(drawX + 1, drawX + subWidth), 0);
      palette.forEach((color, idx) => {
        grad.addColorStop(idx / (palette.length - 1), color);
      });
      ctx.fillStyle = grad;
    } else {
      ctx.fillStyle = highlightColor;
    }
    ctx.fillText(text, drawX, baselineY);
    ctx.restore();
  }

  ctx.restore();
}
