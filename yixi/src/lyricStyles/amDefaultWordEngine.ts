import type { LyricWord } from "../utils/common/LyricParser";

const CJK_REGEX = /^[\p{Unified_Ideograph}\u0800-\u9FFC]+$/u;
const EMPHASIZE_FRAME_COUNT = 32;
const EMP_EASING_MID = 0.4;

export interface ParsedRgb {
  r: number;
  g: number;
  b: number;
  a: number;
}

export interface WordMeasurement {
  startTime: number;
  endTime: number;
  width: number;
  height: number;
  padding: number;
  word: string;
}

export interface MaskKeyframeSpec extends Keyframe {
  offset: number;
  maskPosition: string;
}

export function resolveColorRgba(color: string): ParsedRgb | null {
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
      r: Math.max(0, Math.min(255, Math.round(Number(rgb[1])))),
      g: Math.max(0, Math.min(255, Math.round(Number(rgb[2])))),
      b: Math.max(0, Math.min(255, Math.round(Number(rgb[3])))),
      a: rgb[4] !== undefined ? Math.max(0, Math.min(1, Number(rgb[4]))) : 1,
    };
  }
  return null;
}

/**
 * 判断是否需要双色叠层模式：
 * - 同色（默认 #ffffff / #ffffff）：单层 DOM + mask-image 半透明过渡（最轻量、对齐 AMLL）；
 * - 异色：底层 textColor + 顶层 highlightColor mask-image 扫光。
 */
export function resolveDefaultColorMode(textColor: string, highlightColor: string): {
  dualColor: boolean;
  unlitAlpha: number;
  highlightRgb: { r: number; g: number; b: number };
} {
  const base = resolveColorRgba(textColor);
  const highlight = resolveColorRgba(highlightColor);
  const highlightRgb = highlight
    ? { r: highlight.r, g: highlight.g, b: highlight.b }
    : { r: 255, g: 255, b: 255 };

  if (
    base &&
    highlight &&
    (Math.abs(base.r - highlight.r) > 2 ||
      Math.abs(base.g - highlight.g) > 2 ||
      Math.abs(base.b - highlight.b) > 2)
  ) {
    return { dualColor: true, unlitAlpha: 0, highlightRgb };
  }

  const unlitAlpha = base && base.a < 0.85 ? base.a : 0.32;
  return { dualColor: false, unlitAlpha, highlightRgb };
}

/**
 * 精确三次贝塞尔缓动函数（零外部依赖，替换 bezier-easing）。
 */
export function createCubicBezier(x1: number, y1: number, x2: number, y2: number): (x: number) => number {
  const cx = 3 * x1;
  const bx = 3 * (x2 - x1) - cx;
  const ax = 1 - cx - bx;
  const cy = 3 * y1;
  const by = 3 * (y2 - y1) - cy;
  const ay = 1 - cy - by;

  const sampleX = (t: number) => ((ax * t + bx) * t + cx) * t;
  const sampleY = (t: number) => ((ay * t + by) * t + cy) * t;
  const sampleDX = (t: number) => (3 * ax * t + 2 * bx) * t + cx;

  return (x: number) => {
    if (x <= 0) return 0;
    if (x >= 1) return 1;
    let t = x;
    for (let i = 0; i < 6; i++) {
      const err = sampleX(t) - x;
      if (Math.abs(err) < 1e-6) return sampleY(t);
      const dx = sampleDX(t);
      if (Math.abs(dx) < 1e-6) break;
      t = Math.max(0, Math.min(1, t - err / dx));
    }
    let lo = 0;
    let hi = 1;
    for (let i = 0; i < 12; i++) {
      const mid = (lo + hi) * 0.5;
      if (sampleX(mid) < x) lo = mid;
      else hi = mid;
    }
    return sampleY((lo + hi) * 0.5);
  };
}

const normRange = (min: number, max: number) => (x: number) =>
  Math.min(1, Math.max(0, (x - min) / (max - min)));

const empBegin = normRange(0, EMP_EASING_MID);
const empEnd = normRange(EMP_EASING_MID, 1);
const empBezIn = createCubicBezier(0.3, 0, 0.25, 1);
const empBezOut = createCubicBezier(0.5, 0, 0.3, 1);

export function evaluateEmphasizeEasing(x: number): number {
  return x < EMP_EASING_MID ? empBezIn(empBegin(x)) : 1 - empBezOut(empEnd(x));
}

