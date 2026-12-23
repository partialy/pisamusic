import type {
  DesktopLyricClockSync,
  DesktopLyricLine,
  DesktopLyricPayload,
  DesktopLyricSettingV2,
} from "../../../src/types/desktopLyric";
import {
  getDefaultDesktopLyricSetting,
  normalizeDesktopLyricSetting,
} from "../../../src/desktopLyric/desktopLyricDefaults";
import {
  computeCameraTargetX,
  DesktopCameraSpring,
  DesktopLineTransitionSpring,
} from "../lyricAnimation";
import { findLineIndex } from "../lyricLayout";
import { createPlaybackClock, type PlaybackClock } from "../playbackClock";
import { computeStaticIdleWakeDelayMs, FrameRateLimiter } from "../frameScheduler";
import { DesktopOutroCanvasHelper } from "../../../src/lyricStyles/lyricOutroEffect";
import type { PlayerEffectStyleId } from "../../../src/lyricStyles/playerLyricConfig";
import {
  drawSecondaryLyricEffect,
  type SecondaryLyricLayout,
} from "../../../src/lyricStyles/secondaryLyricEffects";
import {
  buildDesktopLyricInterludes,
  drawDesktopInterludeDots,
  findActiveDesktopInterlude,
  type DesktopLyricInterlude,
} from "../interludeDots";
import {
  buildDesktopSecondaryLayout,
  computeAlignedLineProgress,
  computeDualLineVerticalMetrics,
  drawDesktopSecondaryLine,
  getSecondaryText,
  resolveEffectiveSecondaryMode,
  type SecondaryLineStyle,
} from "../secondaryLyric";
import type { IDesktopLyricRenderer } from "./types";

export interface AlignedGlyphRun {
  text: string;
  x: number;
  width: number;
  centerX: number;
  startTimeMs: number;
  endTimeMs: number;
}

export interface AlignedLineLayout {
  text: string;
  totalWidth: number;
  runs: AlignedGlyphRun[];
  chars: AlignedGlyphRun[];
  startTimeMs: number;
  endTimeMs: number;
}

export function getRelativeLuminance(color: string): number {
  if (!color || typeof color !== "string") return 1;
  let r = 255;
  let g = 255;
  let b = 255;

  const hexMatch = color.trim().match(/^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})/i);
  if (hexMatch) {
    r = parseInt(hexMatch[1], 16);
    g = parseInt(hexMatch[2], 16);
    b = parseInt(hexMatch[3], 16);
  } else {
    const shortHex = color.trim().match(/^#([0-9a-f])([0-9a-f])([0-9a-f])/i);
    if (shortHex) {
      r = parseInt(shortHex[1] + shortHex[1], 16);
      g = parseInt(shortHex[2] + shortHex[2], 16);
      b = parseInt(shortHex[3] + shortHex[3], 16);
    } else {
      const rgbMatch = color.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/i);
      if (rgbMatch) {
        r = parseInt(rgbMatch[1], 10);
        g = parseInt(rgbMatch[2], 10);
        b = parseInt(rgbMatch[3], 10);
      }
    }
  }

  return (0.299 * r + 0.587 * g + 0.114 * b) / 255;
}

export function buildFontString(setting: DesktopLyricSettingV2): string {
  return `${setting.fontWeight} ${setting.fontSize}px "${setting.fontFamily}", sans-serif`;
}

export function easeOutCubic(x: number): number {
  const t = Math.max(0, Math.min(1, x));
  return 1 - Math.pow(1 - t, 3);
}

export function easeInCubic(x: number): number {
  const t = Math.max(0, Math.min(1, x));
  return t * t * t;
}

export function getRunProgress(
  run: Pick<AlignedGlyphRun, "startTimeMs" | "endTimeMs">,
  posMs: number,
): number {
  if (posMs <= run.startTimeMs) return 0;
  if (posMs >= run.endTimeMs) return 1;
  return (posMs - run.startTimeMs) / Math.max(1, run.endTimeMs - run.startTimeMs);
}

export function strokeOutlineIfEnabled(
  ctx: CanvasRenderingContext2D,
  setting: DesktopLyricSettingV2,
  referenceColor: string,
  text: string,
  x: number,
  y: number,
): void {
  if (!setting.autoOutline) return;
  const lum = getRelativeLuminance(referenceColor);
  ctx.strokeStyle = lum > 0.5 ? "rgba(0, 0, 0, 0.62)" : "rgba(255, 255, 255, 0.52)";
  ctx.lineWidth = Math.max(1.5, Math.min(3, setting.fontSize * 0.05));
  ctx.lineJoin = "round";
  ctx.miterLimit = 2;
  ctx.strokeText(text, x, y);
}

