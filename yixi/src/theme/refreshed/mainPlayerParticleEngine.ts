import { getMainPlayerSnowSprites } from "./sprites";
import type { MainPlayerBackdropId } from "./mainPlayerTypes";
import type { RefreshedWeatherEffect } from "./types";

let cachedBokehSnowSprite: HTMLCanvasElement | null = null;

function getBokehSnowSprite(): HTMLCanvasElement | null {
  if (cachedBokehSnowSprite) return cachedBokehSnowSprite;
  if (typeof document === "undefined") return null;
  const s = 32;
  const c = document.createElement("canvas");
  c.width = s;
  c.height = s;
  const ctx = c.getContext("2d");
  if (!ctx) return null;
  const half = s * 0.5;
  const g = ctx.createRadialGradient(half, half, 0, half, half, half);
  g.addColorStop(0, "rgba(232, 246, 255, 0.44)");
  g.addColorStop(0.55, "rgba(196, 232, 255, 0.16)");
  g.addColorStop(1, "rgba(196, 232, 255, 0)");
  ctx.fillStyle = g;
  ctx.beginPath();
  ctx.arc(half, half, half, 0, Math.PI * 2);
  ctx.fill();
  cachedBokehSnowSprite = c;
  return cachedBokehSnowSprite;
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

interface RippleWave {
  kind: "water" | "rain" | "frost" | "cosmic";
  x: number;
  y: number;
  age: number;
  maxAge: number;
  maxR: number;
  color: string;
}

interface RippleShard {
  kind: "bubble" | "drop" | "crystal" | "star";
  x: number;
  y: number;
  vx: number;
  vy: number;
  r: number;
  age: number;
  maxAge: number;
  color: string;
  rot: number;
  rotSpd: number;
  sprite: number;
}

/**
 * 全屏主播放器独立粒子与互动波纹引擎（与业务界面物理引擎完全隔离）
 */
export class MainPlayerParticleEngine {
  private effect: RefreshedWeatherEffect = "none";
  private density = 85;
  private snowItems: SnowItem[] = [];
  private rainItems: RainItem[] = [];
  private glassDrops: GlassDropItem[] = [];
  private rainSplashes: RainSplashItem[] = [];
  private bubbles: BubbleItem[] = [];
  private stardust: StardustItem[] = [];
  private ripples: RippleWave[] = [];
  private shards: RippleShard[] = [];

  private mouseX = -999;
  private mouseY = -999;
  private mouseNormX = 0;
  private smoothWind = 0;
  private rand: () => number;

  constructor(rng: () => number = Math.random) {
    this.rand = rng;
  }

  get particleCount(): number {
    if (this.effect === "snow") return this.snowItems.length;
    if (this.effect === "rain") return this.rainItems.length;
    if (this.effect === "bubbles") return this.bubbles.length;
    if (this.effect === "stardust") return this.stardust.length;
    return 0;
  }

  get activeRippleCount(): number {
    return this.ripples.length;
  }

  get activeShardCount(): number {
    return this.shards.length;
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

  spawnRipple(
    x: number,
    y: number,
    backdrop: MainPlayerBackdropId,
    tint: string,
    light = false
  ): void {
    const themeKind = this.effect !== "none" ? this.effect : backdrop;
    if (themeKind === "bubbles" || themeKind === "water") {
      this.ripples.push({
        kind: "water",
        x,
        y,
        age: 0,
        maxAge: light ? 1.15 : 1.85,
        maxR: light ? 95 : 170,
        color: tint,
      });
      const n = light ? 4 : 12;
      for (let i = 0; i < n; i++) {
        const a = this.rand() * Math.PI * 2;
        this.shards.push({
          kind: "bubble",
          x: x + Math.cos(a) * 14,
          y: y + Math.sin(a) * 10,
          vx: Math.cos(a) * (16 + this.rand() * 28),
          vy: -32 - this.rand() * 58,
          r: 2 + this.rand() * 5,
          age: 0,
          maxAge: 1.0 + this.rand() * 0.65,
          color: "#aef8ff",
          rot: 0,
          rotSpd: 0,
          sprite: 0,
        });
      }
    } else if (themeKind === "rain" || themeKind === "rainy" || themeKind === "rainy-sea") {
      this.ripples.push({
        kind: "rain",
        x,
        y,
        age: 0,
        maxAge: light ? 1.0 : 1.55,
        maxR: light ? 88 : 155,
        color: "#bae6fd",
      });
      const n = light ? 5 : 14;
      for (let i = 0; i < n; i++) {
        const a = -Math.PI * (0.12 + this.rand() * 0.76);
        const spd = 45 + this.rand() * 95;
        this.shards.push({
          kind: "drop",
          x,
          y,
          vx: Math.cos(a) * spd,
          vy: Math.sin(a) * spd - 20,
          r: 1.4 + this.rand() * 2.2,
          age: 0,
          maxAge: 0.65 + this.rand() * 0.3,
          color: "#e0f2fe",
          rot: 0,
          rotSpd: 0,
          sprite: 0,
        });
      }
    } else if (themeKind === "snow" || themeKind === "winter") {
      this.ripples.push({
        kind: "frost",
        x,
        y,
        age: 0,
        maxAge: light ? 0.9 : 1.35,
        maxR: light ? 84 : 145,
        color: "#e0f2fe",
      });
      const n = light ? 6 : 16;
      for (let i = 0; i < n; i++) {
        const a = (Math.PI * 2 * i) / n + (this.rand() - 0.5) * 0.3;
        const spd = 34 + this.rand() * 78;
        this.shards.push({
          kind: "crystal",
          x,
          y,
          vx: Math.cos(a) * spd,
          vy: Math.sin(a) * spd,
          r: 6 + this.rand() * 9,
          rot: this.rand() * Math.PI,
          rotSpd: (this.rand() - 0.5) * 5,
          sprite: i % 4,
          age: 0,
          maxAge: 0.85 + this.rand() * 0.45,
          color: "#e0f2fe",
        });
      }
    } else {
      this.ripples.push({
        kind: "cosmic",
        x,
        y,
        age: 0,
        maxAge: light ? 1.0 : 1.5,
        maxR: light ? 90 : 160,
        color: tint,
      });
      const n = light ? 5 : 16;
      for (let i = 0; i < n; i++) {
        const a = this.rand() * Math.PI * 2;
        const spd = 42 + this.rand() * 92;
        this.shards.push({
          kind: "star",
          x,
          y,
          vx: Math.cos(a) * spd,
          vy: Math.sin(a) * spd,
          r: 2 + this.rand() * 3,
          age: 0,
          maxAge: 0.75 + this.rand() * 0.45,
          color: i % 2 ? "#fde68a" : tint,
          rot: 0,
          rotSpd: 0,
          sprite: 0,
        });
      }
    }
    if (this.ripples.length > 24) this.ripples.splice(0, this.ripples.length - 24);
    if (this.shards.length > 160) this.shards.splice(0, this.shards.length - 160);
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
        for (const p of this.snowItems) {
          const gust =
            Math.sin(simTime * 0.65 + p.y * 3.2) * 0.018 +
            this.smoothWind * (0.045 + p.depth * 0.09);
          p.y += p.vy * spd * dt;
          p.x += (p.vxBase + Math.sin(simTime * p.swayFreq + p.phase) * p.swayAmp + gust) * spd * dt;
          p.rot += p.rotSpd * spd * dt;
          if (p.y > 1.06) {
            p.y = -0.05;
            p.x = this.rand();
          }
          if (p.x > 1.05) p.x = -0.04;
          if (p.x < -0.05) p.x = 1.04;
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
        for (const p of this.bubbles) {
          if (mouseField && this.mouseX > 0) {
            const dx = p.x * w - this.mouseX;
            const dy = p.y * h - this.mouseY;
            const dist = Math.hypot(dx, dy);
            if (dist < 130 && dist > 1) {
              const force = ((130 - dist) / 130) * 0.38 * dt;
              p.pushVx += (dx / dist) * force;
              p.pushVy += (dy / dist) * force;
            }
          }
          p.pushVx *= Math.pow(0.08, dt);
          p.pushVy *= Math.pow(0.08, dt);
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
    for (let i = this.ripples.length - 1; i >= 0; i--) {
      this.ripples[i].age += dt;
      if (this.ripples[i].age >= this.ripples[i].maxAge) {
        this.ripples.splice(i, 1);
      }
    }
    for (let i = this.shards.length - 1; i >= 0; i--) {
      const s = this.shards[i];
      s.age += dt;
      if (s.age >= s.maxAge) {
        this.shards.splice(i, 1);
        continue;
      }
      s.x += s.vx * dt;
      s.y += s.vy * dt;
      if (s.kind === "drop") s.vy += 260 * dt;
      if (s.kind === "crystal") {
        s.vx *= Math.pow(0.25, dt);
        s.vy *= Math.pow(0.25, dt);
        s.rot += s.rotSpd * dt;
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

    const snowSprites = getMainPlayerSnowSprites();

    if (this.effect === "snow") {
      // 1. 远景焦外柔斑：复用离屏 Bokeh 贴图（替代每雪花创建 RadialGradient）
      const bokehSprite = getBokehSnowSprite();
      if (bokehSprite) {
        for (const p of this.snowItems) {
          if (p.depth >= 0.38) continue;
          const px = p.x * w;
          const py = p.y * h;
          midCtx.drawImage(bokehSprite, px - p.size, py - p.size, p.size * 2, p.size * 2);
        }
      }

      // 2. 中景雪粒：按 3 档亮度合批 fill()
      const midBuckets: Array<{ min: number; max: number; fill: string }> = [
        { min: 0.38, max: 0.5, fill: "rgba(238, 248, 255, 0.42)" },
        { min: 0.5, max: 0.62, fill: "rgba(238, 248, 255, 0.58)" },
        { min: 0.62, max: 0.74, fill: "rgba(238, 248, 255, 0.74)" },
      ];
      for (const bucket of midBuckets) {
        midCtx.fillStyle = bucket.fill;
        midCtx.beginPath();
        for (const p of this.snowItems) {
          if (p.depth < bucket.min || p.depth >= bucket.max) continue;
          const px = p.x * w;
          const py = p.y * h;
          const rad = p.size * 0.38;
          midCtx.moveTo(px + rad, py);
          midCtx.arc(px, py, rad, 0, Math.PI * 2);
        }
        midCtx.fill();
      }

      // 3. 前景六角雪晶：离屏树枝状雪晶贴图
      if (snowSprites.length > 0) {
        for (const p of this.snowItems) {
          if (p.depth < 0.74) continue;
          const px = p.x * w;
          const py = p.y * h;
          const sp = snowSprites[p.sprite % snowSprites.length];
          const alpha = 0.62 + 0.36 * (0.5 + 0.5 * Math.sin(simTime * 2.8 + p.glintPhase));
          fgCtx.save();
          fgCtx.globalAlpha = alpha;
          fgCtx.translate(px, py);
          fgCtx.rotate(p.rot);
          fgCtx.drawImage(sp, -p.size * 0.5, -p.size * 0.5, p.size, p.size);
          fgCtx.restore();
        }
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
      for (const sp of this.rainSplashes) {
        const pr = sp.age / sp.maxAge;
        midCtx.strokeStyle = `rgba(205, 238, 255, ${(1 - pr) * 0.42})`;
        midCtx.lineWidth = 1;
        midCtx.beginPath();
        midCtx.ellipse(sp.x, sp.y, 2 + pr * sp.r, 1 + pr * sp.r * 0.26, 0, 0, Math.PI * 2);
        midCtx.stroke();
      }
      for (const d of this.glassDrops) {
        for (const tb of d.trail) {
          fgCtx.fillStyle = `rgba(210, 238, 255, ${tb.a * 0.6})`;
          fgCtx.beginPath();
          fgCtx.arc(tb.x * w, tb.y * h, tb.r, 0, Math.PI * 2);
          fgCtx.fill();
        }
        const dx = d.x * w;
        const dy = d.y * h;
        fgCtx.save();
        const dg = fgCtx.createRadialGradient(dx - d.r * 0.3, dy - d.r * 0.35, 0.3, dx, dy, d.r);
        dg.addColorStop(0, "rgba(255, 255, 255, 0.72)");
        dg.addColorStop(0.45, "rgba(186, 230, 255, 0.16)");
        dg.addColorStop(0.85, "rgba(14, 38, 62, 0.36)");
        dg.addColorStop(1, "rgba(205, 240, 255, 0.52)");
        fgCtx.fillStyle = dg;
        fgCtx.beginPath();
        fgCtx.ellipse(dx, dy, d.r * 0.88, d.r * (d.sliding ? 1.24 : 1.05), 0, 0, Math.PI * 2);
        fgCtx.fill();
        fgCtx.restore();
      }
    } else if (this.effect === "bubbles") {
      for (const p of this.bubbles) {
        const px = p.x * w;
        const py = p.y * h;
        const target = p.depth > 0.65 ? fgCtx : midCtx;
        const squash = 1 + Math.sin(simTime * 3.4 + p.phase) * 0.055;
        const rx = p.r * squash;
        const ry = p.r / squash;
        const alpha = 0.32 + p.depth * 0.5;

        target.save();
        target.translate(px, py);
        const g = target.createRadialGradient(-rx * 0.32, -ry * 0.32, rx * 0.08, 0, 0, Math.max(rx, ry));
        g.addColorStop(0, `rgba(255, 255, 255, ${alpha * 0.92})`);
        g.addColorStop(0.28, `rgba(186, 250, 255, ${alpha * 0.14})`);
        g.addColorStop(0.78, `rgba(56, 200, 248, ${alpha * 0.12})`);
        g.addColorStop(0.94, `rgba(165, 243, 252, ${alpha * 0.62})`);
        g.addColorStop(1, `rgba(240, 171, 252, ${alpha * 0.5})`);
        target.fillStyle = g;
        target.beginPath();
        target.ellipse(0, 0, rx, ry, 0, 0, Math.PI * 2);
        target.fill();

        const rim = target.createLinearGradient(-rx, -ry, rx, ry);
        rim.addColorStop(0, `rgba(255, 255, 255, ${alpha * 0.85})`);
        rim.addColorStop(0.35, `rgba(103, 232, 249, ${alpha * 0.72})`);
        rim.addColorStop(0.7, `rgba(216, 180, 254, ${alpha * 0.55})`);
        rim.addColorStop(1, `rgba(253, 230, 138, ${alpha * 0.62})`);
        target.strokeStyle = rim;
        target.lineWidth = Math.max(0.8, p.r * 0.075);
        target.stroke();

        target.fillStyle = `rgba(255, 255, 255, ${alpha * 0.92})`;
        target.beginPath();
        target.ellipse(-rx * 0.34, -ry * 0.34, rx * 0.24, ry * 0.12, -0.7, 0, Math.PI * 2);
        target.fill();
        target.fillStyle = `rgba(165, 248, 255, ${alpha * 0.55})`;
        target.beginPath();
        target.arc(rx * 0.32, ry * 0.36, Math.max(0.8, rx * 0.11), 0, Math.PI * 2);
        target.fill();
        target.restore();
      }
    } else if (this.effect === "stardust") {
      for (const p of this.stardust) {
        const px = p.x * w;
        const py = p.y * h;
        const tw = 0.25 + 0.75 * (0.5 + 0.5 * Math.sin(simTime * p.twinkle + p.phase));
        const target = p.depth > 0.68 ? fgCtx : midCtx;
        target.save();
        target.globalAlpha = tw;
        target.fillStyle = p.hue;
        if (p.diamond) {
          const r = p.r * 2.4;
          target.beginPath();
          target.moveTo(px, py - r);
          target.lineTo(px + r * 0.32, py - r * 0.32);
          target.lineTo(px + r, py);
          target.lineTo(px + r * 0.32, py + r * 0.32);
          target.lineTo(px, py + r);
          target.lineTo(px - r * 0.32, py + r * 0.32);
          target.lineTo(px - r, py);
          target.lineTo(px - r * 0.32, py - r * 0.32);
          target.closePath();
          target.fill();
        } else {
          target.beginPath();
          target.arc(px, py, p.r, 0, Math.PI * 2);
          target.fill();
        }
        target.restore();
      }
    }

    // Ripples & Shards on foreground layer
    for (const rp of this.ripples) {
      const p = rp.age / rp.maxAge;
      const e1 = 1 - Math.pow(1 - p, 3);
      const e2 = 1 - Math.pow(1 - Math.max(0, (p - 0.12) / 0.88), 3);
      const e3 = 1 - Math.pow(1 - Math.max(0, (p - 0.24) / 0.76), 3);
      fgCtx.save();
      if (rp.kind === "water" || rp.kind === "rain") {
        const rings: Array<[number, number, number]> = [
          [e1, 2.8, 0.78],
          [e2, 1.6, 0.48],
          [e3, 1.0, 0.26],
        ];
        for (const [ease, lw, op] of rings) {
          if (ease <= 0) continue;
          const rad = 10 + ease * rp.maxR;
          fgCtx.strokeStyle = rp.color;
          fgCtx.globalAlpha = (1 - p) * op;
          fgCtx.lineWidth = lw * (1 - p * 0.55);
          fgCtx.beginPath();
          fgCtx.ellipse(rp.x, rp.y, rad, rad * (rp.kind === "rain" ? 0.58 : 0.96), 0, 0, Math.PI * 2);
          fgCtx.stroke();
        }
      } else if (rp.kind === "frost") {
        const rad = 12 + e1 * rp.maxR;
        fgCtx.translate(rp.x, rp.y);
        fgCtx.rotate(p * 0.35);
        fgCtx.strokeStyle = "#e0f2fe";
        fgCtx.globalAlpha = (1 - p) * 0.72;
        fgCtx.lineWidth = 2.2 * (1 - p * 0.5);
        fgCtx.beginPath();
        for (let k = 0; k < 6; k++) {
          const a = (Math.PI / 3) * k;
          if (k === 0) fgCtx.moveTo(Math.cos(a) * rad, Math.sin(a) * rad);
          else fgCtx.lineTo(Math.cos(a) * rad, Math.sin(a) * rad);
        }
        fgCtx.closePath();
        fgCtx.stroke();
        fgCtx.globalAlpha = (1 - p) * 0.4;
        fgCtx.beginPath();
        fgCtx.arc(0, 0, rad * 0.65, 0, Math.PI * 2);
        fgCtx.stroke();
      } else {
        const rad = 10 + e1 * rp.maxR;
        fgCtx.strokeStyle = rp.color;
        fgCtx.globalAlpha = (1 - p) * 0.75;
        fgCtx.lineWidth = 2.4 * (1 - p * 0.5);
        fgCtx.shadowColor = rp.color;
        fgCtx.shadowBlur = 14;
        fgCtx.beginPath();
        fgCtx.arc(rp.x, rp.y, rad, 0, Math.PI * 2);
        fgCtx.stroke();
        fgCtx.strokeStyle = "#fde68a";
        fgCtx.globalAlpha = (1 - p) * 0.45;
        fgCtx.lineWidth = 1.2;
        fgCtx.beginPath();
        fgCtx.arc(rp.x, rp.y, 6 + e2 * rp.maxR * 0.72, 0, Math.PI * 2);
        fgCtx.stroke();
      }
      fgCtx.restore();
    }

    for (const s of this.shards) {
      const a = 1 - s.age / s.maxAge;
      fgCtx.save();
      fgCtx.globalAlpha = a;
      if (s.kind === "crystal" && snowSprites.length > 0) {
        fgCtx.translate(s.x, s.y);
        fgCtx.rotate(s.rot);
        fgCtx.drawImage(snowSprites[s.sprite % snowSprites.length], -s.r, -s.r, s.r * 2, s.r * 2);
      } else if (s.kind === "bubble") {
        fgCtx.strokeStyle = s.color;
        fgCtx.lineWidth = 1.1;
        fgCtx.beginPath();
        fgCtx.arc(s.x, s.y, s.r, 0, Math.PI * 2);
        fgCtx.stroke();
        fgCtx.fillStyle = "#ffffff";
        fgCtx.beginPath();
        fgCtx.arc(s.x - s.r * 0.3, s.y - s.r * 0.3, s.r * 0.25, 0, Math.PI * 2);
        fgCtx.fill();
      } else {
        fgCtx.fillStyle = s.color;
        fgCtx.beginPath();
        fgCtx.arc(s.x, s.y, s.r * a, 0, Math.PI * 2);
        fgCtx.fill();
      }
      fgCtx.restore();
    }
  }

  private rebuildPools(): void {
    this.snowItems = [];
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
        this.snowItems.push({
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
          glintPhase: this.rand() * Math.PI * 2,
        });
      }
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
