import { getMainPlayerSnowAtlas, quantizeHexRotationStep } from "./sprites";
import type { RefreshedWeatherEffect } from "./types";

let cachedGlassDropSprite: HTMLCanvasElement | ImageBitmap | null = null;
let cachedIridescentBubbleSprite: HTMLCanvasElement | ImageBitmap | null = null;

function promoteSpriteBitmap(
  canvas: HTMLCanvasElement,
  assign: (bmp: ImageBitmap) => void
): void {
  if (typeof createImageBitmap !== "function") return;
  void createImageBitmap(canvas)
    .then(assign)
    .catch(() => {});
}

function getGlassDropSprite(): HTMLCanvasElement | ImageBitmap | null {
  if (cachedGlassDropSprite) return cachedGlassDropSprite;
  if (typeof document === "undefined") return null;
  const s = 32;
  const c = document.createElement("canvas");
  c.width = s;
  c.height = s;
  const ctx = c.getContext("2d");
  if (!ctx) return null;
  const r = 14;
  const cx = s * 0.5;
  const cy = s * 0.5;
  const g = ctx.createRadialGradient(cx - r * 0.3, cy - r * 0.35, 0.8, cx, cy, r);
  g.addColorStop(0, "rgba(255, 255, 255, 0.72)");
  g.addColorStop(0.45, "rgba(186, 230, 255, 0.16)");
  g.addColorStop(0.85, "rgba(14, 38, 62, 0.36)");
  g.addColorStop(1, "rgba(205, 240, 255, 0.52)");
  ctx.fillStyle = g;
  ctx.beginPath();
  ctx.arc(cx, cy, r, 0, Math.PI * 2);
  ctx.fill();
  cachedGlassDropSprite = c;
  promoteSpriteBitmap(c, (bmp) => {
    cachedGlassDropSprite = bmp;
  });
  return cachedGlassDropSprite;
}

function getIridescentBubbleSprite(): HTMLCanvasElement | ImageBitmap | null {
  if (cachedIridescentBubbleSprite) return cachedIridescentBubbleSprite;
  if (typeof document === "undefined") return null;
  const s = 64;
  const c = document.createElement("canvas");
  c.width = s;
  c.height = s;
  const ctx = c.getContext("2d");
  if (!ctx) return null;
  const cx = s * 0.5;
  const cy = s * 0.5;
  const r = 28;
  ctx.translate(cx, cy);

  const g = ctx.createRadialGradient(-r * 0.32, -r * 0.32, r * 0.08, 0, 0, r);
  g.addColorStop(0, "rgba(255, 255, 255, 0.92)");
  g.addColorStop(0.28, "rgba(186, 250, 255, 0.14)");
  g.addColorStop(0.78, "rgba(56, 200, 248, 0.12)");
  g.addColorStop(0.94, "rgba(165, 243, 252, 0.62)");
  g.addColorStop(1, "rgba(240, 171, 252, 0.5)");
  ctx.fillStyle = g;
  ctx.beginPath();
  ctx.arc(0, 0, r, 0, Math.PI * 2);
  ctx.fill();

  const rim = ctx.createLinearGradient(-r, -r, r, r);
  rim.addColorStop(0, "rgba(255, 255, 255, 0.85)");
  rim.addColorStop(0.35, "rgba(103, 232, 249, 0.72)");
  rim.addColorStop(0.7, "rgba(216, 180, 254, 0.55)");
  rim.addColorStop(1, "rgba(253, 230, 138, 0.62)");
  ctx.strokeStyle = rim;
  ctx.lineWidth = 2.1;
  ctx.stroke();

  ctx.fillStyle = "rgba(255, 255, 255, 0.92)";
  ctx.beginPath();
  ctx.ellipse(-r * 0.34, -r * 0.34, r * 0.24, r * 0.12, -0.7, 0, Math.PI * 2);
  ctx.fill();
  ctx.fillStyle = "rgba(165, 248, 255, 0.55)";
  ctx.beginPath();
  ctx.arc(r * 0.32, r * 0.36, r * 0.11, 0, Math.PI * 2);
  ctx.fill();

  cachedIridescentBubbleSprite = c;
  promoteSpriteBitmap(c, (bmp) => {
    cachedIridescentBubbleSprite = bmp;
  });
  return cachedIridescentBubbleSprite;
}