export function applyDefaultShadow(
  ctx: CanvasRenderingContext2D,
  setting: DesktopLyricSettingV2,
): void {
  if (setting.autoOutline) return;
  ctx.shadowColor = "rgba(0, 0, 0, 0.36)";
  ctx.shadowBlur = 4;
  ctx.shadowOffsetX = 0;
  ctx.shadowOffsetY = 2;
}

export function splitGraphemes(text: string): string[] {
  return Array.from(text);
}

export function buildAlignedLineLayout(
  ctx: CanvasRenderingContext2D | null,
  line: DesktopLyricLine | null | undefined,
  setting: DesktopLyricSettingV2,
): AlignedLineLayout {
  if (!line) {
    return { text: "", totalWidth: 0, runs: [], chars: [], startTimeMs: 0, endTimeMs: 0 };
  }

  const measure = (text: string): number => {
    if (!ctx) return text.length * (setting.fontSize * 0.6);
    ctx.font = buildFontString(setting);
    return ctx.measureText(text).width;
  };

  const fullText =
    line.text ||
    (Array.isArray(line.words) ? line.words.map((w) => String(w.text ?? "")).join("") : "");
  const totalWidth = measure(fullText);
  const startTimeMs = line.startTimeMs;
  const endTimeMs = Math.max(startTimeMs + 1, line.endTimeMs);

  // 构建逐字 run（有逐字时间信息用逐字，否则按整行拆字均匀兜底）
  const rawWords = Array.isArray(line.words) ? line.words.filter((w) => w.text) : [];
  const runs: AlignedGlyphRun[] = [];
  if (rawWords.length > 0) {
    const rawWidths = rawWords.map((w) => measure(String(w.text)));
    const rawSum = rawWidths.reduce((acc, w) => acc + w, 0) || 1;
    const scale = totalWidth > 0 ? totalWidth / rawSum : 1;
    let x = 0;
    rawWords.forEach((w, idx) => {
      const width = rawWidths[idx] * scale;
      runs.push({
        text: String(w.text),
        x,
        width,
        centerX: x + width / 2,
        startTimeMs: w.startTimeMs,
        endTimeMs: Math.max(w.startTimeMs + 1, w.endTimeMs),
      });
      x += width;
    });
  } else if (fullText) {
    runs.push({
      text: fullText,
      x: 0,
      width: totalWidth,
      centerX: totalWidth / 2,
      startTimeMs,
      endTimeMs,
    });
  }

  // 构建单字级列表，供打字机/弹跳/聚光灯在逐行模式和混合英文场景逐字处理
  const chars: AlignedGlyphRun[] = [];
  if (rawWords.length > 1) {
    for (const run of runs) {
      const glyphs = splitGraphemes(run.text);
      if (glyphs.length <= 1) {
        chars.push(run);
        continue;
      }
      const gWidths = glyphs.map((g) => measure(g));
      const gSum = gWidths.reduce((a, b) => a + b, 0) || 1;
      const dur = Math.max(1, run.endTimeMs - run.startTimeMs);
      let gx = run.x;
      glyphs.forEach((g, idx) => {
        const w = (gWidths[idx] / gSum) * run.width;
        const t0 = run.startTimeMs + (dur * idx) / glyphs.length;
        const t1 = run.startTimeMs + (dur * (idx + 1)) / glyphs.length;
        chars.push({
          text: g,
          x: gx,
          width: w,
          centerX: gx + w / 2,
          startTimeMs: t0,
          endTimeMs: Math.max(t0 + 1, t1),
        });
        gx += w;
      });
    }
  } else {
    const glyphs = splitGraphemes(fullText);
    const gWidths = glyphs.map((g) => measure(g));
    const gSum = gWidths.reduce((a, b) => a + b, 0) || 1;
    const scale = totalWidth > 0 ? totalWidth / gSum : 1;
    const dur = Math.max(1, endTimeMs - startTimeMs);
    let gx = 0;
    glyphs.forEach((g, idx) => {
      const w = gWidths[idx] * scale;
      const t0 = startTimeMs + (dur * idx) / Math.max(1, glyphs.length);
      const t1 = startTimeMs + (dur * (idx + 1)) / Math.max(1, glyphs.length);
      chars.push({
        text: g,
        x: gx,
        width: w,
        centerX: gx + w / 2,
        startTimeMs: t0,
        endTimeMs: Math.max(t0 + 1, t1),
      });
      gx += w;
    });
  }

  return { text: fullText, totalWidth, runs, chars, startTimeMs, endTimeMs };
}

