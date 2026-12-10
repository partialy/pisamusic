/**
 * 离屏雪晶精灵与光学位移贴图生成器（浏览器运行时按需懒构建并缓存）
 */

let cachedSnowSprites: HTMLCanvasElement[] | null = null;
let cachedBtnLensDataUrl: string | null = null;
let cachedBarLensDataUrl: string | null = null;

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