interface SnowItem {
  x: number;
  y: number;
  depth: number;
  size: number;
  vy: number;
  vxBase: number;
  swayAmp: number;
  swayFreq: number;
  phase: number;
  rot: number;
  rotSpd: number;
  sprite: number;
  glintPhase: number;
  bright: boolean;
}

interface RainItem {
  x: number;
  y: number;
  depth: number;
  len: number;
  vy: number;
  alpha: number;
  width: number;
}

interface GlassDropItem {
  x: number;
  y: number;
  r: number;
  sliding: boolean;
  vy: number;
  pauseTimer: number;
  trail: Array<{ x: number; y: number; r: number; a: number }>;
}

interface RainSplashItem {
  x: number;
  y: number;
  age: number;
  maxAge: number;
  r: number;
}

interface BubbleItem {
  x: number;
  y: number;
  depth: number;
  r: number;
  vy: number;
  wobbleAmp: number;
  wobbleFreq: number;
  phase: number;
  pushVx: number;
  pushVy: number;
}

interface StardustItem {
  x: number;
  y: number;
  depth: number;
  r: number;
  vx: number;
  vy: number;
  phase: number;
  twinkle: number;
  diamond: boolean;
  hue: string;
}

/**
 * 全屏主播放器独立粒子引擎（与业务界面物理引擎完全隔离）
 */
export class MainPlayerParticleEngine {
  private effect: RefreshedWeatherEffect = "none";
  private density = 85;
  private snowBokeh: SnowItem[] = [];
  private snowMid0: SnowItem[] = [];
  private snowMid1: SnowItem[] = [];
  private snowMid2: SnowItem[] = [];
  private snowFg: SnowItem[] = [];
  private snowPools: SnowItem[][] = [];
  private rainItems: RainItem[] = [];
  private glassDrops: GlassDropItem[] = [];
  private rainSplashes: RainSplashItem[] = [];
  private bubbles: BubbleItem[] = [];
  private stardust: StardustItem[] = [];

  private mouseX = -999;
  private mouseY = -999;
  private mouseNormX = 0;
  private smoothWind = 0;
  private rand: () => number;

  constructor(rng: () => number = Math.random) {
    this.rand = rng;
  }

  get particleCount(): number {
    if (this.effect === "snow") {
      return (
        this.snowBokeh.length +
        this.snowMid0.length +
        this.snowMid1.length +
        this.snowMid2.length +
        this.snowFg.length
      );
    }
    if (this.effect === "rain") return this.rainItems.length;
    if (this.effect === "bubbles") return this.bubbles.length;
    if (this.effect === "stardust") return this.stardust.length;
    return 0;
  }

  setPointer(x: number, y: number, viewportWidth: number): void {
    this.mouseX = x;
    this.mouseY = y;
    this.mouseNormX = (x / Math.max(1, viewportWidth) - 0.5) * 2;
  }

  clearPointer(): void {
    this.mouseX = -999;
    this.mouseY = -999;
    this.mouseNormX = 0;
  }

  configure(effect: RefreshedWeatherEffect, density: number): void {
    if (this.effect === effect && this.density === density) return;
    this.effect = effect;
    this.density = density;
    this.rebuildPools();
  }

