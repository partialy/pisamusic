import { applyEffectShadow, clampProgress, strokeEffectOutline } from "./lyricEffectDrawing";
import type { EffectFont } from "./lyricStyleEffects";

const MIN_OUTRO_REMAINING_MS = 5000;
const LRC_ESTIMATED_LINE_DURATION_MS = 4000;
const MAX_HOLD_MS = 1200;
const MAX_OUTRO_PARTICLES = 2600;

export interface LyricOutroSpec {
  text: string;
  startTimeMs: number;
  endTimeMs: number;
}

export interface OutroLineInput {
  startTimeMs: number;
  endTimeMs: number;
  text: string;
  words?: ReadonlyArray<{ text: string; startTimeMs: number; endTimeMs: number }>;
}

export interface BuildLyricOutroParams {
  lines: ReadonlyArray<OutroLineInput>;
  hasTimedEnds: boolean;
  songDurationMs: number;
  songName?: string | null;
  songArtist?: string | null;
  enabled: boolean;
}

export interface OutroErosionState {
  holdMs: number;
  erosionProgress: number;
}

export interface OutroLineDrawRow {
  text: string;
  x: number;
  baselineY: number;
  width: number;
}

export interface OutroParticle {
  tx: number;
  ty: number;
  detachAt: number;
  flightSpan: number;
  dx: number;
  dy: number;
  sway: number;
  size: number;
  tone: number;
  phase: number;
}

export interface OutroParticlePool {
  minX: number;
  maxX: number;
  spanX: number;
  minY: number;
  maxY: number;
  particles: OutroParticle[];
}

export function buildLyricOutroLine(params: BuildLyricOutroParams): LyricOutroSpec | null {
  if (!params.enabled) return null;
  const songDurationMs = Number(params.songDurationMs || 0);
  if (!Number.isFinite(songDurationMs) || songDurationMs <= 0) return null;

  const rawName = (params.songName ?? "").trim();
  const artist = (params.songArtist ?? "").trim();
  const name = artist && rawName.startsWith(`${artist} - `)
    ? rawName.slice(artist.length + 3).trim()
    : rawName;
  const text = name && artist ? `${name} - ${artist}` : name || artist;
  if (!text) return null;

  let lastNonEmptyIndex = -1;
  for (let i = params.lines.length - 1; i >= 0; i -= 1) {
    if (params.lines[i]?.text?.trim()) {
      lastNonEmptyIndex = i;
      break;
    }
  }
  if (lastNonEmptyIndex < 0) return null;

  let lastEndMs = 0;
  if (params.hasTimedEnds) {
    let maxEnd = 0;
    for (const line of params.lines) {
      if (!line?.text?.trim()) continue;
      let wordMaxEnd = 0;
      if (Array.isArray(line.words)) {
        for (const word of line.words) {
          if (word?.text?.trim()) {
            wordMaxEnd = Math.max(wordMaxEnd, Number(word.endTimeMs || 0));
          }
        }
      }
      // 有逐字结束时间时优先取末字 endTime，避免 KRC/YRC 行头时长被拉长到曲末。
      const lineEnd = wordMaxEnd > Number(line.startTimeMs || 0)
        ? wordMaxEnd
        : Number(line.endTimeMs || 0);
      maxEnd = Math.max(maxEnd, lineEnd);
    }
    const lastStart = Number(params.lines[lastNonEmptyIndex].startTimeMs || 0);
    lastEndMs = maxEnd > lastStart ? maxEnd : lastStart + LRC_ESTIMATED_LINE_DURATION_MS;
  } else {
    lastEndMs = Number(params.lines[lastNonEmptyIndex].startTimeMs || 0) + LRC_ESTIMATED_LINE_DURATION_MS;
  }

  if (songDurationMs - lastEndMs <= MIN_OUTRO_REMAINING_MS) {
    return null;
  }

  return {
    text,
    startTimeMs: lastEndMs,
    endTimeMs: songDurationMs,
  };
}

export function computeOutroErosionState(elapsedMs: number, durationMs: number): OutroErosionState {
  const safeDuration = Math.max(1, durationMs);
  const safeElapsed = Math.max(0, elapsedMs);
  const holdMs = Math.min(MAX_HOLD_MS, Math.round(safeDuration * 0.22));
  const erosionProgress = clampProgress((safeElapsed - holdMs) / Math.max(1, safeDuration - holdMs));
  return { holdMs, erosionProgress };
}

