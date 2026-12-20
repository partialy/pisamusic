import type { MainPlayerBackdropId } from "./mainPlayerTypes";

interface SpaceStar {
  x: number;
  y: number;
  r: number;
  flare: boolean;
  color: string;
  phase: number;
  twinkle: number;
}

interface BokehOrb {
  x: number;
  y: number;
  r: number;
  color: string;
  phase: number;
  spd: number;
}

export interface MeteorStreak {
  x: number;
  y: number;
  vx: number;
  vy: number;
  alpha: number;
}

const STAR_PALETTE = ["#ffffff", "#dbeafe", "#fde68a", "#e9d5ff", "#bae6fd"];

const SPACE_STARS: SpaceStar[] = Array.from({ length: 165 }, (_, i) => {
  const s1 = Math.sin(i * 12.9898 + 0.4) * 43758.5453;
  const s2 = Math.sin(i * 78.233 + 1.9) * 24634.6345;
  const s3 = Math.sin(i * 39.17 + 2.7) * 19532.1234;
  return {
    x: s1 - Math.floor(s1),
    y: (s2 - Math.floor(s2)) * 0.88,
    r: 0.5 + (s3 - Math.floor(s3)) * 1.7,
    flare: i % 9 === 0,
    color: STAR_PALETTE[i % STAR_PALETTE.length],
    phase: (i * 0.81) % (Math.PI * 2),
    twinkle: 1.0 + ((i * 13) % 26) * 0.1,
  };
});

const RAINY_BOKEH: BokehOrb[] = Array.from({ length: 22 }, (_, i) => {
  const s1 = Math.sin(i * 31.4159 + 0.7) * 12345.6789;
  const s2 = Math.sin(i * 19.732 + 2.1) * 54321.1234;
  return {
    x: s1 - Math.floor(s1),
    y: 0.14 + (s2 - Math.floor(s2)) * 0.72,
    r: 22 + ((i * 23) % 58),
    color:
      i % 3 === 0
        ? "rgba(251, 191, 36, 0.16)"
        : i % 3 === 1
          ? "rgba(56, 189, 248, 0.17)"
          : "rgba(167, 139, 250, 0.14)",
    phase: (i * 1.13) % (Math.PI * 2),
    spd: 0.25 + (i % 6) * 0.06,
  };
});

export class MainPlayerBackdropState {
  readonly meteors: MeteorStreak[] = [];
  private meteorCooldown = 1.6;

  step(dt: number, backdrop: MainPlayerBackdropId, activeMotion: boolean, w: number, h: number): void {
    if (backdrop === "planet" && activeMotion && w > 10 && h > 10) {
      this.meteorCooldown -= dt;
      if (this.meteorCooldown <= 0) {
        this.meteorCooldown = 1.8 + Math.random() * 3.4;
        this.meteors.push({
          x: w * (0.28 + Math.random() * 0.7),
          y: h * (0.04 + Math.random() * 0.25),
          vx: -380 - Math.random() * 210,
          vy: 155 + Math.random() * 95,
          alpha: 1,
        });
      }
    }
    for (let i = this.meteors.length - 1; i >= 0; i--) {
      const m = this.meteors[i];
      if (activeMotion) {
        m.x += m.vx * dt;
        m.y += m.vy * dt;
        m.alpha -= dt * 1.1;
      }
      if (m.alpha <= 0) this.meteors.splice(i, 1);
    }
  }
}