/**
 * 对齐 AMLL：单词时长 >= 1000ms 且非空字符长度在 1~7 之间时启用长词强调特效。
 */
export function shouldEmphasize(word: LyricWord): boolean {
  const trimmedLen = word.word.trim().length;
  return word.endTime - word.startTime >= 1000 && trimmedLen >= 1 && trimmedLen <= 7;
}

/**
 * 生成 CSS linear-gradient 软边遮罩及总宽度比例（对齐 AMLL）。
 */
export function generateFadeGradient(
  widthRatio: number,
  brightMask = "rgba(0,0,0,1)",
  darkMask = "rgba(0,0,0,0.32)",
): [string, number] {
  const safeRatio = Number.isFinite(widthRatio) && widthRatio > 0 ? widthRatio : 0.25;
  const totalAspect = 2 + safeRatio;
  const widthInTotal = safeRatio / totalAspect;
  const leftPos = (1 - widthInTotal) / 2;
  const rightPos = leftPos + widthInTotal;
  return [
    `linear-gradient(to right,${brightMask} ${(leftPos * 100).toFixed(3)}%,${darkMask} ${(rightPos * 100).toFixed(3)}%)`,
    totalAspect,
  ];
}

/**
 * 对齐 AMLL `chunkAndSplitLyricWords`：
 * 拆分包含多空格的词（按字符比例插值起止时间），合并无空格相邻的西文音节防止单词内折行，
 * 保留 CJK 单字自然折行。
 */
export function chunkAndSplitLyricWords(words: ReadonlyArray<LyricWord>): (LyricWord | LyricWord[])[] {
  const resplitedWords: LyricWord[] = [];

  for (const w of words) {
    if (!w.word) continue;
    const realLength = w.word.replace(/\s/g, "").length;
    const splitted = w.word.split(" ").filter((v) => v.trim().length > 0);
    if (splitted.length > 1 && realLength > 0) {
      if (w.word.startsWith(" ")) {
        resplitedWords.push({ word: " ", startTime: 0, endTime: 0 });
      }
      let charPos = 0;
      const span = Math.max(0, w.endTime - w.startTime);
      for (const s of splitted) {
        resplitedWords.push({
          word: s,
          startTime: w.startTime + (charPos / realLength) * span,
          endTime: w.startTime + ((charPos + s.length) / realLength) * span,
        });
        resplitedWords.push({ word: " ", startTime: 0, endTime: 0 });
        charPos += s.length;
      }
      if (!w.word.endsWith(" ")) {
        resplitedWords.pop();
      }
    } else {
      resplitedWords.push({
        word: w.word,
        startTime: Number.isFinite(w.startTime) ? w.startTime : 0,
        endTime: Number.isFinite(w.endTime) ? Math.max(w.startTime, w.endTime) : w.startTime,
      });
    }
  }

  let wordChunk: string[] = [];
  let wChunk: LyricWord[] = [];
  const result: (LyricWord | LyricWord[])[] = [];

  const flushChunk = () => {
    if (wChunk.length === 1) {
      result.push(wChunk[0]);
    } else if (wChunk.length > 1) {
      result.push(wChunk);
    }
    wordChunk = [];
    wChunk = [];
  };

  for (const w of resplitedWords) {
    const text = w.word;
    if (text.length > 0 && text.trim().length === 0) {
      flushChunk();
      result.push(w);
      continue;
    }
    wordChunk.push(text);
    wChunk.push(w);
    if (!/^\s*[^\s]*\s*$/.test(wordChunk.join("")) || CJK_REGEX.test(text)) {
      wordChunk.pop();
      wChunk.pop();
      flushChunk();
      wordChunk = [text];
      wChunk = [w];
    }
  }

  flushChunk();
  return result;
}

/**
 * 归一化单行内每个词的时间戳，防止脏数据（乱序、负时长、末词越界）导致 WAAPI 关键帧非法。
 */
