export interface RainySeaOptions {
  lightningEnabled: boolean;
  windEnabled: boolean;
  windAngleDeg: number;
  dropScale: number;
  foregroundRain: boolean;
}

export interface RainySeaSharedState {
  readonly flashIntensity: number;
  readonly lightningX: number;
  readonly lightningY: number;
  readonly subX: number;
  readonly subY: number;
  readonly lightningScale: number;
  readonly smoothWindRad: number;
  readonly smoothDropScale: number;
}

interface CloudLayer {
  x: number;
  y: number;
  rx: number;
  ry: number;
  speed: number;
  phase: number;
  alpha: number;
  tone: "dark" | "slate";
}

interface SeaBand {
  u: number;
  depth: number;
  phase: number;
  freq: number;
  speed: number;
  segments: number;
  seed: number;
}

interface RainDrop {
  x: number;
  y: number;
  speed: number;
  baseLen: number;
  baseWidth: number;
  baseAlpha: number;
  targetY: number;
  depthNorm: number;
}

interface SeaRipple {
  x: number;
  y: number;
  depth: number;
  maxRx: number;
  aspect: number;
  rings: number;
  age: number;
  duration: number;
  splashAlpha: number;
  splashH: number;
}

const WATER_HEIGHT_RATIO = 0.29;
const LIGHTNING_MIN_INTERVAL = 6;
const LIGHTNING_MAX_INTERVAL = 18;
const VIGNETTE_STRENGTH = 0.62;
const BASE_FAR_COUNT = 195;
const BASE_MID_COUNT = 155;
const BASE_NEAR_COUNT = 38;
const MAX_RIPPLES = 95;

