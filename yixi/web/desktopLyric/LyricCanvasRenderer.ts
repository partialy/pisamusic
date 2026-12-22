import type {
  DesktopLyricClockSync,
  DesktopLyricPayload,
  DesktopLyricSettingV2,
} from "../../src/types/desktopLyric";
import {
  getDefaultDesktopLyricSetting,
  normalizeDesktopLyricSetting,
} from "../../src/desktopLyric/desktopLyricDefaults";
import {
  createPlaybackClock,
  type PlaybackClock,
} from "./playbackClock";
import {
  buildLineLayout,
  findLineIndex,
  type LineLayout,
  type TextMeasure,
  type TimedGlyphRun,
} from "./lyricLayout";
import {
  computeCameraTargetX,
  DesktopCameraSpring,
  DesktopLineTransitionSpring,
  wordScale,
} from "./lyricAnimation";
import { computeStaticIdleWakeDelayMs, FrameRateLimiter } from "./frameScheduler";
import { DesktopOutroCanvasHelper } from "../../src/lyricStyles/lyricOutroEffect";
import {
  buildDesktopLyricInterludes,
  drawDesktopInterludeDots,
  findActiveDesktopInterlude,
  type DesktopLyricInterlude,
} from "./interludeDots";
import {
  computeAlignedLineProgress,
  computeDualLineVerticalMetrics,
  drawDesktopSecondaryLine,
  getSecondaryColorLuminance,
  getSecondaryText,
  resolveEffectiveSecondaryMode,
} from "./secondaryLyric";

export interface LyricRenderRuntime {
  now(): number;
  requestFrame(callback: FrameRequestCallback): number;
  cancelFrame(id: number): void;
  scheduleTimeout?: (callback: () => void, ms: number) => ReturnType<typeof setTimeout>;
  clearTimeout?: (id: ReturnType<typeof setTimeout>) => void;
}

export function getRelativeLuminance(color: string): number {
  return getSecondaryColorLuminance(color);
}

export class LyricCanvasRenderer {
  private canvas: HTMLCanvasElement;
  private ctx: CanvasRenderingContext2D | null;
  private liveRegion: HTMLElement;
  private runtime: LyricRenderRuntime;
  private clock: PlaybackClock;
  private setting: DesktopLyricSettingV2;
  private lyric: DesktopLyricPayload;

  private cachedLayouts = new Map<number, LineLayout>();
  private interludes: DesktopLyricInterlude[] = [];
  private outroHelper = new DesktopOutroCanvasHelper();
  private scratchCanvas: HTMLCanvasElement | null = null;
  private transitionSpring = new DesktopLineTransitionSpring();
  private cameraSpring = new DesktopCameraSpring();
  private cssWidth = 800;
  private cssHeight = 120;
  private dpr = 1;

  private currentLineIndex = -1;
  private previousLineIndex = -1;
  private cameraX = 0;
  private lastFrameTime = 0;
  private rafId: number | null = null;
  private renderRafId: number | null = null;
  private wakeTimerId: ReturnType<typeof setTimeout> | null = null;
  private playbackRate=1;
  private frameLimiter = new FrameRateLimiter();
  private isPlaying = false;
  private disposed = false;

  constructor(
    canvas: HTMLCanvasElement,
    liveRegion: HTMLElement,
    runtime?: LyricRenderRuntime,
  ) {
    this.canvas = canvas;
    this.liveRegion = liveRegion;
    this.runtime = runtime ?? {
      now: () => (typeof performance !== "undefined" ? performance.now() : Date.now()),
      requestFrame: (cb) =>
        typeof requestAnimationFrame !== "undefined"
          ? requestAnimationFrame(cb)
          : (setTimeout(() => cb(Date.now()), 16) as unknown as number),
      cancelFrame: (id) =>
        typeof cancelAnimationFrame !== "undefined"
          ? cancelAnimationFrame(id)
          : clearTimeout(id),
    };

    this.ctx = canvas.getContext ? canvas.getContext("2d") : null;
    this.clock = createPlaybackClock();
    this.setting = getDefaultDesktopLyricSetting();
    this.lyric = { kind: "line", lines: [] };
  }