export function normalizeMaskTimeline(
  words: ReadonlyArray<WordMeasurement>,
  lineStartMs: number,
  lineEndMs: number,
): { startMs: number; totalDurationMs: number; words: WordMeasurement[] } {
  const safeLineStart = Number.isFinite(lineStartMs) ? lineStartMs : 0;
  let lastEnd = safeLineStart;
  const normalized = words.map((w) => {
    const start = Math.max(safeLineStart, Number.isFinite(w.startTime) ? w.startTime : lastEnd);
    const end = Math.max(start, Number.isFinite(w.endTime) ? w.endTime : start);
    if (end > lastEnd) lastEnd = end;
    return { ...w, startTime: start, endTime: end };
  });
  const safeEnd = Math.max(lastEnd, Number.isFinite(lineEndMs) ? lineEndMs : lastEnd);
  return {
    startMs: safeLineStart,
    totalDurationMs: Math.max(1, safeEnd - safeLineStart),
    words: normalized,
  };
}

/**
 * 生成单个词元素在整行时长内的 `maskPosition` 关键帧（对齐 AMLL 跨词衔接算法），
 * 并确保所有 `offset` 严格落在 `[0, 1]` 且单调非降。
 */
export function buildWordMaskKeyframes(
  words: ReadonlyArray<WordMeasurement>,
  lineStartMs: number,
  totalDurationMs: number,
  wordIndex: number,
  fadeWidth: number,
): MaskKeyframeSpec[] {
  const word = words[wordIndex];
  if (!word) return [{ offset: 0, maskPosition: "0px 0" }, { offset: 1, maskPosition: "0px 0" }];

  const safeTotal = Math.max(1, totalDurationMs);
  const safeFade = Math.max(1, fadeWidth);
  let widthBeforeSelf = 0;
  for (let i = 0; i < wordIndex; i++) {
    widthBeforeSelf += words[i].width;
  }
  if (words.length > 0) {
    widthBeforeSelf += safeFade;
  }

  const minOffset = -(word.width + word.padding * 2 + safeFade);
  const clampOffset = (x: number) => Math.max(minOffset, Math.min(0, x));

  let curPos = -widthBeforeSelf - word.width - word.padding - safeFade;
  let timeOffset = 0;
  let lastPos = curPos;
  let lastTime = 0;
  const frames: MaskKeyframeSpec[] = [];

  const pushRaw = (offset: number, pos: number) => {
    const safeOffset = Math.max(0, Math.min(1, Number.isFinite(offset) ? offset : 0));
    const safeVal = `${clampOffset(pos).toFixed(2)}px 0`;
    frames.push({ offset: safeOffset, maskPosition: safeVal });
  };

  const pushFrame = () => {
    const moveOffset = curPos - lastPos;
    const time = Math.max(0, Math.min(1, timeOffset));
    const duration = time - lastTime;
    const ratio = moveOffset !== 0 ? Math.abs(duration / moveOffset) : 0;

    if (curPos > minOffset && lastPos < minOffset && moveOffset !== 0) {
      const staticTime = Math.abs(lastPos - minOffset) * ratio;
      pushRaw(lastTime + staticTime, lastPos);
    }
    if (curPos > 0 && lastPos < 0 && moveOffset !== 0) {
      const staticTime = Math.abs(lastPos) * ratio;
      pushRaw(lastTime + staticTime, curPos);
    }
    pushRaw(time, curPos);
    lastPos = curPos;
    lastTime = time;
  };

  pushFrame();
  let lastTimeStamp = 0;
  for (let j = 0; j < words.length; j++) {
    const other = words[j];
    const curTimeStamp = Math.max(lastTimeStamp, other.startTime - lineStartMs);
    const staticDuration = curTimeStamp - lastTimeStamp;
    timeOffset += staticDuration / safeTotal;
    if (staticDuration > 0) pushFrame();
    lastTimeStamp = curTimeStamp;

    const fadeDuration = Math.max(0, other.endTime - other.startTime);
    timeOffset += fadeDuration / safeTotal;
    curPos += other.width;
    if (j === 0) curPos += safeFade * 1.5;
    if (j === words.length - 1) curPos += safeFade * 0.5;
    if (fadeDuration > 0) pushFrame();
    lastTimeStamp += fadeDuration;
  }

  // 防御性归一化：严格单调非降并补齐首尾端点
  const normalized: MaskKeyframeSpec[] = [];
  let maxOffsetSeen = 0;
  for (const frame of frames) {
    const offset = Math.max(maxOffsetSeen, Math.min(1, frame.offset));
    maxOffsetSeen = offset;
    const prev = normalized[normalized.length - 1];
    if (prev && Math.abs(prev.offset - offset) < 1e-6 && prev.maskPosition === frame.maskPosition) {
      continue;
    }
    normalized.push({ offset, maskPosition: frame.maskPosition });
  }
  if (normalized.length === 0) {
    return [
      { offset: 0, maskPosition: `${minOffset.toFixed(2)}px 0` },
      { offset: 1, maskPosition: "0px 0" },
    ];
  }
  if (normalized[0].offset > 0) {
    normalized.unshift({ offset: 0, maskPosition: normalized[0].maskPosition });
  }
  const tail = normalized[normalized.length - 1];
  if (tail.offset < 1) {
    normalized.push({ offset: 1, maskPosition: tail.maskPosition });
  }
  return normalized;
}