export abstract class DesktopLyricCanvasBase implements IDesktopLyricRenderer {
  protected canvas: HTMLCanvasElement;
  protected ctx: CanvasRenderingContext2D | null;
  protected liveRegion: HTMLElement;
  protected clock: PlaybackClock;
  protected setting: DesktopLyricSettingV2;
  protected lyric: DesktopLyricPayload;

  protected cachedLayouts = new Map<number, AlignedLineLayout>();
  private secondaryLayoutCache = new Map<string, SecondaryLyricLayout>();
  private scratchCanvas: HTMLCanvasElement | null = null;
  protected interludes: DesktopLyricInterlude[] = [];
  private outroHelper = new DesktopOutroCanvasHelper();
  private transitionSpring = new DesktopLineTransitionSpring();
  private cameraSpring = new DesktopCameraSpring();
  protected cssWidth = 800;
  protected cssHeight = 120;
  protected dpr = 1;

  protected currentLineIndex = -1;
  private previousLineSnapshot: {
    lineIndex: number;
    posMs: number;
    elapsedInLine: number;
    lineDuration: number;
    cameraX: number;
    isWordMode: boolean;
    secondaryText: string;
    secondaryProgress: number;
  } | null = null;
  protected lineEnteredAtMs = 0;
  protected cameraX = 0;
  protected lastFrameTime = 0;
  protected rafId: number | null = null;
  protected renderRafId: number | null = null;
  private wakeTimerId: ReturnType<typeof setTimeout> | null = null;
  private frameLimiter = new FrameRateLimiter();
  protected isPlaying = false;
  private pendingSnap = false;
  protected disposed = false;

  constructor(canvas: HTMLCanvasElement, liveRegion: HTMLElement) {
    this.canvas = canvas;
    this.liveRegion = liveRegion;
    this.ctx = canvas.getContext ? canvas.getContext("2d") : null;
    this.clock = createPlaybackClock();
    this.setting = getDefaultDesktopLyricSetting();
    this.lyric = { kind: "line", lines: [] };
  }

  setLyric(payload: DesktopLyricPayload): void {
    this.lyric = payload ?? { kind: "line", lines: [] };
    this.interludes = buildDesktopLyricInterludes(this.lyric);
    this.cachedLayouts.clear();
    this.secondaryLayoutCache.clear();
    this.outroHelper.reset();
    this.currentLineIndex = -1;
    this.previousLineSnapshot = null;
    this.transitionSpring.snap();
    this.cameraSpring.snap(0);
    this.lineEnteredAtMs = 0;
    this.cameraX = 0;
    this.pendingSnap = true;
    this.onLyricChanged();
    this.frameLimiter.reset();
    this.ensureActiveRender();
  }

  setSetting(setting: DesktopLyricSettingV2): void {
    const prev = this.setting;
    this.setting = normalizeDesktopLyricSetting(setting);
    if (
      prev.fontSize !== this.setting.fontSize ||
      prev.fontFamily !== this.setting.fontFamily ||
      prev.fontWeight !== this.setting.fontWeight
    ) {
      this.cachedLayouts.clear();
      this.secondaryLayoutCache.clear();
      this.outroHelper.reset();
    }
    this.onSettingChanged(prev, this.setting);
    this.frameLimiter.setTargetFps(this.setting.fps);
    this.frameLimiter.reset();
    this.ensureActiveRender();
  }

  syncClock(clock: DesktopLyricClockSync): void {
    const now = typeof performance !== "undefined" ? performance.now() : Date.now();
    const hardSync = this.clock.sync(clock, now);
    if (hardSync) {
      this.pendingSnap = true;
    }
    const wasPlaying = this.isPlaying;
    this.isPlaying = Boolean(clock.isPlaying);

    if (this.isPlaying && !wasPlaying) {
      this.startLoop();
    } else if (!this.isPlaying && wasPlaying) {
      this.stopLoop();
      this.requestRender();
    } else if (!this.isPlaying && clock.discontinuity) {
      this.requestRender();
    } else if (
      this.isPlaying &&
      (clock.discontinuity || (this.rafId === null && this.wakeTimerId === null))
    ) {
      this.frameLimiter.reset();
      this.startLoop();
    }
  }

