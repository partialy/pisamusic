import { computeSmoothShimmerX } from "./barProgressRenderer";
import { getMainPlayerSnowSprites } from "./sprites";
import type { MainPlayerPlanetThumbShape } from "./mainPlayerTypes";
import type { RefreshedProgressStyle } from "./types";

export interface ScrubSpark {
  x: number;
  y: number;
  vx: number;
  vy: number;
  r: number;
  age: number;
  maxAge: number;
}

export interface RenderMainPlayerProgressOptions {
  ctx: CanvasRenderingContext2D;
  w: number;
  h: number;
  pct: number;
  simTime: number;
  dt: number;
  scrubbing: boolean;
  progressStyle: RefreshedProgressStyle;
  planetThumb: MainPlayerPlanetThumbShape;
  tint: string;
  sparks: ScrubSpark[];
}

interface MainPlayerProgressCache {
  trackGradKey: string;
  trackGrad: CanvasGradient | null;
  rainyShimmerGrad: CanvasGradient | null;
  waveHaloGrad: CanvasGradient | null;
  waveBodyGrad: CanvasGradient | null;
  waterDropGrad: CanvasGradient | null;
  planetGlowTint: string;
  planetGlowGrad: CanvasGradient | null;
  cometTailGrad: CanvasGradient | null;
}

const mainCtxCacheMap = new WeakMap<CanvasRenderingContext2D, MainPlayerProgressCache>();

function getMainCache(ctx: CanvasRenderingContext2D): MainPlayerProgressCache {
  let cache = mainCtxCacheMap.get(ctx);
  if (!cache) {
    cache = {
      trackGradKey: "",
      trackGrad: null,
      rainyShimmerGrad: null,
      waveHaloGrad: null,
      waveBodyGrad: null,
      waterDropGrad: null,
      planetGlowTint: "",
      planetGlowGrad: null,
      cometTailGrad: null,
    };
    mainCtxCacheMap.set(ctx, cache);
  }
  return cache;
}

function getMainTrackGrad(
  ctx: CanvasRenderingContext2D,
  cache: MainPlayerProgressCache,
  progressStyle: RefreshedProgressStyle,
  tint: string,
  pad: number,
  tx: number,
  cy: number
): CanvasGradient {
  const qTx = Math.max(pad + 4, Math.round(tx / 4) * 4);
  const key = `${progressStyle}:${tint}:${pad}:${qTx}:${Math.round(cy)}`;
  if (cache.trackGrad && cache.trackGradKey === key) return cache.trackGrad;

  const g =
    progressStyle === "water"
      ? ctx.createLinearGradient(pad, cy - 5, qTx, cy + 5)
      : ctx.createLinearGradient(pad, cy, qTx, cy);
  if (progressStyle === "winter") {
    g.addColorStop(0, "#3b82f6");
    g.addColorStop(0.58, "#bae6fd");
    g.addColorStop(1, "#ffffff");
  } else if (progressStyle === "rainy") {
    g.addColorStop(0, "rgba(2, 132, 199, 0.85)");
    g.addColorStop(0.55, "rgba(56, 189, 248, 0.94)");
    g.addColorStop(1, "rgba(224, 247, 255, 0.98)");
  } else if (progressStyle === "water") {
    g.addColorStop(0, "rgba(2, 132, 199, 0.88)");
    g.addColorStop(0.55, "rgba(34, 211, 238, 0.94)");
    g.addColorStop(1, "rgba(186, 250, 255, 1)");
  } else {
    g.addColorStop(0, "rgba(129, 140, 248, 0.72)");
    g.addColorStop(0.68, tint);
    g.addColorStop(1, "#fef08a");
  }
  cache.trackGradKey = key;
  cache.trackGrad = g;
  return g;
}