export function buildEmphasizeKeyframes(
  durationMs: number,
  highlightRgb: { r: number; g: number; b: number },
): { floatOnly: boolean; duration: number; frames: Keyframe[] } {
  const du = Math.max(1000, durationMs);
  if (du < 1200) {
    const frames: Keyframe[] = [];
    for (let i = 0; i < EMPHASIZE_FRAME_COUNT; i++) {
      const x = (i + 1) / EMPHASIZE_FRAME_COUNT;
      const y = x < EMP_EASING_MID ? evaluateEmphasizeEasing(x) : 1;
      frames.push({
        offset: x,
        transform: `translateY(${(-y * 0.05).toFixed(4)}em)`,
      });
    }
    return { floatOnly: true, duration: du * 2, frames };
  }

  let amount = 0.7;
  let blur = 0.5;
  if (du >= 3000) {
    amount = 1.0;
    blur = 0.8;
  } else if (du >= 2000) {
    amount = 0.8;
    blur = 0.6;
  }

  const animateDu = Math.max(du * 1.2, 2000);
  const { r, g, b } = highlightRgb;
  const frames: Keyframe[] = [];
  for (let i = 0; i < EMPHASIZE_FRAME_COUNT; i++) {
    const x = (i + 1) / EMPHASIZE_FRAME_COUNT;
    const y = evaluateEmphasizeEasing(x);
    const transX = Math.sin(x * Math.PI * 2);
    const glowLevel = Math.max(0, x < EMP_EASING_MID ? y / 2 : y - 0.5) * blur;
    const s = 1 + y * 0.1 * amount;
    // matrix3d 缩放配合亚像素平移，避免锯齿抖动（对齐 AMLL）
    const mat = `matrix3d(${s.toFixed(4)},0,0,0,0,${s.toFixed(4)},0,0,0,0,1,0,0,0,0,1)`;
    frames.push({
      offset: x,
      transform: `${mat} translate(${(transX * 0.005 * amount).toFixed(4)}em,${(-y * 0.05).toFixed(4)}em)`,
      textShadow: `rgba(${r},${g},${b},${glowLevel.toFixed(3)}) 0 0 10px`,
    });
  }
  return { floatOnly: false, duration: animateDu, frames };
}

interface ControlledWord {
  word: LyricWord;
  measureEl: HTMLSpanElement;
  maskEl: HTMLSpanElement;
  elementAnimations: Animation[];
  maskAnimations: Animation[];
  width: number;
  height: number;
  padding: number;
}

export interface LineWordControllerOptions {
  words: ReadonlyArray<LyricWord>;
  lineStartMs: number;
  lineEndMs: number;
  textColor: string;
  highlightColor: string;
  shadowEnabled: boolean;
}

export interface LineWordController {
  ready: boolean;
  enable: (timeMs: number, playing: boolean, playbackRate: number) => void;
  disable: (timeMs: number, playbackRate: number) => void;
  syncTime: (timeMs: number, playing: boolean, playbackRate: number) => void;
  setPlaying: (playing: boolean, timeMs: number, playbackRate: number) => void;
  setPlaybackRate: (playbackRate: number) => void;
  dispose: () => void;
}

function createTextNode(text: string): Text {
  return document.createTextNode(text);
}

