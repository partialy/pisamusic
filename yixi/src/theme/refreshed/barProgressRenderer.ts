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

function drawMiniWaveHead(
  ctx: CanvasRenderingContext2D,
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

  const halo = ctx.createRadialGradient(0, 0, 1, 0, 0, 15);
  halo.addColorStop(0, "rgba(186, 242, 255, 0.68)");
  halo.addColorStop(0.55, "rgba(56, 189, 248, 0.24)");
  halo.addColorStop(1, "rgba(56, 189, 248, 0)");
  ctx.fillStyle = halo;
  ctx.beginPath();
  ctx.arc(0, 0, 15, 0, Math.PI * 2);
  ctx.fill();

  const wg = ctx.createLinearGradient(-14, 2, 8, -11);
  wg.addColorStop(0, "rgba(14, 165, 233, 0.25)");
  wg.addColorStop(0.48, "rgba(125, 211, 252, 0.94)");
  wg.addColorStop(1, "rgba(255, 255, 255, 0.99)");
  ctx.fillStyle = wg;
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

  for (let k = 0; k < 3; k++) {
    const ph = (t * (2.8 + k * 0.5) + k * 0.35) % 1;
    const bx = 3.6 + ph * (6.8 + k * 2.0);
    const by = -8.4 + Math.sin(ph * Math.PI) * (-3.8 - k * 0.9) + ph * ph * 6.5;
    const br = (1.4 - k * 0.18) * (1 - ph * 0.6);
    ctx.fillStyle = `rgba(240, 250, 255, ${(1 - ph) * 0.94})`;
    ctx.beginPath();
    ctx.arc(bx, by, Math.max(0.45, br), 0, Math.PI * 2);
    ctx.fill();
  }
  ctx.restore();
}

