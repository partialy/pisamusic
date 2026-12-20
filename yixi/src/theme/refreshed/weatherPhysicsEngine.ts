import { getSnowCrystalAtlas, quantizeHexRotationStep } from "./sprites";
import type { RefreshedWeatherEffect } from "./types";

export const WEATHER_FIELD_BINS = 180;
const MAX_SNOW_HEIGHT = 15.5;
const MAX_FROST_DEPTH = 64;

interface UpperRainDrop {
  x: number;
  y: number;
  depth: number;
  len: number;
  vy: number;
  alpha: number;
  width: number;
}

interface UpperSnowFlake {
  x: number;
  y: number;
  depth: number;
  size: number;
  vy: number;
  swayAmp: number;
  swayFreq: number;
  phase: number;
  rot: number;
  rotSpd: number;
  sprite: number;
}

interface AmbientDot {
  x: number;
  y: number;
  depth: number;
  r: number;
  vx: number;
  vy: number;
  phase: number;
}

interface HangingBead {
  x: number;
  r: number;
  maxR: number;
  growRate: number;
}

interface TrailPoint {
  x: number;
  y: number;
  r: number;
  a: number;
}

interface SeepRivulet {
  x: number;
  y: number;
  r: number;
  vy: number;
  vx: number;
  wigglePhase: number;
  stickTimer: number;
  stuck: boolean;
  trail: TrailPoint[];
  lastTrailY: number;
  done: boolean;
  fade: number;
}

interface StaticGlassBead {
  x: number;
  y: number;
  r: number;
  alpha: number;
}

export interface SillSplash {
  x: number;
  age: number;
  maxAge: number;
  r: number;
}

export interface SnowPuff {
  x: number;
  y: number;
  vx: number;
  vy: number;
  r: number;
  age: number;
  maxAge: number;
}

interface FrostBranch {
  x1: number;
  y1: number;
  x2: number;
  y2: number;
  tStart: number;
  tEnd: number;
  lw: number;
}

interface FrostFern {
  rootX: number;
  maxLen: number;
  branches: FrostBranch[];
  glintPhase: number;
}

/**
 * 焕新模式全窗与玻璃窗迷你播放器物理联动引擎：
 * - 雨天：业务区斜雨砸在进度条上沿 -> 顶边溅花 -> 水池汇聚 -> 顶边挂珠 -> 沿玻璃窗蜿蜒渗流；
 * - 雪天：业务区飘雪落在进度条上沿 -> 180 格高度场积雪 -> 玻璃窗自上而下蔓延冰霜与分叉冰枝窗花；
 * - 切歌时不重置积雪与水痕，仅在切换天气类型或用户主动融雪/擦窗时重置。
 */
export class RefreshedWeatherPhysicsEngine {
  readonly snowDrift = new Float32Array(WEATHER_FIELD_BINS);
  readonly frostDepth = new Float32Array(WEATHER_FIELD_BINS);
  readonly sillPools = new Float32Array(WEATHER_FIELD_BINS);
  readonly frostNoise = new Float32Array(WEATHER_FIELD_BINS);
  readonly sillSplashes: SillSplash[] = [];
  readonly snowPuffs: SnowPuff[] = [];

  private currentEffect: RefreshedWeatherEffect = "none";
  private currentDensity = 85;
  private upperRain: UpperRainDrop[] = [];
  private upperSnow: UpperSnowFlake[] = [];
  private upperAmbient: AmbientDot[] = [];
  private barAmbient: AmbientDot[] = [];
  private hangingBeads: HangingBead[] = [];
  private seepRivulets: SeepRivulet[] = [];
  private staticGlassBeads: StaticGlassBead[] = [];
  private frostFerns: FrostFern[] = [];
  private frostCacheCanvas: HTMLCanvasElement | null = null;
  private frostCacheCtx: CanvasRenderingContext2D | null = null;
  private frostCacheW = 0;
  private frostCacheH = 0;
  private frostCacheDpr = 0;
  private frostCacheSum = -1;
  private frostCacheDirty = true;
  private frostLastBakeTime = -1;
  private rainStaticCacheCanvas: HTMLCanvasElement | null = null;
  private rainStaticCacheW = 0;
  private rainStaticCacheH = 0;
  private rainStaticCacheDpr = 0;
  private rainStaticDirty = true;
  private hangingBeadSprite: HTMLCanvasElement | null = null;
  private rivuletDropSprite: HTMLCanvasElement | null = null;
  private barBubbleSprite: HTMLCanvasElement | null = null;
  private rivuletTrailGrad: CanvasGradient | null = null;
  private rivuletTrailGradH = 0;
  private rivuletTrailGradCtx: CanvasRenderingContext2D | null = null;
  private rand: () => number;

