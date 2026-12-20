import { getSnowCrystalSprites } from "./sprites";
import type { RefreshedProgressStyle, RefreshedWeatherEffect } from "./types";
import { WEATHER_FIELD_BINS, type RefreshedWeatherPhysicsEngine } from "./weatherPhysicsEngine";

export interface RenderBarProgressOptions {
  ctx: CanvasRenderingContext2D;
  w: number;
  h: number;
  pct: number;
  simTime: number;
  expanded: boolean;
  progressStyle: RefreshedProgressStyle;
  weatherEffect: RefreshedWeatherEffect;
  tint: string;
  physics: RefreshedWeatherPhysicsEngine;
}

/**
 * 计算与已播放长度解耦的平滑高光中心坐标：
 * 使用常量周期（% 1）再线性映射到当前轨道范围，避免因 tx 随播放进度递增导致的取模相位回跳抽搐。
 */
export function computeSmoothShimmerX(
  simTime: number,
  activeLen: number,
  sweepRateHz = 0.36,
  margin = 28
): number {
  const safeTime = Number.isFinite(simTime) && simTime >= 0 ? simTime : 0;
  const phase = (safeTime * sweepRateHz) % 1;
  const span = Math.max(120, activeLen);
  return -margin + phase * (span + margin * 2);
}

interface BarStaticSprites {
  waveHalo: HTMLCanvasElement;
  winterGlow: HTMLCanvasElement;
  waterDrop: HTMLCanvasElement;
}

interface SnowDriftCache {
  canvas: HTMLCanvasElement;
  ctx: CanvasRenderingContext2D;
  w: number;
  h: number;
  dpr: number;
  baseY: number;
  hash: number;
  lastBakeTime: number;
}

interface BarProgressCtxCache {
  trackGradKey: string;
  trackGrad: CanvasGradient | null;
  shimmerGrad: CanvasGradient | null;
  waveBodyGrad: CanvasGradient | null;
  waveHaloGrad: CanvasGradient | null;
  winterGlowGrad: CanvasGradient | null;
  waterDropGrad: CanvasGradient | null;
  planetGlowTint: string;
  planetGlowGrad: CanvasGradient | null;
  snowDriftCache: SnowDriftCache | null;
}

const ctxCacheMap = new WeakMap<CanvasRenderingContext2D, BarProgressCtxCache>();
let staticSprites: BarStaticSprites | null = null;

function getBarStaticSprites(): BarStaticSprites | null {
  if (staticSprites) return staticSprites;
  if (typeof document === "undefined") return null;

  const waveHalo = document.createElement("canvas");
  waveHalo.width = 36;
  waveHalo.height = 36;
  const whCtx = waveHalo.getContext("2d");
  if (whCtx) {
    const g = whCtx.createRadialGradient(18, 18, 1, 18, 18, 15);
    g.addColorStop(0, "rgba(186, 242, 255, 0.68)");
    g.addColorStop(0.55, "rgba(56, 189, 248, 0.24)");
    g.addColorStop(1, "rgba(56, 189, 248, 0)");
    whCtx.fillStyle = g;
    whCtx.beginPath();
    whCtx.arc(18, 18, 15, 0, Math.PI * 2);
    whCtx.fill();
  }

  const winterGlow = document.createElement("canvas");
  winterGlow.width = 32;
  winterGlow.height = 32;
  const wgCtx = winterGlow.getContext("2d");
  if (wgCtx) {
    const g = wgCtx.createRadialGradient(16, 16, 1, 16, 16, 13);
    g.addColorStop(0, "rgba(186, 230, 253, 0.92)");
    g.addColorStop(1, "rgba(186, 230, 253, 0)");
    wgCtx.fillStyle = g;
    wgCtx.beginPath();
    wgCtx.arc(16, 16, 13, 0, Math.PI * 2);
    wgCtx.fill();
  }

  const waterDrop = document.createElement("canvas");
  waterDrop.width = 32;
  waterDrop.height = 32;
  const wdCtx = waterDrop.getContext("2d");
  if (wdCtx) {
    const rad = 12;
    const g = wdCtx.createRadialGradient(16 - rad * 0.3, 16 - rad * 0.3, 1, 16, 16, rad);
    g.addColorStop(0, "#ffffff");
    g.addColorStop(0.5, "#67e8f9");
    g.addColorStop(1, "rgba(2, 132, 199, 0.92)");
    wdCtx.fillStyle = g;
    wdCtx.beginPath();
    wdCtx.arc(16, 16, rad, 0, Math.PI * 2);
    wdCtx.fill();
    wdCtx.strokeStyle = "rgba(255, 255, 255, 0.88)";
    wdCtx.lineWidth = 2.2;
    wdCtx.stroke();
  }

  staticSprites = { waveHalo, winterGlow, waterDrop };
  return staticSprites;
}

