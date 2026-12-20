/**
 * 离屏雪晶精灵与光学位移贴图生成器（浏览器运行时按需懒构建并缓存）
 */

export interface SnowCrystalAtlas {
  source: HTMLCanvasElement | ImageBitmap;
  cellSize: number;
  variants: number;
  steps: number;
}

let cachedSnowSprites: HTMLCanvasElement[] | null = null;
let cachedSnowAtlas: SnowCrystalAtlas | null = null;
let cachedMainSnowSprites: HTMLCanvasElement[] | null = null;
let cachedMainSnowAtlas: SnowCrystalAtlas | null = null;
let cachedBtnLensDataUrl: string | null = null;
let cachedBarLensDataUrl: string | null = null;

export const SNOW_ROTATION_STEPS = 12;
const SIXTY_DEG = Math.PI / 3;

/**
 * 利用六角雪晶 60° 旋转对称特性，将任意弧度量化为 0..11 的预烘焙帧索引
 */
export function quantizeHexRotationStep(rad: number): number {
  const norm = ((rad % SIXTY_DEG) + SIXTY_DEG) % SIXTY_DEG;
  return Math.min(SNOW_ROTATION_STEPS - 1, Math.floor((norm / SIXTY_DEG) * SNOW_ROTATION_STEPS));
}

function buildSnowAtlas(baseSprites: HTMLCanvasElement[]): SnowCrystalAtlas | null {
  if (typeof document === "undefined" || baseSprites.length === 0) return null;
  const cellSize = baseSprites[0].width;
  const variants = baseSprites.length;
  const half = cellSize * 0.5;
  const canvas = document.createElement("canvas");
  canvas.width = cellSize * SNOW_ROTATION_STEPS;
  canvas.height = cellSize * variants;
  const ctx = canvas.getContext("2d");
  if (ctx) {
    for (let v = 0; v < variants; v++) {
      const src = baseSprites[v];
      for (let step = 0; step < SNOW_ROTATION_STEPS; step++) {
        ctx.save();
        ctx.translate(step * cellSize + half, v * cellSize + half);
        ctx.rotate((step / SNOW_ROTATION_STEPS) * SIXTY_DEG);
        ctx.drawImage(src, -half, -half, cellSize, cellSize);
        ctx.restore();
      }
    }
  }
  const atlas: SnowCrystalAtlas = {
    source: canvas,
    cellSize,
    variants,
    steps: SNOW_ROTATION_STEPS,
  };
  if (typeof createImageBitmap === "function") {
    void createImageBitmap(canvas)
      .then((bmp) => {
        atlas.source = bmp;
      })
      .catch(() => {});
  }
  return atlas;
}

