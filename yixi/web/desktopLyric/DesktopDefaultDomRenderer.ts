import type {
  DesktopLyricClockSync,
  DesktopLyricLine,
  DesktopLyricPayload,
  DesktopLyricSettingV2,
} from "../../src/types/desktopLyric";
import {
  getDefaultDesktopLyricSetting,
  normalizeDesktopLyricSetting,
} from "../../src/desktopLyric/desktopLyricDefaults";
import {
  createLineWordController,
  generateFadeGradient,
  resolveDefaultColorMode,
  type LineWordController,
} from "../../src/lyricStyles/amDefaultWordEngine";
import { DesktopOutroCanvasHelper } from "../../src/lyricStyles/lyricOutroEffect";
import type { LyricWord } from "../../src/utils/common/LyricParser";
import {
  computeStaticIdleWakeDelayMs,
  FrameRateLimiter,
} from "./frameScheduler";
import {
  buildDesktopLyricInterludes,
  drawDesktopInterludeDots,
  findActiveDesktopInterlude,
  type DesktopLyricInterlude,
} from "./interludeDots";
import {
  computeCameraTargetX,
  DesktopCameraSpring,
  DesktopLineTransitionSpring,
} from "./lyricAnimation";
import { findLineIndex } from "./lyricLayout";
import { createPlaybackClock, type PlaybackClock } from "./playbackClock";
import {
  computeAlignedLineProgress,
  computeDualLineVerticalMetrics,
  getSecondaryColorLuminance,
  getSecondaryText,
  resolveEffectiveSecondaryMode,
} from "./secondaryLyric";
import type { LyricRenderRuntime } from "./LyricCanvasRenderer";
import type { IDesktopLyricRenderer } from "./styles/types";

interface WordAnchor {
  x: number;
  width: number;
  startTimeMs: number;
  endTimeMs: number;
}

interface DomSlot {
  lineIndex: number;
  el: HTMLDivElement;
  mainTrack: HTMLDivElement;
  mainBaselineY: number;
  mainWidth: number;
  subTrack: HTMLDivElement | null;
  subWidth: number;
  subBaselineY: number;
  subSize: number;
  startTimeMs: number;
  endTimeMs: number;
  isWordMode: boolean;
  wordController: LineWordController | null;
  lineMaskAnim: Animation | null;
  lineMaskEl: HTMLElement | null;
  subMaskAnim: Animation | null;
  subMaskEl: HTMLElement | null;
  wordAnchors: WordAnchor[];
  cameraSpring: DesktopCameraSpring;
  lastProgress: number;
}

const HARD_DRIFT_RESYNC_MS = 80;

function applyMaskStyles(el: HTMLElement, maskImage: string, totalAspect: number): void {
  const size = `${(totalAspect * 100).toFixed(3)}% 100%`;
  el.style.maskImage = maskImage;
  el.style.maskRepeat = "no-repeat";
  el.style.maskOrigin = "border-box";
  el.style.maskSize = size;
  el.style.webkitMaskImage = maskImage;
  el.style.webkitMaskRepeat = "no-repeat";
  el.style.webkitMaskOrigin = "border-box";
  el.style.webkitMaskSize = size;
}

function resolveStrokeColor(color: string): string {
  return getSecondaryColorLuminance(color) > 0.5
    ? "rgba(0, 0, 0, 0.62)"
    : "rgba(255, 255, 255, 0.52)";
}

/**
 * 桌面歌词默认样式 DOM + CSS mask-image + WAAPI 渲染器。
 * - 主歌词逐字模式复用 `amDefaultWordEngine`（软边扫光 + 微浮 + 长词强调）；
 * - 逐行模式使用单个整行软边 CSS mask WAAPI 动画（不伪造逐字时间戳）；
 * - 切行与长句镜头使用 `AnalyticSpring` 闭式解析弹簧；
 * - 间奏三点呼吸灯与收尾吹散粒子复用底层 Canvas。
 */
