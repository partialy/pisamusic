let cachedCircleUrl: string | null = null;
let cachedPillUrl: string | null = null;
let cachedWideBarUrl: string | null = null;

function clamp(value: number, min: number, max: number): number {
  return value < min ? min : value > max ? max : value;
}

/** 圆角矩形/正圆有向距离场（与手机端 PmBottomNavLens.kt 一致）：内部为负、边界为 0、外部为正。 */
export function sdRoundedBox(
  px: number,
  py: number,
  halfW: number,
  halfH: number,
  radius: number
): number {
  const r = Math.min(radius, halfW, halfH);
  const qx = Math.abs(px) - halfW + r;
  const qy = Math.abs(py) - halfH + r;
  return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r;
}

/**
 * 引力透镜逆幂衰减剖面：
 * 将折射紧压在贴边 bevel 区域形成锐利压缩环，进入中心后迅速归零保持清澈平直。
 */
export function computeLiquidLensSlope(
  signedDist: number,
  bevel: number,
  falloff = 2.1
): number {
  if (signedDist >= 0) return 0;
  const t = clamp(-signedDist / Math.max(bevel, 1), 0, 1);
  const gB = Math.pow(5, -falloff);
  return (Math.pow(1 + 4 * t, -falloff) - gB) / Math.max(1 - gB, 1e-4);
}

export function generateRoundedLensDisplacementDataUrl(
  width: number,
  height: number,
  cornerRadius: number,
  bevel: number,
  falloff = 2.1
): string {
  if (typeof document === "undefined") return "";
  const w = Math.max(2, Math.round(width));
  const h = Math.max(2, Math.round(height));
  const canvas = document.createElement("canvas");
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext("2d");
  if (!ctx) return "";

  const img = ctx.createImageData(w, h);
  const data = img.data;
  const halfW = w * 0.5;
  const halfH = h * 0.5;
  const safeR = Math.min(cornerRadius, halfW, halfH);

  for (let y = 0; y < h; y++) {
    const py = y + 0.5 - halfH;
    for (let x = 0; x < w; x++) {
      const px = x + 0.5 - halfW;
      const d = sdRoundedBox(px, py, halfW, halfH, safeR);
      const i = (y * w + x) * 4;

      if (d >= 0) {
        data[i] = 128;
        data[i + 1] = 128;
        data[i + 2] = 128;
        data[i + 3] = 255;
        continue;
      }

      const slope = computeLiquidLensSlope(d, bevel, falloff);
      if (slope <= 0.0005) {
        data[i] = 128;
        data[i + 1] = 128;
        data[i + 2] = 128;
        data[i + 3] = 255;
        continue;
      }

      // 1px 中心差分求单位外法线
      const gx =
        sdRoundedBox(px + 1, py, halfW, halfH, safeR) -
        sdRoundedBox(px - 1, py, halfW, halfH, safeR);
      const gy =
        sdRoundedBox(px, py + 1, halfW, halfH, safeR) -
        sdRoundedBox(px, py - 1, halfW, halfH, safeR);
      const gLen = Math.hypot(gx, gy);
      const nx = gLen > 1e-4 ? gx / gLen : 0;
      const ny = gLen > 1e-4 ? gy / gLen : -1;

      // 向内采样避免边缘拉入透明黑
      const dx = -nx * slope;
      const dy = -ny * slope;
      data[i] = clamp(Math.round(128 + dx * 124), 0, 255);
      data[i + 1] = clamp(Math.round(128 + dy * 124), 0, 255);
      data[i + 2] = 128;
      data[i + 3] = 255;
    }
  }

  ctx.putImageData(img, 0, 0);
  return canvas.toDataURL("image/png");
}

/** 正圆按钮专属高精度透镜贴图 */
export function getLiquidCircleLensDataUrl(): string {
  if (cachedCircleUrl !== null) return cachedCircleUrl;
  cachedCircleUrl = generateRoundedLensDisplacementDataUrl(128, 128, 64, 20, 2.15);
  return cachedCircleUrl;
}

/** 全圆弧药丸胶囊专属透镜贴图 */
export function getLiquidPillLensDataUrl(): string {
  if (cachedPillUrl !== null) return cachedPillUrl;
  cachedPillUrl = generateRoundedLensDisplacementDataUrl(192, 72, 36, 16, 2.1);
  return cachedPillUrl;
}

/** 底栏宽玻璃窗专属透镜贴图 */
export function getLiquidWideBarLensDataUrl(): string {
  if (cachedWideBarUrl !== null) return cachedWideBarUrl;
  cachedWideBarUrl = generateRoundedLensDisplacementDataUrl(256, 64, 14, 16, 2.2);
  return cachedWideBarUrl;
}

/** 计算鼠标相对元素中心的光源角度（deg，0deg 指向正上方），用于驱动对角双瓣边缘亮线。 */
export function computeGlassLightAngleDeg(
  clientX: number,
  clientY: number,
  rect: { left: number; top: number; width: number; height: number }
): number {
  const cx = rect.left + rect.width * 0.5;
  const cy = rect.top + rect.height * 0.5;
  const deg = (Math.atan2(clientY - cy, clientX - cx) * 180) / Math.PI + 90;
  return Math.round(deg * 10) / 10;
}
