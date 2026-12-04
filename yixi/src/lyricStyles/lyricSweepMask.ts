import { colorWithAlpha } from "./lyricEffectDrawing";
import type { EffectGlyph } from "./lyricStyleEffects";

const SEEK_BINARY_SEARCH_THRESHOLD_MS = 1000;
const V2_LIFT_DURATION_MS = 700;

/**
 * 视觉行级扫光游标：顺序播放时 O(1) 前向推进，Seek / 大跨度跳变时二分重定位。
 */
export interface RowSweepCursor {
  index: number;
  previousTimeMs: number;
}

export function createRowSweepCursor(): RowSweepCursor {
  return {
    index: 0,
    previousTimeMs: Number.NEGATIVE_INFINITY,
  };
}

export function resetRowSweepCursor(cursor: RowSweepCursor): void {
  cursor.index = 0;
  cursor.previousTimeMs = Number.NEGATIVE_INFINITY;
}

/**
 * 复刻 Accompanist v2 `RowRenderState` 的视觉行扫光时间表：
 * 将排版后的字素横向坐标与时间戳绑定，首尾段各自延展半个软边宽度 `fadeWidth`，
 * 确保首帧不提前亮起、末帧不在行尾留暗角。
 */
export interface RowSweepTimeline {
  readonly starts: number[];
  readonly ends: number[];
  readonly lefts: number[];
  readonly rights: number[];
  readonly fadeWidth: number;
  readonly rowLeft: number;
  readonly rowRight: number;
  readonly rowStartMs: number;
  readonly rowEndMs: number;
}

export const EMPTY_ROW_SWEEP_TIMELINE: RowSweepTimeline = {
  starts: [],
  ends: [],
  lefts: [],
  rights: [],
  fadeWidth: 0,
  rowLeft: 0,
  rowRight: 0,
  rowStartMs: 0,
  rowEndMs: 0,
};

export function buildRowSweepTimeline(
  glyphs: ReadonlyArray<EffectGlyph>,
  fadeWidth: number,
  rowLeft?: number,
  rowRight?: number,
): RowSweepTimeline {
  const valid = glyphs.filter((glyph) => glyph.width > 0);
  if (valid.length === 0) return EMPTY_ROW_SWEEP_TIMELINE;

  const starts: number[] = [];
  const ends: number[] = [];
  const lefts: number[] = [];
  const rights: number[] = [];
  let lastStart = Number.NEGATIVE_INFINITY;
  let maxEnd = Number.NEGATIVE_INFINITY;
  let minLeft = Number.POSITIVE_INFINITY;
  let maxRight = Number.NEGATIVE_INFINITY;

  for (const glyph of valid) {
    const start = lastStart === Number.NEGATIVE_INFINITY
      ? glyph.startTimeMs
      : Math.max(lastStart, glyph.startTimeMs);
    const end = Math.max(start, glyph.endTimeMs);
    const left = glyph.x;
    const right = glyph.x + glyph.width;
    starts.push(start);
    ends.push(end);
    lefts.push(left);
    rights.push(right);
    lastStart = start;
    if (end > maxEnd) maxEnd = end;
    if (left < minLeft) minLeft = left;
    if (right > maxRight) maxRight = right;
  }

  return {
    starts,
    ends,
    lefts,
    rights,
    fadeWidth: Math.max(1, fadeWidth),
    rowLeft: rowLeft ?? minLeft,
    rowRight: rowRight ?? maxRight,
    rowStartMs: starts[0],
    rowEndMs: maxEnd,
  };
}