  step(
    dt: number,
    simTime: number,
    activeMotion: boolean,
    speedRatio: number,
    mouseField: boolean,
    w: number,
    h: number
  ): void {
    const targetWind = mouseField ? this.mouseNormX : 0;
    this.smoothWind += (targetWind - this.smoothWind) * Math.min(1, dt * 4.5);

    const spd = activeMotion ? speedRatio : 0;
    if (spd > 0) {
      if (this.effect === "snow") {
        const pools = this.snowPools;
        for (let k = 0; k < pools.length; k++) {
          const pool = pools[k];
          const isFg = pool === this.snowFg;
          for (let i = 0; i < pool.length; i++) {
            const p = pool[i];
            const gust =
              Math.sin(simTime * 0.65 + p.y * 3.2) * 0.018 +
              this.smoothWind * (0.045 + p.depth * 0.09);
            p.y += p.vy * spd * dt;
            p.x += (p.vxBase + Math.sin(simTime * p.swayFreq + p.phase) * p.swayAmp + gust) * spd * dt;
            if (isFg) {
              p.rot += p.rotSpd * spd * dt;
              p.bright = Math.sin(simTime * 2.8 + p.glintPhase) >= 0;
            }
            if (p.y > 1.06) {
              p.y = -0.05;
              p.x = this.rand();
            }
            if (p.x > 1.05) p.x = -0.04;
            if (p.x < -0.05) p.x = 1.04;
          }
        }
      } else if (this.effect === "rain") {
        const windSlope = -0.16 + this.smoothWind * 0.22;
        const horizonY = Math.max(80, h - 122);
        for (const p of this.rainItems) {
          p.y += p.vy * spd * dt;
          p.x += windSlope * p.vy * spd * dt;
          if (p.y * h > horizonY + p.depth * 90) {
            if (p.depth > 0.45 && this.rainSplashes.length < 40) {
              this.rainSplashes.push({
                x: p.x * w,
                y: horizonY + p.depth * 35,
                age: 0,
                maxAge: 0.38,
                r: 8 + p.depth * 14,
              });
            }
            p.y = -0.06;
            p.x = this.rand() * 1.2 - 0.1;
          }
          if (p.x < -0.15) p.x += 1.25;
          if (p.x > 1.15) p.x -= 1.25;
        }
        for (const d of this.glassDrops) {
          d.pauseTimer -= dt;
          if (d.pauseTimer <= 0) {
            d.sliding = !d.sliding;
            d.pauseTimer = d.sliding ? 1.2 + this.rand() * 2.5 : 2.0 + this.rand() * 4.5;
          }
          if (d.sliding) {
            d.y += d.vy * spd * dt;
            d.x += (Math.sin(d.y * 28) * 0.002 + this.smoothWind * 0.003) * spd * dt;
            if (this.rand() < 0.25 && d.trail.length < 7) {
              d.trail.push({
                x: d.x,
                y: d.y,
                r: d.r * (0.28 + this.rand() * 0.25),
                a: 0.42,
              });
            }
            if (d.y > 1.04) {
              d.y = -0.02;
              d.x = this.rand();
              d.trail = [];
            }
          }
          for (let j = d.trail.length - 1; j >= 0; j--) {
            d.trail[j].a -= dt * 0.22;
            if (d.trail[j].a <= 0) d.trail.splice(j, 1);
          }
        }
      } else if (this.effect === "bubbles") {
        const damping = Math.pow(0.08, dt);
        for (const p of this.bubbles) {
          if (mouseField && this.mouseX > 0) {
            const dx = p.x * w - this.mouseX;
            const dy = p.y * h - this.mouseY;
            const distSq = dx * dx + dy * dy;
            if (distSq < 16900 && distSq > 1) {
              const dist = Math.sqrt(distSq);
              const force = ((130 - dist) / 130) * 0.38 * dt;
              p.pushVx += (dx / dist) * force;
              p.pushVy += (dy / dist) * force;
            }
          }
          p.pushVx *= damping;
          p.pushVy *= damping;
          p.y += (p.vy * spd + p.pushVy) * dt;
          p.x +=
            (Math.sin(simTime * p.wobbleFreq + p.phase) * p.wobbleAmp * spd +
              this.smoothWind * 0.025 +
              p.pushVx) *
            dt;
          if (p.y < -0.08) {
            p.y = 1.06;
            p.x = this.rand();
          }
          if (p.x < -0.05) p.x = 1.04;
          if (p.x > 1.05) p.x = -0.04;
        }
      } else if (this.effect === "stardust") {
        for (const p of this.stardust) {
          p.x += (p.vx + this.smoothWind * 0.015) * spd * dt;
          p.y += p.vy * spd * dt;
          if (p.x > 1.04) p.x = -0.03;
          if (p.x < -0.04) p.x = 1.03;
          if (p.y < -0.04) p.y = 1.03;
        }
      }
    }

    for (let i = this.rainSplashes.length - 1; i >= 0; i--) {
      this.rainSplashes[i].age += dt;
      if (this.rainSplashes[i].age >= this.rainSplashes[i].maxAge) {
        this.rainSplashes.splice(i, 1);
      }
    }
  }