export function renderMainPlayerBackdrop(
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  backdrop: MainPlayerBackdropId,
  t: number,
  tint: string,
  state: MainPlayerBackdropState
): void {
  if (w < 2 || h < 2 || backdrop === "image") return;

  if (backdrop === "classic") {
    const base = ctx.createLinearGradient(0, 0, w, h);
    base.addColorStop(0, "#091223");
    base.addColorStop(1, "#0f1c34");
    ctx.fillStyle = base;
    ctx.fillRect(0, 0, w, h);
    const blobs: Array<[number, number, string, number]> = [
      [0.26 + Math.sin(t * 0.32) * 0.09, 0.34 + Math.cos(t * 0.25) * 0.08, tint, 0.38],
      [0.74 + Math.cos(t * 0.28) * 0.1, 0.58 + Math.sin(t * 0.3) * 0.08, "#60a5fa", 0.28],
      [0.48 + Math.sin(t * 0.2) * 0.07, 0.8, "#1e3a5f", 0.48],
    ];
    for (const [bx, by, col, a] of blobs) {
      const g = ctx.createRadialGradient(
        bx * w,
        by * h,
        10,
        bx * w,
        by * h,
        Math.max(w, h) * 0.54
      );
      g.addColorStop(0, col);
      g.addColorStop(1, "rgba(0, 0, 0, 0)");
      ctx.save();
      ctx.globalAlpha = a;
      ctx.fillStyle = g;
      ctx.fillRect(0, 0, w, h);
      ctx.restore();
    }
    return;
  }

  if (backdrop === "winter") {
    const sky = ctx.createLinearGradient(0, 0, 0, h);
    sky.addColorStop(0, "#051024");
    sky.addColorStop(0.42, "#0d2547");
    sky.addColorStop(0.8, "#183e6d");
    sky.addColorStop(1, "#0a1932");
    ctx.fillStyle = sky;
    ctx.fillRect(0, 0, w, h);

    for (let i = 0; i < 60; i++) {
      const s = SPACE_STARS[i];
      const a = 0.18 + 0.45 * (0.5 + 0.5 * Math.sin(t * s.twinkle + s.phase));
      ctx.fillStyle = `rgba(224, 242, 255, ${a})`;
      ctx.beginPath();
      ctx.arc(s.x * w, s.y * h * 0.65, s.r * 0.85, 0, Math.PI * 2);
      ctx.fill();
    }

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (let b = 0; b < 3; b++) {
      const g = ctx.createLinearGradient(0, h * 0.04, 0, h * 0.56);
      g.addColorStop(0, "rgba(56, 189, 248, 0)");
      g.addColorStop(
        0.32,
        b === 0
          ? "rgba(103, 232, 249, 0.24)"
          : b === 1
            ? "rgba(129, 140, 248, 0.16)"
            : "rgba(110, 231, 183, 0.15)"
      );
      g.addColorStop(
        0.7,
        b === 0 ? "rgba(59, 130, 246, 0.08)" : "rgba(147, 197, 253, 0.05)"
      );
      g.addColorStop(1, "rgba(15, 23, 42, 0)");
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.moveTo(0, h * 0.58);
      for (let x = 0; x <= w; x += 28) {
        const y =
          h * (0.18 + b * 0.065) +
          Math.sin(x * 0.0038 + t * (0.42 + b * 0.18) + b * 1.7) * 34 +
          Math.cos(x * 0.0072 - t * 0.28 + b) * 16;
        ctx.lineTo(x, y);
      }
      ctx.lineTo(w, h * 0.62);
      ctx.closePath();
      ctx.fill();
    }
    ctx.restore();

    const drawRidge = (
      yBase: number,
      amp: number,
      freq: number,
      phase: number,
      fill: string,
      rim: string | null
    ) => {
      ctx.beginPath();
      ctx.moveTo(0, h);
      for (let x = 0; x <= w; x += 24) {
        const y =
          h * yBase -
          Math.abs(Math.sin(x * freq + phase)) * amp -
          Math.sin(x * freq * 2.3 + 0.5) * (amp * 0.28);
        ctx.lineTo(x, y);
      }
      ctx.lineTo(w, h);
      ctx.closePath();
      ctx.fillStyle = fill;
      ctx.fill();
      if (rim) {
        ctx.strokeStyle = rim;
        ctx.lineWidth = 1.4;
        ctx.stroke();
      }
    };
    drawRidge(0.79, 86, 0.0034, 0.4, "rgba(25, 56, 94, 0.52)", "rgba(186, 230, 255, 0.18)");
    drawRidge(0.86, 62, 0.0048, 1.9, "rgba(16, 38, 70, 0.72)", "rgba(186, 230, 255, 0.14)");
    drawRidge(0.93, 38, 0.0064, 3.2, "rgba(9, 22, 44, 0.90)", null);
    return;
  }

  if (backdrop === "rainy") {
    const grad = ctx.createLinearGradient(0, 0, w, h);
    grad.addColorStop(0, "#081421");
    grad.addColorStop(0.48, "#0f2438");
    grad.addColorStop(1, "#091826");
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (const o of RAINY_BOKEH) {
      const ox = (o.x + Math.sin(t * o.spd + o.phase) * 0.015) * w;
      const oy = (o.y + Math.cos(t * o.spd * 0.8 + o.phase) * 0.012) * h;
      const g = ctx.createRadialGradient(ox, oy, o.r * 0.25, ox, oy, o.r);
      g.addColorStop(0, o.color);
      g.addColorStop(0.75, o.color.replace("0.1", "0.08"));
      g.addColorStop(1, "rgba(0, 0, 0, 0)");
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.arc(ox, oy, o.r, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.restore();

    const mist = ctx.createLinearGradient(0, h * 0.72, 0, h);
    mist.addColorStop(0, "rgba(56, 189, 248, 0)");
    mist.addColorStop(1, "rgba(14, 48, 74, 0.55)");
    ctx.fillStyle = mist;
    ctx.fillRect(0, h * 0.72, w, h * 0.28);
    return;
  }

  if (backdrop === "water") {
    const sea = ctx.createLinearGradient(0, 0, 0, h);
    sea.addColorStop(0, "#0c5e7c");
    sea.addColorStop(0.28, "#084461");
    sea.addColorStop(0.72, "#04263c");
    sea.addColorStop(1, "#021322");
    ctx.fillStyle = sea;
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (let i = 0; i < 8; i++) {
      const bx = w * (0.06 + i * 0.13) + Math.sin(t * 0.42 + i * 1.15) * 42;
      const sw = 48 + (i % 3) * 34;
      const g = ctx.createLinearGradient(bx, 0, bx + 90, h * 0.92);
      g.addColorStop(0, "rgba(165, 248, 255, 0.22)");
      g.addColorStop(0.45, "rgba(56, 200, 248, 0.08)");
      g.addColorStop(1, "rgba(4, 34, 56, 0)");
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.moveTo(bx - sw * 0.25, 0);
      ctx.lineTo(bx + sw * 0.35, 0);
      ctx.lineTo(bx + sw * 1.85, h * 0.94);
      ctx.lineTo(bx - sw * 0.35, h * 0.94);
      ctx.closePath();
      ctx.fill();
    }
    for (let k = 0; k < 2; k++) {
      ctx.strokeStyle = `rgba(186, 250, 255, ${0.18 - k * 0.06})`;
      ctx.lineWidth = 2.5 - k;
      ctx.beginPath();
      for (let x = 0; x <= w; x += 20) {
        const y =
          18 +
          k * 14 +
          Math.sin(x * 0.014 + t * (1.4 + k * 0.5)) * 7 +
          Math.cos(x * 0.028 - t * 1.1) * 4;
        if (x === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
      ctx.stroke();
    }
    ctx.restore();
    return;
  }

  // Deep Space Planet
  const space = ctx.createLinearGradient(0, 0, w, h);
  space.addColorStop(0, "#050714");
  space.addColorStop(0.5, "#110d2e");
  space.addColorStop(1, "#070b1e");
  ctx.fillStyle = space;
  ctx.fillRect(0, 0, w, h);

  ctx.save();
  ctx.globalCompositeOperation = "screen";
  const nebulae: Array<[number, number, string, number]> = [
    [0.24 + Math.sin(t * 0.18) * 0.04, 0.34, "rgba(139, 92, 246, 0.32)", 0.48],
    [0.76 + Math.cos(t * 0.16) * 0.04, 0.58, "rgba(56, 189, 248, 0.22)", 0.44],
    [0.54, 0.24 + Math.sin(t * 0.22) * 0.03, "rgba(251, 191, 36, 0.14)", 0.38],
    [0.4, 0.72, "rgba(236, 72, 153, 0.11)", 0.34],
  ];
  for (const [nx, ny, col, rad] of nebulae) {
    const g = ctx.createRadialGradient(
      nx * w,
      ny * h,
      10,
      nx * w,
      ny * h,
      Math.max(w, h) * rad
    );
    g.addColorStop(0, col);
    g.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, w, h);
  }

  ctx.strokeStyle = "rgba(196, 181, 253, 0.08)";
  ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.ellipse(w * 0.52, h * 0.48, w * 0.42, h * 0.22, -0.18, 0, Math.PI * 2);
  ctx.stroke();
  ctx.beginPath();
  ctx.ellipse(w * 0.52, h * 0.48, w * 0.28, h * 0.14, -0.18, 0, Math.PI * 2);
  ctx.stroke();

  for (const s of SPACE_STARS) {
    const tw = 0.28 + 0.72 * (0.5 + 0.5 * Math.sin(t * s.twinkle + s.phase));
    const sx = s.x * w;
    const sy = s.y * h;
    ctx.globalAlpha = tw;
    ctx.fillStyle = s.color;
    ctx.beginPath();
    ctx.arc(sx, sy, s.r, 0, Math.PI * 2);
    ctx.fill();
    if (s.flare) {
      const fl = s.r * (4.2 + tw * 3.5);
      ctx.strokeStyle = s.color;
      ctx.lineWidth = 0.8;
      ctx.beginPath();
      ctx.moveTo(sx - fl, sy);
      ctx.lineTo(sx + fl, sy);
      ctx.moveTo(sx, sy - fl);
      ctx.lineTo(sx, sy + fl);
      ctx.stroke();
    }
  }

  for (const m of state.meteors) {
    ctx.globalAlpha = m.alpha;
    const tailX = m.x - m.vx * 0.22;
    const tailY = m.y - m.vy * 0.22;
    const g = ctx.createLinearGradient(m.x, m.y, tailX, tailY);
    g.addColorStop(0, "#ffffff");
    g.addColorStop(0.3, "rgba(253, 230, 138, 0.7)");
    g.addColorStop(1, "rgba(167, 139, 250, 0)");
    ctx.strokeStyle = g;
    ctx.lineWidth = 2.4;
    ctx.lineCap = "round";
    ctx.beginPath();
    ctx.moveTo(m.x, m.y);
    ctx.lineTo(tailX, tailY);
    ctx.stroke();
    ctx.fillStyle = "#ffffff";
    ctx.beginPath();
    ctx.arc(m.x, m.y, 2.2, 0, Math.PI * 2);
    ctx.fill();
  }
  ctx.restore();
}
