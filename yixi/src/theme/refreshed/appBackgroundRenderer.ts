import type { RefreshedBackdropId } from "./types";

interface StarDot {
  x: number;
  y: number;
  r: number;
  phase: number;
  tw: number;
}

interface BokehOrb {
  x: number;
  y: number;
  r: number;
  col: string;
  phase: number;
  spd: number;
}

const BG_STARS: StarDot[] = Array.from({ length: 120 }, (_, i) => {
  const s1 = Math.sin(i * 12.9898) * 43758.5453;
  const s2 = Math.sin(i * 78.233 + 1.7) * 24634.6345;
  const s3 = Math.sin(i * 41.123 + 3.1) * 19532.1234;
  return {
    x: s1 - Math.floor(s1),
    y: (s2 - Math.floor(s2)) * 0.9,
    r: 0.55 + (s3 - Math.floor(s3)) * 1.45,
    phase: (i * 0.73) % (Math.PI * 2),
    tw: 1.0 + ((i * 17) % 24) * 0.1,
  };
});

const BOKEH_ORBS: BokehOrb[] = Array.from({ length: 18 }, (_, i) => {
  const s1 = Math.sin(i * 31.4159 + 0.5) * 12345.6789;
  const s2 = Math.sin(i * 19.732 + 2.3) * 54321.1234;
  return {
    x: s1 - Math.floor(s1),
    y: 0.1 + (s2 - Math.floor(s2)) * 0.8,
    r: 28 + ((i * 29) % 62),
    col:
      i % 3 === 0
        ? "rgba(251, 191, 36, 0.14)"
        : i % 3 === 1
          ? "rgba(56, 189, 248, 0.16)"
          : "rgba(167, 139, 250, 0.13)",
    phase: (i * 1.17) % (Math.PI * 2),
    spd: 0.22 + (i % 5) * 0.06,
  };
});

export function renderRefreshedAppBackground(
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  backdrop: RefreshedBackdropId,
  t: number
): void {
  if (w < 2 || h < 2 || backdrop === "image" || backdrop === "color") return;

  if (backdrop === "winter") {
    const sky = ctx.createLinearGradient(0, 0, 0, h);
    sky.addColorStop(0, "#051024");
    sky.addColorStop(0.5, "#0e274a");
    sky.addColorStop(1, "#091830");
    ctx.fillStyle = sky;
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (let b = 0; b < 2; b++) {
      const g = ctx.createLinearGradient(0, h * 0.04, 0, h * 0.54);
      g.addColorStop(0, "rgba(56, 189, 248, 0)");
      g.addColorStop(0.4, b === 0 ? "rgba(103, 232, 249, 0.22)" : "rgba(129, 140, 248, 0.16)");
      g.addColorStop(1, "rgba(15, 23, 42, 0)");
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.moveTo(0, h * 0.56);
      for (let x = 0; x <= w; x += 32) {
        ctx.lineTo(
          x,
          h * (0.18 + b * 0.08) + Math.sin(x * 0.0038 + t * (0.4 + b * 0.2) + b) * 32
        );
      }
      ctx.lineTo(w, h * 0.58);
      ctx.closePath();
      ctx.fill();
    }
    ctx.restore();

    ctx.fillStyle = "rgba(14, 34, 62, 0.72)";
    ctx.beginPath();
    ctx.moveTo(0, h);
    for (let x = 0; x <= w; x += 28) {
      ctx.lineTo(x, h * 0.86 - Math.abs(Math.sin(x * 0.004 + 0.8)) * 56);
    }
    ctx.lineTo(w, h);
    ctx.closePath();
    ctx.fill();
    return;
  }

  if (backdrop === "rainy") {
    const g = ctx.createLinearGradient(0, 0, w, h);
    g.addColorStop(0, "#071320");
    g.addColorStop(0.5, "#0e2438");
    g.addColorStop(1, "#081725");
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (const o of BOKEH_ORBS) {
      const ox = (o.x + Math.sin(t * o.spd + o.phase) * 0.014) * w;
      const oy = (o.y + Math.cos(t * o.spd * 0.8 + o.phase) * 0.012) * h;
      const rg = ctx.createRadialGradient(ox, oy, o.r * 0.2, ox, oy, o.r);
      rg.addColorStop(0, o.col);
      rg.addColorStop(1, "rgba(0, 0, 0, 0)");
      ctx.fillStyle = rg;
      ctx.beginPath();
      ctx.arc(ox, oy, o.r, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.restore();
    return;
  }

  if (backdrop === "water") {
    const sea = ctx.createLinearGradient(0, 0, 0, h);
    sea.addColorStop(0, "#0a536f");
    sea.addColorStop(0.45, "#063650");
    sea.addColorStop(1, "#021423");
    ctx.fillStyle = sea;
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.globalCompositeOperation = "screen";
    for (let i = 0; i < 6; i++) {
      const bx = w * (0.1 + i * 0.16) + Math.sin(t * 0.4 + i * 1.2) * 38;
      const g = ctx.createLinearGradient(bx, 0, bx + 80, h * 0.92);
      g.addColorStop(0, "rgba(165, 248, 255, 0.20)");
      g.addColorStop(1, "rgba(4, 34, 56, 0)");
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.moveTo(bx - 24, 0);
      ctx.lineTo(bx + 28, 0);
      ctx.lineTo(bx + 135, h);
      ctx.lineTo(bx - 16, h);
      ctx.closePath();
      ctx.fill();
    }
    ctx.restore();
    return;
  }

  // Deep Space Planet
  const sp = ctx.createLinearGradient(0, 0, w, h);
  sp.addColorStop(0, "#060816");
  sp.addColorStop(0.5, "#120e31");
  sp.addColorStop(1, "#080c20");
  ctx.fillStyle = sp;
  ctx.fillRect(0, 0, w, h);

  ctx.save();
  ctx.globalCompositeOperation = "screen";
  const nebulae: Array<[number, number, string, number]> = [
    [0.24, 0.34, "rgba(139, 92, 246, 0.28)", 0.48],
    [0.76, 0.58, "rgba(56, 189, 248, 0.20)", 0.44],
    [0.52, 0.26, "rgba(251, 191, 36, 0.13)", 0.36],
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
  for (const s of BG_STARS) {
    const a = 0.22 + 0.65 * (0.5 + 0.5 * Math.sin(t * s.tw + s.phase));
    ctx.fillStyle = `rgba(240, 244, 255, ${a})`;
    ctx.beginPath();
    ctx.arc(s.x * w, s.y * h, s.r, 0, Math.PI * 2);
    ctx.fill();
  }
  ctx.restore();
}