  render(
    midCtx: CanvasRenderingContext2D,
    fgCtx: CanvasRenderingContext2D,
    w: number,
    h: number,
    simTime: number
  ): void {
    midCtx.clearRect(0, 0, w, h);
    if (fgCtx !== midCtx) {
      fgCtx.clearRect(0, 0, w, h);
    }
    if (w < 2 || h < 2) return;

    if (this.effect === "snow") {
      // 1. 远景焦外柔斑：以 2 次合批 arc()+fill() 替代 ~55 次 drawImage
      const bokeh = this.snowBokeh;
      if (bokeh.length > 0) {
        midCtx.fillStyle = "rgba(196, 232, 255, 0.14)";
        midCtx.beginPath();
        for (let i = 0; i < bokeh.length; i++) {
          const p = bokeh[i];
          const px = p.x * w;
          const py = p.y * h;
          const r = p.size * 0.9;
          midCtx.moveTo(px + r, py);
          midCtx.arc(px, py, r, 0, Math.PI * 2);
        }
        midCtx.fill();

        midCtx.fillStyle = "rgba(236, 248, 255, 0.34)";
        midCtx.beginPath();
        for (let i = 0; i < bokeh.length; i++) {
          const p = bokeh[i];
          const px = p.x * w;
          const py = p.y * h;
          const r = p.size * 0.45;
          midCtx.moveTo(px + r, py);
          midCtx.arc(px, py, r, 0, Math.PI * 2);
        }
        midCtx.fill();
      }

      // 2. 中景雪粒：直接遍历预分桶数组，按 3 档亮度各 1 次合批 fill()
      const midTiers: Array<{ pool: SnowItem[]; fill: string }> = [
        { pool: this.snowMid0, fill: "rgba(238, 248, 255, 0.42)" },
        { pool: this.snowMid1, fill: "rgba(238, 248, 255, 0.58)" },
        { pool: this.snowMid2, fill: "rgba(238, 248, 255, 0.74)" },
      ];
      for (let t = 0; t < midTiers.length; t++) {
        const { pool, fill } = midTiers[t];
        if (pool.length === 0) continue;
        midCtx.fillStyle = fill;
        midCtx.beginPath();
        for (let i = 0; i < pool.length; i++) {
          const p = pool[i];
          const px = p.x * w;
          const py = p.y * h;
          const rad = p.size * 0.38;
          midCtx.moveTo(px + rad, py);
          midCtx.arc(px, py, rad, 0, Math.PI * 2);
        }
        midCtx.fill();
      }

      // 3. 前景六角雪晶：单张 Sprite Atlas (ImageBitmap) 分 2 档透明度绘制，单纹理绑定零旋转
      const atlas = getMainPlayerSnowAtlas();
      const fg = this.snowFg;
      if (atlas && fg.length > 0) {
        const src = atlas.source;
        const cs = atlas.cellSize;
        const variants = atlas.variants;
        fgCtx.globalAlpha = 0.7;
        for (let i = 0; i < fg.length; i++) {
          const p = fg[i];
          if (p.bright) continue;
          const half = p.size * 0.5;
          const step = quantizeHexRotationStep(p.rot);
          fgCtx.drawImage(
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
        fgCtx.globalAlpha = 0.94;
        for (let i = 0; i < fg.length; i++) {
          const p = fg[i];
          if (!p.bright) continue;
          const half = p.size * 0.5;
          const step = quantizeHexRotationStep(p.rot);
          fgCtx.drawImage(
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
        fgCtx.globalAlpha = 1;
      }
    } else if (this.effect === "rain") {
      const windSlope = -0.16 + this.smoothWind * 0.22;
      const rainTiers: Array<{
        min: number;
        max: number;
        color: string;
        width: number;
        target: CanvasRenderingContext2D;
      }> = [
        { min: -0.01, max: 0.38, color: "rgba(186, 230, 255, 0.20)", width: 0.75, target: midCtx },
        { min: 0.38, max: 0.75, color: "rgba(210, 240, 255, 0.34)", width: 1.15, target: midCtx },
        { min: 0.75, max: 1.01, color: "rgba(235, 249, 255, 0.50)", width: 1.55, target: fgCtx },
      ];
      for (const tier of rainTiers) {
        const target = tier.target;
        target.strokeStyle = tier.color;
        target.lineWidth = tier.width;
        target.lineCap = "round";
        target.beginPath();
        for (const p of this.rainItems) {
          if (p.depth <= tier.min || p.depth > tier.max) continue;
          const px = p.x * w;
          const py = p.y * h;
          const dx = windSlope * p.len;
          const dy = p.len;
          target.moveTo(px - dx, py - dy);
          target.lineTo(px, py);
        }
        target.stroke();
      }

      // 雨滴撞击水花分 3 档透明度合批 stroke()
      if (this.rainSplashes.length > 0) {
        const splashAlphas = [0.36, 0.22, 0.1];
        midCtx.strokeStyle = "#cdeeff";
        midCtx.lineWidth = 1;
        for (let b = 0; b < 3; b++) {
          let started = false;
          for (const sp of this.rainSplashes) {
            const pr = sp.age / sp.maxAge;
            const bucket = pr < 0.33 ? 0 : pr < 0.67 ? 1 : 2;
            if (bucket !== b) continue;
            if (!started) {
              midCtx.beginPath();
              started = true;
            }
            const rx = 2 + pr * sp.r;
            const ry = 1 + pr * sp.r * 0.26;
            midCtx.moveTo(sp.x + rx, sp.y);
            midCtx.ellipse(sp.x, sp.y, rx, ry, 0, 0, Math.PI * 2);
          }
          if (started) {
            midCtx.globalAlpha = splashAlphas[b];
            midCtx.stroke();
          }
        }
        midCtx.globalAlpha = 1;
      }

      // 玻璃滑落水珠拖尾微珠分 2 档透明度合批 fill()
      const trailAlphas = [0.09, 0.2];
      fgCtx.fillStyle = "#d2eeff";
      for (let b = 0; b < 2; b++) {
        let started = false;
        for (const d of this.glassDrops) {
          for (const tb of d.trail) {
            const bucket = tb.a >= 0.22 ? 1 : 0;
            if (bucket !== b) continue;
            if (!started) {
              fgCtx.beginPath();
              started = true;
            }
            const tx = tb.x * w;
            const ty = tb.y * h;
            fgCtx.moveTo(tx + tb.r, ty);
            fgCtx.arc(tx, ty, tb.r, 0, Math.PI * 2);
          }
        }
        if (started) {
          fgCtx.globalAlpha = trailAlphas[b];
          fgCtx.fill();
        }
      }
      fgCtx.globalAlpha = 1;

      const dropSprite = getGlassDropSprite();
      if (dropSprite) {
        for (const d of this.glassDrops) {
          const dx = d.x * w;
          const dy = d.y * h;
          const rx = d.r * 0.88;
          const ry = d.r * (d.sliding ? 1.24 : 1.05);
          fgCtx.drawImage(dropSprite, dx - rx, dy - ry, rx * 2, ry * 2);
        }
      } else {
        fgCtx.fillStyle = "rgba(205, 240, 255, 0.36)";
        fgCtx.beginPath();
        for (const d of this.glassDrops) {
          const dx = d.x * w;
          const dy = d.y * h;
          const rx = d.r * 0.88;
          const ry = d.r * (d.sliding ? 1.24 : 1.05);
          fgCtx.moveTo(dx + rx, dy);
          fgCtx.ellipse(dx, dy, rx, ry, 0, 0, Math.PI * 2);
        }
        fgCtx.fill();
      }
    } else if (this.effect === "bubbles") {
      const bubbleSprite = getIridescentBubbleSprite();
      if (bubbleSprite) {
        for (const p of this.bubbles) {
          const px = p.x * w;
          const py = p.y * h;
          const target = p.depth > 0.65 ? fgCtx : midCtx;
          const squash = 1 + Math.sin(simTime * 3.4 + p.phase) * 0.055;
          const rx = p.r * squash;
          const ry = p.r / squash;
          target.globalAlpha = 0.32 + p.depth * 0.5;
          target.drawImage(bubbleSprite, px - rx, py - ry, rx * 2, ry * 2);
        }
        midCtx.globalAlpha = 1;
        if (fgCtx !== midCtx) fgCtx.globalAlpha = 1;
      } else {
        midCtx.strokeStyle = "rgba(165, 243, 252, 0.55)";
        midCtx.beginPath();
        for (const p of this.bubbles) {
          const px = p.x * w;
          const py = p.y * h;
          midCtx.moveTo(px + p.r, py);
          midCtx.arc(px, py, p.r, 0, Math.PI * 2);
        }
        midCtx.stroke();
      }
    } else if (this.effect === "stardust") {
      const hues = ["#fde68a", "#c4b5fd", "#bae6fd"];
      const alphas = [0.42, 0.86];
      const targets = fgCtx === midCtx ? [midCtx] : [midCtx, fgCtx];
      for (const target of targets) {
        const isSingle = fgCtx === midCtx;
        const isFg = target === fgCtx;
        for (let hIdx = 0; hIdx < hues.length; hIdx++) {
          const hue = hues[hIdx];
          target.fillStyle = hue;
          for (let aIdx = 0; aIdx < 2; aIdx++) {
            let started = false;
            for (const p of this.stardust) {
              if (!isSingle && (p.depth > 0.68) !== isFg) continue;
              if (p.hue !== hue) continue;
              const tw = 0.25 + 0.75 * (0.5 + 0.5 * Math.sin(simTime * p.twinkle + p.phase));
              if ((tw < 0.6 ? 0 : 1) !== aIdx) continue;
              if (!started) {
                target.beginPath();
                started = true;
              }
              const px = p.x * w;
              const py = p.y * h;
              if (p.diamond) {
                const r = p.r * 2.4;
                target.moveTo(px, py - r);
                target.lineTo(px + r * 0.32, py - r * 0.32);
                target.lineTo(px + r, py);
                target.lineTo(px + r * 0.32, py + r * 0.32);
                target.lineTo(px, py + r);
                target.lineTo(px - r * 0.32, py + r * 0.32);
                target.lineTo(px - r, py);
                target.lineTo(px - r * 0.32, py - r * 0.32);
                target.closePath();
              } else {
                target.moveTo(px + p.r, py);
                target.arc(px, py, p.r, 0, Math.PI * 2);
              }
            }
            if (started) {
              target.globalAlpha = alphas[aIdx];
              target.fill();
            }
          }
        }
        target.globalAlpha = 1;
      }
    }
  }

  private rebuildPools(): void {
    this.snowBokeh = [];
    this.snowMid0 = [];
    this.snowMid1 = [];
    this.snowMid2 = [];
    this.snowFg = [];
    this.snowPools = [];
    this.rainItems = [];
    this.glassDrops = [];
    this.rainSplashes = [];
    this.bubbles = [];
    this.stardust = [];
    if (this.effect === "none") return;

    const mul = this.density / 100;
    if (this.effect === "snow") {
      const count = Math.max(20, Math.round(145 * mul));
      for (let i = 0; i < count; i++) {
        const depth = this.rand();
        const glintPhase = this.rand() * Math.PI * 2;
        const item: SnowItem = {
          x: this.rand(),
          y: this.rand(),
          depth,
          size: depth < 0.38 ? 3 + depth * 12 : depth < 0.74 ? 4 + depth * 10 : 12 + (depth - 0.74) * 46,
          vy: 0.022 + depth * 0.085,
          vxBase: (this.rand() - 0.5) * 0.015,
          swayAmp: 0.012 + this.rand() * 0.032,
          swayFreq: 0.55 + this.rand() * 1.4,
          phase: this.rand() * Math.PI * 2,
          rot: this.rand() * Math.PI * 2,
          rotSpd: (this.rand() - 0.5) * 1.5,
          sprite: i % 4,
          glintPhase,
          bright: Math.sin(glintPhase) >= 0,
        };
        if (depth < 0.38) this.snowBokeh.push(item);
        else if (depth < 0.5) this.snowMid0.push(item);
        else if (depth < 0.62) this.snowMid1.push(item);
        else if (depth < 0.74) this.snowMid2.push(item);
        else this.snowFg.push(item);
      }
      this.snowPools = [
        this.snowBokeh,
        this.snowMid0,
        this.snowMid1,
        this.snowMid2,
        this.snowFg,
      ];
    } else if (this.effect === "rain") {
      const count = Math.max(24, Math.round(190 * mul));
      for (let i = 0; i < count; i++) {
        const depth = this.rand();
        this.rainItems.push({
          x: this.rand(),
          y: this.rand(),
          depth,
          len: 16 + depth * 42,
          vy: 0.72 + depth * 1.15,
          alpha: 0.12 + depth * 0.34,
          width: 0.65 + depth * 1.05,
        });
      }
      const drops = Math.max(10, Math.round(46 * mul));
      for (let i = 0; i < drops; i++) {
        this.glassDrops.push({
          x: this.rand(),
          y: this.rand(),
          r: 2.0 + this.rand() * 4.4,
          sliding: this.rand() > 0.68,
          vy: 0.008 + this.rand() * 0.035,
          pauseTimer: this.rand() * 4,
          trail: [],
        });
      }
    } else if (this.effect === "bubbles") {
      const count = Math.max(16, Math.round(78 * mul));
      for (let i = 0; i < count; i++) {
        const depth = this.rand();
        this.bubbles.push({
          x: this.rand(),
          y: this.rand(),
          depth,
          r: 3.5 + Math.pow(depth, 1.5) * 20,
          vy: -(0.025 + depth * 0.075),
          wobbleAmp: 0.01 + this.rand() * 0.022,
          wobbleFreq: 0.9 + this.rand() * 1.6,
          phase: this.rand() * Math.PI * 2,
          pushVx: 0,
          pushVy: 0,
        });
      }
    } else if (this.effect === "stardust") {
      const count = Math.max(20, Math.round(110 * mul));
      for (let i = 0; i < count; i++) {
        const depth = this.rand();
        this.stardust.push({
          x: this.rand(),
          y: this.rand(),
          depth,
          r: 0.9 + depth * 2.5,
          vx: 0.005 + depth * 0.018,
          vy: -(0.004 + depth * 0.014),
          phase: this.rand() * Math.PI * 2,
          twinkle: 1.4 + this.rand() * 2.8,
          diamond: depth > 0.72,
          hue: i % 3 === 0 ? "#fde68a" : i % 3 === 1 ? "#c4b5fd" : "#bae6fd",
        });
      }
    }
  }
}