  constructor(rng: () => number = Math.random) {
    this.rand = rng;
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      const x = i / WEATHER_FIELD_BINS;
      this.frostNoise[i] =
        0.65 +
        0.24 * Math.sin(x * Math.PI * 11 + 0.5) +
        0.16 * Math.cos(x * Math.PI * 27 + 1.9) +
        0.1 * Math.sin(x * Math.PI * 53 + 0.3);
    }
    this.buildFrostFerns();
    this.seedStaticGlassBeads();
  }

  get effect(): RefreshedWeatherEffect {
    return this.currentEffect;
  }

  get activeRivuletCount(): number {
    return this.seepRivulets.length;
  }

  get hangingBeadCount(): number {
    return this.hangingBeads.length;
  }

  get averageSnowProgress(): number {
    let sum = 0;
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) sum += this.snowDrift[i];
    return Math.min(1, sum / (WEATHER_FIELD_BINS * 12.5));
  }

  configure(effect: RefreshedWeatherEffect, density: number): void {
    const effectChanged = this.currentEffect !== effect;
    const densityChanged = this.currentDensity !== density;
    if (!effectChanged && !densityChanged) return;

    this.currentEffect = effect;
    this.currentDensity = density;
    this.rebuildPools();

    if (effectChanged) {
      if (effect === "snow") {
        // 切入下雪时先铺极薄雪尘，让用户立刻看到真实累加与冰冻蔓延
        this.resetSnowAndFrost(0.16);
      } else if (effect === "rain") {
        this.clearRainGlass();
        for (let i = 0; i < 5; i++) {
          this.spawnSeepRivulet(0.08 + this.rand() * 0.84);
        }
      }
    }
  }

  resetSnowAndFrost(level = 0): void {
    const clamped = Math.max(0, Math.min(1, level));
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      if (clamped <= 0) {
        this.snowDrift[i] = 0;
        this.frostDepth[i] = 0;
      } else {
        const wave = 0.78 + 0.22 * Math.sin(i * 0.16) + 0.12 * Math.cos(i * 0.41);
        this.snowDrift[i] = Math.min(MAX_SNOW_HEIGHT, clamped * 13.5 * wave);
        this.frostDepth[i] = Math.min(MAX_FROST_DEPTH, clamped * 54 * this.frostNoise[i]);
      }
    }
    this.snowPuffs.length = 0;
    this.frostCacheDirty = true;
  }

  clearRainGlass(): void {
    this.sillPools.fill(0);
    this.hangingBeads.length = 0;
    this.seepRivulets.length = 0;
    this.sillSplashes.length = 0;
    this.seedStaticGlassBeads();
  }

  burstRainSeepage(count = 8): void {
    for (let i = 0; i < count; i++) {
      const xn = 0.06 + this.rand() * 0.88;
      this.sillSplashes.push({
        x: xn,
        age: 0,
        maxAge: 0.34,
        r: 5 + this.rand() * 5,
      });
      this.spawnSeepRivulet(xn, 2.5 + this.rand() * 1.9);
    }
  }

  brushSnowAt(xNorm: number): void {
    if (this.currentEffect !== "snow") return;
    const center = Math.floor(Math.max(0, Math.min(0.999, xNorm)) * WEATHER_FIELD_BINS);
    for (let k = -5; k <= 5; k++) {
      const b = center + k;
      if (b >= 0 && b < WEATHER_FIELD_BINS && this.snowDrift[b] > 1.0) {
        const factor = 1 - Math.abs(k) / 6;
        const removed = this.snowDrift[b] * 0.28 * factor;
        this.snowDrift[b] = Math.max(0, this.snowDrift[b] - removed);
        if (removed > 0.32 && this.snowPuffs.length < 48) {
          this.snowPuffs.push({
            x: b / WEATHER_FIELD_BINS,
            y: 20 - this.snowDrift[b],
            vx: (this.rand() - 0.5) * 48,
            vy: -22 - this.rand() * 36,
            r: 1.4 + this.rand() * 2.2,
            age: 0,
            maxAge: 0.5 + this.rand() * 0.3,
          });
        }
      }
    }
  }

  /**
   * 步进一帧物理状态（与渲染解耦，可直接在 Node Vitest 中确定性测试）
   */
  step(dt: number, simTime: number, activeMotion: boolean, upperWeatherEnabled: boolean): void {
    if (!activeMotion || this.currentEffect === "none") return;

    if (this.currentEffect === "rain") {
      this.stepRain(dt, upperWeatherEnabled);
    } else if (this.currentEffect === "snow") {
      this.stepSnow(dt, simTime, upperWeatherEnabled);
    } else if (this.currentEffect === "bubbles") {
      this.stepBubbles(dt, simTime, upperWeatherEnabled);
    } else if (this.currentEffect === "stardust") {
      this.stepStardust(dt, upperWeatherEnabled);
    }

    for (let i = this.sillSplashes.length - 1; i >= 0; i--) {
      this.sillSplashes[i].age += dt;
      if (this.sillSplashes[i].age >= this.sillSplashes[i].maxAge) {
        this.sillSplashes.splice(i, 1);
      }
    }
    for (let i = this.snowPuffs.length - 1; i >= 0; i--) {
      const pf = this.snowPuffs[i];
      pf.age += dt;
      if (pf.age >= pf.maxAge) {
        this.snowPuffs.splice(i, 1);
        continue;
      }
      pf.y += pf.vy * dt;
      pf.vy += 90 * dt;
    }
  }

  /**
   * 仅直接向指定归一化位置投递一次雨滴撞击（方便测试和外部触发）
   */
  depositRainImpact(xNorm: number, depth = 0.7): void {
    const impactX = Math.max(0.01, Math.min(0.99, xNorm));
    if (depth > 0.3 && this.sillSplashes.length < 44) {
      this.sillSplashes.push({
        x: impactX,
        age: 0,
        maxAge: 0.28 + depth * 0.14,
        r: 4 + depth * 6,
      });
    }
    const bin = Math.min(WEATHER_FIELD_BINS - 1, Math.max(0, Math.floor(impactX * WEATHER_FIELD_BINS)));
    this.sillPools[bin] += 0.36 + depth * 0.44;
    if (this.sillPools[bin] >= 1.0) {
      this.sillPools[bin] = 0;
      if (this.hangingBeads.length < 28) {
        this.hangingBeads.push({
          x: impactX,
          r: 1.4 + this.rand() * 1.1,
          maxR: 2.6 + this.rand() * 2.0,
          growRate: 0.65 + this.rand() * 0.85,
        });
      } else {
        this.spawnSeepRivulet(impactX);
      }
    }
  }

  /**
   * 仅直接向指定归一化位置投递一片落雪（方便测试和外部触发）
   */
  depositSnowFlake(xNorm: number, depth = 0.7): void {
    const landX = Math.max(0.005, Math.min(0.995, xNorm));
    const bin = Math.min(WEATHER_FIELD_BINS - 1, Math.max(0, Math.floor(landX * WEATHER_FIELD_BINS)));
    const mass = 0.32 + depth * 0.5;
    for (let k = -3; k <= 3; k++) {
      const b = bin + k;
      if (b >= 0 && b < WEATHER_FIELD_BINS) {
        const wK = Math.exp(-(k * k) / 4.2);
        this.snowDrift[b] = Math.min(MAX_SNOW_HEIGHT, this.snowDrift[b] + mass * wK);
      }
    }
  }

  renderUpperWeather(
    ctx: CanvasRenderingContext2D,
    w: number,
    h: number,
    simTime: number,
    upperWeatherEnabled: boolean
  ): void {
    ctx.clearRect(0, 0, w, h);
    if (!upperWeatherEnabled || this.currentEffect === "none" || w < 2 || h < 2) return;

    if (this.currentEffect === "rain") {
      const slope = -0.14;
      ctx.lineCap = "round";
      const tiers: Array<{ maxDepth: number; color: string; width: number }> = [
        { maxDepth: 0.35, color: "rgba(186, 230, 255, 0.22)", width: 0.85 },
        { maxDepth: 0.72, color: "rgba(210, 240, 255, 0.34)", width: 1.15 },
        { maxDepth: 1.01, color: "rgba(235, 249, 255, 0.48)", width: 1.5 },
      ];
      let minDepth = -0.01;
      for (const tier of tiers) {
        ctx.strokeStyle = tier.color;
        ctx.lineWidth = tier.width;
        ctx.beginPath();
        for (const p of this.upperRain) {
          if (p.depth <= minDepth || p.depth > tier.maxDepth) continue;
          const px = p.x * w;
          const py = p.y * h;
          const dx = slope * p.len;
          const dy = p.len;
          ctx.moveTo(px - dx, py - dy);
          ctx.lineTo(px, py);
        }
        ctx.stroke();
        minDepth = tier.maxDepth;
      }
    } else if (this.currentEffect === "snow") {
      const atlas = getSnowCrystalAtlas();
      // 远中景雪粒按 3 档透明度合批 fill()，大幅降低每帧 Canvas 调用数
      const dotBuckets: Array<{ min: number; max: number; fill: string }> = [
        { min: -0.01, max: 0.25, fill: "rgba(238, 248, 255, 0.30)" },
        { min: 0.25, max: 0.5, fill: "rgba(238, 248, 255, 0.46)" },
        { min: 0.5, max: 0.7, fill: "rgba(238, 248, 255, 0.62)" },
      ];
      for (const bucket of dotBuckets) {
        ctx.fillStyle = bucket.fill;
        ctx.beginPath();
        for (const p of this.upperSnow) {
          if (p.depth <= bucket.min || p.depth > bucket.max) continue;
          const px = p.x * w;
          const py = p.y * h;
          const rad = p.size * 0.5;
          ctx.moveTo(px + rad, py);
          ctx.arc(px, py, rad, 0, Math.PI * 2);
        }
        ctx.fill();
      }
      // 前景六角雪晶：单张 Sprite Atlas (ImageBitmap) 绘制，单纹理绑定零旋转
      if (atlas) {
        const src = atlas.source;
        const cs = atlas.cellSize;
        const variants = atlas.variants;
        ctx.globalAlpha = 0.62;
        for (const p of this.upperSnow) {
          if (p.depth <= 0.7 || p.depth > 0.85) continue;
          const half = p.size * 0.5;
          const step = quantizeHexRotationStep(p.rot);
          ctx.drawImage(
            src,
            step * cs,
            (p.sprite % variants) * cs,
            cs,
            cs,
            p.x * w - half,
            p.y * h - half,
            p.size,
            p.size
          );
        }
        ctx.globalAlpha = 0.72;
        for (const p of this.upperSnow) {
          if (p.depth <= 0.85) continue;
          const half = p.size * 0.5;
          const step = quantizeHexRotationStep(p.rot);
          ctx.drawImage(
            src,
            step * cs,
            (p.sprite % variants) * cs,
            cs,
            cs,
            p.x * w - half,
            p.y * h - half,
            p.size,
            p.size
          );
        }
        ctx.globalAlpha = 1;
      }
    } else if (this.currentEffect === "bubbles") {
      ctx.strokeStyle = "#a5f3fc";
      ctx.lineWidth = 0.9;
      for (let tier = 0; tier < 2; tier++) {
        let started = false;
        for (const p of this.upperAmbient) {
          const isFront = p.depth > 0.5;
          if ((tier === 1) !== isFront) continue;
          if (!started) {
            ctx.beginPath();
            started = true;
          }
          const px = p.x * w;
          const py = p.y * h;
          ctx.moveTo(px + p.r, py);
          ctx.arc(px, py, p.r, 0, Math.PI * 2);
        }
        if (started) {
          ctx.globalAlpha = tier === 1 ? 0.54 : 0.36;
          ctx.stroke();
        }
      }
      ctx.globalAlpha = 1;
    } else if (this.currentEffect === "stardust") {
      const hues = ["#c4b5fd", "#fde68a"];
      const alphas = [0.22, 0.45];
      for (let hIdx = 0; hIdx < 2; hIdx++) {
        ctx.fillStyle = hues[hIdx];
        for (let aIdx = 0; aIdx < 2; aIdx++) {
          let started = false;
          for (const p of this.upperAmbient) {
            const pHue = p.depth > 0.6 ? 1 : 0;
            if (pHue !== hIdx) continue;
            const tw = 0.25 + 0.65 * (0.5 + 0.5 * Math.sin(simTime * 2.5 + p.phase));
            const pAlpha = tw < 0.55 ? 0 : 1;
            if (pAlpha !== aIdx) continue;
            if (!started) {
              ctx.beginPath();
              started = true;
            }
            const px = p.x * w;
            const py = p.y * h;
            ctx.moveTo(px + p.r, py);
            ctx.arc(px, py, p.r, 0, Math.PI * 2);
          }
          if (started) {
            ctx.globalAlpha = alphas[aIdx];
            ctx.fill();
          }
        }
      }
      ctx.globalAlpha = 1;
    }
  }

  renderBarGlassFx(
    ctx: CanvasRenderingContext2D,
    w: number,
    h: number,
    simTime: number,
    tint: string
  ): void {
    ctx.clearRect(0, 0, w, h);
    if (this.currentEffect === "none" || w < 2 || h < 2) return;

    if (this.currentEffect === "rain") {
      this.renderRainGlass(ctx, w, h);
    } else if (this.currentEffect === "snow") {
      this.renderFrozenGlass(ctx, w, h, simTime);
    } else if (this.currentEffect === "bubbles") {
      const sprite = this.ensureBarBubbleSprite();
      for (const p of this.barAmbient) {
        const px = p.x * w;
        const py = p.y * h;
        const a = 0.64 * (0.35 + p.depth * 0.65);
        if (sprite) {
          ctx.globalAlpha = a;
          const d = p.r * 2.25;
          ctx.drawImage(sprite, px - d * 0.5, py - d * 0.5, d, d);
        } else {
          ctx.fillStyle = `rgba(165, 243, 252, ${a * 0.5})`;
          ctx.beginPath();
          ctx.arc(px, py, p.r, 0, Math.PI * 2);
          ctx.fill();
        }
      }
      ctx.globalAlpha = 1;
    } else if (this.currentEffect === "stardust") {
      const hues = ["#a78bfa", "#f59e0b"];
      const alphas = [0.28, 0.56];
      for (let hIdx = 0; hIdx < 2; hIdx++) {
        ctx.fillStyle = hues[hIdx];
        for (let aIdx = 0; aIdx < 2; aIdx++) {
          let started = false;
          for (const p of this.barAmbient) {
            const pHue = p.depth > 0.6 ? 1 : 0;
            if (pHue !== hIdx) continue;
            const tw = 0.3 + 0.7 * (0.5 + 0.5 * Math.sin(simTime * 3 + p.phase));
            const pAlpha = tw < 0.6 ? 0 : 1;
            if (pAlpha !== aIdx) continue;
            if (!started) {
              ctx.beginPath();
              started = true;
            }
            const px = p.x * w;
            const py = p.y * h;
            ctx.moveTo(px + p.r, py);
            ctx.arc(px, py, p.r, 0, Math.PI * 2);
          }
          if (started) {
            ctx.globalAlpha = alphas[aIdx];
            ctx.fill();
          }
        }
      }
      ctx.globalAlpha = 1;
    }
  }

  private ensureRainStaticCache(w: number, h: number): HTMLCanvasElement | null {
    if (typeof document === "undefined") return null;
    const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
    const pw = Math.max(2, Math.round(w * dpr));
    const ph = Math.max(2, Math.round(h * dpr));
    if (!this.rainStaticCacheCanvas) {
      this.rainStaticCacheCanvas = document.createElement("canvas");
      this.rainStaticDirty = true;
    }
    if (
      this.rainStaticCacheCanvas.width !== pw ||
      this.rainStaticCacheCanvas.height !== ph ||
      this.rainStaticCacheDpr !== dpr
    ) {
      this.rainStaticCacheCanvas.width = pw;
      this.rainStaticCacheCanvas.height = ph;
      this.rainStaticCacheW = w;
      this.rainStaticCacheH = h;
      this.rainStaticCacheDpr = dpr;
      this.rainStaticDirty = true;
    }
    if (this.rainStaticDirty) {
      const cctx = this.rainStaticCacheCanvas.getContext("2d");
      if (cctx) {
        cctx.setTransform(dpr, 0, 0, dpr, 0, 0);
        cctx.clearRect(0, 0, w, h);
        const mist = cctx.createLinearGradient(0, 0, 0, 26);
        mist.addColorStop(0, "rgba(186, 230, 255, 0.22)");
        mist.addColorStop(0.55, "rgba(125, 211, 252, 0.06)");
        mist.addColorStop(1, "rgba(125, 211, 252, 0)");
        cctx.fillStyle = mist;
        cctx.fillRect(0, 0, w, 26);

        for (const b of this.staticGlassBeads) {
          const bx = b.x * w;
          const by = b.y * h;
          const g = cctx.createRadialGradient(bx - b.r * 0.3, by - b.r * 0.3, 0.2, bx, by, b.r);
          g.addColorStop(0, `rgba(255, 255, 255, ${b.alpha * 0.95})`);
          g.addColorStop(0.55, `rgba(186, 230, 255, ${b.alpha * 0.14})`);
          g.addColorStop(1, `rgba(186, 235, 255, ${b.alpha * 0.55})`);
          cctx.fillStyle = g;
          cctx.beginPath();
          cctx.arc(bx, by, b.r, 0, Math.PI * 2);
          cctx.fill();
        }
      }
      this.rainStaticDirty = false;
    }
    return this.rainStaticCacheCanvas;
  }

  private ensureHangingBeadSprite(): HTMLCanvasElement | null {
    if (this.hangingBeadSprite) return this.hangingBeadSprite;
    if (typeof document === "undefined") return null;
    const size = 64;
    const c = document.createElement("canvas");
    c.width = size;
    c.height = size;
    const sctx = c.getContext("2d");
    if (!sctx) return null;
    const cx = size * 0.5;
    const cy = size * 0.5;
    const r = size * 0.44;
    const hg = sctx.createRadialGradient(cx - r * 0.28, cy - r * 0.25, 1.5, cx, cy, r);
    hg.addColorStop(0, "rgba(255, 255, 255, 0.92)");
    hg.addColorStop(0.55, "rgba(125, 211, 252, 0.24)");
    hg.addColorStop(1, "rgba(205, 244, 255, 0.78)");
    sctx.fillStyle = hg;
    sctx.beginPath();
    sctx.ellipse(cx, cy, r * 1.08, r * 0.88, 0, 0, Math.PI * 2);
    sctx.fill();
    this.hangingBeadSprite = c;
    return c;
  }

  private ensureRivuletDropSprite(): HTMLCanvasElement | null {
    if (this.rivuletDropSprite) return this.rivuletDropSprite;
    if (typeof document === "undefined") return null;
    const size = 64;
    const c = document.createElement("canvas");
    c.width = size;
    c.height = size;
    const sctx = c.getContext("2d");
    if (!sctx) return null;
    const cx = size * 0.5;
    const cy = size * 0.5;
    const r = size * 0.40;
    sctx.fillStyle = "rgba(0, 10, 24, 0.28)";
    sctx.beginPath();
    sctx.ellipse(cx + 2, cy + 3.5, r * 0.88, r * 1.08, 0, 0, Math.PI * 2);
    sctx.fill();

    const dg = sctx.createRadialGradient(cx - r * 0.28, cy - r * 0.3, 1.5, cx, cy, r * 1.06);
    dg.addColorStop(0, "rgba(255, 255, 255, 0.94)");
    dg.addColorStop(0.38, "rgba(186, 236, 255, 0.2)");
    dg.addColorStop(0.78, "rgba(56, 189, 248, 0.26)");
    dg.addColorStop(1, "rgba(230, 249, 255, 0.88)");
    sctx.fillStyle = dg;
    sctx.beginPath();
    sctx.ellipse(cx, cy, r * 0.88, r * 1.08, 0, 0, Math.PI * 2);
    sctx.fill();

    sctx.strokeStyle = "rgba(255, 255, 255, 0.92)";
    sctx.lineWidth = 2.6;
    sctx.beginPath();
    sctx.arc(cx, cy + r * 0.14, r * 0.62, 0.35, Math.PI - 0.35);
    sctx.stroke();
    this.rivuletDropSprite = c;
    return c;
  }

  private ensureBarBubbleSprite(): HTMLCanvasElement | null {
    if (this.barBubbleSprite) return this.barBubbleSprite;
    if (typeof document === "undefined") return null;
    const size = 64;
    const c = document.createElement("canvas");
    c.width = size;
    c.height = size;
    const sctx = c.getContext("2d");
    if (!sctx) return null;
    const cx = size * 0.5;
    const cy = size * 0.5;
    const r = size * 0.44;
    const g = sctx.createRadialGradient(cx - r * 0.3, cy - r * 0.3, 1.5, cx, cy, r);
    g.addColorStop(0, "rgba(255, 255, 255, 1)");
    g.addColorStop(0.65, "rgba(56, 217, 245, 0.16)");
    g.addColorStop(1, "rgba(165, 243, 252, 0.82)");
    sctx.fillStyle = g;
    sctx.beginPath();
    sctx.arc(cx, cy, r, 0, Math.PI * 2);
    sctx.fill();
    sctx.strokeStyle = "rgba(216, 250, 255, 0.62)";
    sctx.lineWidth = 2.2;
    sctx.stroke();
    this.barBubbleSprite = c;
    return c;
  }

  private renderRainGlass(ctx: CanvasRenderingContext2D, w: number, h: number): void {
    // 1. 静态顶部水雾 + 64 颗静止水珠离屏烘焙（每帧仅 1 次 drawImage）
    const staticLayer = this.ensureRainStaticCache(w, h);
    if (staticLayer) {
      ctx.drawImage(staticLayer, 0, 0, w, h);
    }

    // 2. 顶部挂珠：复用预烘焙精灵图（零渐变创建）
    const hangSprite = this.ensureHangingBeadSprite();
    if (hangSprite && this.hangingBeads.length > 0) {
      for (const hb of this.hangingBeads) {
        const hx = hb.x * w;
        const hy = Math.min(4.5, hb.r * 0.72);
        const dw = hb.r * 2.35;
        const dh = hb.r * 2.05;
        ctx.drawImage(hangSprite, hx - dw * 0.5, hy - dh * 0.5, dw, dh);
      }
    }

    if (this.seepRivulets.length === 0) return;

    // 3. 纵向水痕渐变缓存（仅在 ctx 或高度变化时创建）
    if (!this.rivuletTrailGrad || this.rivuletTrailGradH !== h || this.rivuletTrailGradCtx !== ctx) {
      const grad = ctx.createLinearGradient(0, 0, 0, h);
      grad.addColorStop(0, "rgba(210, 242, 255, 0.06)");
      grad.addColorStop(0.5, "rgba(196, 240, 255, 0.42)");
      grad.addColorStop(1, "rgba(245, 252, 255, 0.68)");
      this.rivuletTrailGrad = grad;
      this.rivuletTrailGradH = h;
      this.rivuletTrailGradCtx = ctx;
    }

    ctx.lineCap = "round";
    ctx.lineJoin = "round";

    // 阴影轨 + 高光轨绘制，同时把所有残留微水珠合批到单个 path 一次 fill
    const microBeads: Array<{ x: number; y: number; r: number }> = [];
    for (const rv of this.seepRivulets) {
      if (rv.trail.length <= 1) continue;
      ctx.strokeStyle = "rgba(0, 12, 28, 0.34)";
      ctx.lineWidth = rv.r * 0.78;
      ctx.beginPath();
      for (let idx = 0; idx < rv.trail.length; idx++) {
        const pt = rv.trail[idx];
        if (idx === 0) ctx.moveTo(pt.x * w + 0.9, pt.y * h);
        else ctx.lineTo(pt.x * w + 0.9, pt.y * h);
      }
      if (!rv.done) ctx.lineTo(rv.x * w + 0.9, rv.y * h);
      ctx.stroke();

      ctx.strokeStyle = this.rivuletTrailGrad;
      ctx.lineWidth = Math.max(0.85, rv.r * 0.42);
      ctx.beginPath();
      for (let idx = 0; idx < rv.trail.length; idx++) {
        const pt = rv.trail[idx];
        if (idx === 0) ctx.moveTo(pt.x * w, pt.y * h);
        else ctx.lineTo(pt.x * w, pt.y * h);
      }
      if (!rv.done) ctx.lineTo(rv.x * w, rv.y * h);
      ctx.stroke();

      for (let j = 0; j < rv.trail.length; j += 2) {
        const pt = rv.trail[j];
        microBeads.push({ x: pt.x * w, y: pt.y * h, r: Math.max(0.7, pt.r * 0.55) });
      }
    }

    if (microBeads.length > 0) {
      ctx.fillStyle = "rgba(225, 246, 255, 0.38)";
      ctx.beginPath();
      for (let i = 0; i < microBeads.length; i++) {
        const mb = microBeads[i];
        ctx.moveTo(mb.x + mb.r, mb.y);
        ctx.arc(mb.x, mb.y, mb.r, 0, Math.PI * 2);
      }
      ctx.fill();
    }

    // 4. 下滑水珠头部：复用预烘焙精灵图
    const dropSprite = this.ensureRivuletDropSprite();
    if (dropSprite) {
      for (const rv of this.seepRivulets) {
        if (rv.done) continue;
        const dx = rv.x * w;
        const dy = rv.y * h;
        const scale = rv.stuck ? 1.0 : 1.15;
        const dw = rv.r * 2.5;
        const dh = rv.r * 2.6 * scale;
        ctx.drawImage(dropSprite, dx - dw * 0.5, dy - dh * 0.5, dw, dh);
      }
    }
  }

  private bakeFrozenGlassCache(w: number, h: number, maxFreeze: number): void {
    if (typeof document === "undefined") return;
    const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
    const pw = Math.max(2, Math.round(w * dpr));
    const ph = Math.max(2, Math.round(h * dpr));

    if (!this.frostCacheCanvas) {
      this.frostCacheCanvas = document.createElement("canvas");
    }
    if (
      this.frostCacheCanvas.width !== pw ||
      this.frostCacheCanvas.height !== ph ||
      this.frostCacheDpr !== dpr
    ) {
      this.frostCacheCanvas.width = pw;
      this.frostCacheCanvas.height = ph;
      this.frostCacheW = w;
      this.frostCacheH = h;
      this.frostCacheDpr = dpr;
      this.frostCacheCtx = this.frostCacheCanvas.getContext("2d");
    }
    const c = this.frostCacheCtx;
    if (!c) return;

    c.setTransform(dpr, 0, 0, dpr, 0, 0);
    c.clearRect(0, 0, w, h);

    // 1. 结霜冰面轮廓与顶边冰缘
    c.beginPath();
    c.moveTo(0, 0);
    c.lineTo(w, 0);
    for (let i = WEATHER_FIELD_BINS - 1; i >= 0; i--) {
      c.lineTo((i / (WEATHER_FIELD_BINS - 1)) * w, this.frostDepth[i]);
    }
    c.closePath();

    const iceFill = c.createLinearGradient(0, 0, 0, Math.max(14, maxFreeze + 8));
    iceFill.addColorStop(0, "rgba(205, 236, 255, 0.44)");
    iceFill.addColorStop(0.35, "rgba(155, 212, 255, 0.26)");
    iceFill.addColorStop(0.78, "rgba(125, 195, 255, 0.12)");
    iceFill.addColorStop(1, "rgba(186, 230, 255, 0)");
    c.fillStyle = iceFill;
    c.fill();

    c.beginPath();
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      const x = (i / (WEATHER_FIELD_BINS - 1)) * w;
      const y = this.frostDepth[i];
      if (i === 0) c.moveTo(x, y);
      else c.lineTo(x, y);
    }
    c.strokeStyle = "rgba(218, 244, 255, 0.42)";
    c.lineWidth = 1.2;
    c.stroke();

    const sillIce = c.createLinearGradient(0, 0, 0, 12);
    const rimAlpha = Math.min(1, maxFreeze / 28);
    sillIce.addColorStop(0, `rgba(240, 250, 255, ${0.56 * rimAlpha})`);
    sillIce.addColorStop(1, "rgba(200, 235, 255, 0)");
    c.fillStyle = sillIce;
    c.fillRect(0, 0, w, 12);

    // 2. 将 44 株分叉冰枝窗花按线宽合并为 3 次 stroke() 批处理绘制（替代 ~1200 次独立 stroke）
    c.lineCap = "round";
    const widthTiers: Array<{ min: number; max: number; lw: number; stroke: string }> = [
      { min: 1.05, max: 2.5, lw: 1.25, stroke: "rgba(228, 248, 255, 0.56)" },
      { min: 0.72, max: 1.05, lw: 0.9, stroke: "rgba(224, 246, 255, 0.48)" },
      { min: 0, max: 0.72, lw: 0.65, stroke: "rgba(218, 244, 255, 0.40)" },
    ];
    for (const tier of widthTiers) {
      c.lineWidth = tier.lw;
      c.strokeStyle = tier.stroke;
      c.beginPath();
      for (const fern of this.frostFerns) {
        const bin = Math.min(
          WEATHER_FIELD_BINS - 1,
          Math.max(0, Math.floor(fern.rootX * WEATHER_FIELD_BINS))
        );
        const localDepth = this.frostDepth[bin];
        const progress = Math.max(0, Math.min(1, localDepth / fern.maxLen));
        if (progress < 0.05) continue;
        const rx = fern.rootX * w;
        for (const br of fern.branches) {
          if (br.lw <= tier.min || br.lw > tier.max) continue;
          if (progress <= br.tStart) continue;
          const segP = Math.min(1, (progress - br.tStart) / Math.max(0.01, br.tEnd - br.tStart));
          const ex = br.x1 + (br.x2 - br.x1) * segP;
          const ey = br.y1 + (br.y2 - br.y1) * segP;
          c.moveTo(rx + br.x1, br.y1);
          c.lineTo(rx + ex, ey);
        }
      }
      c.stroke();
    }
  }

  private renderFrozenGlass(ctx: CanvasRenderingContext2D, w: number, h: number, t: number): void {
    let maxFreeze = 0;
    let sumFreeze = 0;
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      const fd = this.frostDepth[i];
      sumFreeze += fd;
      if (fd > maxFreeze) maxFreeze = fd;
    }
    if (maxFreeze <= 0.6) return;

    const sizeChanged = this.frostCacheW !== w || this.frostCacheH !== h;
    const frostDelta = Math.abs(sumFreeze - this.frostCacheSum);
    const bakeIntervalElapsed = this.frostLastBakeTime < 0 || t - this.frostLastBakeTime >= 0.14;
    if (
      !this.frostCacheCanvas ||
      sizeChanged ||
      this.frostCacheDirty ||
      (frostDelta > 8 && bakeIntervalElapsed)
    ) {
      this.bakeFrozenGlassCache(w, h, maxFreeze);
      this.frostCacheSum = sumFreeze;
      this.frostCacheDirty = false;
      this.frostLastBakeTime = t;
    }

    if (this.frostCacheCanvas) {
      ctx.drawImage(this.frostCacheCanvas, 0, 0, w, h);
    }

    // 仅少量闪烁冰晶点按 2 档亮度合批绘制
    ctx.fillStyle = "rgba(255, 255, 255, 0.38)";
    ctx.beginPath();
    for (let i = 0; i < 36; i++) {
      const ix = ((i * 97.3) % 100) / 100;
      const bin = Math.min(WEATHER_FIELD_BINS - 1, Math.floor(ix * WEATHER_FIELD_BINS));
      const fd = this.frostDepth[bin];
      if (fd < 8) continue;
      const gl = 0.2 + 0.8 * Math.pow(0.5 + 0.5 * Math.sin(t * 3.1 + i * 1.7), 3);
      if (gl >= 0.6) continue;
      const iy = (((i * 37.7) % 100) / 100) * (fd * 0.85);
      const rad = 0.9 + gl * 0.8;
      const px = ix * w;
      ctx.moveTo(px + rad, iy);
      ctx.arc(px, iy, rad, 0, Math.PI * 2);
    }
    ctx.fill();

    ctx.fillStyle = "rgba(255, 255, 255, 0.78)";
    ctx.beginPath();
    for (let i = 0; i < 36; i++) {
      const ix = ((i * 97.3) % 100) / 100;
      const bin = Math.min(WEATHER_FIELD_BINS - 1, Math.floor(ix * WEATHER_FIELD_BINS));
      const fd = this.frostDepth[bin];
      if (fd < 8) continue;
      const gl = 0.2 + 0.8 * Math.pow(0.5 + 0.5 * Math.sin(t * 3.1 + i * 1.7), 3);
      if (gl < 0.6) continue;
      const iy = (((i * 37.7) % 100) / 100) * (fd * 0.85);
      const rad = 1.0 + gl * 0.85;
      const px = ix * w;
      ctx.moveTo(px + rad, iy);
      ctx.arc(px, iy, rad, 0, Math.PI * 2);
    }
    ctx.fill();
  }

  private stepRain(dt: number, upperWeatherEnabled: boolean): void {
    const slope = -0.14;
    if (upperWeatherEnabled) {
      for (const p of this.upperRain) {
        p.y += p.vy * dt;
        p.x += slope * p.vy * dt;
        if (p.y >= 1.0) {
          this.depositRainImpact(p.x, p.depth);
          p.y = -0.05 - this.rand() * 0.1;
          p.x = this.rand() * 1.18 - 0.05;
        }
        if (p.x < -0.1) p.x += 1.2;
        if (p.x > 1.15) p.x -= 1.2;
      }
    } else if (this.rand() < dt * 2.2) {
      // 即使关闭上方业务区落雨，底栏仍保留轻柔渗水氛围
      this.depositRainImpact(0.05 + this.rand() * 0.9, 0.6);
    }

    for (let i = this.hangingBeads.length - 1; i >= 0; i--) {
      const hb = this.hangingBeads[i];
      hb.r += hb.growRate * dt;
      if (hb.r >= hb.maxR) {
        this.spawnSeepRivulet(hb.x, hb.r * 0.95);
        this.hangingBeads.splice(i, 1);
      }
    }

    for (let i = this.seepRivulets.length - 1; i >= 0; i--) {
      const rv = this.seepRivulets[i];
      if (!rv.done) {
        rv.stickTimer -= dt;
        if (rv.stickTimer <= 0) {
          rv.stuck = !rv.stuck;
          rv.stickTimer = rv.stuck ? 0.18 + this.rand() * 0.45 : 0.35 + this.rand() * 0.9;
        }
        if (!rv.stuck) {
          const accel = 0.85 + rv.y * 0.95;
          rv.y += rv.vy * accel * dt;
          rv.x += (rv.vx + Math.sin(rv.y * 22 + rv.wigglePhase) * 0.005) * dt;
          if (rv.y - rv.lastTrailY > 0.032) {
            rv.lastTrailY = rv.y;
            rv.trail.push({
              x: rv.x,
              y: rv.y,
              r: rv.r * (0.34 + this.rand() * 0.16),
              a: 0.76,
            });
          }
          if (rv.y > 1.06) rv.done = true;
        }
      } else {
        rv.fade -= dt * 0.42;
      }
      for (let j = rv.trail.length - 1; j >= 0; j--) {
        rv.trail[j].a -= dt * (rv.done ? 0.36 : 0.14);
        if (rv.trail[j].a <= 0.02) rv.trail.splice(j, 1);
      }
      if (rv.done && rv.trail.length === 0) {
        this.seepRivulets.splice(i, 1);
      }
    }
  }

  private stepSnow(dt: number, simTime: number, upperWeatherEnabled: boolean): void {
    if (upperWeatherEnabled) {
      for (const p of this.upperSnow) {
        p.y += p.vy * dt;
        p.x += Math.sin(simTime * p.swayFreq + p.phase) * p.swayAmp * dt;
        p.rot += p.rotSpd * dt;
        if (p.y >= 1.0) {
          this.depositSnowFlake(p.x, p.depth);
          p.y = -0.04 - this.rand() * 0.08;
          p.x = this.rand();
        }
        if (p.x < -0.04) p.x = 1.03;
        if (p.x > 1.04) p.x = -0.03;
      }
    } else if (this.rand() < dt * 3.0) {
      this.depositSnowFlake(this.rand(), 0.6);
    }

    // 邻格平滑扩散 + 随积雪厚度自上而下蔓延冰冻深度
    for (let i = 1; i < WEATHER_FIELD_BINS - 1; i++) {
      const avg = (this.snowDrift[i - 1] + this.snowDrift[i] * 2 + this.snowDrift[i + 1]) * 0.25;
      this.snowDrift[i] += (avg - this.snowDrift[i]) * Math.min(1, dt * 1.4);
      const snowRatio = Math.min(1, this.snowDrift[i] / 12.5);
      const targetFreeze = snowRatio > 0.06 ? snowRatio * 58 * this.frostNoise[i] : 0;
      const rate = targetFreeze > this.frostDepth[i] ? 0.28 : 0.55;
      this.frostDepth[i] += (targetFreeze - this.frostDepth[i]) * Math.min(1, dt * rate);
    }
  }

  private stepBubbles(dt: number, simTime: number, upperWeatherEnabled: boolean): void {
    if (upperWeatherEnabled) {
      for (const p of this.upperAmbient) {
        p.y += p.vy * dt;
        p.x += Math.sin(simTime * 1.4 + p.phase) * 0.008 * dt;
        if (p.y < -0.08) {
          p.y = 1.05;
          p.x = this.rand();
        }
      }
    }
    for (const p of this.barAmbient) {
      p.y += p.vy * dt;
      p.x += Math.sin(simTime * 1.8 + p.phase) * 0.008 * dt;
      if (p.y < -0.1) {
        p.y = 1.1;
        p.x = this.rand();
      }
    }
  }

  private stepStardust(dt: number, upperWeatherEnabled: boolean): void {
    if (upperWeatherEnabled) {
      for (const p of this.upperAmbient) {
        p.x += p.vx * dt;
        p.y += p.vy * dt;
        if (p.x > 1.03) p.x = -0.02;
        if (p.y < -0.03) p.y = 1.02;
      }
    }
    for (const p of this.barAmbient) {
      p.x += p.vx * dt;
      p.y += p.vy * dt;
      if (p.x > 1.03) p.x = -0.02;
      if (p.y < -0.1) p.y = 1.08;
    }
  }

  private spawnSeepRivulet(xNorm: number, initR = 2.4 + this.rand() * 1.8): void {
    if (this.seepRivulets.length > 34) return;
    this.seepRivulets.push({
      x: xNorm,
      y: 0.015,
      r: initR,
      vy: 0.16 + this.rand() * 0.28,
      vx: (this.rand() - 0.5) * 0.008,
      wigglePhase: this.rand() * Math.PI * 2,
      stickTimer: this.rand() * 0.55,
      stuck: false,
      trail: [{ x: xNorm, y: 0.01, r: initR * 0.52, a: 0.78 }],
      lastTrailY: 0.01,
      done: false,
      fade: 1,
    });
  }

  private seedStaticGlassBeads(): void {
    this.staticGlassBeads.length = 0;
    for (let i = 0; i < 64; i++) {
      this.staticGlassBeads.push({
        x: this.rand(),
        y: 0.04 + this.rand() * 0.9,
        r: 0.9 + this.rand() * 2.1,
        alpha: 0.28 + this.rand() * 0.42,
      });
    }
    this.rainStaticDirty = true;
  }

  private buildFrostFerns(): void {
    this.frostFerns.length = 0;
    const count = 44;
    for (let i = 0; i < count; i++) {
      const rootX = (i + 0.2 + this.rand() * 0.6) / count;
      const maxLen = 28 + this.rand() * 44;
      const baseAngle = Math.PI * 0.5 + (this.rand() - 0.5) * 0.65;
      const branches: FrostBranch[] = [];
      const segs = 5 + Math.floor(this.rand() * 4);
      let cx = 0;
      let cy = 0;
      let ang = baseAngle;
      for (let s = 0; s < segs; s++) {
        const step = maxLen / segs;
        ang += (this.rand() - 0.5) * 0.22;
        const nx = cx + Math.cos(ang) * step;
        const ny = cy + Math.sin(ang) * step;
        const tStart = s / segs;
        const tEnd = (s + 1) / segs;
        branches.push({ x1: cx, y1: cy, x2: nx, y2: ny, tStart, tEnd, lw: 1.35 - tStart * 0.75 });
        const sideLen = step * (0.95 + this.rand() * 0.7) * (1 - tStart * 0.35);
        for (const dir of [-1, 1]) {
          const sa = ang + dir * (0.58 + this.rand() * 0.28);
          const sx = nx + Math.cos(sa) * sideLen;
          const sy = ny + Math.sin(sa) * sideLen;
          branches.push({
            x1: nx,
            y1: ny,
            x2: sx,
            y2: sy,
            tStart: tEnd * 0.85,
            tEnd: Math.min(1, tEnd + 0.16),
            lw: 0.95 - tStart * 0.45,
          });
          if (s < 3 && sideLen > 6) {
            const mx = (nx + sx) * 0.55;
            const my = (ny + sy) * 0.55;
            const ba = sa + dir * 0.55;
            branches.push({
              x1: mx,
              y1: my,
              x2: mx + Math.cos(ba) * (sideLen * 0.48),
              y2: my + Math.sin(ba) * (sideLen * 0.48),
              tStart: tEnd,
              tEnd: Math.min(1, tEnd + 0.2),
              lw: 0.65,
            });
          }
        }
        cx = nx;
        cy = ny;
      }
      this.frostFerns.push({ rootX, maxLen, branches, glintPhase: this.rand() * Math.PI * 2 });
    }
  }

  private rebuildPools(): void {
    this.upperRain = [];
    this.upperSnow = [];
    this.upperAmbient = [];
    this.barAmbient = [];
    if (this.currentEffect === "none") return;

    const mul = this.currentDensity / 100;
    if (this.currentEffect === "rain") {
      const n = Math.max(18, Math.round(135 * mul));
      for (let i = 0; i < n; i++) {
        const depth = this.rand();
        this.upperRain.push({
          x: this.rand(),
          y: this.rand(),
          depth,
          len: 16 + depth * 32,
          vy: 0.78 + depth * 1.05,
          alpha: 0.16 + depth * 0.32,
          width: 0.75 + depth * 0.85,
        });
      }
    } else if (this.currentEffect === "snow") {
      const n = Math.max(18, Math.round(110 * mul));
      for (let i = 0; i < n; i++) {
        const depth = this.rand();
        this.upperSnow.push({
          x: this.rand(),
          y: this.rand(),
          depth,
          size: depth > 0.7 ? 10 + (depth - 0.7) * 28 : 2 + depth * 5,
          vy: 0.036 + depth * 0.088,
          swayAmp: 0.01 + this.rand() * 0.025,
          swayFreq: 0.6 + this.rand() * 1.3,
          phase: this.rand() * Math.PI * 2,
          rot: this.rand() * Math.PI * 2,
          rotSpd: (this.rand() - 0.5) * 1.8,
          sprite: i % 2,
        });
      }
    } else if (this.currentEffect === "bubbles") {
      const nBar = Math.max(10, Math.round(42 * mul));
      for (let i = 0; i < nBar; i++) {
        const d = this.rand();
        this.barAmbient.push({
          x: this.rand(),
          y: this.rand(),
          depth: d,
          r: 2 + d * 5.2,
          vx: 0,
          vy: -(0.18 + d * 0.44),
          phase: this.rand() * 6.28,
        });
      }
      const nUp = Math.max(10, Math.round(36 * mul));
      for (let i = 0; i < nUp; i++) {
        const d = this.rand();
        this.upperAmbient.push({
          x: this.rand(),
          y: this.rand(),
          depth: d,
          r: 3 + d * 11,
          vx: 0,
          vy: -(0.025 + d * 0.055),
          phase: this.rand() * 6.28,
        });
      }
    } else if (this.currentEffect === "stardust") {
      const nBar = Math.max(12, Math.round(54 * mul));
      for (let i = 0; i < nBar; i++) {
        const d = this.rand();
        this.barAmbient.push({
          x: this.rand(),
          y: this.rand(),
          depth: d,
          r: 0.9 + d * 1.9,
          vx: 0.015 + d * 0.032,
          vy: -(0.04 + d * 0.09),
          phase: this.rand() * 6.28,
        });
      }
      const nUp = Math.max(12, Math.round(48 * mul));
      for (let i = 0; i < nUp; i++) {
        const d = this.rand();
        this.upperAmbient.push({
          x: this.rand(),
          y: this.rand(),
          depth: d,
          r: 1 + d * 2.2,
          vx: 0.008 + d * 0.02,
          vy: -(0.006 + d * 0.014),
          phase: this.rand() * 6.28,
        });
      }
    }
  }
}

export const sharedWeatherPhysics = new RefreshedWeatherPhysicsEngine();