  resize(cssWidth: number, cssHeight: number, devicePixelRatio: number): void {
    this.cssWidth = Math.max(10, Math.round(cssWidth));
    this.cssHeight = Math.max(10, Math.round(cssHeight));
    this.dpr = Math.min(2, Math.max(1, devicePixelRatio || 1));

    this.canvas.width = Math.round(this.cssWidth * this.dpr);
    this.canvas.height = Math.round(this.cssHeight * this.dpr);
    this.canvas.style.width = `${this.cssWidth}px`;
    this.canvas.style.height = `${this.cssHeight}px`;

    if (this.ctx) {
      this.ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    }

    this.cachedLayouts.clear();
    this.secondaryLayoutCache.clear();
    this.outroHelper.reset();
    this.onResized();
    this.frameLimiter.reset();
    this.ensureActiveRender();
  }

  dispose(): void {
    this.disposed = true;
    this.stopLoop();
    if (this.renderRafId !== null) {
      cancelAnimationFrame(this.renderRafId);
      this.renderRafId = null;
    }
    this.cachedLayouts.clear();
    this.secondaryLayoutCache.clear();
    this.outroHelper.dispose();
    if (this.scratchCanvas) {
      this.scratchCanvas.width = 0;
      this.scratchCanvas.height = 0;
      this.scratchCanvas = null;
    }
    this.onDisposed();
  }

  protected ensureScratchCanvas(): HTMLCanvasElement | null {
    if (typeof document === "undefined") return null;
    if (!this.scratchCanvas) {
      this.scratchCanvas = document.createElement("canvas");
    }
    const w = Math.max(1, Math.round(this.cssWidth * this.dpr));
    const h = Math.max(1, Math.round(this.cssHeight * this.dpr));
    if (this.scratchCanvas.width !== w || this.scratchCanvas.height !== h) {
      this.scratchCanvas.width = w;
      this.scratchCanvas.height = h;
    }
    return this.scratchCanvas;
  }

  protected supportsLineTransition(): boolean {
    return true;
  }

  protected getSecondaryEffectStyleId(): PlayerEffectStyleId | null {
    return null;
  }

  protected hasContinuousAnimation(_params: {
    posMs: number;
    elapsedInLine: number;
    lineDuration: number;
    layout: AlignedLineLayout;
    isWordMode: boolean;
  }): boolean {
    return false;
  }

  protected computeTargetCameraX(
    layout: AlignedLineLayout,
    posMs: number,
    _elapsedInLine: number,
    isWordMode: boolean,
    activeInterlude: boolean,
  ): number {
    const focusX = activeInterlude ? 0 : this.computeFocusX(layout, posMs, isWordMode);
    return computeCameraTargetX(layout.totalWidth, this.cssWidth, focusX);
  }

  protected onLyricChanged(): void {}
  protected onSettingChanged(
    _prev: DesktopLyricSettingV2,
    _next: DesktopLyricSettingV2,
  ): void {}
  protected onResized(): void {}
  protected onDisposed(): void {}

  protected abstract renderFrame(params: {
    ctx: CanvasRenderingContext2D;
    lineIndex: number;
    line: DesktopLyricLine;
    layout: AlignedLineLayout;
    posMs: number;
    elapsedInLine: number;
    lineDuration: number;
    baselineY: number;
    isWordMode: boolean;
    dt: number;
  }): void;

  protected getEmptyColor(): string {
    return this.setting.textColor;
  }

  protected getSecondaryStyle(): SecondaryLineStyle {
    return {
      baseColor: this.setting.textColor,
      highlightColor: this.setting.highlightColor,
    };
  }

  protected getSecondaryAlpha(_params: {
    elapsedInLine: number;
    lineDuration: number;
  }): number {
    return 1;
  }

  protected computeFocusX(
    layout: AlignedLineLayout,
    posMs: number,
    isWordMode: boolean,
  ): number {
    if (!isWordMode || layout.runs.length === 0) return layout.totalWidth / 2;
    for (const run of layout.runs) {
      if (posMs >= run.startTimeMs && posMs <= run.endTimeMs) {
        const p = getRunProgress(run, posMs);
        return run.x + run.width * p;
      }
    }
    return posMs > layout.endTimeMs ? layout.totalWidth : 0;
  }

  private clearWakeTimer(): void {
    if (this.wakeTimerId === null) return;
    clearTimeout(this.wakeTimerId);
    this.wakeTimerId = null;
  }

  private scheduleWake(delayMs: number): void {
    this.clearWakeTimer();
    this.wakeTimerId = setTimeout(() => {
      this.wakeTimerId = null;
      if (!this.disposed && this.isPlaying) {
        this.startLoop();
      }
    }, delayMs);
  }