  setLyric(payload: DesktopLyricPayload): void {
    this.lyric = payload ?? { kind: "line", lines: [] };
    this.interludes = buildDesktopLyricInterludes(this.lyric);
    this.cachedLayouts.clear();
    this.outroHelper.reset();
    this.currentLineIndex = -1;
    this.previousLineIndex = -1;
    this.transitionSpring.snap();
    this.cameraSpring.snap(0);
    this.cameraX = 0;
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
      this.outroHelper.reset();
    }

    this.frameLimiter.setTargetFps(this.setting.fps);
    this.frameLimiter.reset();
    this.ensureActiveRender();
  }

  syncClock(clock: DesktopLyricClockSync): void {
    this.clock.sync(clock, this.runtime.now());
    this.playbackRate=typeof clock.playbackRate==="number"&&Number.isFinite(clock.playbackRate)?Math.max(.5,Math.min(1.5,clock.playbackRate)):1;
    const wasPlaying = this.isPlaying;
    this.isPlaying = Boolean(clock.isPlaying);

    if (this.isPlaying && !wasPlaying) {
      this.startLoop();
    } else if (!this.isPlaying && wasPlaying) {
      this.stopLoop();
      if (clock.discontinuity) {
        this.requestRender();
      }
    } else if (!this.isPlaying && clock.discontinuity) {
      this.requestRender();
    } else if (this.isPlaying && (clock.discontinuity || (this.rafId === null && this.wakeTimerId === null))) {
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
    this.outroHelper.reset();
    this.frameLimiter.reset();
    this.ensureActiveRender();
  }

  dispose(): void {
    this.disposed = true;
    this.stopLoop();
    if (this.renderRafId !== null) {
      this.runtime.cancelFrame(this.renderRafId);
      this.renderRafId = null;
    }
    this.cachedLayouts.clear();
    this.outroHelper.dispose();
    if (this.scratchCanvas) {
      this.scratchCanvas.width = 0;
      this.scratchCanvas.height = 0;
      this.scratchCanvas = null;
    }
  }

  private ensureScratchCanvas(): HTMLCanvasElement | null {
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

  private clearWakeTimer(): void {
    if (this.wakeTimerId === null) return;
    if (this.runtime.clearTimeout) {
      this.runtime.clearTimeout(this.wakeTimerId);
    } else {
      clearTimeout(this.wakeTimerId);
    }
    this.wakeTimerId = null;
  }

  private scheduleWake(delayMs: number): void {
    this.clearWakeTimer();
    const trigger = () => {
      this.wakeTimerId = null;
      if (!this.disposed && this.isPlaying) {
        this.startLoop();
      }
    };
    this.wakeTimerId = this.runtime.scheduleTimeout
      ? this.runtime.scheduleTimeout(trigger, delayMs)
      : setTimeout(trigger, delayMs);
  }

  private startLoop(): void {
    if (this.disposed) return;
    this.clearWakeTimer();
    this.frameLimiter.reset();
    if (this.renderRafId !== null) {
      this.runtime.cancelFrame(this.renderRafId);
      this.renderRafId = null;
    }
    if (this.rafId !== null) return;
    this.lastFrameTime = this.runtime.now();
    this.rafId = this.runtime.requestFrame((now) => this.tick(now));
  }

  private stopLoop(): void {
    this.clearWakeTimer();
    if (this.rafId !== null) {
      this.runtime.cancelFrame(this.rafId);
      this.rafId = null;
    }
  }

  private requestRender(): void {
    if (this.isPlaying || this.renderRafId !== null || this.disposed) return;
    this.renderRafId = this.runtime.requestFrame((now) => {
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
      this.scheduleWake(wakeDelayMs/this.playbackRate);
      return;
    }
    this.rafId = this.runtime.requestFrame((now) => this.tick(now));
  }

  private getLineLayout(index: number): LineLayout {
    let layout = this.cachedLayouts.get(index);
    if (layout) return layout;

    const line = this.lyric.lines[index];
    const measure: TextMeasure = {
      measure: (text: string) => {
        if (!this.ctx) return text.length * (this.setting.fontSize * 0.6);
        this.ctx.font = `${this.setting.fontWeight} ${this.setting.fontSize}px "${this.setting.fontFamily}", sans-serif`;
        return this.ctx.measureText(text).width;
      },
    };

    layout = buildLineLayout(line, measure);
    this.cachedLayouts.set(index, layout);
    return layout;
  }

  private updateLiveRegion(text: string): void {
    if (this.liveRegion && this.liveRegion.textContent !== text) {
      this.liveRegion.textContent = text;
    }
  }

  private draw(frameNow: number): number | null {
    if (!this.ctx || this.disposed) return 0;

    const dt = this.lastFrameTime > 0 ? Math.max(0, frameNow - this.lastFrameTime) : 16;
    const dtSec = dt / 1000;
    this.lastFrameTime = frameNow;

    this.ctx.clearRect(0, 0, this.cssWidth, this.cssHeight);

    const lines = this.lyric.lines;
    if (!lines || lines.length === 0) {
      this.drawEmpty("暂无歌词");
      this.updateLiveRegion("暂无歌词");
      return 0;
    }

    const currentPosMs = this.clock.now(frameNow);
    const activeOutro =
      this.lyric.outro && currentPosMs >= this.lyric.outro.startTimeMs
        ? this.lyric.outro
        : null;
    if (activeOutro) {
      this.updateLiveRegion(activeOutro.text);
      this.outroHelper.draw(
        this.ctx,
        activeOutro,
        currentPosMs,
        {
          fontSize: this.setting.fontSize,
          fontFamily: this.setting.fontFamily,
          fontWeight: this.setting.fontWeight,
          shadowEnabled: true,
          autoOutline: this.setting.autoOutline,
        },
        this.setting.highlightColor,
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
        currentPosMs,
        activeStartMs: activeOutro.startTimeMs,
        activeEndMs: activeOutro.endTimeMs,
        nextLineStartMs: null,
      });
    }

    const activeInterlude = findActiveDesktopInterlude(this.interludes, currentPosMs);
    const targetIndex = activeInterlude
      ? activeInterlude.nextLineIndex
      : findLineIndex(lines, currentPosMs, this.currentLineIndex);

    if (targetIndex !== this.currentLineIndex) {
      if (this.currentLineIndex >= 0 && this.setting.animationEnabled) {
        this.previousLineIndex = this.currentLineIndex;
        this.transitionSpring.start(true);
      } else {
        this.previousLineIndex = -1;
        this.transitionSpring.snap();
      }
      this.currentLineIndex = targetIndex;
      const targetText = lines[targetIndex]?.text || "";
      this.updateLiveRegion(targetText);
    }

    if (this.setting.animationEnabled && this.transitionSpring.isActive()) {
      this.transitionSpring.update(dtSec);
    }
    if (!this.transitionSpring.isActive()) {
      this.previousLineIndex = -1;
    }

    const inLineTransition = this.previousLineIndex >= 0 && this.transitionSpring.isActive();
    const transition = this.transitionSpring.getState();
    const currentLayout = this.getLineLayout(this.currentLineIndex);

    const activeCenterX = activeInterlude ? 0 : this.computeActiveCenterX(currentLayout, currentPosMs);
    const targetCameraX = computeCameraTargetX(
      currentLayout.totalWidth,
      this.cssWidth,
      activeCenterX,
    );

    if (this.setting.animationEnabled) {
      this.cameraSpring.setTarget(targetCameraX);
      this.cameraSpring.update(dtSec);
      this.cameraX = this.cameraSpring.getX();
    } else {
      this.cameraSpring.snap(targetCameraX);
      this.cameraX = targetCameraX;
    }
    const cameraSettled = this.cameraSpring.isSettled() || Math.abs(targetCameraX - this.cameraX) < 0.25;
    if (cameraSettled) {
      this.cameraSpring.snap(targetCameraX);
      this.cameraX = targetCameraX;
    }

    const secondaryMode = resolveEffectiveSecondaryMode(lines, this.setting.secondaryLyricMode);
    const currentSecondaryText = getSecondaryText(lines, this.currentLineIndex, secondaryMode);
    const oldSecondaryText = inLineTransition
      ? getSecondaryText(lines, this.previousLineIndex, secondaryMode)
      : "";
    const hasSecondary = Boolean(currentSecondaryText || oldSecondaryText);
    const metrics = computeDualLineVerticalMetrics(
      this.cssHeight,
      this.setting.fontSize,
      hasSecondary,
    );

    if (inLineTransition) {
      const oldLayout = this.getLineLayout(this.previousLineIndex);
      this.drawSingleLine(
        oldLayout,
        Infinity,
        metrics.mainBaselineY + transition.oldLine.y,
        transition.oldLine.alpha,
        transition.oldLine.scale,
      );
      if (oldSecondaryText) {
        drawDesktopSecondaryLine(this.ctx, {
          text: oldSecondaryText,
          progress: 1,
          baselineY: metrics.subBaselineY + transition.oldLine.y,
          subSize: metrics.subSize,
          cssWidth: this.cssWidth,
          fontFamily: this.setting.fontFamily,
          fontWeight: this.setting.fontWeight,
          autoOutline: this.setting.autoOutline,
          baseColor: this.setting.textColor,
          highlightColor: this.setting.highlightColor,
          alpha: transition.oldLine.alpha,
          scale: transition.oldLine.scale,
          scratchCanvas: this.ensureScratchCanvas(),
          dpr: this.dpr,
        });
      }
    }

    const newLineAlpha = inLineTransition
      ? transition.newLine.alpha
      : 1;
    const newLineY = inLineTransition
      ? metrics.mainBaselineY + transition.newLine.y
      : metrics.mainBaselineY;
    const newLineScale = inLineTransition
      ? transition.newLine.scale
      : 1;

    this.drawSingleLine(
      currentLayout,
      currentPosMs,
      newLineY,
      newLineAlpha,
      newLineScale,
    );

    if (activeInterlude) {
      drawDesktopInterludeDots(this.ctx, {
        interlude: activeInterlude,
        posMs: currentPosMs,
        anchorLeftX: this.cameraX,
        mainBaselineY: newLineY,
        fontSize: this.setting.fontSize,
        cssWidth: this.cssWidth,
        autoOutline: this.setting.autoOutline,
        reducedMotion: !this.setting.animationEnabled,
      });
    }

    if (currentSecondaryText) {
      const subY = inLineTransition
        ? metrics.subBaselineY + transition.newLine.y
        : metrics.subBaselineY;
      const isWordMode = this.lyric.kind === "word" && currentLayout.runs.length > 1;
      const currentProgress = computeAlignedLineProgress(
        currentLayout.runs,
        currentLayout.startTimeMs,
        currentLayout.endTimeMs,
        currentLayout.totalWidth,
        currentPosMs,
        isWordMode,
      );
      drawDesktopSecondaryLine(this.ctx, {
        text: currentSecondaryText,
        progress: currentProgress,
        baselineY: subY,
        subSize: metrics.subSize,
        cssWidth: this.cssWidth,
        fontFamily: this.setting.fontFamily,
        fontWeight: this.setting.fontWeight,
        autoOutline: this.setting.autoOutline,
        baseColor: this.setting.textColor,
        highlightColor: this.setting.highlightColor,
        alpha: newLineAlpha,
        scale: newLineScale,
        scratchCanvas: this.ensureScratchCanvas(),
        dpr: this.dpr,
      });
    }

    const currentLine = lines[this.currentLineIndex];
    const activeStartMs = currentLayout.runs[0]?.startTimeMs ?? currentLine.startTimeMs;
    const activeEndMs =
      currentLayout.runs[currentLayout.runs.length - 1]?.endTimeMs ?? currentLine.endTimeMs;
    const nextLineStartMs =
      this.currentLineIndex + 1 < lines.length
        ? lines[this.currentLineIndex + 1].startTimeMs
        : null;

    return computeStaticIdleWakeDelayMs({
      isPlaying: this.isPlaying,
      hasLines: true,
      inLineTransition,
      cameraSettled,
      hasActiveInterlude: Boolean(activeInterlude),
      currentPosMs,
      activeStartMs,
      activeEndMs,
      nextLineStartMs,
    });
  }

  private computeActiveCenterX(layout: LineLayout, posMs: number): number {
    if (!layout.runs || layout.runs.length === 0) return layout.totalWidth / 2;

    for (const run of layout.runs) {
      if (posMs >= run.startTimeMs && posMs <= run.endTimeMs) {
        const progress =
          (posMs - run.startTimeMs) / Math.max(1, run.endTimeMs - run.startTimeMs);
        return run.x + run.width * Math.max(0, Math.min(1, progress));
      }
    }

    if (posMs > layout.endTimeMs) {
      return layout.totalWidth;
    }
    return 0;
  }

  private drawSingleLine(
    layout: LineLayout,
    posMs: number,
    baselineY: number,
    alpha: number,
    scale: number,
  ): void {
    if (!this.ctx || alpha <= 0.01) return;

    this.ctx.save();
    this.ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
    this.ctx.font = `${this.setting.fontWeight} ${this.setting.fontSize}px "${this.setting.fontFamily}", sans-serif`;
    this.ctx.textBaseline = "alphabetic";

    this.ctx.translate(this.cameraX, 0);

    if (scale !== 1) {
      const centerX = layout.totalWidth / 2;
      this.ctx.translate(centerX, baselineY);
      this.ctx.scale(scale, scale);
      this.ctx.translate(-centerX, -baselineY);
    }

    const isWordMode = this.lyric.kind === "word" && layout.runs.length > 1;

    for (const run of layout.runs) {
      this.drawRun(run, posMs, baselineY, isWordMode);
    }

    this.ctx.restore();
  }

  private drawRun(
    run: TimedGlyphRun,
    posMs: number,
    baselineY: number,
    isWordMode: boolean,
  ): void {
    if (!this.ctx) return;

    let progress = 0;
    if (posMs >= run.endTimeMs) {
      progress = 1;
    } else if (posMs <= run.startTimeMs) {
      progress = 0;
    } else {
      progress =
        (posMs - run.startTimeMs) / Math.max(1, run.endTimeMs - run.startTimeMs);
    }

    const runScale =
      isWordMode && this.setting.wordScaleEnabled && progress > 0 && progress < 1
        ? wordScale(progress, true)
        : 1;

    this.ctx.save();
    if (runScale !== 1) {
      const runCenterX = run.x + run.width / 2;
      this.ctx.translate(runCenterX, baselineY);
      this.ctx.scale(runScale, runScale);
      this.ctx.translate(-runCenterX, -baselineY);
    }

    if (this.setting.autoOutline) {
      const lum = getRelativeLuminance(this.setting.textColor);
      this.ctx.strokeStyle = lum > 0.5 ? "rgba(0, 0, 0, 0.62)" : "rgba(255, 255, 255, 0.52)";
      this.ctx.lineWidth = Math.max(1.5, Math.min(3, this.setting.fontSize * 0.05));
      this.ctx.lineJoin = "round";
      this.ctx.miterLimit = 2;
      this.ctx.strokeText(run.text, run.x, baselineY);
    } else {
      this.ctx.shadowColor = "rgba(0, 0, 0, 0.35)";
      this.ctx.shadowBlur = 4;
      this.ctx.shadowOffsetX = 0;
      this.ctx.shadowOffsetY = 2;
    }

    this.ctx.fillStyle = this.setting.textColor;
    this.ctx.fillText(run.text, run.x, baselineY);

    if (progress > 0) {
      this.ctx.save();
      this.ctx.beginPath();
      const clipWidth = run.width * Math.min(1, Math.max(0, progress));
      this.ctx.rect(
        run.x - 2,
        baselineY - this.setting.fontSize * 1.5,
        clipWidth + 2,
        this.setting.fontSize * 2.5,
      );
      this.ctx.clip();

      if (this.setting.autoOutline) {
        const lum = getRelativeLuminance(this.setting.highlightColor);
        this.ctx.strokeStyle = lum > 0.5 ? "rgba(0, 0, 0, 0.62)" : "rgba(255, 255, 255, 0.52)";
        this.ctx.lineWidth = Math.max(1.5, Math.min(3, this.setting.fontSize * 0.05));
        this.ctx.lineJoin = "round";
        this.ctx.miterLimit = 2;
        this.ctx.strokeText(run.text, run.x, baselineY);
      }

      this.ctx.fillStyle = this.setting.highlightColor;
      this.ctx.fillText(run.text, run.x, baselineY);
      this.ctx.restore();
    }

    this.ctx.restore();
  }

  private drawEmpty(text: string): void {
    if (!this.ctx) return;
    this.ctx.save();
    this.ctx.font = `${this.setting.fontWeight} ${this.setting.fontSize}px "${this.setting.fontFamily}", sans-serif`;
    this.ctx.textBaseline = "middle";
    this.ctx.textAlign = "center";
    this.ctx.fillStyle = this.setting.textColor;
    this.ctx.fillText(text, this.cssWidth / 2, this.cssHeight / 2);
    this.ctx.restore();
  }
}