function clamp(val: number, min: number, max: number): number {
  return val < min ? min : val > max ? max : val;
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

export class RainySeaEngine {
  private rand: () => number;
  private w = 0;
  private h = 0;
  private horizonY = 0;
  private waterH = 0;
  private time = 0;
  private density = 85;

  private clouds: CloudLayer[] = [];
  private seaBands: SeaBand[] = [];
  private farDrops: RainDrop[] = [];
  private midDrops: RainDrop[] = [];
  private nearDrops: RainDrop[] = [];
  private ripples: SeaRipple[] = [];

  private _smoothWindRad = (10 * Math.PI) / 180;
  private _smoothDropScale = 1.0;

  private lightningActive = false;
  private lightningElapsed = 0;
  private _flashIntensity = 0;
  private _lightningX = 0.5;
  private _lightningY = 0.22;
  private _subX = 0.62;
  private _subY = 0.28;
  private _lightningScale = 1.0;
  private nextLightningTimer = 5;

  private wakeListeners = new Set<() => void>();

  constructor(rng: () => number = Math.random) {
    this.rand = rng;
    this.nextLightningTimer = 4 + this.rand() * 7;
    this.initClouds();
    this.initSeaBands();
  }

  get sharedState(): RainySeaSharedState {
    return {
      flashIntensity: this._flashIntensity,
      lightningX: this._lightningX,
      lightningY: this._lightningY,
      subX: this._subX,
      subY: this._subY,
      lightningScale: this._lightningScale,
      smoothWindRad: this._smoothWindRad,
      smoothDropScale: this._smoothDropScale,
    };
  }

  get flashIntensity(): number {
    return this._flashIntensity;
  }

  get isLightningActive(): boolean {
    return this.lightningActive || this._flashIntensity > 0.01;
  }

  get activeRippleCount(): number {
    return this.ripples.length;
  }

  get dropCounts(): { far: number; mid: number; near: number } {
    return {
      far: this.farDrops.length,
      mid: this.midDrops.length,
      near: this.nearDrops.length,
    };
  }

  onWake(listener: () => void): () => void {
    this.wakeListeners.add(listener);
    return () => this.wakeListeners.delete(listener);
  }

  triggerLightning(): void {
    this.lightningActive = true;
    this.lightningElapsed = 0;
    this._flashIntensity = 0.05;
    this._lightningX = this.randRange(0.18, 0.82);
    this._lightningY = this.randRange(0.08, 0.34);
    this._subX = clamp(this._lightningX + this.randRange(-0.18, 0.18), 0.1, 0.9);
    this._subY = clamp(this._lightningY + this.randRange(-0.06, 0.12), 0.06, 0.44);
    this._lightningScale = this.randRange(0.85, 1.25);
    this.nextLightningTimer = this.randRange(LIGHTNING_MIN_INTERVAL, LIGHTNING_MAX_INTERVAL);
    for (const cb of this.wakeListeners) {
      cb();
    }
  }

  resize(w: number, h: number, density = this.density): void {
    if (w < 2 || h < 2) return;
    const sizeChanged = Math.abs(w - this.w) > 1 || Math.abs(h - this.h) > 1;
    const densityChanged = density !== this.density;
    this.w = w;
    this.h = h;
    this.waterH = Math.max(24, Math.round(h * WATER_HEIGHT_RATIO));
    this.horizonY = h - this.waterH;
    this.density = density;
    if (sizeChanged || densityChanged || this.farDrops.length === 0) {
      this.initRainLayers();
    }
  }

  step(
    rawDt: number,
    activeMotion: boolean,
    speedRatio: number,
    density: number,
    options: RainySeaOptions,
    w: number,
    h: number
  ): void {
    if (w < 2 || h < 2) return;
    if (Math.abs(w - this.w) > 1 || Math.abs(h - this.h) > 1 || density !== this.density) {
      this.resize(w, h, density);
    }

    const dt = Math.min(0.05, Math.max(0.001, rawDt));
    const targetWindRad = ((options.windEnabled ? options.windAngleDeg : 0) * Math.PI) / 180;
    this._smoothWindRad += (targetWindRad - this._smoothWindRad) * Math.min(1, dt * 6);
    this._smoothDropScale += (options.dropScale - this._smoothDropScale) * Math.min(1, dt * 8);

    // 闪电在手动触发或运动态下推进双闪/余辉衰减曲线
    this.updateLightning(dt, activeMotion && options.lightningEnabled);

    if (!activeMotion) {
      // 暂停冻结时仅推进已激活波纹衰减，保证画面自然收尾
      for (let i = this.ripples.length - 1; i >= 0; i--) {
        this.ripples[i].age += dt;
        if (this.ripples[i].age >= this.ripples[i].duration) {
          this.ripples.splice(i, 1);
        }
      }
      return;
    }

    const effDt = dt * clamp(speedRatio, 0.3, 1.8);
    this.time += effDt;

    const cloudWind = 1 + Math.sin(this._smoothWindRad) * 3.2;
    for (let i = 0; i < this.clouds.length; i++) {
      this.clouds[i].x += this.clouds[i].speed * cloudWind * effDt;
    }

    for (let i = this.ripples.length - 1; i >= 0; i--) {
      this.ripples[i].age += effDt;
      if (this.ripples[i].age >= this.ripples[i].duration) {
        this.ripples.splice(i, 1);
      }
    }

    this.stepRainLayer(this.farDrops, "far", effDt, 0.14);
    this.stepRainLayer(this.midDrops, "mid", effDt, 0.34);
    if (options.foregroundRain) {
      this.stepRainLayer(this.nearDrops, "near", effDt, 0.55);
    }
  }

  renderBackdrop(ctx: CanvasRenderingContext2D, w: number, h: number): void {
    if (w < 2 || h < 2) return;
    if (Math.abs(w - this.w) > 1 || Math.abs(h - this.h) > 1) {
      this.resize(w, h, this.density);
    }
    const horizonY = this.horizonY;
    const waterH = this.waterH;
    const flash = this._flashIntensity;

    this.renderSkyAndClouds(ctx, w, h, horizonY, flash);
    this.renderSea(ctx, w, h, horizonY, waterH, flash);
    this.renderVignette(ctx, w, h);
  }

  renderMidRainAndRipples(ctx: CanvasRenderingContext2D, w: number, h: number): void {
    if (w < 2 || h < 2) return;
    const flash = this._flashIntensity;
    this.renderRipples(ctx, flash);
    this.renderRainDrops(ctx, this.farDrops, "far", w, flash);
    this.renderRainDrops(ctx, this.midDrops, "mid", w, flash);
  }

  renderForegroundRain(ctx: CanvasRenderingContext2D, w: number, h: number): void {
    ctx.clearRect(0, 0, w, h);
    if (w < 2 || h < 2) return;
    this.renderRainDrops(ctx, this.nearDrops, "near", w, this._flashIntensity);
  }

  private randRange(min: number, max: number): number {
    return min + this.rand() * (max - min);
  }

  private initClouds(): void {
    this.clouds.length = 0;
    for (let i = 0; i < 14; i++) {
      this.clouds.push({
        x: this.rand(),
        y: this.randRange(0.02, 0.56),
        rx: this.randRange(0.22, 0.48),
        ry: this.randRange(0.1, 0.24),
        speed: this.randRange(0.0025, 0.008),
        phase: this.randRange(0, Math.PI * 2),
        alpha: this.randRange(0.14, 0.34),
        tone: i % 3 === 0 ? "dark" : "slate",
      });
    }
  }

  private initSeaBands(): void {
    this.seaBands.length = 0;
    const count = 46;
    for (let i = 0; i < count; i++) {
      const u = i / (count - 1);
      const depth = Math.pow(u, 1.92);
      this.seaBands.push({
        u,
        depth,
        phase: this.randRange(0, Math.PI * 2),
        freq: lerp(4.2, 1.35, u),
        speed: lerp(0.55, 1.45, u),
        segments: Math.floor(lerp(8, 4, u)),
        seed: this.randRange(0, 100),
      });
    }
  }

  private createRainDrop(layer: "far" | "mid" | "near", randomY: boolean): RainDrop {
    const w = Math.max(100, this.w);
    const h = Math.max(100, this.h);
    const horizonY = this.horizonY;
    const waterH = this.waterH;

    let depthNorm: number;
    let speed: number;
    let baseLen: number;
    let baseWidth: number;
    let baseAlpha: number;
    let targetY: number;

    if (layer === "far") {
      depthNorm = this.randRange(0.02, 0.32);
      speed = this.randRange(360, 520);
      baseLen = this.randRange(14, 24);
      baseWidth = this.randRange(0.55, 0.85);
      baseAlpha = this.randRange(0.07, 0.16);
      targetY = horizonY + Math.pow(depthNorm, 1.7) * waterH;
    } else if (layer === "mid") {
      depthNorm = this.randRange(0.25, 0.78);
      speed = this.randRange(680, 960);
      baseLen = this.randRange(26, 46);
      baseWidth = this.randRange(0.85, 1.35);
      baseAlpha = this.randRange(0.16, 0.3);
      targetY = horizonY + Math.pow(depthNorm, 1.65) * waterH;
    } else {
      depthNorm = this.randRange(0.72, 1.0);
      speed = this.randRange(1120, 1520);
      baseLen = this.randRange(52, 86);
      baseWidth = this.randRange(1.4, 2.25);
      baseAlpha = this.randRange(0.11, 0.21);
      targetY =
        this.rand() < 0.48 ? horizonY + Math.pow(depthNorm, 1.5) * waterH : h + 120;
    }

    const margin = w * 0.35;
    return {
      x: this.randRange(-margin, w + margin),
      y: randomY ? this.randRange(-120, targetY) : this.randRange(-140, -15),
      speed,
      baseLen,
      baseWidth,
      baseAlpha,
      targetY,
      depthNorm,
    };
  }

  private initRainLayers(): void {
    const mul = clamp(this.density / 100, 0.2, 1.2);
    const farCount = Math.max(24, Math.round(BASE_FAR_COUNT * mul));
    const midCount = Math.max(20, Math.round(BASE_MID_COUNT * mul));
    const nearCount = Math.max(8, Math.round(BASE_NEAR_COUNT * mul));

    this.farDrops = Array.from({ length: farCount }, () => this.createRainDrop("far", true));
    this.midDrops = Array.from({ length: midCount }, () => this.createRainDrop("mid", true));
    this.nearDrops = Array.from({ length: nearCount }, () => this.createRainDrop("near", true));
  }

  private spawnRipple(x: number, y: number): void {
    if (this.ripples.length >= MAX_RIPPLES) return;
    const depth = clamp((y - this.horizonY) / Math.max(1, this.waterH), 0, 1);
    const scale = this._smoothDropScale;
    const maxRx = lerp(9, 44, Math.pow(depth, 0.85)) * this.randRange(0.82, 1.22) * scale;
    const aspect = lerp(0.14, 0.29, depth);
    const rings = this.rand() < 0.58 ? 2 : 1;

    this.ripples.push({
      x,
      y,
      depth,
      maxRx,
      aspect,
      rings,
      age: 0,
      duration: lerp(0.65, 1.35, depth) * this.randRange(0.85, 1.15),
      splashAlpha: lerp(0.28, 0.52, depth),
      splashH: lerp(2.5, 9.5, depth) * scale,
    });
  }

  private updateLightning(dt: number, allowAutoTrigger: boolean): void {
    if (this.lightningActive) {
      this.lightningElapsed += dt;
      const t = this.lightningElapsed;
      if (t < 0.04) {
        this._flashIntensity = t / 0.04;
      } else if (t < 0.13) {
        this._flashIntensity = lerp(1.0, 0.16, (t - 0.04) / 0.09);
      } else if (t < 0.18) {
        this._flashIntensity = lerp(0.16, 0.64, (t - 0.13) / 0.05);
      } else if (t < 1.25) {
        this._flashIntensity = 0.64 * Math.exp(-(t - 0.18) * 4.8);
      } else {
        this._flashIntensity = 0;
        this.lightningActive = false;
      }
    } else {
      this._flashIntensity = 0;
      if (allowAutoTrigger) {
        this.nextLightningTimer -= dt;
        if (this.nextLightningTimer <= 0) {
          this.triggerLightning();
        }
      }
    }
  }

  private stepRainLayer(
    list: RainDrop[],
    layer: "far" | "mid" | "near",
    dt: number,
    rippleProb: number
  ): void {
    const angle = this._smoothWindRad;
    const sinA = Math.sin(angle);
    const cosA = Math.cos(angle);
    const windSpeedBoost = 1 + Math.abs(sinA) * 0.55;
    const dropScale = this._smoothDropScale;
    const w = this.w;
    const h = this.h;
    const margin = w * 0.35;

    for (let i = 0; i < list.length; i++) {
      const r = list[i];
      const spd = r.speed * windSpeedBoost * (0.85 + dropScale * 0.15);
      r.x += sinA * spd * dt;
      r.y += cosA * spd * dt;

      const len = r.baseLen * (0.68 + dropScale * 0.36) * (1 + Math.abs(sinA) * 0.25);
      const tx = r.x - sinA * len;
      const ty = r.y - cosA * len;

      if (r.y >= r.targetY) {
        if (r.targetY < h && r.x >= 0 && r.x <= w && this.rand() < rippleProb) {
          const ratio = clamp((r.targetY - ty) / Math.max(0.001, r.y - ty), 0, 1);
          const hitX = tx + (r.x - tx) * ratio;
          this.spawnRipple(hitX, r.targetY);
        }
        list[i] = this.createRainDrop(layer, false);
        continue;
      }

      if (r.x < -margin) r.x += w + margin * 2;
      else if (r.x > w + margin) r.x -= w + margin * 2;
    }
  }

  private renderSkyAndClouds(
    ctx: CanvasRenderingContext2D,
    w: number,
    h: number,
    horizonY: number,
    flash: number
  ): void {
    const flashBoost = flash * 38;
    const skyGrad = ctx.createLinearGradient(0, 0, 0, horizonY + h * 0.08);
    skyGrad.addColorStop(
      0,
      `rgb(${5 + flashBoost * 0.35}, ${9 + flashBoost * 0.45}, ${17 + flashBoost * 0.65})`
    );
    skyGrad.addColorStop(
      0.55,
      `rgb(${11 + flashBoost * 0.45}, ${20 + flashBoost * 0.6}, ${34 + flashBoost * 0.85})`
    );
    skyGrad.addColorStop(
      1,
      `rgb(${19 + flashBoost * 0.55}, ${32 + flashBoost * 0.72}, ${51 + flashBoost * 0.95})`
    );
    ctx.fillStyle = skyGrad;
    ctx.fillRect(0, 0, w, horizonY + 4);

    if (flash > 0.01) {
      const cx = this._lightningX * w;
      const cy = this._lightningY * h;
      const rad = Math.max(w, h) * 0.46 * this._lightningScale;

      const g1 = ctx.createRadialGradient(cx, cy, 0, cx, cy, rad);
      g1.addColorStop(0, `rgba(218, 240, 255, ${0.62 * flash})`);
      g1.addColorStop(0.28, `rgba(148, 198, 242, ${0.34 * flash})`);
      g1.addColorStop(0.65, `rgba(74, 118, 168, ${0.12 * flash})`);
      g1.addColorStop(1, "rgba(20, 40, 68, 0)");
      ctx.fillStyle = g1;
      ctx.fillRect(0, 0, w, horizonY + h * 0.12);

      const cx2 = this._subX * w;
      const cy2 = this._subY * h;
      const rad2 = rad * 0.62;
      const g2 = ctx.createRadialGradient(cx2, cy2, 0, cx2, cy2, rad2);
      g2.addColorStop(0, `rgba(200, 232, 255, ${0.42 * flash})`);
      g2.addColorStop(0.5, `rgba(110, 165, 220, ${0.14 * flash})`);
      g2.addColorStop(1, "rgba(15, 30, 52, 0)");
      ctx.fillStyle = g2;
      ctx.fillRect(0, 0, w, horizonY + h * 0.1);
    }

    for (let i = 0; i < this.clouds.length; i++) {
      const c = this.clouds[i];
      const cx = (((c.x % 1.4) + 1.4) % 1.4) - 0.2;
      const x = cx * w;
      const y = c.y * horizonY + Math.sin(this.time * 0.16 + c.phase) * (horizonY * 0.025);
      const rx = c.rx * w;
      const ry = c.ry * horizonY;

      ctx.save();
      ctx.translate(x, y);
      ctx.scale(1, ry / Math.max(1, rx));

      const grad = ctx.createRadialGradient(0, 0, rx * 0.08, 0, 0, rx);
      if (c.tone === "dark") {
        grad.addColorStop(0, `rgba(4, 8, 15, ${c.alpha * 1.1})`);
        grad.addColorStop(0.6, `rgba(8, 15, 26, ${c.alpha * 0.55})`);
        grad.addColorStop(1, "rgba(8, 14, 24, 0)");
      } else {
        const lit = flash * 42;
        grad.addColorStop(
          0,
          `rgba(${24 + lit * 0.8}, ${38 + lit}, ${58 + lit * 1.15}, ${c.alpha * (0.85 + flash * 0.5)})`
        );
        grad.addColorStop(
          0.55,
          `rgba(${14 + lit * 0.4}, ${24 + lit * 0.5}, ${39 + lit * 0.65}, ${c.alpha * 0.45})`
        );
        grad.addColorStop(1, "rgba(12, 20, 34, 0)");
      }

      ctx.fillStyle = grad;
      ctx.beginPath();
      ctx.arc(0, 0, rx, 0, Math.PI * 2);
      ctx.fill();
      ctx.restore();
    }
  }

  private renderSea(
    ctx: CanvasRenderingContext2D,
    w: number,
    h: number,
    horizonY: number,
    waterH: number,
    f: number
  ): void {
    const seaGrad = ctx.createLinearGradient(0, horizonY, 0, h);
    seaGrad.addColorStop(0, `rgb(${30 + f * 38}, ${43 + f * 52}, ${60 + f * 70})`);
    seaGrad.addColorStop(0.14, `rgb(${18 + f * 24}, ${29 + f * 36}, ${46 + f * 52})`);
    seaGrad.addColorStop(0.45, `rgb(${9 + f * 14}, ${17 + f * 22}, ${30 + f * 34})`);
    seaGrad.addColorStop(0.78, `rgb(${4 + f * 6}, ${8 + f * 10}, ${16 + f * 16})`);
    seaGrad.addColorStop(1, `rgb(${2 + f * 2}, ${4 + f * 4}, ${8 + f * 7})`);
    ctx.fillStyle = seaGrad;
    ctx.fillRect(0, horizonY, w, waterH + 2);

    if (f > 0.01) {
      const lx = this._lightningX * w;
      const reflGrad = ctx.createRadialGradient(
        lx,
        horizonY + waterH * 0.08,
        4,
        lx,
        horizonY + waterH * 0.24,
        w * 0.42
      );
      reflGrad.addColorStop(0, `rgba(185, 222, 250, ${0.34 * f})`);
      reflGrad.addColorStop(0.4, `rgba(98, 146, 196, ${0.14 * f})`);
      reflGrad.addColorStop(1, "rgba(10, 20, 36, 0)");
      ctx.fillStyle = reflGrad;
      ctx.fillRect(0, horizonY, w, waterH);
    }

    const windFactor = 1 + Math.abs(Math.sin(this._smoothWindRad)) * 2.2;
    const windDir = this._smoothWindRad >= 0 ? 1 : -1;
    const drift = this.time * 0.35 * windFactor * windDir;
    const lx = this._lightningX * w;

    for (let i = 0; i < this.seaBands.length; i++) {
      const b = this.seaBands[i];
      const y = horizonY + b.depth * waterH;
      const bandH = lerp(1.6, 15.5, b.depth);
      const segCount = b.segments;
      const segW = w / segCount;

      for (let s = -1; s <= segCount; s++) {
        const n = Math.sin(
          s * b.freq + this.time * b.speed * 0.75 + b.phase + drift * (0.4 + b.u)
        );
        const n2 = Math.cos(s * (b.freq * 0.63) - this.time * 0.42 + b.seed);
        const waveVal = (n + n2) * 0.5;

        const cx = (s + 0.5) * segW + n2 * segW * 0.32;
        const rx = segW * lerp(0.55, 0.92, b.depth);
        const ry = bandH * (0.75 + Math.abs(waveVal) * 0.45);
        const proximityToHorizon = 1 - b.u;
        const flashAlign = f > 0.01 ? Math.max(0, 1 - Math.abs(cx - lx) / (w * 0.45)) : 0;

        if (waveVal > 0) {
          const alpha =
            (lerp(0.018, 0.085, proximityToHorizon) +
              flashAlign * f * 0.14 * (0.35 + proximityToHorizon)) *
            waveVal;
          const g = ctx.createRadialGradient(0, 0, 0, 0, 0, rx);
          g.addColorStop(0, `rgba(${155 + f * 75}, ${182 + f * 60}, ${212 + f * 40}, ${alpha})`);
          g.addColorStop(0.65, `rgba(110, 138, 170, ${alpha * 0.35})`);
          g.addColorStop(1, "rgba(20, 34, 52, 0)");

          ctx.save();
          ctx.translate(cx, y);
          ctx.scale(1, ry / Math.max(1, rx));
          ctx.fillStyle = g;
          ctx.beginPath();
          ctx.arc(0, 0, rx, 0, Math.PI * 2);
          ctx.fill();
          ctx.restore();
        } else {
          const alpha = lerp(0.16, 0.34, b.depth) * -waveVal;
          const g = ctx.createRadialGradient(0, 0, 0, 0, 0, rx);
          g.addColorStop(0, `rgba(1, 3, 7, ${alpha})`);
          g.addColorStop(1, "rgba(1, 3, 7, 0)");

          ctx.save();
          ctx.translate(cx, y + bandH * 0.25);
          ctx.scale(1, (ry * 1.15) / Math.max(1, rx));
          ctx.fillStyle = g;
          ctx.beginPath();
          ctx.arc(0, 0, rx, 0, Math.PI * 2);
          ctx.fill();
          ctx.restore();
        }
      }
    }

    // 海平线柔和雨雾过渡带（atmospheric haze）
    const hazeH = h * 0.11;
    const hazeGrad = ctx.createLinearGradient(
      0,
      horizonY - hazeH * 0.65,
      0,
      horizonY + hazeH * 0.55
    );
    hazeGrad.addColorStop(0, "rgba(22, 34, 52, 0)");
    hazeGrad.addColorStop(
      0.48,
      `rgba(${34 + f * 44}, ${48 + f * 58}, ${68 + f * 78}, ${0.56 + f * 0.16})`
    );
    hazeGrad.addColorStop(
      0.62,
      `rgba(${28 + f * 36}, ${40 + f * 48}, ${58 + f * 66}, ${0.42 + f * 0.14})`
    );
    hazeGrad.addColorStop(1, "rgba(12, 20, 34, 0)");
    ctx.fillStyle = hazeGrad;
    ctx.fillRect(0, horizonY - hazeH * 0.65, w, hazeH * 1.2);
  }

  private renderRipples(ctx: CanvasRenderingContext2D, f: number): void {
    if (this.ripples.length === 0) return;
    const brightBoost = 1 + f * 1.35;
    ctx.save();
    for (let i = 0; i < this.ripples.length; i++) {
      const rp = this.ripples[i];
      const p = rp.age / rp.duration;

      for (let k = 0; k < rp.rings; k++) {
        const ringP = p - k * 0.16;
        if (ringP <= 0 || ringP >= 1) continue;
        const ringEase = 1 - Math.pow(1 - ringP, 2.2);
        const ringFade = Math.pow(1 - ringP, 1.65) * (k === 0 ? 1 : 0.62);

        const rx = Math.max(1.2, rp.maxRx * ringEase);
        const ry = rx * rp.aspect;
        const alpha = clamp(lerp(0.14, 0.34, rp.depth) * ringFade * brightBoost, 0, 0.65);

        ctx.strokeStyle = `rgba(${176 + f * 68}, ${205 + f * 45}, ${236 + f * 19}, ${alpha})`;
        ctx.lineWidth = lerp(0.65, 1.35, rp.depth) * (1 - ringP * 0.45);
        ctx.beginPath();
        ctx.ellipse(rp.x, rp.y, rx, ry, 0, 0, Math.PI * 2);
        ctx.stroke();
      }

      if (p < 0.28) {
        const sp = p / 0.28;
        const spFade = Math.sin(sp * Math.PI);
        const mistR = lerp(2.2, 7.0, rp.depth) * this._smoothDropScale * (0.6 + sp * 0.7);
        const cy = rp.y - rp.splashH * sp * 0.35;
        const mg = ctx.createRadialGradient(
          rp.x,
          rp.y - rp.splashH * sp * 0.5,
          0,
          rp.x,
          cy,
          mistR
        );
        mg.addColorStop(
          0,
          `rgba(210, 232, 252, ${rp.splashAlpha * spFade * 0.45 * brightBoost})`
        );
        mg.addColorStop(1, "rgba(180, 210, 240, 0)");
        ctx.fillStyle = mg;
        ctx.beginPath();
        ctx.arc(rp.x, cy, mistR, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    ctx.restore();
  }

  private renderRainDrops(
    ctx: CanvasRenderingContext2D,
    list: RainDrop[],
    layer: "far" | "mid" | "near",
    w: number,
    flash: number
  ): void {
    if (list.length === 0) return;
    const angle = this._smoothWindRad;
    const sinA = Math.sin(angle);
    const cosA = Math.cos(angle);
    const dropScale = this._smoothDropScale;
    const cR = Math.round(165 + flash * 75);
    const cG = Math.round(192 + flash * 55);
    const cB = Math.round(225 + flash * 30);

    ctx.save();
    ctx.lineCap = "round";

    for (let i = 0; i < list.length; i++) {
      const r = list[i];
      if (r.x < -40 || r.x > w + 40 || r.y < -60) continue;

      const len = r.baseLen * (0.68 + dropScale * 0.36) * (1 + Math.abs(sinA) * 0.25);
      const width = r.baseWidth * (0.58 + dropScale * 0.42);

      let hx = r.x;
      let hy = r.y;
      const tx = hx - sinA * len;
      const ty = hy - cosA * len;

      if (hy > r.targetY) {
        const ratio = clamp((r.targetY - ty) / Math.max(0.001, hy - ty), 0, 1);
        hx = tx + (hx - tx) * ratio;
        hy = r.targetY;
      }

      const alpha = clamp(r.baseAlpha * (1 + flash * 1.45), 0, 0.72);
      if (layer === "far") {
        ctx.strokeStyle = `rgba(${cR}, ${cG}, ${cB}, ${alpha})`;
      } else {
        const grad = ctx.createLinearGradient(tx, ty, hx, hy);
        grad.addColorStop(0, `rgba(${cR}, ${cG}, ${cB}, 0)`);
        grad.addColorStop(0.62, `rgba(${cR}, ${cG}, ${cB}, ${alpha * 0.52})`);
        grad.addColorStop(
          1,
          `rgba(${Math.min(255, cR + 28)}, ${Math.min(255, cG + 24)}, 255, ${alpha})`
        );
        ctx.strokeStyle = grad;
      }
      ctx.lineWidth = width;
      ctx.beginPath();
      ctx.moveTo(tx, ty);
      ctx.lineTo(hx, hy);
      ctx.stroke();
    }

    ctx.restore();
  }

  private renderVignette(ctx: CanvasRenderingContext2D, w: number, h: number): void {
    const maxR = Math.hypot(w * 0.5, h * 0.5);
    const vig = ctx.createRadialGradient(
      w * 0.5,
      h * 0.48,
      maxR * 0.42,
      w * 0.5,
      h * 0.5,
      maxR * 1.05
    );
    vig.addColorStop(0, "rgba(0, 0, 0, 0)");
    vig.addColorStop(0.72, `rgba(2, 5, 10, ${VIGNETTE_STRENGTH * 0.34})`);
    vig.addColorStop(1, `rgba(1, 3, 7, ${VIGNETTE_STRENGTH})`);
    ctx.fillStyle = vig;
    ctx.fillRect(0, 0, w, h);
  }
}

export const sharedRainySeaEngine = new RainySeaEngine();

export function triggerRainySeaLightning(): void {
  sharedRainySeaEngine.triggerLightning();
}