  private ensureActiveRender(): void {
    if (this.disposed) return;
    if (this.isPlaying) {
      this.clearWakeTimer();
      if (this.rafId === null) {
        this.startLoop();
      }
      return;
    }
    this.requestRender();
  }

  private startLoop(): void {
    if (this.disposed) return;
    this.clearWakeTimer();
    this.frameLimiter.reset();
    if (this.renderRafId !== null) {
      cancelAnimationFrame(this.renderRafId);
      this.renderRafId = null;
    }
    if (this.rafId !== null) return;
    this.lastFrameTime = performance.now();
    this.rafId = requestAnimationFrame((now) => this.tick(now));
  }

  private stopLoop(): void {
    this.clearWakeTimer();
    if (this.rafId !== null) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
  }

  protected requestRender(): void {
    if (this.isPlaying || this.renderRafId !== null || this.disposed) return;
    this.renderRafId = requestAnimationFrame((now) => {
      this.renderRafId = null;
      if (!this.disposed && !this.isPlaying) {
        this.draw(now);
      }
    });
  }

  private tick(frameNow: number): void {
    if (this.disposed) return;
    let wakeDelayMs: number | null = null;
    if (this.frameLimiter.shouldDraw(frameNow)) {
      wakeDelayMs = this.draw(frameNow);
    }
    if (!this.isPlaying) {
      this.rafId = null;
      return;
    }
    if (wakeDelayMs === 0) {
      this.rafId = null;
      return;
    }
    if (wakeDelayMs !== null && wakeDelayMs > 0) {
      this.rafId = null;
      this.scheduleWake(wakeDelayMs / this.clock.getPlaybackRate());
      return;
    }
    this.rafId = requestAnimationFrame((now) => this.tick(now));
  }

  private getSecondaryLayout(
    lineIndex: number,
    text: string,
    subSize: number,
  ): SecondaryLyricLayout {
    const key = `${lineIndex}:${subSize}:${this.setting.fontFamily}:${this.setting.fontWeight}:${text}`;
    const cached = this.secondaryLayoutCache.get(key);
    if (cached) return cached;
    const layout = buildDesktopSecondaryLayout(
      this.ctx,
      text,
      subSize,
      this.setting.fontFamily,
      this.setting.fontWeight,
    );
    this.secondaryLayoutCache.set(key, layout);
    return layout;
  }

  private drawSecondaryUnified(params: {
    ctx: CanvasRenderingContext2D;
    lineIndex: number;
    line: DesktopLyricLine;
    text: string;
    progress: number;
    elapsedInLine: number;
    baselineY: number;
    subSize: number;
    isWordMode: boolean;
    alpha: number;
    scale: number;
    offsetY: number;
  }): void {
    const {
      ctx,
      lineIndex,
      text,
      progress,
      elapsedInLine,
      baselineY,
      subSize,
      isWordMode,
      alpha,
      scale,
      offsetY,
    } = params;
    if (!text || subSize <= 0 || alpha <= 0.01) return;

    const effectStyleId = this.getSecondaryEffectStyleId();
    const scratch = this.ensureScratchCanvas();
    if (effectStyleId && scratch) {
      const secondaryLayout = this.getSecondaryLayout(lineIndex, text, subSize);
      const subWidth = secondaryLayout.layout.totalWidth;
      const horizontalMargin = 16;
      const availableWidth = Math.max(10, this.cssWidth - horizontalMargin * 2);
      const drawX =
        subWidth <= availableWidth
          ? (this.cssWidth - subWidth) / 2
          : horizontalMargin - (subWidth - availableWidth) * Math.max(0, Math.min(1, progress));
      const drawY = baselineY + offsetY;

      ctx.save();
      ctx.globalAlpha *= Math.max(0, Math.min(1, alpha));
      if (scale !== 1) {
        const cx = this.cssWidth / 2;
        ctx.translate(cx, drawY);
        ctx.scale(scale, scale);
        ctx.translate(-cx, -drawY);
      }
      ctx.translate(drawX, drawY);
      drawSecondaryLyricEffect(effectStyleId, this.setting.styles, {
        ctx,
        scratchCanvas: scratch,
        secondaryLayout,
        font: {
          fontSize: subSize,
          fontFamily: this.setting.fontFamily,
          fontWeight: this.setting.fontWeight,
          shadowEnabled: true,
          autoOutline: this.setting.autoOutline,
        },
        progress,
        elapsedMs: elapsedInLine,
        wordMode: isWordMode,
        viewportWidth: this.cssWidth,
        padding: 0,
        ratio: this.dpr,
        offsetX: drawX,
        offsetY: drawY,
      });
      ctx.restore();
      return;
    }

    const secondaryStyle = this.getSecondaryStyle();
    drawDesktopSecondaryLine(ctx, {
      text,
      progress,
      baselineY: baselineY + offsetY,
      subSize,
      cssWidth: this.cssWidth,
      fontFamily: this.setting.fontFamily,
      fontWeight: this.setting.fontWeight,
      autoOutline: this.setting.autoOutline,
      baseColor: secondaryStyle.baseColor,
      highlightColor: secondaryStyle.highlightColor,
      highlightColors: secondaryStyle.highlightColors,
      alpha,
      scale,
      scratchCanvas: scratch,
      dpr: this.dpr,
    });
  }