export function renderRefreshedBarProgress(options: RenderBarProgressOptions): void {
  const { ctx, w, h, pct, simTime, expanded, progressStyle, weatherEffect, tint, physics } = options;
  ctx.clearRect(0, 0, w, h);
  if (w < 2 || h < 2) return;

  const clampedPct = Math.max(0, Math.min(1, pct));
  const thick = expanded ? 5 : 3.4;
  const cy = h * 0.5;
  const tx = w * clampedPct;
  const cx = Math.max(12, Math.min(w - 12, tx));

  // 1. 雪天积雪层（紧贴进度条上沿累积）
  if (weatherEffect === "snow") {
    let hasSnow = false;
    for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
      if (physics.snowDrift[i] > 0.25) {
        hasSnow = true;
        break;
      }
    }
    if (hasSnow) {
      const baseY = cy - thick * 0.5 + 0.5;
      ctx.save();
      ctx.beginPath();
      ctx.moveTo(0, baseY);
      for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
        ctx.lineTo((i / (WEATHER_FIELD_BINS - 1)) * w, baseY - physics.snowDrift[i]);
      }
      ctx.lineTo(w, baseY);
      ctx.closePath();

      const sg = ctx.createLinearGradient(0, baseY - 15, 0, baseY);
      sg.addColorStop(0, "rgba(255, 255, 255, 0.98)");
      sg.addColorStop(0.55, "rgba(232, 245, 255, 0.94)");
      sg.addColorStop(1, "rgba(182, 218, 248, 0.88)");
      ctx.fillStyle = sg;
      ctx.shadowColor = "rgba(186, 230, 255, 0.55)";
      ctx.shadowBlur = 6;
      ctx.fill();
      ctx.shadowBlur = 0;

      ctx.beginPath();
      for (let i = 0; i < WEATHER_FIELD_BINS; i++) {
        const x = (i / (WEATHER_FIELD_BINS - 1)) * w;
        const y = baseY - physics.snowDrift[i];
        if (i === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
      ctx.strokeStyle = "rgba(255, 255, 255, 0.95)";
      ctx.lineWidth = 1.1;
      ctx.stroke();

      for (let i = 3; i < WEATHER_FIELD_BINS; i += 14) {
        if (physics.snowDrift[i] < 2.2) continue;
        const gl = Math.pow(0.5 + 0.5 * Math.sin(simTime * 3.4 + i), 4);
        if (gl > 0.35) {
          ctx.fillStyle = `rgba(255, 255, 255, ${gl})`;
          ctx.beginPath();
          ctx.arc((i / (WEATHER_FIELD_BINS - 1)) * w, baseY - physics.snowDrift[i] + 1.2, 1.3 * gl, 0, Math.PI * 2);
          ctx.fill();
        }
      }
      ctx.restore();
    }

    for (const pf of physics.snowPuffs) {
      const a = 1 - pf.age / pf.maxAge;
      ctx.fillStyle = `rgba(245, 252, 255, ${a * 0.9})`;
      ctx.beginPath();
      ctx.arc(pf.x * w, pf.y, pf.r * a, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  // 2. 雨天撞击溅花冠（位于进度条上沿）
  if (weatherEffect === "rain") {
    const baseY = cy - thick * 0.5;
    for (const sp of physics.sillSplashes) {
      const p = sp.age / sp.maxAge;
      const sx = sp.x * w;
      const a = (1 - p) * 0.85;
      ctx.save();
      ctx.strokeStyle = `rgba(214, 244, 255, ${a})`;
      ctx.fillStyle = `rgba(235, 250, 255, ${a})`;
      ctx.lineWidth = 1;
      const spread = 2 + p * sp.r * 1.4;
      const lift = Math.sin(p * Math.PI) * sp.r * 1.25;
      ctx.beginPath();
      ctx.moveTo(sx - spread, baseY);
      ctx.quadraticCurveTo(sx, baseY - lift * 0.9, sx + spread, baseY);
      ctx.stroke();
      ctx.beginPath();
      ctx.arc(sx - spread * 0.85, baseY - lift, 1.1 * (1 - p * 0.5), 0, Math.PI * 2);
      ctx.fill();
      ctx.beginPath();
      ctx.arc(sx + spread * 0.85, baseY - lift * 0.85, 1.0 * (1 - p * 0.5), 0, Math.PI * 2);
      ctx.fill();
      ctx.restore();
    }
  }

  // 3. 底轨严格居中于 cy
  ctx.fillStyle = "rgba(255, 255, 255, 0.16)";
  ctx.fillRect(0, cy - thick * 0.5, w, thick);

  if (progressStyle === "classic") {
    ctx.fillStyle = tint;
    ctx.fillRect(0, cy - thick * 0.5, tx, thick);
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

  // 4. 激活轨严格居中于 cy
  const g = ctx.createLinearGradient(0, 0, Math.max(1, tx), 0);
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
  ctx.fillStyle = g;
  ctx.fillRect(0, cy - thick * 0.5, tx, thick);

  if (tx > 2) {
    const sx = computeSmoothShimmerX(simTime, tx, 0.36, 28);
    const sg = ctx.createLinearGradient(sx - 24, 0, sx + 24, 0);
    sg.addColorStop(0, "rgba(255, 255, 255, 0)");
    sg.addColorStop(0.5, "rgba(255, 255, 255, 0.78)");
    sg.addColorStop(1, "rgba(255, 255, 255, 0)");
    ctx.fillStyle = sg;
    ctx.fillRect(0, cy - thick * 0.5, tx, thick);
  }

  // 5. 主题头部严格锚定在 (cx, cy)
  if (progressStyle === "rainy") {
    drawMiniWaveHead(ctx, cx, cy, simTime, expanded);
  } else if (progressStyle === "winter") {
    const glow = ctx.createRadialGradient(cx, cy, 1, cx, cy, expanded ? 13 : 9);
    glow.addColorStop(0, "rgba(186, 230, 253, 0.92)");
    glow.addColorStop(1, "rgba(186, 230, 253, 0)");
    ctx.fillStyle = glow;
    ctx.beginPath();
    ctx.arc(cx, cy, expanded ? 13 : 9, 0, Math.PI * 2);
    ctx.fill();
    const sprites = getSnowCrystalSprites();
    if (sprites.length > 0) {
      const sz = expanded ? 20 : 15;
      ctx.save();
      ctx.translate(cx, cy);
      ctx.rotate(simTime * 1.4);
      ctx.drawImage(sprites[sprites.length - 1], -sz * 0.5, -sz * 0.5, sz, sz);
      ctx.restore();
    }
  } else if (progressStyle === "water") {
    const rad = expanded ? 6.5 : 4.6;
    const dg = ctx.createRadialGradient(cx - rad * 0.3, cy - rad * 0.3, 0.5, cx, cy, rad);
    dg.addColorStop(0, "#ffffff");
    dg.addColorStop(0.5, "#67e8f9");
    dg.addColorStop(1, "rgba(2, 132, 199, 0.92)");
    ctx.fillStyle = dg;
    ctx.beginPath();
    ctx.arc(cx, cy, rad, 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "rgba(255, 255, 255, 0.88)";
    ctx.lineWidth = 1.1;
    ctx.stroke();
  } else {
    const glow = ctx.createRadialGradient(cx, cy, 1, cx, cy, expanded ? 13 : 9);
    glow.addColorStop(0, tint);
    glow.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = glow;
    ctx.beginPath();
    ctx.arc(cx, cy, expanded ? 13 : 9, 0, Math.PI * 2);
    ctx.fill();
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