export function getSnowCrystalSprites(): HTMLCanvasElement[] {
  if (cachedSnowSprites) return cachedSnowSprites;
  if (typeof document === "undefined") return [];

  cachedSnowSprites = [0, 1].map((variant) => {
    const c = document.createElement("canvas");
    c.width = 44;
    c.height = 44;
    const ctx = c.getContext("2d");
    if (!ctx) return c;

    ctx.translate(22, 22);
    const g = ctx.createRadialGradient(0, 0, 1, 0, 0, 20);
    g.addColorStop(0, "rgba(255, 255, 255, 0.42)");
    g.addColorStop(1, "rgba(186, 230, 255, 0)");
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(0, 0, 20, 0, Math.PI * 2);
    ctx.fill();

    ctx.strokeStyle = "rgba(242, 250, 255, 0.98)";
    ctx.lineCap = "round";
    for (let i = 0; i < 6; i++) {
      ctx.rotate(Math.PI / 3);
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.lineTo(0, -16);
      ctx.stroke();

      ctx.lineWidth = 1.15;
      ctx.beginPath();
      ctx.moveTo(0, -7);
      ctx.lineTo(-4.5, -10.5);
      ctx.moveTo(0, -7);
      ctx.lineTo(4.5, -10.5);
      ctx.moveTo(0, -12);
      ctx.lineTo(-3.0, -14.4);
      ctx.moveTo(0, -12);
      ctx.lineTo(3.0, -14.4);
      ctx.stroke();

      if (variant === 1) {
        ctx.fillStyle = "rgba(240, 250, 255, 0.92)";
        ctx.beginPath();
        ctx.arc(0, -16.2, 1.3, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    return c;
  });

  return cachedSnowSprites;
}

/**
 * 主播放器高精 64px 四变体树枝状雪晶贴图（含内六角晶盘、双层枝杈与尖端菱晶）
 */
export function getMainPlayerSnowSprites(): HTMLCanvasElement[] {
  if (cachedMainSnowSprites) return cachedMainSnowSprites;
  if (typeof document === "undefined") return [];

  cachedMainSnowSprites = [0, 1, 2, 3].map((variant) => {
    const s = 64;
    const c = document.createElement("canvas");
    c.width = s;
    c.height = s;
    const ctx = c.getContext("2d");
    if (!ctx) return c;

    ctx.translate(s / 2, s / 2);
    const R = 25;

    const glow = ctx.createRadialGradient(0, 0, 2, 0, 0, R + 5);
    glow.addColorStop(0, "rgba(255, 255, 255, 0.45)");
    glow.addColorStop(0.55, "rgba(186, 230, 255, 0.14)");
    glow.addColorStop(1, "rgba(186, 230, 255, 0)");
    ctx.fillStyle = glow;
    ctx.beginPath();
    ctx.arc(0, 0, R + 5, 0, Math.PI * 2);
    ctx.fill();

    ctx.strokeStyle = "rgba(242, 250, 255, 0.96)";
    ctx.fillStyle = "rgba(230, 246, 255, 0.85)";
    ctx.lineCap = "round";

    ctx.beginPath();
    const hexR = 5.5 + variant * 1.1;
    for (let i = 0; i < 6; i++) {
      const a = (Math.PI / 3) * i;
      if (i === 0) ctx.moveTo(Math.cos(a) * hexR, Math.sin(a) * hexR);
      else ctx.lineTo(Math.cos(a) * hexR, Math.sin(a) * hexR);
    }
    ctx.closePath();
    ctx.lineWidth = 1.2;
    ctx.stroke();

    for (let i = 0; i < 6; i++) {
      ctx.save();
      ctx.rotate((Math.PI / 3) * i);
      ctx.lineWidth = 1.8;
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.lineTo(0, -R);
      ctx.stroke();

      ctx.lineWidth = 1.3;
      const b1 = R * (0.42 + variant * 0.03);
      const l1 = 7.5 + (variant % 2) * 2;
      ctx.beginPath();
      ctx.moveTo(0, -b1);
      ctx.lineTo(-l1 * 0.82, -b1 - l1 * 0.58);
      ctx.moveTo(0, -b1);
      ctx.lineTo(l1 * 0.82, -b1 - l1 * 0.58);
      ctx.stroke();

      ctx.lineWidth = 1.05;
      const b2 = R * 0.72;
      const l2 = 5.6;
      ctx.beginPath();
      ctx.moveTo(0, -b2);
      ctx.lineTo(-l2 * 0.8, -b2 - l2 * 0.62);
      ctx.moveTo(0, -b2);
      ctx.lineTo(l2 * 0.8, -b2 - l2 * 0.62);
      ctx.stroke();

      if (variant % 2 === 1) {
        ctx.beginPath();
        ctx.moveTo(0, -R - 2);
        ctx.lineTo(2.4, -R + 1.2);
        ctx.lineTo(0, -R + 4);
        ctx.lineTo(-2.4, -R + 1.2);
        ctx.closePath();
        ctx.fill();
      }
      ctx.restore();
    }
    return c;
  });

  return cachedMainSnowSprites;
}

export function getSnowCrystalAtlas(): SnowCrystalAtlas | null {
  if (cachedSnowAtlas) return cachedSnowAtlas;
  if (typeof document === "undefined") return null;
  cachedSnowAtlas = buildSnowAtlas(getSnowCrystalSprites());
  return cachedSnowAtlas;
}

export function getMainPlayerSnowAtlas(): SnowCrystalAtlas | null {
  if (cachedMainSnowAtlas) return cachedMainSnowAtlas;
  if (typeof document === "undefined") return null;
  cachedMainSnowAtlas = buildSnowAtlas(getMainPlayerSnowSprites());
  return cachedMainSnowAtlas;
}

export function getLiquidButtonLensDataUrl(): string {
  if (cachedBtnLensDataUrl !== null) return cachedBtnLensDataUrl;
  if (typeof document === "undefined") return "";

  const size = 96;
  const c = document.createElement("canvas");
  c.width = size;
  c.height = size;
  const ctx = c.getContext("2d");
  if (!ctx) return "";

  const img = ctx.createImageData(size, size);
  const d = img.data;
  const half = size * 0.5;
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const nx = (x - half) / half;
      const ny = (y - half) / half;
      const r = Math.hypot(nx, ny);
      let dx = 0;
      let dy = 0;
      if (r > 0.001 && r < 1) {
        const edge = Math.pow(Math.max(0, (r - 0.3) / 0.7), 2);
        dx = -(nx / r) * edge;
        dy = -(ny / r) * edge;
      }
      const i = (y * size + x) * 4;
      d[i] = Math.max(0, Math.min(255, Math.round(128 + dx * 118)));
      d[i + 1] = Math.max(0, Math.min(255, Math.round(128 + dy * 118)));
      d[i + 2] = 128;
      d[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  cachedBtnLensDataUrl = c.toDataURL("image/png");
  return cachedBtnLensDataUrl;
}

export function getLiquidBarLensDataUrl(): string {
  if (cachedBarLensDataUrl !== null) return cachedBarLensDataUrl;
  if (typeof document === "undefined") return "";

  const w = 64;
  const h = 64;
  const c = document.createElement("canvas");
  c.width = w;
  c.height = h;
  const ctx = c.getContext("2d");
  if (!ctx) return "";

  const img = ctx.createImageData(w, h);
  const d = img.data;
  for (let y = 0; y < h; y++) {
    const ny = y / h;
    const dy =
      ny < 0.28
        ? -Math.pow((0.28 - ny) / 0.28, 1.8)
        : ny > 0.84
          ? Math.pow((ny - 0.84) / 0.16, 1.8) * 0.5
          : 0;
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4;
      d[i] = 128;
      d[i + 1] = Math.max(0, Math.min(255, Math.round(128 + dy * 110)));
      d[i + 2] = 128;
      d[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  cachedBarLensDataUrl = c.toDataURL("image/png");
  return cachedBarLensDataUrl;
}