function getCtxCache(ctx: CanvasRenderingContext2D): BarProgressCtxCache {
  let cache = ctxCacheMap.get(ctx);
  if (!cache) {
    cache = {
      trackGradKey: "",
      trackGrad: null,
      shimmerGrad: null,
      waveBodyGrad: null,
      waveHaloGrad: null,
      winterGlowGrad: null,
      waterDropGrad: null,
      planetGlowTint: "",
      planetGlowGrad: null,
      snowDriftCache: null,
    };
    ctxCacheMap.set(ctx, cache);
  }
  return cache;
}

function getTrackGrad(
  ctx: CanvasRenderingContext2D,
  cache: BarProgressCtxCache,
  progressStyle: RefreshedProgressStyle,
  tint: string
): CanvasGradient {
  const key = `${progressStyle}:${tint}`;
  if (cache.trackGrad && cache.trackGradKey === key) return cache.trackGrad;

  const g = ctx.createLinearGradient(0, 0, 256, 0);
  if (progressStyle === "winter") {
    g.addColorStop(0, "#3b82f6");
    g.addColorStop(0.68, "#93c5fd");
    g.addColorStop(1, "#ffffff");
  } else if (progressStyle === "rainy") {
    g.addColorStop(0, "#0284c7");
    g.addColorStop(0.64, "#38bdf8");
    g.addColorStop(1, "#e0f7ff");
  } else if (progressStyle === "water") {
    g.addColorStop(0, "#0284c7");
    g.addColorStop(0.62, "#22d3ee");
    g.addColorStop(1, "#a5f3fc");
  } else {
    g.addColorStop(0, "#6366f1");
    g.addColorStop(0.66, tint);
    g.addColorStop(1, "#fde68a");
  }
  cache.trackGradKey = key;
  cache.trackGrad = g;
  return g;
}

function getShimmerGrad(ctx: CanvasRenderingContext2D, cache: BarProgressCtxCache): CanvasGradient {
  if (!cache.shimmerGrad) {
    const sg = ctx.createLinearGradient(-24, 0, 24, 0);
    sg.addColorStop(0, "rgba(255, 255, 255, 0)");
    sg.addColorStop(0.5, "rgba(255, 255, 255, 0.78)");
    sg.addColorStop(1, "rgba(255, 255, 255, 0)");
    cache.shimmerGrad = sg;
  }
  return cache.shimmerGrad;
}

function getPlanetGlowGrad(
  ctx: CanvasRenderingContext2D,
  cache: BarProgressCtxCache,
  tint: string
): CanvasGradient {
  if (!cache.planetGlowGrad || cache.planetGlowTint !== tint) {
    const g = ctx.createRadialGradient(0, 0, 1, 0, 0, 13);
    g.addColorStop(0, tint);
    g.addColorStop(1, "rgba(0, 0, 0, 0)");
    cache.planetGlowTint = tint;
    cache.planetGlowGrad = g;
  }
  return cache.planetGlowGrad;
}

function drawSnowDriftBody(
  ctx: CanvasRenderingContext2D,
  w: number,
  baseY: number,
  snowDrift: Float32Array
): void {
  ctx.beginPath();
  ctx.moveTo(0, baseY);
  for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
    ctx.lineTo((i / (WEATHER_FIELD_BINS - 1)) * w, baseY - snowDrift[i]);
  }
  ctx.lineTo(w, baseY);
  ctx.closePath();

  const sg = ctx.createLinearGradient(0, baseY - 15, 0, baseY);
  sg.addColorStop(0, "rgba(255, 255, 255, 0.98)");
  sg.addColorStop(0.55, "rgba(232, 245, 255, 0.94)");
  sg.addColorStop(1, "rgba(182, 218, 248, 0.88)");
  ctx.fillStyle = sg;
  ctx.fill();

  ctx.beginPath();
  for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
    const x = (i / (WEATHER_FIELD_BINS - 1)) * w;
    const y = baseY - snowDrift[i];
    if (i === 0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  }
  ctx.strokeStyle = "rgba(186, 230, 255, 0.44)";
  ctx.lineWidth = 2.4;
  ctx.stroke();
  ctx.strokeStyle = "rgba(255, 255, 255, 0.96)";
  ctx.lineWidth = 1.1;
  ctx.stroke();
}