export class DesktopDefaultDomRenderer implements IDesktopLyricRenderer {
  private readonly canvas: HTMLCanvasElement;
  private readonly ctx: CanvasRenderingContext2D | null;
  private readonly domStage: HTMLElement;
  private readonly liveRegion: HTMLElement;
  private readonly runtime: LyricRenderRuntime;
  private readonly clock: PlaybackClock;
  private readonly outroHelper = new DesktopOutroCanvasHelper();
  private readonly frameLimiter = new FrameRateLimiter();
  private readonly transitionSpring = new DesktopLineTransitionSpring();

  private setting: DesktopLyricSettingV2 = getDefaultDesktopLyricSetting();
  private lyric: DesktopLyricPayload = { kind: "line", lines: [] };
  private interludes: DesktopLyricInterlude[] = [];

  private cssWidth = 800;
  private cssHeight = 120;
  private dpr = 1;
  private isPlaying = false;
  private disposed = false;

  private activeSlot: DomSlot | null = null;
  private exitingSlot: DomSlot | null = null;
  private emptyEl: HTMLDivElement | null = null;
  private currentLineIndex = -1;
  private showingInterlude = false;
  private showingOutro = false;

  private rafId: number | null = null;
  private renderRafId: number | null = null;
  private wakeTimerId: ReturnType<typeof setTimeout> | null = null;
  private lastFrameTime = 0;
  private lastWaapiSyncPosMs = 0;
  private lastWaapiSyncPerfMs = 0;
  private hasWaapiSync = false;

  constructor(
    canvas: HTMLCanvasElement,
    domStage: HTMLElement,
    liveRegion: HTMLElement,
    runtime?: LyricRenderRuntime,
  ) {
    this.canvas = canvas;
    this.domStage = domStage;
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
    this.applyStageStyle();
  }

  setLyric(payload: DesktopLyricPayload): void {
    this.lyric = payload ?? { kind: "line", lines: [] };
    this.interludes = buildDesktopLyricInterludes(this.lyric);
    this.outroHelper.reset();
    this.clearSlots();
    this.currentLineIndex = -1;
    this.showingInterlude = false;
    this.showingOutro = false;
    this.transitionSpring.snap();
    this.hasWaapiSync = false;
    this.frameLimiter.reset();
    this.updateScene(this.runtime.now(), true);
  }

  setSetting(setting: DesktopLyricSettingV2): void {
    const prev = this.setting;
    this.setting = normalizeDesktopLyricSetting(setting);
    this.frameLimiter.setTargetFps(this.setting.fps);
    this.frameLimiter.reset();
    this.applyStageStyle();

    const needsRebuild =
      prev.fontSize !== this.setting.fontSize ||
      prev.fontFamily !== this.setting.fontFamily ||
      prev.fontWeight !== this.setting.fontWeight ||
      prev.textColor !== this.setting.textColor ||
      prev.highlightColor !== this.setting.highlightColor ||
      prev.animationEnabled !== this.setting.animationEnabled ||
      prev.secondaryLyricMode !== this.setting.secondaryLyricMode ||
      prev.autoOutline !== this.setting.autoOutline;

    if (needsRebuild) {
      this.outroHelper.reset();
      this.clearSlots();
      this.currentLineIndex = -1;
      this.transitionSpring.snap();
      this.hasWaapiSync = false;
    }

    this.updateScene(this.runtime.now(), needsRebuild);
  }

