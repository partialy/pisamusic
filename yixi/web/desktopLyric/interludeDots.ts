import type { DesktopLyricPayload } from "../../src/types/desktopLyric";

const MIN_INTERLUDE_MS = 5000;
const FADE_IN_MS = 450;
const FADE_OUT_MS = 375;
const BREATH_PERIOD_MS = 1500;

export interface DesktopLyricInterlude {
  startMs: number;
  endMs: number;
  nextLineIndex: number;
}

export interface DesktopInterludeDotState {
  fade: number;
  scale: number;
  opacities: [number, number, number];
}

export interface DrawDesktopInterludeDotsOptions {
  interlude: DesktopLyricInterlude;
  posMs: number;
  anchorLeftX: number;
  mainBaselineY: number;
  fontSize: number;
  cssWidth: number;
  autoOutline: boolean;
  reducedMotion: boolean;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

export function buildDesktopLyricInterludes(
  payload: DesktopLyricPayload | null | undefined,
): DesktopLyricInterlude[] {
  const lines = payload?.lines;
  if (!Array.isArray(lines) || lines.length === 0) return [];

  const hasTimedEnds = payload?.kind === "word";
  const interludes: DesktopLyricInterlude[] = [];
  let sungUntilMs = 0;
  let hasConfirmedEnd = true;

  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index];
    if (!line) continue;
    const words = Array.isArray(line.words) ? line.words : [];
    const sungWords = words.filter((word) => typeof word?.text === "string" && word.text.trim().length > 0);
    const hasText = sungWords.length > 0 || (typeof line.text === "string" && line.text.trim().length > 0);
    if (!hasText) continue;

    if (hasConfirmedEnd && line.startTimeMs - sungUntilMs > MIN_INTERLUDE_MS) {
      interludes.push({
        startMs: sungUntilMs,
        endMs: line.startTimeMs,
        nextLineIndex: index,
      });
    }
    if (!hasTimedEnds) break;

    const endMs = sungWords.reduce(
      (maxEnd, word) => Math.max(maxEnd, Number(word.endTimeMs || 0)),
      Number(line.endTimeMs || 0),
    );
    hasConfirmedEnd = endMs > line.startTimeMs;
    sungUntilMs = Math.max(sungUntilMs, endMs);
  }

  return interludes;
}

export function findActiveDesktopInterlude(
  interludes: ReadonlyArray<DesktopLyricInterlude>,
  posMs: number,
): DesktopLyricInterlude | null {
  for (const interlude of interludes) {
    if (posMs >= interlude.startMs && posMs < interlude.endMs) {
      return interlude;
    }
  }
  return null;
}

export function computeDesktopInterludeDotState(
  elapsedMs: number,
  durationMs: number,
  reducedMotion: boolean,
): DesktopInterludeDotState {
  const safeDuration = Math.max(1, durationMs);
  const safeElapsed = Math.max(0, elapsedMs);
  const progress = clamp(safeElapsed / Math.max(1, safeDuration - 750), 0, 1);

  const opacities = [0, 1, 2].map((index) => {
    const light = clamp(progress * 3 - index, 0, 1);
    return 0.25 + 0.75 * light * light * (3 - 2 * light);
  }) as [number, number, number];

  if (reducedMotion) {
    return { fade: 1, scale: 1, opacities };
  }

  const fadeIn = clamp(safeElapsed / FADE_IN_MS, 0, 1);
  const fadeOut = clamp((safeDuration - safeElapsed) / FADE_OUT_MS, 0, 1);
  const fade = Math.min(fadeIn, fadeOut);
  const scale = 1 - 0.05 * Math.cos((safeElapsed / BREATH_PERIOD_MS) * Math.PI * 2);

  return { fade, scale, opacities };
}

export function drawDesktopInterludeDots(
  ctx: CanvasRenderingContext2D,
  options: DrawDesktopInterludeDotsOptions,
): void {
  const {
    interlude,
    posMs,
    anchorLeftX,
    mainBaselineY,
    fontSize,
    cssWidth,
    autoOutline,
    reducedMotion,
  } = options;

  const elapsedMs = posMs - interlude.startMs;
  const durationMs = interlude.endMs - interlude.startMs;
  const state = computeDesktopInterludeDotState(elapsedMs, durationMs, reducedMotion);
  if (state.fade <= 0.01) return;

  const mainTopY = mainBaselineY - fontSize * 0.84;
  const baseRadius = clamp(fontSize / 6, 4, 11);
  const radius = Math.max(3.2, Math.min(baseRadius, (mainTopY - 6) * 0.42));
  const gap = clamp(fontSize * 0.18 + 3, 5, 13);
  const stride = radius * 2 + gap;
  const totalWidth = radius * 2 + stride * 2;

  const startX = Math.max(8, Math.min(cssWidth - totalWidth - 8, anchorLeftX));
  const verticalGap = mainTopY >= radius * 2 + 16 ? 12 : Math.max(6, mainTopY - radius * 2 - 4);
  const centerY = Math.max(radius + 2, mainTopY - radius - verticalGap);
  const groupCenterX = startX + totalWidth / 2;

  ctx.save();
  if (state.scale !== 1) {
    ctx.translate(groupCenterX, centerY);
    ctx.scale(state.scale, state.scale);
    ctx.translate(-groupCenterX, -centerY);
  }

  for (let i = 0; i < 3; i += 1) {
    const cx = startX + radius + i * stride;
    const alpha = clamp(state.fade * state.opacities[i], 0, 1);
    if (alpha <= 0.01) continue;

    ctx.save();
    ctx.globalAlpha *= alpha;
    ctx.beginPath();
    ctx.arc(cx, centerY, radius, 0, Math.PI * 2);
    if (autoOutline) {
      ctx.strokeStyle = "rgba(0, 0, 0, 0.58)";
      ctx.lineWidth = Math.max(1.2, radius * 0.35);
      ctx.stroke();
    } else {
      ctx.shadowColor = "rgba(0, 0, 0, 0.42)";
      ctx.shadowBlur = 4;
      ctx.shadowOffsetX = 0;
      ctx.shadowOffsetY = 1;
    }
    ctx.fillStyle = "#ffffff";
    ctx.fill();
    ctx.restore();
  }

  ctx.restore();
}