function drawMiniWaveHead(
  ctx: CanvasRenderingContext2D,
  cache: BarProgressCtxCache,
  sprites: BarStaticSprites | null,
  cx: number,
  cy: number,
  t: number,
  expanded: boolean
): void {
  const scale = expanded ? 1.12 : 0.88;
  const sway = Math.sin(t * 6.0) * 1.1;
  ctx.save();
  ctx.translate(cx, cy);
  ctx.scale(scale, scale);

  if (sprites) {
    ctx.drawImage(sprites.waveHalo, -18, -18, 36, 36);
  } else {
    if (!cache.waveHaloGrad) {
      const halo = ctx.createRadialGradient(0, 0, 1, 0, 0, 15);
      halo.addColorStop(0, "rgba(186, 242, 255, 0.68)");
      halo.addColorStop(0.55, "rgba(56, 189, 248, 0.24)");
      halo.addColorStop(1, "rgba(56, 189, 248, 0)");
      cache.waveHaloGrad = halo;
    }
    ctx.fillStyle = cache.waveHaloGrad;
    ctx.beginPath();
    ctx.arc(0, 0, 15, 0, Math.PI * 2);
    ctx.fill();
  }

  if (!cache.waveBodyGrad) {
    const wg = ctx.createLinearGradient(-14, 2, 8, -11);
    wg.addColorStop(0, "rgba(14, 165, 233, 0.25)");
    wg.addColorStop(0.48, "rgba(125, 211, 252, 0.94)");
    wg.addColorStop(1, "rgba(255, 255, 255, 0.99)");
    cache.waveBodyGrad = wg;
  }
  ctx.fillStyle = cache.waveBodyGrad;
  ctx.beginPath();
  ctx.moveTo(-14, 2.0);
  ctx.bezierCurveTo(-7, 2.0, -4.5, -10.2 - sway * 0.4, 3.2, -9.4 - sway * 0.5);
  ctx.bezierCurveTo(6.8, -8.8 - sway * 0.4, 7.6, -4.4, 4.0, -3.7);
  ctx.bezierCurveTo(1.2, -3.2, 1.0, -6.0, -1.6, -4.5);
  ctx.bezierCurveTo(-3.6, -3.2, -1.8, 1.8, 4.6, 2.0);
  ctx.closePath();
  ctx.fill();

  ctx.strokeStyle = "rgba(255, 255, 255, 0.97)";
  ctx.lineWidth = 1.5;
  ctx.lineCap = "round";
  ctx.beginPath();
  ctx.moveTo(-8.8, 1.0);
  ctx.bezierCurveTo(-4.2, -2.0, -3.0, -9.2 - sway * 0.4, 3.1, -8.6 - sway * 0.5);
  ctx.bezierCurveTo(6.0, -8.0 - sway * 0.4, 6.4, -5.3, 4.1, -4.3);
  ctx.stroke();

  ctx.fillStyle = "#f0faff";
  for (let k = 0; k < 3; k++) {
    const ph = (t * (2.8 + k * 0.5) + k * 0.35) % 1;
    const bx = 3.6 + ph * (6.8 + k * 2.0);
    const by = -8.4 + Math.sin(ph * Math.PI) * (-3.8 - k * 0.9) + ph * ph * 6.5;
    const br = Math.max(0.45, (1.4 - k * 0.18) * (1 - ph * 0.6));
    ctx.globalAlpha = (1 - ph) * 0.94;
    ctx.beginPath();
    ctx.arc(bx, by, br, 0, Math.PI * 2);
    ctx.fill();
  }
  ctx.restore();
}