  private getLineLayout(index: number): AlignedLineLayout {
    const cached = this.cachedLayouts.get(index);
    if (cached) return cached;
    const layout = buildAlignedLineLayout(this.ctx, this.lyric.lines[index], this.setting);
    this.cachedLayouts.set(index, layout);
    return layout;
  }

  private updateLiveRegion(text: string): void {
    if (this.liveRegion && this.liveRegion.textContent !== text) {
      this.liveRegion.textContent = text;
    }
  }

  protected drawUnlitPreviewLine(
    ctx: CanvasRenderingContext2D,
    layout: AlignedLineLayout,
    baselineY: number,
  ): void {
    if (!layout.text) return;
    const baseColor = this.getSecondaryStyle().baseColor;
    ctx.save();
    ctx.font = buildFontString(this.setting);
    ctx.textBaseline = "alphabetic";
    ctx.textAlign = "left";
    ctx.translate(this.cameraX, 0);
    strokeOutlineIfEnabled(ctx, this.setting, baseColor, layout.text, 0, baselineY);
    applyDefaultShadow(ctx, this.setting);
    ctx.fillStyle = baseColor;
    ctx.fillText(layout.text, 0, baselineY);
    ctx.restore();
  }

  private draw(frameNow: number): number | null {
    if (!this.ctx || this.disposed) return 0;
    const dt = this.lastFrameTime > 0 ? Math.max(0, frameNow - this.lastFrameTime) : 16;
    const dtSec = dt / 1000;
    this.lastFrameTime = frameNow;
    const snapNow = this.pendingSnap;
    this.pendingSnap = false;

    this.ctx.clearRect(0, 0, this.cssWidth, this.cssHeight);

    const lines = this.lyric.lines;
    if (!lines || lines.length === 0) {
      this.drawEmpty("暂无歌词");
      this.updateLiveRegion("暂无歌词");
      return 0;
    }

    const posMs = this.clock.now(frameNow);
    const activeOutro =
      this.lyric.outro && posMs >= this.lyric.outro.startTimeMs
        ? this.lyric.outro
        : null;
    if (activeOutro) {
      this.updateLiveRegion(activeOutro.text);
      const secondaryStyle = this.getSecondaryStyle();
      const outroColor = secondaryStyle.highlightColors?.[0] || secondaryStyle.highlightColor;
      this.outroHelper.draw(
        this.ctx,
        activeOutro,
        posMs,
        {
          fontSize: this.setting.fontSize,
          fontFamily: this.setting.fontFamily,
          fontWeight: this.setting.fontWeight,
          shadowEnabled: true,
          autoOutline: this.setting.autoOutline,
        },
        outroColor,
        this.cssWidth,
        this.cssHeight,
        this.dpr,
        !this.setting.animationEnabled,
      );
      return computeStaticIdleWakeDelayMs({
        isPlaying: this.isPlaying,
        hasLines: true,
        inLineTransition: false,
        cameraSettled: true,
        hasActiveOutro: true,
        currentPosMs: posMs,
        activeStartMs: activeOutro.startTimeMs,
        activeEndMs: activeOutro.endTimeMs,
        nextLineStartMs: null,
      });
    }

    const secondaryMode = resolveEffectiveSecondaryMode(lines, this.setting.secondaryLyricMode);
    const activeInterlude = findActiveDesktopInterlude(this.interludes, posMs);
    const targetIndex = activeInterlude
      ? activeInterlude.nextLineIndex
      : findLineIndex(lines, posMs, this.currentLineIndex);

    const lineChanged = targetIndex !== this.currentLineIndex;
    if (lineChanged) {
      const canTransition =
        !snapNow &&
        this.setting.animationEnabled &&
        this.supportsLineTransition() &&
        this.currentLineIndex >= 0;

      if (canTransition) {
        const oldLine = lines[this.currentLineIndex];
        const oldLayout = this.getLineLayout(this.currentLineIndex);
        const oldIsWord = this.lyric.kind === "word" && oldLayout.runs.length > 1;
        const oldNextStart =
          this.currentLineIndex + 1 < lines.length
            ? lines[this.currentLineIndex + 1].startTimeMs
            : oldLine.endTimeMs;
        const oldDur = Math.max(400, Math.max(oldLine.endTimeMs, oldNextStart) - oldLine.startTimeMs);
        const oldElapsed = Math.max(0, posMs - oldLine.startTimeMs);
        const oldSecText = getSecondaryText(lines, this.currentLineIndex, secondaryMode);
        this.previousLineSnapshot = {
          lineIndex: this.currentLineIndex,
          posMs,
          elapsedInLine: oldElapsed,
          lineDuration: oldDur,
          cameraX: this.cameraX,
          isWordMode: oldIsWord,
          secondaryText: oldSecText,
          secondaryProgress: 1,
        };
        this.transitionSpring.start(true);
      } else {
        this.previousLineSnapshot = null;
        this.transitionSpring.snap();
      }

      this.currentLineIndex = targetIndex;
      this.lineEnteredAtMs = frameNow;
      this.updateLiveRegion(lines[targetIndex]?.text || "");
    }

    if (this.transitionSpring.isActive()) {
      this.transitionSpring.update(dtSec);
    }
    const inLineTransition = Boolean(this.previousLineSnapshot && this.transitionSpring.isActive());
    if (!inLineTransition) {
      this.previousLineSnapshot = null;
    }
    const transitionState = this.transitionSpring.getState();

    const line = lines[this.currentLineIndex];
    const layout = this.getLineLayout(this.currentLineIndex);
    const isWordMode = this.lyric.kind === "word" && layout.runs.length > 1;
    const nextLineStart =
      this.currentLineIndex + 1 < lines.length
        ? lines[this.currentLineIndex + 1].startTimeMs
        : line.endTimeMs;
    const lineEndMs = Math.max(line.endTimeMs, nextLineStart);
    const lineDuration = Math.max(400, lineEndMs - line.startTimeMs);
    const elapsedInLine = Math.max(0, posMs - line.startTimeMs);

    const targetCameraX = this.computeTargetCameraX(
      layout,
      posMs,
      elapsedInLine,
      isWordMode,
      Boolean(activeInterlude),
    );
    if (lineChanged || snapNow || !this.setting.animationEnabled) {
      this.cameraSpring.snap(targetCameraX);
    } else {
      this.cameraSpring.setTarget(targetCameraX);
      this.cameraSpring.update(dtSec);
    }
    this.cameraX = this.cameraSpring.getX();
    const cameraSettled =
      this.cameraSpring.isSettled() || Math.abs(targetCameraX - this.cameraX) < 0.25;
    if (cameraSettled) {
      this.cameraSpring.snap(targetCameraX);
      this.cameraX = targetCameraX;
    }

    const secondaryText = getSecondaryText(lines, this.currentLineIndex, secondaryMode);
    const hasSecondary = Boolean(secondaryText || this.previousLineSnapshot?.secondaryText);
    const metrics = computeDualLineVerticalMetrics(
      this.cssHeight,
      this.setting.fontSize,
      hasSecondary,
    );

    // 1) 旧行物理弹簧退场
    if (inLineTransition && this.previousLineSnapshot && transitionState.oldLine.alpha > 0.01) {
      const oldSnap = this.previousLineSnapshot;
      const oldLine = lines[oldSnap.lineIndex];
      const oldLayout = this.getLineLayout(oldSnap.lineIndex);
      const savedCameraX = this.cameraX;
      this.cameraX = oldSnap.cameraX;

      this.ctx.save();
      this.ctx.globalAlpha *= transitionState.oldLine.alpha;
      const oldY = metrics.mainBaselineY + transitionState.oldLine.y;
      if (transitionState.oldLine.scale !== 1) {
        const cx = this.cssWidth / 2;
        this.ctx.translate(cx, oldY);
        this.ctx.scale(transitionState.oldLine.scale, transitionState.oldLine.scale);
        this.ctx.translate(-cx, -oldY);
      }
      this.renderFrame({
        ctx: this.ctx,
        lineIndex: oldSnap.lineIndex,
        line: oldLine,
        layout: oldLayout,
        posMs: oldSnap.posMs,
        elapsedInLine: oldSnap.elapsedInLine,
        lineDuration: oldSnap.lineDuration,
        baselineY: oldY,
        isWordMode: oldSnap.isWordMode,
        dt,
      });
      this.ctx.restore();
      this.cameraX = savedCameraX;

      if (oldSnap.secondaryText) {
        this.drawSecondaryUnified({
          ctx: this.ctx,
          lineIndex: oldSnap.lineIndex,
          line: oldLine,
          text: oldSnap.secondaryText,
          progress: oldSnap.secondaryProgress,
          elapsedInLine: oldSnap.elapsedInLine,
          baselineY: metrics.subBaselineY,
          subSize: metrics.subSize,
          isWordMode: oldSnap.isWordMode,
          alpha: transitionState.oldLine.alpha,
          scale: transitionState.oldLine.scale,
          offsetY: transitionState.oldLine.y,
        });
      }
    }

    // 2) 新行物理弹簧入场
    const newAlpha = inLineTransition ? transitionState.newLine.alpha : 1;
    const newOffsetY = inLineTransition ? transitionState.newLine.y : 0;
    const newScale = inLineTransition ? transitionState.newLine.scale : 1;
    const newBaselineY = metrics.mainBaselineY + newOffsetY;

    this.ctx.save();
    this.ctx.globalAlpha *= newAlpha;
    if (newScale !== 1) {
      const cx = this.cssWidth / 2;
      this.ctx.translate(cx, newBaselineY);
      this.ctx.scale(newScale, newScale);
      this.ctx.translate(-cx, -newBaselineY);
    }
    if (activeInterlude) {
      this.drawUnlitPreviewLine(this.ctx, layout, newBaselineY);
      drawDesktopInterludeDots(this.ctx, {
        interlude: activeInterlude,
        posMs,
        anchorLeftX: this.cameraX,
        mainBaselineY: newBaselineY,
        fontSize: this.setting.fontSize,
        cssWidth: this.cssWidth,
        autoOutline: this.setting.autoOutline,
        reducedMotion: !this.setting.animationEnabled,
      });
    } else {
      this.renderFrame({
        ctx: this.ctx,
        lineIndex: this.currentLineIndex,
        line,
        layout,
        posMs,
        elapsedInLine,
        lineDuration,
        baselineY: newBaselineY,
        isWordMode,
        dt,
      });
    }
    this.ctx.restore();

    if (secondaryText) {
      const progress = activeInterlude
        ? 0
        : computeAlignedLineProgress(
            layout.runs,
            layout.startTimeMs,
            layout.endTimeMs,
            layout.totalWidth,
            posMs,
            isWordMode,
          );
      const secAlpha =
        (activeInterlude ? 1 : this.getSecondaryAlpha({ elapsedInLine, lineDuration })) * newAlpha;
      this.drawSecondaryUnified({
        ctx: this.ctx,
        lineIndex: this.currentLineIndex,
        line,
        text: secondaryText,
        progress,
        elapsedInLine,
        baselineY: metrics.subBaselineY,
        subSize: metrics.subSize,
        isWordMode,
        alpha: secAlpha,
        scale: newScale,
        offsetY: newOffsetY,
      });
    }

    if (
      !activeInterlude &&
      this.isPlaying &&
      this.hasContinuousAnimation({ posMs, elapsedInLine, lineDuration, layout, isWordMode })
    ) {
      return null;
    }

    const activeStartMs = layout.runs[0]?.startTimeMs ?? line.startTimeMs;
    const activeEndMs =
      layout.runs[layout.runs.length - 1]?.endTimeMs ?? line.endTimeMs;
    const nextStartMs =
      this.currentLineIndex + 1 < lines.length
        ? lines[this.currentLineIndex + 1].startTimeMs
        : null;

    return computeStaticIdleWakeDelayMs({
      isPlaying: this.isPlaying,
      hasLines: true,
      inLineTransition,
      cameraSettled,
      hasActiveInterlude: Boolean(activeInterlude),
      currentPosMs: posMs,
      activeStartMs,
      activeEndMs,
      nextLineStartMs: nextStartMs,
    });
  }

  private drawEmpty(text: string): void {
    if (!this.ctx) return;
    const color = this.getEmptyColor();
    this.ctx.save();
    this.ctx.font = buildFontString(this.setting);
    this.ctx.textBaseline = "middle";
    this.ctx.textAlign = "center";
    strokeOutlineIfEnabled(
      this.ctx,
      this.setting,
      color,
      text,
      this.cssWidth / 2,
      this.cssHeight / 2,
    );
    applyDefaultShadow(this.ctx, this.setting);
    this.ctx.fillStyle = color;
    this.ctx.fillText(text, this.cssWidth / 2, this.cssHeight / 2);
    this.ctx.restore();
  }
}