export function computeRowSweepCenter(
  timeline: RowSweepTimeline,
  nowMs: number,
  cursor: RowSweepCursor,
): number {
  const { starts, ends, lefts, rights, fadeWidth, rowLeft } = timeline;
  const count = starts.length;
  if (count === 0) return rowLeft;

  if (
    nowMs < cursor.previousTimeMs ||
    nowMs - cursor.previousTimeMs > SEEK_BINARY_SEARCH_THRESHOLD_MS
  ) {
    let low = 0;
    let high = count;
    while (low < high) {
      const middle = (low + high) >>> 1;
      if (starts[middle] <= nowMs) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    cursor.index = Math.max(0, low - 1);
  }

  while (cursor.index < count - 1 && nowMs >= starts[cursor.index + 1]) {
    cursor.index += 1;
  }
  cursor.previousTimeMs = nowMs;

  const i = cursor.index;
  const start = starts[i];
  const end = ends[i];
  const progress = end <= start
    ? (nowMs >= start ? 1 : 0)
    : Math.max(0, Math.min(1, (nowMs - start) / (end - start)));
  const halfFade = fadeWidth * 0.5;
  const from = lefts[i] - (i === 0 ? halfFade : 0);
  const to = rights[i] + (i === count - 1 ? halfFade : 0);
  return from + (to - from) * progress;
}

/**
 * 700ms 二次缓出微浮起曲线：未到时间时返回 0，唱到后从 0 平滑上浮到 -maxLiftPx。
 */
export function computeV2GlyphLiftY(
  nowMs: number,
  startMs: number,
  maxLiftPx: number,
): number {
  if (nowMs <= startMs || maxLiftPx <= 0) return 0;
  const progress = Math.max(0, Math.min(1, (nowMs - startMs) / V2_LIFT_DURATION_MS));
  const remaining = 1 - progress;
  return -maxLiftPx * (1 - remaining * remaining);
}

/**
 * 副歌词（翻译 / 音译）跨折行连续扫光中心计算：
 * 首尾各自延展半个软边宽度，确保首帧不提前亮起、末帧不在行尾留暗角。
 */
export function computeSecondarySweepCenter(
  progress: number,
  totalWidth: number,
  fadeWidth: number,
): number {
  const p = Math.max(0, Math.min(1, progress));
  const safeW = Math.max(0, totalWidth);
  const safeFade = Math.max(1, fadeWidth);
  const halfFade = safeFade * 0.5;
  if (p <= 0) return -halfFade;
  if (p >= 1) return safeW + halfFade;
  return -halfFade + (safeW + safeFade) * p;
}

export function measureFadeWidth(
  ctx: Pick<CanvasRenderingContext2D, "measureText">,
  fontSize: number,
): number {
  const measured = ctx.measureText("M").width;
  if (Number.isFinite(measured) && measured > 1) {
    return Math.max(measured, fontSize * 0.6, 8);
  }
  return Math.max(fontSize * 0.6, 8);
}

interface ParsedRgba {
  r: number;
  g: number;
  b: number;
  a: number;
}

function parseCssRgba(color: string): ParsedRgba | null {
  const trimmed = color.trim();
  const hex = trimmed.match(/^#([0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})$/i)?.[1];
  if (hex) {
    if (hex.length === 3 || hex.length === 4) {
      return {
        r: parseInt(hex[0] + hex[0], 16),
        g: parseInt(hex[1] + hex[1], 16),
        b: parseInt(hex[2] + hex[2], 16),
        a: hex.length === 4 ? parseInt(hex[3] + hex[3], 16) / 255 : 1,
      };
    }
    return {
      r: parseInt(hex.slice(0, 2), 16),
      g: parseInt(hex.slice(2, 4), 16),
      b: parseInt(hex.slice(4, 6), 16),
      a: hex.length === 8 ? parseInt(hex.slice(6, 8), 16) / 255 : 1,
    };
  }
  const rgb = trimmed.match(
    /^rgba?\(\s*([\d.]+)\s*[,\s]\s*([\d.]+)\s*[,\s]\s*([\d.]+)(?:\s*[,/]\s*([\d.]+))?\s*\)$/i,
  );
  if (rgb) {
    return {
      r: Number(rgb[1]),
      g: Number(rgb[2]),
      b: Number(rgb[3]),
      a: rgb[4] !== undefined ? Math.max(0, Math.min(1, Number(rgb[4]))) : 1,
    };
  }
  return null;
}

/**
 * 默认样式未亮底色对比度保护：
 * yixi 默认配置 `textColor` 与 `highlightColor` 均为 `#ffffff`；
 * 当两者 RGB 相同且 `textColor` 不透明度 >= 0.85 时，自动将当前行未亮底色降为 0.32 透明度，
 * 确保柔和的暗到亮软边推进可见；若用户配置了不同颜色或自带低透明度，则保留原值。
 */
export function resolveDefaultUnlitColor(
  textColor: string,
  highlightColor: string,
): string {
  const base = parseCssRgba(textColor);
  const highlight = parseCssRgba(highlightColor);
  if (
    base &&
    highlight &&
    base.a >= 0.85 &&
    Math.abs(base.r - highlight.r) <= 2 &&
    Math.abs(base.g - highlight.g) <= 2 &&
    Math.abs(base.b - highlight.b) <= 2
  ) {
    return colorWithAlpha(textColor, 0.32);
  }
  return textColor;
}