const SPLASH_BUCKET_ALPHAS = [0.72, 0.44, 0.18];
const PUFF_BUCKET_ALPHAS = [0.78, 0.48, 0.2];
const GLINT_BUCKET_ALPHAS = [0.55, 0.9];

export function renderRefreshedBarProgress(options: RenderBarProgressOptions): void {
  const { ctx, w, h, pct, simTime, expanded, progressStyle, weatherEffect, tint, physics } = options;
  ctx.clearRect(0, 0, w, h);
  if (w < 2 || h < 2) return;

  const cache = getCtxCache(ctx);
  const sprites = getBarStaticSprites();
  const clampedPct = Math.max(0, Math.min(1, pct));
  const thick = expanded ? 5 : 3.4;
  const trackTop = (h - thick) * 0.5;
  const cy = h * 0.5;
  const tx = w * clampedPct;
  const cx = Math.max(12, Math.min(w - 12, tx));

  // 1. 雪天积雪层（紧贴进度条上沿累积，静态主体离屏缓存）
  if (weatherEffect === "snow") {
    let hasSnow = false;
    let hash = 0;
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      const v = physics.snowDrift[i];
      if (v > 0.25) hasSnow = true;
      hash += v * (1 + (i & 7) * 0.03);
    }
    if (hasSnow) {
      const baseY = cy - thick * 0.5 + 0.5;
      if (typeof document !== "undefined") {
        const dpr = typeof window !== "undefined" ? Math.min(window.devicePixelRatio || 1, 2) : 1;
        let sc = cache.snowDriftCache;
        if (!sc) {
          const canvas = document.createElement("canvas");
          const sctx = canvas.getContext("2d");
          if (sctx) {
            sc = { canvas, ctx: sctx, w: 0, h: 0, dpr: 0, baseY: -1, hash: -1, lastBakeTime: -1 };
            cache.snowDriftCache = sc;
          }
        }
        if (sc) {
          const sizeChanged = sc.w !== w || sc.h !== h || sc.dpr !== dpr || Math.abs(sc.baseY - baseY) > 0.05;
          const diff = Math.abs(hash - sc.hash);
          const needsBake =
            sizeChanged || diff > 1.5 || (diff > 0.2 && Math.abs(simTime - sc.lastBakeTime) >= 0.08);
          if (needsBake) {
            if (sizeChanged) {
              sc.canvas.width = Math.max(2, Math.round(w * dpr));
              sc.canvas.height = Math.max(2, Math.round(h * dpr));
              sc.w = w;
              sc.h = h;
              sc.dpr = dpr;
              sc.baseY = baseY;
            }
            sc.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
            sc.ctx.clearRect(0, 0, w, h);
            drawSnowDriftBody(sc.ctx, w, baseY, physics.snowDrift);
            sc.hash = hash;
            sc.lastBakeTime = simTime;
          }
          ctx.drawImage(sc.canvas, 0, 0, w, h);
        } else {
          drawSnowDriftBody(ctx, w, baseY, physics.snowDrift);
        }
      } else {
        drawSnowDriftBody(ctx, w, baseY, physics.snowDrift);
      }

      // 晶面微闪分 2 档透明度合批绘制
      ctx.fillStyle = "#ffffff";
      for (let b = 0; b < 2; b++) {
        let started = false;
        for (let i = 3; i < WEATHER_FIELD_BINS; i += 14) {
          const drift = physics.snowDrift[i];
          if (drift < 2.2) continue;
          const gl = Math.pow(0.5 + 0.5 * Math.sin(simTime * 3.4 + i), 4);
          if (gl <= 0.35) continue;
          const bucket = gl >= 0.72 ? 1 : 0;
          if (bucket !== b) continue;
          if (!started) {
            ctx.beginPath();
            started = true;
          }
          const gx = (i / (WEATHER_FIELD_BINS - 1)) * w;
          const gy = baseY - drift + 1.2;
          const gr = 1.3 * gl;
          ctx.moveTo(gx + gr, gy);
          ctx.arc(gx, gy, gr, 0, Math.PI * 2);
        }
        if (started) {
          ctx.globalAlpha = GLINT_BUCKET_ALPHAS[b];
          ctx.fill();
        }
      }
      ctx.globalAlpha = 1;
    }

    const puffs = physics.snowPuffs;
    if (puffs.length > 0) {
      ctx.fillStyle = "#f5fcff";
      for (let b = 0; b < 3; b++) {
        let started = false;
        for (let i = 0; i < puffs.length; i++) {
          const pf = puffs[i];
          const p = pf.age / pf.maxAge;
          const bucket = p < 0.33 ? 0 : p < 0.67 ? 1 : 2;
          if (bucket !== b) continue;
          if (!started) {
            ctx.beginPath();
            started = true;
          }
          const px = pf.x * w;
          const pr = Math.max(0.2, pf.r * (1 - p));
          ctx.moveTo(px + pr, pf.y);
          ctx.arc(px, pf.y, pr, 0, Math.PI * 2);
        }
        if (started) {
          ctx.globalAlpha = PUFF_BUCKET_ALPHAS[b];
          ctx.fill();
        }
      }
      ctx.globalAlpha = 1;
    }
  }

  // 2. 雨天撞击溅花冠（分 3 档透明度合批绘制，零 save/restore 与字符串分配）
  if (weatherEffect === "rain" && physics.sillSplashes.length > 0) {
    const baseY = cy - thick * 0.5;
    const splashes = physics.sillSplashes;
    ctx.lineWidth = 1;
    ctx.strokeStyle = "#d6f4ff";
    ctx.fillStyle = "#ebfaff";
    for (let b = 0; b < 3; b++) {
      let started = false;
      for (let i = 0; i < splashes.length; i++) {
        const sp = splashes[i];
        const p = sp.age / sp.maxAge;
        const bucket = p < 0.33 ? 0 : p < 0.67 ? 1 : 2;
        if (bucket !== b) continue;
        if (!started) {
          ctx.beginPath();
          started = true;
        }
        const sx = sp.x * w;
        const spread = 2 + p * sp.r * 1.4;
        const lift = Math.sin(p * Math.PI) * sp.r * 1.25;
        ctx.moveTo(sx - spread, baseY);
        ctx.quadraticCurveTo(sx, baseY - lift * 0.9, sx + spread, baseY);
      }
      if (!started) continue;
      ctx.globalAlpha = SPLASH_BUCKET_ALPHAS[b];
      ctx.stroke();

      ctx.beginPath();
      for (let i = 0; i < splashes.length; i++) {
        const sp = splashes[i];
        const p = sp.age / sp.maxAge;
        const bucket = p < 0.33 ? 0 : p < 0.67 ? 1 : 2;
        if (bucket !== b) continue;
        const sx = sp.x * w;
        const spread = 2 + p * sp.r * 1.4;
        const lift = Math.sin(p * Math.PI) * sp.r * 1.25;
        const dr1 = 1.1 * (1 - p * 0.5);
        const dr2 = 1.0 * (1 - p * 0.5);
        const lx = sx - spread * 0.85;
        const ly = baseY - lift;
        const rx = sx + spread * 0.85;
        const ry = baseY - lift * 0.85;
        ctx.moveTo(lx + dr1, ly);
        ctx.arc(lx, ly, dr1, 0, Math.PI * 2);
        ctx.moveTo(rx + dr2, ry);
        ctx.arc(rx, ry, dr2, 0, Math.PI * 2);
      }
      ctx.fill();
    }
    ctx.globalAlpha = 1;
  }

  // 3. 底轨严格居中于 cy
  ctx.fillStyle = "rgba(255, 255, 255, 0.16)";
  ctx.fillRect(0, trackTop, w, thick);

  if (progressStyle === "classic") {
    ctx.fillStyle = tint;
    ctx.fillRect(0, trackTop, tx, thick);
    if (expanded) {
      ctx.fillStyle = "#ffffff";
      ctx.beginPath();
      ctx.arc(cx, cy, 5.5, 0, Math.PI * 2);
      ctx.fill();
      ctx.strokeStyle = tint;
      ctx.lineWidth = 2;
      ctx.stroke();
    }
    return;
  }

  // 4. 激活轨严格居中于 cy（复用缓存渐变并按 tx 缩放）
  if (tx > 0.5) {
    ctx.save();
    ctx.scale(tx / 256, 1);
    ctx.fillStyle = getTrackGrad(ctx, cache, progressStyle, tint);
    ctx.fillRect(0, trackTop, 256, thick);
    ctx.restore();
  }

  if (tx > 2) {
    const sx = computeSmoothShimmerX(simTime, tx, 0.36, 28);
    const sLeft = Math.max(0, sx - 24);
    const sRight = Math.min(tx, sx + 24);
    if (sRight > sLeft) {
      ctx.save();
      ctx.translate(sx, 0);
      ctx.fillStyle = getShimmerGrad(ctx, cache);
      ctx.fillRect(sLeft - sx, trackTop, sRight - sLeft, thick);
      ctx.restore();
    }
  }

  // 5. 主题头部严格锚定在 (cx, cy)
  if (progressStyle === "rainy") {
    drawMiniWaveHead(ctx, cache, sprites, cx, cy, simTime, expanded);
  } else if (progressStyle === "winter") {
    const glowR = expanded ? 13 : 9;
    if (sprites) {
      const glowD = glowR * 2.46;
      ctx.drawImage(sprites.winterGlow, cx - glowD * 0.5, cy - glowD * 0.5, glowD, glowD);
    } else {
      if (!cache.winterGlowGrad) {
        const g = ctx.createRadialGradient(0, 0, 1, 0, 0, 13);
        g.addColorStop(0, "rgba(186, 230, 253, 0.92)");
        g.addColorStop(1, "rgba(186, 230, 253, 0)");
        cache.winterGlowGrad = g;
      }
      ctx.save();
      ctx.translate(cx, cy);
      const sc = glowR / 13;
      ctx.scale(sc, sc);
      ctx.fillStyle = cache.winterGlowGrad;
      ctx.beginPath();
      ctx.arc(0, 0, 13, 0, Math.PI * 2);
      ctx.fill();
      ctx.restore();
    }
    const snowSprites = getSnowCrystalSprites();
    if (snowSprites.length > 0) {
      const sz = expanded ? 20 : 15;
      ctx.save();
      ctx.translate(cx, cy);
      ctx.rotate(simTime * 1.4);
      ctx.drawImage(snowSprites[snowSprites.length - 1], -sz * 0.5, -sz * 0.5, sz, sz);
      ctx.restore();
    }
  } else if (progressStyle === "water") {
    const rad = expanded ? 6.5 : 4.6;
    if (sprites) {
      const d = (rad / 12) * 32;
      ctx.drawImage(sprites.waterDrop, cx - d * 0.5, cy - d * 0.5, d, d);
    } else {
      if (!cache.waterDropGrad) {
        const dg = ctx.createRadialGradient(-0.3 * 12, -0.3 * 12, 1, 0, 0, 12);
        dg.addColorStop(0, "#ffffff");
        dg.addColorStop(0.5, "#67e8f9");
        dg.addColorStop(1, "rgba(2, 132, 199, 0.92)");
        cache.waterDropGrad = dg;
      }
      ctx.save();
      ctx.translate(cx, cy);
      const sc = rad / 12;
      ctx.scale(sc, sc);
      ctx.fillStyle = cache.waterDropGrad;
      ctx.beginPath();
      ctx.arc(0, 0, 12, 0, Math.PI * 2);
      ctx.fill();
      ctx.strokeStyle = "rgba(255, 255, 255, 0.88)";
      ctx.lineWidth = 2.2;
      ctx.stroke();
      ctx.restore();
    }
  } else {
    const glowR = expanded ? 13 : 9;
    ctx.save();
    ctx.translate(cx, cy);
    const sc = glowR / 13;
    ctx.scale(sc, sc);
    ctx.fillStyle = getPlanetGlowGrad(ctx, cache, tint);
    ctx.beginPath();
    ctx.arc(0, 0, 13, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();

    ctx.fillStyle = "#fef3c7";
    ctx.beginPath();
    ctx.arc(cx, cy, expanded ? 5.2 : 3.8, 0, Math.PI * 2);
    ctx.fill();
    if (expanded) {
      ctx.strokeStyle = "#e9d5ff";
      ctx.lineWidth = 1.4;
      ctx.beginPath();
      ctx.ellipse(cx, cy, 9.5, 3.2, -0.32, 0, Math.PI * 2);
      ctx.stroke();
    }
  }
}