  syncClock(clock: DesktopLyricClockSync): void {
    const now = this.runtime.now();
    const hardSync = this.clock.sync(clock, now);
    const wasPlaying = this.isPlaying;
    this.isPlaying = Boolean(clock.isPlaying);
    const posMs = this.clock.now(now);
    const rate = this.clock.getPlaybackRate();

    const predictedWaapiMs = this.hasWaapiSync
      ? this.lastWaapiSyncPosMs + Math.max(0, now - this.lastWaapiSyncPerfMs) * rate
      : posMs;
    const driftFromWaapi = Math.abs(posMs - predictedWaapiMs);
    const shouldResyncWaapi =
      hardSync || wasPlaying !== this.isPlaying || !this.hasWaapiSync || driftFromWaapi >= HARD_DRIFT_RESYNC_MS;

    if (shouldResyncWaapi) {
      this.syncSlotPlayback(this.activeSlot, posMs, this.isPlaying && !this.showingInterlude, rate, true);
      this.lastWaapiSyncPosMs = posMs;
      this.lastWaapiSyncPerfMs = now;
      this.hasWaapiSync = true;
    } else if (this.activeSlot) {
      this.activeSlot.wordController?.setPlaybackRate(rate);
    }

    if (hardSync || wasPlaying !== this.isPlaying) {
      this.updateScene(now, Boolean(clock.discontinuity));
      return;
    }

    if (this.isPlaying && this.rafId === null && this.wakeTimerId === null) {
      this.updateScene(now, false);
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

    this.outroHelper.reset();
    this.clearSlots();
    this.currentLineIndex = -1;
    this.transitionSpring.snap();
    this.frameLimiter.reset();
    this.updateScene(this.runtime.now(), true);
  }

  dispose(): void {
    this.disposed = true;
    this.stopLoop();
    if (this.renderRafId !== null) {
      this.runtime.cancelFrame(this.renderRafId);
      this.renderRafId = null;
    }
    this.clearSlots();
    this.removeEmpty();
    this.outroHelper.dispose();
    this.domStage.classList.add("is-hidden");
    this.domStage.textContent = "";
    this.ctx?.clearRect(0, 0, this.cssWidth, this.cssHeight);
  }

  private applyStageStyle(): void {
    this.domStage.classList.remove("is-hidden");
    const outline = this.setting.autoOutline;
    const baseStroke = resolveStrokeColor(this.setting.textColor);
    const litStroke = resolveStrokeColor(this.setting.highlightColor);
    const strokeWidth = Math.max(1.5, Math.min(3, this.setting.fontSize * 0.05));

    this.domStage.classList.toggle("desktop-dom-stage", true);
    this.domStage.classList.toggle("has-outline", outline);
    this.domStage.classList.toggle("has-shadow", !outline);
    this.domStage.classList.toggle("has-distinct-lit-stroke", outline && baseStroke !== litStroke);
    this.domStage.style.setProperty("--desktop-stroke-width", `${strokeWidth.toFixed(2)}px`);
    this.domStage.style.setProperty("--desktop-base-stroke", baseStroke);
    this.domStage.style.setProperty("--desktop-lit-stroke", litStroke);
  }

  private clearSlots(): void {
    if (this.activeSlot) {
      this.disposeSlot(this.activeSlot);
      this.activeSlot = null;
    }
    if (this.exitingSlot) {
      this.disposeSlot(this.exitingSlot);
      this.exitingSlot = null;
    }
  }

  private disposeSlot(slot: DomSlot): void {
    slot.wordController?.dispose();
    try {
      slot.lineMaskAnim?.cancel();
    } catch {
      // 忽略已销毁动画
    }
    try {
      slot.subMaskAnim?.cancel();
    } catch {
      // 忽略已销毁动画
    }
    slot.el.remove();
  }

  private showEmpty(text: string): void {
    this.clearSlots();
    this.currentLineIndex = -1;
    this.ctx?.clearRect(0, 0, this.cssWidth, this.cssHeight);
    this.domStage.classList.remove("is-hidden");
    if (!this.emptyEl) {
      this.emptyEl = document.createElement("div");
      this.emptyEl.className = "desktop-dom-empty";
      this.domStage.appendChild(this.emptyEl);
    }
    this.emptyEl.textContent = text;
    this.emptyEl.style.fontFamily = `"${this.setting.fontFamily}", sans-serif`;
    this.emptyEl.style.fontSize = `${this.setting.fontSize}px`;
    this.emptyEl.style.fontWeight = String(this.setting.fontWeight);
    this.emptyEl.style.color = this.setting.textColor;
    this.updateLiveRegion(text);
  }

  private removeEmpty(): void {
    if (this.emptyEl) {
      this.emptyEl.remove();
      this.emptyEl = null;
    }
  }

  private updateLiveRegion(text: string): void {
    if (this.liveRegion && this.liveRegion.textContent !== text) {
      this.liveRegion.textContent = text;
    }
  }

  private createSlot(lineIndex: number, line: DesktopLyricLine, posMs: number, isInterlude: boolean): DomSlot {
    const lines = this.lyric.lines;
    const secondaryMode = resolveEffectiveSecondaryMode(lines, this.setting.secondaryLyricMode);
    const secondaryText = getSecondaryText(lines, lineIndex, secondaryMode);
    const hasSecondary = Boolean(secondaryText);
    const metrics = computeDualLineVerticalMetrics(this.cssHeight, this.setting.fontSize, hasSecondary);

    const slotEl = document.createElement("div");
    slotEl.className = "desktop-dom-slot";

    const mainTrack = document.createElement("div");
    mainTrack.className = "desktop-main-track";
    const mainLineEl = document.createElement("div");
    mainLineEl.className = "desktop-main-line";
    mainLineEl.style.fontFamily = `"${this.setting.fontFamily}", sans-serif`;
    mainLineEl.style.fontSize = `${this.setting.fontSize}px`;
    mainLineEl.style.fontWeight = String(this.setting.fontWeight);
    mainLineEl.style.top = `${Math.round(metrics.mainBaselineY - this.setting.fontSize * 0.85)}px`;
    mainTrack.style.top = `${Math.round(metrics.mainBaselineY - this.setting.fontSize * 0.85)}px`;

    const isWordMode =
      this.lyric.kind === "word" && Array.isArray(line.words) && line.words.length > 1;
    const endTimeMs = Math.max(line.startTimeMs + 1, line.endTimeMs);

    let wordController: LineWordController | null = null;
    let lineMaskAnim: Animation | null = null;
    let lineMaskEl: HTMLElement | null = null;
    let subMaskAnim: Animation | null = null;
    let subMaskEl: HTMLElement | null = null;
    const wordAnchors: WordAnchor[] = [];

    const text =
      line.text ||
      (Array.isArray(line.words) ? line.words.map((w) => String(w.text ?? "")).join("") : "");

    const colorMode = resolveDefaultColorMode(this.setting.textColor, this.setting.highlightColor);
    const darkMask = colorMode.dualColor ? "rgba(0,0,0,0)" : `rgba(0,0,0,${colorMode.unlitAlpha})`;

    if (isWordMode && this.setting.animationEnabled) {
      const host = document.createElement("span");
      host.className = "am-word-host is-measuring";
      mainLineEl.appendChild(host);
      mainTrack.appendChild(mainLineEl);
      slotEl.appendChild(mainTrack);
      this.domStage.appendChild(slotEl);

      const words: LyricWord[] = line.words.map((w) => ({
        word: w.text,
        startTime: w.startTimeMs,
        endTime: Math.max(w.startTimeMs, w.endTimeMs),
      }));
      wordController = createLineWordController(host, {
        words,
        lineStartMs: line.startTimeMs,
        lineEndMs: endTimeMs,
        textColor: this.setting.textColor,
        highlightColor: this.setting.highlightColor,
        shadowEnabled: !this.setting.autoOutline,
      });
      host.classList.remove("is-measuring");

      const trackRect = mainTrack.getBoundingClientRect();
      const wordNodes = host.querySelectorAll<HTMLElement>(".am-word");
      let validIndex = 0;
      for (const w of words) {
        if (!w.word || w.word.trim().length === 0) continue;
        const node = wordNodes[validIndex];
        validIndex += 1;
        if (!node) continue;
        const rect = node.getBoundingClientRect();
        wordAnchors.push({
          x: Math.max(0, rect.left - trackRect.left),
          width: Math.max(0, rect.width),
          startTimeMs: w.startTime,
          endTimeMs: Math.max(w.startTime + 1, w.endTime),
        });
      }
      if (!wordController.ready) {
        wordController.dispose();
        wordController = null;
        host.remove();
        this.buildSingleLineElement(
          mainLineEl,
          text,
          colorMode.dualColor,
          darkMask,
          line.startTimeMs,
          endTimeMs,
          (el, anim) => {
            lineMaskEl = el;
            lineMaskAnim = anim;
          },
        );
      }
    } else {
      this.buildSingleLineElement(
        mainLineEl,
        text,
        colorMode.dualColor,
        darkMask,
        line.startTimeMs,
        endTimeMs,
        (el, anim) => {
          lineMaskEl = el;
          lineMaskAnim = anim;
        },
      );
      mainTrack.appendChild(mainLineEl);
      slotEl.appendChild(mainTrack);
      this.domStage.appendChild(slotEl);
    }

    const mainWidth = Math.max(0, mainLineEl.offsetWidth || mainTrack.offsetWidth || 0);

    let subTrack: HTMLDivElement | null = null;
    let subWidth = 0;
    if (hasSecondary && metrics.subSize > 0) {
      subTrack = document.createElement("div");
      subTrack.className = "desktop-sub-track";
      subTrack.style.top = `${Math.round(metrics.subBaselineY - metrics.subSize * 0.85)}px`;

      const subLine = document.createElement("div");
      subLine.className = "desktop-sub-line";
      subLine.style.fontFamily = `"${this.setting.fontFamily}", sans-serif`;
      subLine.style.fontSize = `${metrics.subSize}px`;
      subLine.style.fontWeight = String(this.setting.fontWeight);
      this.buildSingleLineElement(
        subLine,
        secondaryText,
        colorMode.dualColor,
        darkMask,
        line.startTimeMs,
        endTimeMs,
        (el, anim) => {
          subMaskEl = el;
          subMaskAnim = anim;
        },
      );
      subTrack.appendChild(subLine);
      slotEl.appendChild(subTrack);
      subWidth = Math.max(0, subLine.offsetWidth || subTrack.offsetWidth || 0);
    }

    const cameraSpring = new DesktopCameraSpring();
    const initialTargetX = computeCameraTargetX(
      mainWidth,
      this.cssWidth,
      this.computeActiveCenterX(wordAnchors, mainWidth, line.startTimeMs, endTimeMs, posMs, isInterlude),
    );
    cameraSpring.snap(initialTargetX);

    const slot: DomSlot = {
      lineIndex,
      el: slotEl,
      mainTrack,
      mainBaselineY: metrics.mainBaselineY,
      mainWidth,
      subTrack,
      subWidth,
      subBaselineY: metrics.subBaselineY,
      subSize: metrics.subSize,
      startTimeMs: line.startTimeMs,
      endTimeMs,
      isWordMode,
      wordController,
      lineMaskAnim,
      lineMaskEl,
      subMaskAnim,
      subMaskEl,
      wordAnchors,
      cameraSpring,
      lastProgress: -1,
    };

    this.applySlotCamera(slot, posMs, isInterlude);
    this.syncSlotPlayback(slot, posMs, this.isPlaying && !isInterlude, this.clock.getPlaybackRate(), true);
    return slot;
  }

  private buildSingleLineElement(
    container: HTMLElement,
    text: string,
    dualColor: boolean,
    darkMask: string,
    startTimeMs: number,
    endTimeMs: number,
    onBuilt: (maskEl: HTMLElement, anim: Animation | null) => void,
  ): void {
    const outer = document.createElement("span");
    outer.className = dualColor ? "am-word am-word-dual desktop-single-line" : "am-word desktop-single-line";
    let maskEl: HTMLElement = outer;

    if (dualColor) {
      const base = document.createElement("span");
      base.className = "am-word-base";
      base.style.color = this.setting.textColor;
      base.textContent = text;
      const lit = document.createElement("span");
      lit.className = "am-word-lit";
      lit.style.color = this.setting.highlightColor;
      lit.textContent = text;
      outer.appendChild(base);
      outer.appendChild(lit);
      maskEl = lit;
    } else {
      outer.style.color = this.setting.highlightColor;
      outer.textContent = text;
    }

    container.appendChild(outer);
    const width = Math.max(1, outer.offsetWidth || text.length * this.setting.fontSize * 0.6);
    const fadeWidth = Math.max(12, this.setting.fontSize * 0.6);
    const [maskImage, totalAspect] = generateFadeGradient(
      fadeWidth / width,
      "rgba(0,0,0,1)",
      darkMask,
    );
    applyMaskStyles(maskEl, maskImage, totalAspect);

    if (!this.setting.animationEnabled || typeof maskEl.animate !== "function") {
      maskEl.style.maskPosition = "0px 0";
      maskEl.style.webkitMaskPosition = "0px 0";
      onBuilt(maskEl, null);
      return;
    }

    const duration = Math.max(1, endTimeMs - startTimeMs);
    const minOffset = -(width + fadeWidth);
    try {
      const anim = maskEl.animate(
        [
          { offset: 0, maskPosition: `${minOffset.toFixed(2)}px 0` },
          { offset: 1, maskPosition: "0px 0" },
        ],
        {
          duration,
          easing: "linear",
          fill: "both",
          id: "desktop-line-fade",
        },
      );
      anim.pause();
      onBuilt(maskEl, anim);
    } catch {
      onBuilt(maskEl, null);
    }
  }

  private syncSlotPlayback(
    slot: DomSlot | null,
    posMs: number,
    playing: boolean,
    rate: number,
    forceEnable: boolean,
  ): void {
    if (!slot) return;
    const safeRate = Number.isFinite(rate) && rate > 0 ? rate : 1;

    if (slot.wordController) {
      if (forceEnable) {
        slot.wordController.enable(posMs, playing, safeRate);
      } else {
        slot.wordController.syncTime(posMs, playing, safeRate);
      }
    }

    const localMs = Math.max(0, Math.min(slot.endTimeMs - slot.startTimeMs, posMs - slot.startTimeMs));
    const totalDur = Math.max(1, slot.endTimeMs - slot.startTimeMs);

    const syncAnim = (anim: Animation | null) => {
      if (!anim) return;
      anim.currentTime = localMs;
      anim.playbackRate = safeRate;
      if (playing && localMs < totalDur) {
        anim.play();
      } else {
        anim.pause();
      }
    };

    syncAnim(slot.lineMaskAnim);
    syncAnim(slot.subMaskAnim);
  }

  private computeActiveCenterX(
    anchors: ReadonlyArray<WordAnchor>,
    totalWidth: number,
    startTimeMs: number,
    endTimeMs: number,
    posMs: number,
    isInterlude: boolean,
  ): number {
    if (isInterlude) return 0;
    if (anchors.length > 0) {
      for (const anchor of anchors) {
        if (posMs >= anchor.startTimeMs && posMs <= anchor.endTimeMs) {
          const p = (posMs - anchor.startTimeMs) / Math.max(1, anchor.endTimeMs - anchor.startTimeMs);
          return anchor.x + anchor.width * Math.max(0, Math.min(1, p));
        }
      }
      return posMs > endTimeMs ? totalWidth : 0;
    }
    if (posMs <= startTimeMs) return 0;
    if (posMs >= endTimeMs) return totalWidth;
    const p = (posMs - startTimeMs) / Math.max(1, endTimeMs - startTimeMs);
    return totalWidth * p;
  }

  private applySlotCamera(slot: DomSlot, posMs: number, isInterlude: boolean): void {
    const camX = slot.cameraSpring.getX();
    slot.mainTrack.style.transform = `translate3d(${camX.toFixed(1)}px, 0, 0)`;

    if (slot.subTrack) {
      const margin = 16;
      const available = Math.max(10, this.cssWidth - margin * 2);
      if (slot.subWidth <= available) {
        slot.subTrack.style.transform = `translate3d(${((this.cssWidth - slot.subWidth) / 2).toFixed(1)}px, 0, 0)`;
      } else {
        const progress = isInterlude
          ? 0
          : computeAlignedLineProgress(
              slot.wordAnchors,
              slot.startTimeMs,
              slot.endTimeMs,
              slot.mainWidth,
              posMs,
              slot.isWordMode,
            );
        const sx = margin - (slot.subWidth - available) * Math.max(0, Math.min(1, progress));
        slot.subTrack.style.transform = `translate3d(${sx.toFixed(1)}px, 0, 0)`;
      }
    }
  }

  private applyTransitionStyles(): void {
    const state = this.transitionSpring.getState();
    if (this.exitingSlot) {
      const { y, alpha, scale } = state.oldLine;
      this.exitingSlot.el.style.opacity = alpha.toFixed(3);
      this.exitingSlot.el.style.transform = `translate3d(0, ${y.toFixed(2)}px, 0) scale(${scale.toFixed(4)})`;
      if (!this.transitionSpring.isActive() || alpha <= 0.01) {
        this.disposeSlot(this.exitingSlot);
        this.exitingSlot = null;
      }
    }
    if (this.activeSlot) {
      const { y, alpha, scale } = this.transitionSpring.isActive()
        ? state.newLine
        : { y: 0, alpha: 1, scale: 1 };
      this.activeSlot.el.style.opacity = alpha.toFixed(3);
      this.activeSlot.el.style.transform = `translate3d(0, ${y.toFixed(2)}px, 0) scale(${scale.toFixed(4)})`;
    }
  }

  private updateScene(frameNow: number, forceSnap: boolean): void {
    if (this.disposed) return;

    const lines = this.lyric.lines;
    if (!lines || lines.length === 0) {
      this.showEmpty("暂无歌词");
      this.stopLoop();
      return;
    }

    const posMs = this.clock.now(frameNow);
    const activeOutro =
      this.lyric.outro && posMs >= this.lyric.outro.startTimeMs ? this.lyric.outro : null;

    if (activeOutro) {
      this.showingOutro = true;
      this.showingInterlude = false;
      this.domStage.classList.add("is-hidden");
      this.updateLiveRegion(activeOutro.text);
      if (this.ctx) {
        this.ctx.clearRect(0, 0, this.cssWidth, this.cssHeight);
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
          this.setting.highlightColor,
          this.cssWidth,
          this.cssHeight,
          this.dpr,
          !this.setting.animationEnabled,
        );
      }
      this.scheduleFromDelay(
        computeStaticIdleWakeDelayMs({
          isPlaying: this.isPlaying,
          hasLines: true,
          inLineTransition: false,
          cameraSettled: true,
          hasActiveOutro: true,
          currentPosMs: posMs,
          activeStartMs: activeOutro.startTimeMs,
          activeEndMs: activeOutro.endTimeMs,
          nextLineStartMs: null,
        }),
      );
      return;
    }

    if (this.showingOutro) {
      this.showingOutro = false;
      this.domStage.classList.remove("is-hidden");
    }

    this.removeEmpty();
    const activeInterlude = findActiveDesktopInterlude(this.interludes, posMs);
    const targetIndex = activeInterlude
      ? activeInterlude.nextLineIndex
      : findLineIndex(lines, posMs, this.currentLineIndex);

    const prevInterlude = this.showingInterlude;
    this.showingInterlude = Boolean(activeInterlude);

    if (targetIndex !== this.currentLineIndex || !this.activeSlot) {
      const hadActive = Boolean(this.activeSlot);
      if (this.exitingSlot) {
        this.disposeSlot(this.exitingSlot);
        this.exitingSlot = null;
      }
      if (hadActive && this.activeSlot && !forceSnap && this.setting.animationEnabled) {
        this.exitingSlot = this.activeSlot;
        this.exitingSlot.wordController?.disable(posMs, this.clock.getPlaybackRate());
        this.exitingSlot.lineMaskAnim?.pause();
        this.exitingSlot.subMaskAnim?.pause();
        this.transitionSpring.start(true);
      } else {
        if (this.activeSlot) {
          this.disposeSlot(this.activeSlot);
        }
        this.transitionSpring.snap();
      }
      this.currentLineIndex = targetIndex;
      this.activeSlot = this.createSlot(targetIndex, lines[targetIndex], posMs, this.showingInterlude);
      this.lastWaapiSyncPosMs = posMs;
      this.lastWaapiSyncPerfMs = frameNow;
      this.hasWaapiSync = true;
      this.updateLiveRegion(lines[targetIndex]?.text || "");
    } else if (prevInterlude !== this.showingInterlude) {
      this.syncSlotPlayback(
        this.activeSlot,
        posMs,
        this.isPlaying && !this.showingInterlude,
        this.clock.getPlaybackRate(),
        true,
      );
    }

    const dtSec = this.lastFrameTime > 0 ? Math.max(0, (frameNow - this.lastFrameTime) / 1000) : 0.016;
    this.lastFrameTime = frameNow;

    if (this.transitionSpring.isActive()) {
      this.transitionSpring.update(dtSec);
    }
    this.applyTransitionStyles();

    const slot = this.activeSlot;
    if (slot) {
      const centerX = this.computeActiveCenterX(
        slot.wordAnchors,
        slot.mainWidth,
        slot.startTimeMs,
        slot.endTimeMs,
        posMs,
        this.showingInterlude,
      );
      const targetCamX = computeCameraTargetX(slot.mainWidth, this.cssWidth, centerX);
      if (!this.setting.animationEnabled || forceSnap || slot.mainWidth <= this.cssWidth) {
        slot.cameraSpring.snap(targetCamX);
      } else {
        slot.cameraSpring.setTarget(targetCamX);
        slot.cameraSpring.update(dtSec);
      }
      this.applySlotCamera(slot, posMs, this.showingInterlude);
    }

    this.ctx?.clearRect(0, 0, this.cssWidth, this.cssHeight);
    if (activeInterlude && this.ctx && slot) {
      drawDesktopInterludeDots(this.ctx, {
        interlude: activeInterlude,
        posMs,
        anchorLeftX: slot.cameraSpring.getX(),
        mainBaselineY: slot.mainBaselineY,
        fontSize: this.setting.fontSize,
        cssWidth: this.cssWidth,
        autoOutline: this.setting.autoOutline,
        reducedMotion: !this.setting.animationEnabled,
      });
    }

    const needsCameraRaf = Boolean(
      slot &&
        this.setting.animationEnabled &&
        (slot.mainWidth > this.cssWidth || (slot.subTrack && slot.subWidth > this.cssWidth - 32)),
    );
    const inTransition = this.transitionSpring.isActive();
    const cameraSettled = !slot || slot.cameraSpring.isSettled();

    if (this.isPlaying && (inTransition || !cameraSettled || activeInterlude || needsCameraRaf)) {
      this.scheduleFromDelay(null);
      return;
    }

    if (!this.isPlaying) {
      this.stopLoop();
      return;
    }

    // 正常吟唱且无需 JS 逐帧更新时彻底停掉 rAF，仅预约到下一行/间奏/收尾边界唤醒
    const nextBoundaryMs = this.findNextBoundaryMs(posMs);
    if (nextBoundaryMs === null) {
      this.scheduleFromDelay(0);
      return;
    }
    const waitMs = Math.max(16, Math.min(1500, Math.floor((nextBoundaryMs - posMs) / this.clock.getPlaybackRate() + 4)));
    this.scheduleFromDelay(waitMs);
  }