function drawPlanetThumb(
  ctx: CanvasRenderingContext2D,
  cache: MainPlayerProgressCache,
  x: number,
  y: number,
  shape: MainPlayerPlanetThumbShape,
  tint: string,
  t: number
): void {
  ctx.save();
  ctx.translate(x, y);
  const pulse = 1 + Math.sin(t * 3.2) * 0.05;
  ctx.scale(pulse, pulse);

  if (!cache.planetGlowGrad || cache.planetGlowTint !== tint) {
    const g = ctx.createRadialGradient(0, 0, 2, 0, 0, 17);
    g.addColorStop(0, tint);
    g.addColorStop(1, "rgba(0, 0, 0, 0)");
    cache.planetGlowTint = tint;
    cache.planetGlowGrad = g;
  }
  ctx.fillStyle = cache.planetGlowGrad;
  ctx.beginPath();
  ctx.arc(0, 0, 17, 0, Math.PI * 2);
  ctx.fill();

  if (shape === "saturn") {
    ctx.fillStyle = "#fde68a";
    ctx.beginPath();
    ctx.arc(0, 0, 6.5, 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "#f5d0fe";
    ctx.lineWidth = 1.9;
    ctx.beginPath();
    ctx.ellipse(0, 0, 13.5, 4.4, -0.34, 0, Math.PI * 2);
    ctx.stroke();
  } else if (shape === "moon") {
    ctx.fillStyle = "#fef3c7";
    ctx.beginPath();
    ctx.arc(0, 0, 7.8, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "destination-out";
    ctx.beginPath();
    ctx.arc(3.6, -2.4, 6.4, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "source-over";
  } else if (shape === "sun") {
    ctx.fillStyle = "#fde047";
    ctx.beginPath();
    ctx.arc(0, 0, 5.6, 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "#fef08a";
    ctx.lineWidth = 1.6;
    ctx.beginPath();
    for (let i = 0; i < 8; i++) {
      const a = (Math.PI / 4) * i + t * 0.9;
      ctx.moveTo(Math.cos(a) * 7.8, Math.sin(a) * 7.8);
      ctx.lineTo(Math.cos(a) * 11.6, Math.sin(a) * 11.6);
    }
    ctx.stroke();
  } else if (shape === "star") {
    ctx.fillStyle = "#ffffff";
    ctx.beginPath();
    for (let i = 0; i < 8; i++) {
      const rad = i % 2 === 0 ? 10.5 : 3.4;
      const a = (Math.PI / 4) * i + t * 0.45;
      if (i === 0) ctx.moveTo(Math.cos(a) * rad, Math.sin(a) * rad);
      else ctx.lineTo(Math.cos(a) * rad, Math.sin(a) * rad);
    }
    ctx.closePath();
    ctx.fill();
  } else if (shape === "comet") {
    if (!cache.cometTailGrad) {
      const tail = ctx.createLinearGradient(-18, 0, 4, 0);
      tail.addColorStop(0, "rgba(196, 181, 253, 0)");
      tail.addColorStop(1, "rgba(255, 255, 255, 0.95)");
      cache.cometTailGrad = tail;
    }
    ctx.fillStyle = cache.cometTailGrad;
    ctx.beginPath();
    ctx.moveTo(-18, -2);
    ctx.lineTo(3, -5.2);
    ctx.lineTo(3, 5.2);
    ctx.lineTo(-18, 2);
    ctx.closePath();
    ctx.fill();
    ctx.fillStyle = "#ffffff";
    ctx.beginPath();
    ctx.arc(3, 0, 5.2, 0, Math.PI * 2);
    ctx.fill();
  } else {
    ctx.rotate(t * 0.65);
    ctx.fillStyle = "#e9d5ff";
    ctx.beginPath();
    ctx.moveTo(0, -9.5);
    ctx.lineTo(7.5, 0);
    ctx.lineTo(0, 9.5);
    ctx.lineTo(-7.5, 0);
    ctx.closePath();
    ctx.fill();
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 1.2;
    ctx.stroke();
  }
  ctx.restore();
}

export function renderMainPlayerProgress(options: RenderMainPlayerProgressOptions): void {
  const { ctx, w, h, pct, simTime, dt, scrubbing, progressStyle, planetThumb, tint, sparks } = options;
  ctx.clearRect(0, 0, w, h);
  if (w < 2 || h < 2) return;

  const cache = getMainCache(ctx);
  const pad = 16;
  const tw = Math.max(10, w - pad * 2);
  const cy = h * 0.5;
  const clamped = Math.max(0, Math.min(1, pct));
  const tx = pad + tw * clamped;

  if (progressStyle === "classic") {
    ctx.lineCap = "round";
    ctx.strokeStyle = "rgba(255, 255, 255, 0.22)";
    ctx.lineWidth = 4;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(pad + tw, cy);
    ctx.stroke();
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 4;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(tx, cy);
    ctx.stroke();
    ctx.fillStyle = "#ffffff";
    ctx.beginPath();
    ctx.arc(tx, cy, scrubbing ? 7.5 : 6, 0, Math.PI * 2);
    ctx.fill();
  } else if (progressStyle === "winter") {
    ctx.lineCap = "round";
    ctx.strokeStyle = "rgba(186, 226, 255, 0.24)";
    ctx.lineWidth = 6.5;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(pad + tw, cy);
    ctx.stroke();
    ctx.strokeStyle = getMainTrackGrad(ctx, cache, "winter", tint, pad, tx, cy);
    ctx.lineWidth = 6.5;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(tx, cy);
    ctx.stroke();

    if (pad + 14 < tx - 10) {
      ctx.fillStyle = "rgba(242, 250, 255, 0.9)";
      ctx.beginPath();
      for (let x = pad + 14; x < tx - 10; x += 24) {
        const rx = 8 + Math.sin(x * 0.17) * 3;
        ctx.moveTo(x - rx, cy - 3.6);
        ctx.ellipse(x, cy - 3.6, rx, 2.3, 0, Math.PI, Math.PI * 2);
      }
      ctx.fill();
    }
    if (tx + 18 < pad + tw - 10) {
      ctx.strokeStyle = "rgba(219, 240, 255, 0.38)";
      ctx.lineWidth = 1;
      ctx.beginPath();
      for (let x = tx + 18; x < pad + tw - 10; x += 30) {
        ctx.moveTo(x, cy - 2.5);
        ctx.lineTo(x + 4, cy + 2.5);
      }
      ctx.stroke();
    }
    const sprites = getMainPlayerSnowSprites();
    if (sprites.length > 1) {
      const sz = scrubbing ? 26 : 22;
      ctx.save();
      ctx.translate(tx, cy);
      ctx.rotate(simTime * 1.15);
      ctx.drawImage(sprites[1], -sz * 0.5, -sz * 0.5, sz, sz);
      ctx.restore();
    }
  } else if (progressStyle === "rainy") {
    ctx.lineCap = "round";
    ctx.strokeStyle = "rgba(148, 197, 230, 0.22)";
    ctx.lineWidth = 4.5;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(pad + tw, cy);
    ctx.stroke();

    ctx.strokeStyle = getMainTrackGrad(ctx, cache, "rainy", tint, pad, tx, cy);
    ctx.lineWidth = 5;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    for (let x = pad; x <= tx; x += 7) {
      const edgeGain = Math.min(1, (x - pad) / 48);
      const wy = cy + Math.sin(x * 0.065 - simTime * 5.4) * 1.15 * edgeGain;
      ctx.lineTo(x, wy);
    }
    ctx.stroke();

    const activeLen = Math.max(0, tx - pad);
    if (activeLen > 2) {
      const shimmerX = pad + computeSmoothShimmerX(simTime, activeLen, 0.42, 26);
      const sLeft = Math.max(pad, shimmerX - 26);
      const sRight = Math.min(tx, shimmerX + 26);
      if (sRight > sLeft) {
        if (!cache.rainyShimmerGrad) {
          const sg = ctx.createRadialGradient(0, 0, 1, 0, 0, 26);
          sg.addColorStop(0, "rgba(255, 255, 255, 0.78)");
          sg.addColorStop(1, "rgba(255, 255, 255, 0)");
          cache.rainyShimmerGrad = sg;
        }
        ctx.save();
        ctx.translate(shimmerX, cy);
        ctx.fillStyle = cache.rainyShimmerGrad;
        ctx.fillRect(sLeft - shimmerX, -3, sRight - sLeft, 6);
        ctx.restore();
      }
    }

    // 立体动态浪花头部
    const scale = scrubbing ? 1.22 : 1.0;
    const sway = Math.sin(simTime * 5.8) * 1.3;
    ctx.save();
    ctx.translate(tx, cy);
    ctx.scale(scale, scale);

    if (!cache.waveHaloGrad) {
      const halo = ctx.createRadialGradient(0, -1, 1, 0, -1, 18);
      halo.addColorStop(0, "rgba(186, 242, 255, 0.62)");
      halo.addColorStop(0.55, "rgba(56, 189, 248, 0.22)");
      halo.addColorStop(1, "rgba(56, 189, 248, 0)");
      cache.waveHaloGrad = halo;
    }
    ctx.fillStyle = cache.waveHaloGrad;
    ctx.beginPath();
    ctx.arc(0, -1, 18, 0, Math.PI * 2);
    ctx.fill();

    if (!cache.waveBodyGrad) {
      const wg = ctx.createLinearGradient(-15, 4, 8, -12);
      wg.addColorStop(0, "rgba(14, 165, 233, 0.25)");
      wg.addColorStop(0.45, "rgba(125, 211, 252, 0.92)");
      wg.addColorStop(1, "rgba(248, 253, 255, 0.98)");
      cache.waveBodyGrad = wg;
    }
    ctx.fillStyle = cache.waveBodyGrad;
    ctx.beginPath();
    ctx.moveTo(-16, 2.5);
    ctx.bezierCurveTo(-8, 2.5, -5, -11.5 - sway * 0.4, 3.5, -10.5 - sway * 0.6);
    ctx.bezierCurveTo(7.5, -9.8 - sway * 0.5, 8.5, -5.2, 4.6, -4.4);
    ctx.bezierCurveTo(1.6, -3.8, 1.4, -7.2, -1.6, -5.6);
    ctx.bezierCurveTo(-4.2, -4.2, -2.2, 2.2, 5.2, 2.5);
    ctx.closePath();
    ctx.fill();

    ctx.strokeStyle = "rgba(255, 255, 255, 0.96)";
    ctx.lineWidth = 1.65;
    ctx.lineCap = "round";
    ctx.beginPath();
    ctx.moveTo(-10, 1.2);
    ctx.bezierCurveTo(-5, -2.5, -3.5, -10.4 - sway * 0.4, 3.4, -9.8 - sway * 0.6);
    ctx.bezierCurveTo(6.6, -9.2 - sway * 0.5, 7.2, -6.2, 4.8, -5.0);
    ctx.stroke();

    ctx.strokeStyle = "rgba(186, 238, 255, 0.72)";
    ctx.lineWidth = 1.15;
    ctx.beginPath();
    ctx.moveTo(-14, 1.8);
    ctx.quadraticCurveTo(-8.5, -4.2 - sway * 0.3, -4.5, -1.8);
    ctx.stroke();

    ctx.fillStyle = "#f0faff";
    for (let k = 0; k < 4; k++) {
      const phase = (simTime * (2.6 + k * 0.45) + k * 0.37) % 1;
      const bx = 4.2 + phase * (7.5 + k * 2.2);
      const by = -9.2 + Math.sin(phase * Math.PI) * (-4.5 - k * 1.1) + phase * phase * 7.5;
      const br = Math.max(0.5, (1.55 - k * 0.2) * (1 - phase * 0.65));
      ctx.globalAlpha = (1 - phase) * 0.92;
      ctx.beginPath();
      ctx.arc(bx, by, br, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.restore();
  } else if (progressStyle === "water") {
    ctx.save();
    ctx.fillStyle = "rgba(186, 248, 255, 0.14)";
    ctx.strokeStyle = "rgba(186, 248, 255, 0.38)";
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.roundRect(pad, cy - 5, tw, 10, 5);
    ctx.fill();
    ctx.stroke();
    ctx.beginPath();
    ctx.roundRect(pad, cy - 5, Math.max(8, tx - pad), 10, 5);
    ctx.clip();
    ctx.fillStyle = getMainTrackGrad(ctx, cache, "water", tint, pad, tx, cy);
    ctx.beginPath();
    ctx.moveTo(pad, cy + 6);
    for (let x = pad; x <= tx + 6; x += 6) {
      ctx.lineTo(x, cy - 2 + Math.sin(x * 0.08 - simTime * 5.2) * 1.8);
    }
    ctx.lineTo(tx + 6, cy + 6);
    ctx.closePath();
    ctx.fill();
    ctx.fillStyle = "rgba(255, 255, 255, 0.72)";
    const bubbleSpan = Math.max(120, tw);
    ctx.beginPath();
    for (let i = 0; i < 8; i++) {
      const bx = pad + ((i * (bubbleSpan / 8) + simTime * 34) % bubbleSpan);
      const by = cy + Math.sin(simTime * 3.4 + i * 2) * 2.5;
      const r = 1.3 + (i % 2) * 0.7;
      ctx.moveTo(bx + r, by);
      ctx.arc(bx, by, r, 0, Math.PI * 2);
    }
    ctx.fill();
    ctx.restore();

    if (!cache.waterDropGrad) {
      const dg = ctx.createRadialGradient(-2.6, -2.6, 1, 0, 0, 9.8);
      dg.addColorStop(0, "#ffffff");
      dg.addColorStop(0.45, "#7ceeff");
      dg.addColorStop(1, "rgba(14, 165, 233, 0.9)");
      cache.waterDropGrad = dg;
    }
    ctx.save();
    ctx.translate(tx, cy);
    ctx.fillStyle = cache.waterDropGrad;
    ctx.beginPath();
    ctx.arc(0, 0, scrubbing ? 10 : 8.5, 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "rgba(255, 255, 255, 0.9)";
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.restore();
  } else {
    ctx.lineCap = "round";
    ctx.strokeStyle = "rgba(196, 181, 253, 0.22)";
    ctx.lineWidth = 3.5;
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    ctx.lineTo(pad + tw, cy);
    ctx.stroke();

    // 以双层描边替代高开销 shadowBlur 高斯模糊
    ctx.beginPath();
    ctx.moveTo(pad, cy);
    const waveSpan = Math.max(1, tx - pad);
    for (let x = pad; x <= tx; x += 7) {
      const wv =
        Math.sin(x * 0.055 - simTime * 3.8) *
        (scrubbing ? 2.6 : 1.2) *
        ((x - pad) / waveSpan);
      ctx.lineTo(x, cy + wv);
    }
    ctx.save();
    ctx.globalAlpha = 0.24;
    ctx.strokeStyle = tint;
    ctx.lineWidth = 10.5;
    ctx.stroke();
    ctx.restore();

    ctx.strokeStyle = getMainTrackGrad(ctx, cache, "planet", tint, pad, tx, cy);
    ctx.lineWidth = 4.6;
    ctx.stroke();
    drawPlanetThumb(ctx, cache, tx, cy, planetThumb, tint, simTime);
  }

  if (sparks.length > 0) {
    ctx.fillStyle = "#f0faff";
    for (let i = sparks.length - 1; i >= 0; i--) {
      const s = sparks[i];
      s.age += dt;
      if (s.age >= s.maxAge) {
        sparks.splice(i, 1);
        continue;
      }
      s.x += s.vx * dt;
      s.y += s.vy * dt;
      const a = 1 - s.age / s.maxAge;
      ctx.globalAlpha = a;
      ctx.beginPath();
      ctx.arc(s.x, s.y, s.r * a, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.globalAlpha = 1;
  }
}