function hashString(text: string): number {
  let h = 2166136261;
  for (let i = 0; i < text.length; i += 1) {
    h ^= text.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h >>> 0;
}

function createPrng(seed: number): () => number {
  let state = seed || 1;
  return () => {
    state = (state + 0x6d2b79f5) | 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export function sampleOutroParticlePool(
  rows: ReadonlyArray<OutroLineDrawRow>,
  font: EffectFont,
  sampleCanvas?: HTMLCanvasElement | null,
): OutroParticlePool {
  if (rows.length === 0) {
    return { minX: 0, maxX: 0, spanX: 1, minY: 0, maxY: 0, particles: [] };
  }

  let minX = Number.POSITIVE_INFINITY;
  let maxX = Number.NEGATIVE_INFINITY;
  let minY = Number.POSITIVE_INFINITY;
  let maxY = Number.NEGATIVE_INFINITY;
  for (const row of rows) {
    minX = Math.min(minX, row.x);
    maxX = Math.max(maxX, row.x + row.width);
    minY = Math.min(minY, row.baselineY - font.fontSize * 1.15);
    maxY = Math.max(maxY, row.baselineY + font.fontSize * 0.4);
  }
  const spanX = Math.max(1, maxX - minX);
  const targetCanvas =
    sampleCanvas ?? (typeof document !== "undefined" ? document.createElement("canvas") : null);
  const sampleCtx = targetCanvas?.getContext("2d", { willReadFrequently: true }) ?? null;
  if (!targetCanvas || !sampleCtx) {
    return { minX, maxX, spanX, minY, maxY, particles: [] };
  }

  const padX = 8;
  const padY = 6;
  const sampleW = Math.max(32, Math.ceil(spanX + padX * 2));
  const sampleH = Math.max(24, Math.ceil(maxY - minY + padY * 2));
  targetCanvas.width = sampleW;
  targetCanvas.height = sampleH;

  sampleCtx.clearRect(0, 0, sampleW, sampleH);
  sampleCtx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  sampleCtx.textBaseline = "alphabetic";
  sampleCtx.textAlign = "left";
  sampleCtx.fillStyle = "#ffffff";
  for (const row of rows) {
    sampleCtx.fillText(row.text, row.x - minX + padX, row.baselineY - minY + padY);
  }

  const data = sampleCtx.getImageData(0, 0, sampleW, sampleH).data;
  let step = 2;
  let hits = 0;
  for (let y = 0; y < sampleH; y += step) {
    for (let x = 0; x < sampleW; x += step) {
      if (data[(y * sampleW + x) * 4 + 3] >= 75) hits += 1;
    }
  }
  while (hits > MAX_OUTRO_PARTICLES && step < 8) {
    step += 1;
    hits = 0;
    for (let y = 0; y < sampleH; y += step) {
      for (let x = 0; x < sampleW; x += step) {
        if (data[(y * sampleW + x) * 4 + 3] >= 75) hits += 1;
      }
    }
  }

  const rand = createPrng(hashString(rows.map((r) => r.text).join("\n")));
  const particles: OutroParticle[] = [];
  for (let y = 0; y < sampleH; y += step) {
    for (let x = 0; x < sampleW; x += step) {
      if (data[(y * sampleW + x) * 4 + 3] < 75) continue;
      const tx = minX - padX + x;
      const ty = minY - padY + y;
      const nx = clampProgress((tx - minX) / spanX);
      particles.push({
        tx,
        ty,
        detachAt: nx * 0.56 + rand() * 0.12,
        flightSpan: 0.24 + rand() * 0.08,
        dx: 42 + rand() * 86,
        dy: -(18 + rand() * 60),
        sway: (rand() - 0.5) * 14,
        size: (step <= 2 ? 1.5 : 1.9) + rand() * 1.1,
        tone: rand(),
        phase: rand() * Math.PI * 2,
      });
    }
  }

  return { minX, maxX, spanX, minY, maxY, particles };
}

function drawRowsText(
  ctx: CanvasRenderingContext2D,
  rows: ReadonlyArray<OutroLineDrawRow>,
  font: EffectFont,
  color: string,
): void {
  ctx.save();
  ctx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  ctx.textAlign = "left";
  ctx.textBaseline = "alphabetic";
  ctx.fillStyle = color;
  for (const row of rows) {
    strokeEffectOutline(ctx, font, color, row.text, row.x, row.baselineY);
    applyEffectShadow(ctx, font);
    ctx.fillText(row.text, row.x, row.baselineY);
  }
  ctx.restore();
}

export function drawOutroDisintegration(
  ctx: CanvasRenderingContext2D,
  scratchCanvas: HTMLCanvasElement,
  pool: OutroParticlePool,
  rows: ReadonlyArray<OutroLineDrawRow>,
  font: EffectFont,
  color: string,
  elapsedMs: number,
  durationMs: number,
  padding: number,
  ratio: number,
  options?: { reducedMotion?: boolean; translateX?: number },
): void {
  if (rows.length === 0) return;
  const { erosionProgress } = computeOutroErosionState(elapsedMs, durationMs);
  const translateX = options?.translateX ?? 0;

  if (options?.reducedMotion) {
    const fade = erosionProgress <= 0 ? 1 : 1 - (1 - Math.pow(1 - erosionProgress, 3));
    if (fade <= 0.01) return;
    ctx.save();
    ctx.translate(translateX, 0);
    ctx.globalAlpha *= fade;
    drawRowsText(ctx, rows, font, color);
    ctx.restore();
    return;
  }

  if (erosionProgress <= 0.001) {
    ctx.save();
    ctx.translate(translateX, 0);
    drawRowsText(ctx, rows, font, color);
    ctx.restore();
    return;
  }

  const fadeBand = Math.max(18, font.fontSize * 0.65);
  const frontX = pool.minX + pool.spanX * clampProgress(erosionProgress / 0.62) * 1.15;
  const scratchCtx = scratchCanvas.getContext("2d");
  if (scratchCtx && frontX < pool.maxX + fadeBand) {
    scratchCtx.save();
    scratchCtx.setTransform(1, 0, 0, 1, 0, 0);
    scratchCtx.globalCompositeOperation = "source-over";
    scratchCtx.clearRect(0, 0, scratchCanvas.width, scratchCanvas.height);
    scratchCtx.setTransform(
      ratio,
      0,
      0,
      ratio,
      (padding + translateX) * ratio,
      padding * ratio,
    );
    drawRowsText(scratchCtx, rows, font, color);

    const grad = scratchCtx.createLinearGradient(frontX - fadeBand * 0.5, 0, frontX + fadeBand * 0.5, 0);
    grad.addColorStop(0, "rgba(255, 255, 255, 0)");
    grad.addColorStop(1, "rgba(255, 255, 255, 1)");
    scratchCtx.globalCompositeOperation = "destination-in";
    scratchCtx.fillStyle = grad;
    scratchCtx.fillRect(
      pool.minX - fadeBand - 16,
      pool.minY - 16,
      pool.spanX + fadeBand * 2 + 32,
      pool.maxY - pool.minY + 32,
    );
    scratchCtx.globalCompositeOperation = "source-over";
    scratchCtx.restore();

    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.drawImage(scratchCanvas, 0, 0);
    ctx.restore();
  }

  ctx.save();
  ctx.translate(translateX, 0);
  for (const pt of pool.particles) {
    if (erosionProgress < pt.detachAt) continue;
    const localT = (erosionProgress - pt.detachAt) / pt.flightSpan;
    if (localT >= 1) continue;
    const fadeIn = Math.min(1, localT / 0.08);
    const tail = Math.max(0, (localT - 0.25) / 0.75);
    const fadeOut = 1 - tail * tail;
    const alpha = fadeIn * fadeOut * 0.95;
    if (alpha <= 0.02) continue;

    const ease = localT * localT * (0.45 + 0.55 * localT);
    const px = pt.tx + pt.dx * ease + Math.sin(localT * Math.PI * 2 + pt.phase) * pt.sway * localT;
    const py = pt.ty + pt.dy * ease;
    const s = Math.max(1, pt.size * (1 - localT * 0.42));

    ctx.globalAlpha = alpha;
    ctx.fillStyle = pt.tone > 0.75 ? "#ffffff" : color;
    ctx.fillRect(px - s * 0.5, py - s * 0.5, s, s);
  }
  ctx.restore();
}

export class DesktopOutroCanvasHelper {
  private scratchCanvas: HTMLCanvasElement | null = null;
  private sampleCanvas: HTMLCanvasElement | null = null;
  private pool: OutroParticlePool | null = null;
  private row: OutroLineDrawRow | null = null;
  private signature = "";

  reset(): void {
    this.pool = null;
    this.row = null;
    this.signature = "";
  }

  dispose(): void {
    this.reset();
    this.scratchCanvas = null;
    this.sampleCanvas = null;
  }

  draw(
    ctx: CanvasRenderingContext2D,
    spec: LyricOutroSpec,
    posMs: number,
    font: EffectFont,
    color: string,
    cssWidth: number,
    cssHeight: number,
    dpr: number,
    reducedMotion: boolean,
  ): void {
    if (typeof document === "undefined") return;
    const signature = `${spec.text}:${font.fontSize}:${font.fontFamily}:${font.fontWeight}:${cssWidth}:${cssHeight}`;
    if (this.signature !== signature || !this.pool || !this.row) {
      this.signature = signature;
      ctx.save();
      ctx.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
      const textWidth = ctx.measureText(spec.text).width;
      ctx.restore();
      const x = textWidth <= cssWidth - 24 ? (cssWidth - textWidth) / 2 : 12;
      const baselineY = Math.round(cssHeight / 2 + font.fontSize * 0.35);
      this.row = { text: spec.text, x, baselineY, width: textWidth };
      if (!this.sampleCanvas) {
        this.sampleCanvas = document.createElement("canvas");
      }
      this.pool = sampleOutroParticlePool([this.row], font, this.sampleCanvas);
    }

    if (!this.scratchCanvas) {
      this.scratchCanvas = document.createElement("canvas");
    }
    const targetW = Math.max(1, Math.round(cssWidth * dpr));
    const targetH = Math.max(1, Math.round(cssHeight * dpr));
    if (this.scratchCanvas.width !== targetW || this.scratchCanvas.height !== targetH) {
      this.scratchCanvas.width = targetW;
      this.scratchCanvas.height = targetH;
    }

    drawOutroDisintegration(
      ctx,
      this.scratchCanvas,
      this.pool,
      [this.row],
      font,
      color,
      Math.max(0, posMs - spec.startTimeMs),
      Math.max(1, spec.endTimeMs - spec.startTimeMs),
      0,
      dpr,
      { reducedMotion },
    );
  }
}