  private findNextBoundaryMs(posMs: number): number | null {
    let nextMs = Number.POSITIVE_INFINITY;
    const lines = this.lyric.lines;
    for (let i = this.currentLineIndex + 1; i < lines.length; i++) {
      if (lines[i].startTimeMs > posMs) {
        nextMs = Math.min(nextMs, lines[i].startTimeMs);
        break;
      }
    }
    for (const interlude of this.interludes) {
      if (interlude.startMs > posMs) nextMs = Math.min(nextMs, interlude.startMs);
      if (interlude.endMs > posMs) nextMs = Math.min(nextMs, interlude.endMs);
    }
    if (this.lyric.outro && this.lyric.outro.startTimeMs > posMs) {
      nextMs = Math.min(nextMs, this.lyric.outro.startTimeMs);
    }
    return Number.isFinite(nextMs) ? nextMs : null;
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

  private scheduleFromDelay(delayMs: number | null): void {
    if (this.disposed) return;
    if (delayMs === 0) {
      this.stopLoop();
      return;
    }
    if (delayMs !== null && delayMs > 0) {
      this.stopLoop();
      const trigger = () => {
        this.wakeTimerId = null;
        if (!this.disposed && this.isPlaying) {
          this.updateScene(this.runtime.now(), false);
        }
      };
      this.wakeTimerId = this.runtime.scheduleTimeout
        ? this.runtime.scheduleTimeout(trigger, delayMs)
        : setTimeout(trigger, delayMs);
      return;
    }
    this.clearWakeTimer();
    if (this.rafId === null) {
      this.lastFrameTime = this.runtime.now();
      this.rafId = this.runtime.requestFrame((now) => this.tick(now));
    }
  }

  private stopLoop(): void {
    this.clearWakeTimer();
    if (this.rafId !== null) {
      this.runtime.cancelFrame(this.rafId);
      this.rafId = null;
    }
  }

  private tick(frameNow: number): void {
    this.rafId = null;
    if (this.disposed) return;
    if (this.frameLimiter.shouldDraw(frameNow)) {
      this.updateScene(frameNow, false);
      return;
    }
    if (this.isPlaying || this.transitionSpring.isActive()) {
      this.rafId = this.runtime.requestFrame((now) => this.tick(now));
    }
  }
}