function applyMaskStyle(el: HTMLElement, maskImage: string, totalAspect: number): void {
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

/**
 * 构建并托管一行的 AMLL 风格 DOM 分词 + CSS Mask + WAAPI 动画控制器。
 * 支持同色单层（零额外层）与双色叠层（完整保留自定义未唱/已唱双色）。
 */
export function createLineWordController(
  containerEl: HTMLElement,
  options: LineWordControllerOptions,
): LineWordController {
  const { words, lineStartMs, lineEndMs, textColor, highlightColor } = options;
  const colorMode = resolveDefaultColorMode(textColor, highlightColor);
  const brightMask = "rgba(0,0,0,1)";
  const darkMask = colorMode.dualColor ? "rgba(0,0,0,0)" : `rgba(0,0,0,${colorMode.unlitAlpha})`;

  const chunked = chunkAndSplitLyricWords(words);
  const controlledWords: ControlledWord[] = [];
  const allAnimations: Animation[] = [];
  let lastWordEndMs = lineEndMs;

  const buildWordElement = (
    word: LyricWord,
    emp: boolean,
    charElsOut?: HTMLSpanElement[],
  ): { outer: HTMLSpanElement; maskEl: HTMLSpanElement; measureEl: HTMLSpanElement } => {
    const outer = document.createElement("span");
    outer.className = "am-word";
    if (emp) outer.classList.add("am-word-emphasize");

    const trimmed = word.word.trim();

    if (colorMode.dualColor) {
      outer.classList.add("am-word-dual");
      const baseLayer = document.createElement("span");
      baseLayer.className = "am-word-base";
      baseLayer.style.color = textColor;

      const litLayer = document.createElement("span");
      litLayer.className = "am-word-lit";
      litLayer.style.color = highlightColor;
      litLayer.setAttribute("aria-hidden", "true");

      if (emp) {
        for (const ch of trimmed) {
          const baseCh = document.createElement("span");
          baseCh.textContent = ch;
          baseLayer.appendChild(baseCh);

          const litCh = document.createElement("span");
          litCh.textContent = ch;
          litLayer.appendChild(litCh);
          charElsOut?.push(baseCh, litCh);
        }
      } else {
        baseLayer.textContent = trimmed;
        litLayer.textContent = trimmed;
      }

      outer.appendChild(baseLayer);
      outer.appendChild(litLayer);
      return { outer, maskEl: litLayer, measureEl: baseLayer };
    }

    // 单层模式（同色）：对齐 AMLL，最轻量
    outer.style.color = highlightColor;
    if (emp) {
      for (const ch of trimmed) {
        const chEl = document.createElement("span");
        chEl.textContent = ch;
        outer.appendChild(chEl);
        charElsOut?.push(chEl);
      }
    } else {
      outer.textContent = trimmed;
    }
    return { outer, maskEl: outer, measureEl: outer };
  };

  const createFloatAnimation = (word: LyricWord, el: HTMLElement): Animation | null => {
    if (typeof el.animate !== "function") return null;
    const delay = Math.max(0, word.startTime - lineStartMs);
    const duration = Math.max(1000, word.endTime - word.startTime);
    const up = shouldEmphasize(word) && duration < 1200 ? 0 : 0.05;
    try {
      const ani = el.animate(
        [
          { transform: "translateY(0px)" },
          { transform: `translateY(${-up}em)` },
        ],
        {
          duration: Number.isFinite(duration) ? duration : 1000,
          delay: Number.isFinite(delay) ? delay : 0,
          id: "float-word",
          composite: "add",
          fill: "both",
          easing: "ease-out",
        },
      );
      ani.pause();
      allAnimations.push(ani);
      return ani;
    } catch {
      return null;
    }
  };

  const createEmphasizeAnimations = (
    charEls: HTMLSpanElement[],
    durationMs: number,
    delayMs: number,
  ): Animation[] => {
    const spec = buildEmphasizeKeyframes(durationMs, colorMode.highlightRgb);
    const safeDelay = Math.max(0, Number.isFinite(delayMs) ? delayMs : 0);
    const divisor = spec.floatOnly ? 1.5 : 3;
    const created: Animation[] = [];
    // 双色模式下 charEls 是 [baseCh, litCh] 成对出现，需要按字符索引错峰
    const step = colorMode.dualColor ? 2 : 1;
    const charCount = Math.max(1, charEls.length / step);

    for (let idx = 0; idx < charCount; idx++) {
      const wordDe = safeDelay + (durationMs / divisor / charCount) * idx;
      for (let pair = 0; pair < step; pair++) {
        const el = charEls[idx * step + pair];
        if (!el || typeof el.animate !== "function") continue;
        try {
          const ani = el.animate(spec.frames, {
            duration: spec.duration,
            delay: Number.isFinite(wordDe) ? wordDe : 0,
            id: "emphasize-word",
            iterations: 1,
            composite: "replace",
            easing: "linear",
            fill: "both",
          });
          ani.onfinish = () => {
            ani.pause();
          };
          ani.pause();
          created.push(ani);
          allAnimations.push(ani);
        } catch {
          // 忽略异常环境下的动画创建错误
        }
      }
    }
    return created;
  };

  // 清空并重建 DOM
  const fragment = document.createDocumentFragment();
  for (const chunk of chunked) {
    if (Array.isArray(chunk)) {
      if (chunk.length === 0) continue;
      const merged = chunk.reduce<LyricWord>(
        (acc, w) => ({
          word: acc.word + w.word,
          startTime: Math.min(acc.startTime, w.startTime),
          endTime: Math.max(acc.endTime, w.endTime),
        }),
        { word: "", startTime: Infinity, endTime: -Infinity },
      );
      if (merged.endTime > lastWordEndMs) lastWordEndMs = merged.endTime;
      const emp = chunk.some(shouldEmphasize) || shouldEmphasize(merged);
      const wrapper = document.createElement("span");
      wrapper.className = "am-word-group";
      const charEls: HTMLSpanElement[] = [];

      for (const word of chunk) {
        const { outer, maskEl, measureEl } = buildWordElement(word, emp, charEls);
        const elementAnimations: Animation[] = [];
        const floatAni = createFloatAnimation(merged, outer);
        if (floatAni) elementAnimations.push(floatAni);
        controlledWords.push({
          word,
          measureEl,
          maskEl,
          elementAnimations,
          maskAnimations: [],
          width: 0,
          height: 0,
          padding: 0,
        });
        wrapper.appendChild(outer);
      }

      if (emp && charEls.length > 0 && controlledWords.length > 0) {
        const empAnis = createEmphasizeAnimations(
          charEls,
          Math.max(1000, merged.endTime - merged.startTime),
          merged.startTime - lineStartMs,
        );
        controlledWords[controlledWords.length - 1].elementAnimations.push(...empAnis);
      }

      if (merged.word.trimStart() !== merged.word) fragment.appendChild(createTextNode(" "));
      fragment.appendChild(wrapper);
      if (merged.word.trimEnd() !== merged.word) fragment.appendChild(createTextNode(" "));
    } else if (chunk.word.trim().length === 0) {
      fragment.appendChild(createTextNode(" "));
    } else {
      if (chunk.endTime > lastWordEndMs) lastWordEndMs = chunk.endTime;
      const emp = shouldEmphasize(chunk);
      const charEls: HTMLSpanElement[] = [];
      const { outer, maskEl, measureEl } = buildWordElement(chunk, emp, charEls);
      const elementAnimations: Animation[] = [];
      const floatAni = createFloatAnimation(chunk, outer);
      if (floatAni) elementAnimations.push(floatAni);
      if (emp && charEls.length > 0) {
        const empAnis = createEmphasizeAnimations(
          charEls,
          Math.abs(chunk.endTime - chunk.startTime),
          chunk.startTime - lineStartMs,
        );
        elementAnimations.push(...empAnis);
      }
      controlledWords.push({
        word: chunk,
        measureEl,
        maskEl,
        elementAnimations,
        maskAnimations: [],
        width: 0,
        height: 0,
        padding: 0,
      });

      if (chunk.word.trimStart() !== chunk.word) fragment.appendChild(createTextNode(" "));
      fragment.appendChild(outer);
      if (chunk.word.trimEnd() !== chunk.word) fragment.appendChild(createTextNode(" "));
    }
  }

  containerEl.replaceChildren(fragment);

  // 测量词尺寸（隐藏或宽度为 0 时直接返回未就绪，等可见后重建）
  let measuredAny = false;
  for (const item of controlledWords) {
    const computed = getComputedStyle(item.maskEl);
    const padLeft = parseFloat(computed.paddingLeft) || 0;
    const rawW = item.measureEl.clientWidth || item.measureEl.offsetWidth || item.maskEl.clientWidth;
    const rawH = item.measureEl.clientHeight || item.measureEl.offsetHeight || item.maskEl.clientHeight;
    item.padding = padLeft;
    item.width = Math.max(0, rawW - padLeft * 2);
    item.height = Math.max(0, rawH - padLeft * 2);
    if (item.width > 0) measuredAny = true;
  }

  const timeline = normalizeMaskTimeline(
    controlledWords.map((item) => ({
      startTime: item.word.startTime,
      endTime: item.word.endTime,
      width: item.width,
      height: item.height,
      padding: item.padding,
      word: item.word.word,
    })),
    lineStartMs,
    lastWordEndMs,
  );

  let ready = measuredAny && controlledWords.length > 0;
  if (ready) {
    for (let i = 0; i < controlledWords.length; i++) {
      const item = controlledWords[i];
      const measured = timeline.words[i];
      if (!measured) continue;
      const fadeWidth = Math.max(8, measured.height * 0.5);
      const denom = Math.max(1, measured.width + measured.padding * 2);
      const [maskImage, totalAspect] = generateFadeGradient(fadeWidth / denom, brightMask, darkMask);
      applyMaskStyle(item.maskEl, maskImage, totalAspect);

      if (typeof item.maskEl.animate === "function") {
        const frames = buildWordMaskKeyframes(
          timeline.words,
          timeline.startMs,
          timeline.totalDurationMs,
          i,
          fadeWidth,
        );
        try {
          const ani = item.maskEl.animate(frames, {
            duration: timeline.totalDurationMs,
            id: "fade-word",
            easing: "linear",
            fill: "both",
          });
          ani.pause();
          item.maskAnimations = [ani];
          allAnimations.push(ani);
        } catch {
          ready = false;
        }
      }
    }
  }

  let isEnabled = false;

  const clampLocalTime = (timeMs: number) =>
    Math.min(timeline.totalDurationMs, Math.max(0, timeMs - timeline.startMs));

  const setPlaybackRateInternal = (rate: number) => {
    const safeRate = Number.isFinite(rate) && rate > 0 ? rate : 1;
    for (const item of controlledWords) {
      for (const a of item.maskAnimations) a.playbackRate = safeRate;
      for (const a of item.elementAnimations) {
        if (a.playbackRate >= 0) a.playbackRate = safeRate;
      }
    }
  };

  const applyTime = (timeMs: number, playing: boolean, rate: number) => {
    const localMs = clampLocalTime(timeMs);
    const safeRate = Number.isFinite(rate) && rate > 0 ? rate : 1;
    for (const item of controlledWords) {
      for (const a of item.maskAnimations) {
        a.currentTime = localMs;
        a.playbackRate = safeRate;
        if (playing && localMs < timeline.totalDurationMs) {
          a.play();
        } else {
          a.pause();
        }
      }
      for (const a of item.elementAnimations) {
        a.currentTime = localMs;
        a.playbackRate = safeRate;
        if (playing && localMs < timeline.totalDurationMs) {
          a.play();
        } else {
          a.pause();
        }
      }
    }
  };

  return {
    get ready() {
      return ready;
    },
    enable(timeMs: number, playing: boolean, playbackRate: number) {
      isEnabled = true;
      applyTime(timeMs, playing, playbackRate);
    },
    disable(timeMs: number, playbackRate: number) {
      isEnabled = false;
      const localMs = clampLocalTime(timeMs);
      const safeRate = Number.isFinite(playbackRate) && playbackRate > 0 ? playbackRate : 1;
      for (const item of controlledWords) {
        for (const a of item.elementAnimations) {
          if (a.id === "float-word") {
            a.playbackRate = -safeRate;
            a.play();
          } else {
            a.pause();
          }
        }
        for (const a of item.maskAnimations) {
          a.currentTime = localMs;
          a.pause();
        }
      }
    },
    syncTime(timeMs: number, playing: boolean, playbackRate: number) {
      applyTime(timeMs, isEnabled && playing, playbackRate);
    },
    setPlaying(playing: boolean, timeMs: number, playbackRate: number) {
      if (!isEnabled) return;
      applyTime(timeMs, playing, playbackRate);
    },
    setPlaybackRate(playbackRate: number) {
      setPlaybackRateInternal(playbackRate);
    },
    dispose() {
      for (const ani of allAnimations) {
        try {
          ani.cancel();
        } catch {
          // 忽略已销毁动画
        }
      }
      allAnimations.length = 0;
      controlledWords.length = 0;
    },
  };
}
