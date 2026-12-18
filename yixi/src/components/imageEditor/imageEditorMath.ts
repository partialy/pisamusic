export type PmEditorToolMode = "none" | "doodle" | "mosaic" | "crop";

export interface NormalizedPoint {
  x: number;
  y: number;
}

export interface NormalizedStroke {
  isMosaic: boolean;
  color: string;
  /** 相对于图像短边的线宽比例 */
  widthFraction: number;
  points: NormalizedPoint[];
}

export interface NormalizedCropRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export type CropDragHandle =
  | "none"
  | "top-left"
  | "top-right"
  | "bottom-left"
  | "bottom-right"
  | "left"
  | "top"
  | "right"
  | "bottom"
  | "move";

export const MIN_CROP_FRACTION = 0.12;

export function fullCropRect(): NormalizedCropRect {
  return { left: 0, top: 0, right: 1, bottom: 1 };
}

export function isFullCropRect(rect: NormalizedCropRect): boolean {
  return rect.left <= 0.002 && rect.top <= 0.002 && rect.right >= 0.998 && rect.bottom >= 0.998;
}

export function clamp(val: number, min: number, max: number): number {
  if (!Number.isFinite(val)) return min;
  return Math.max(min, Math.min(max, val));
}

export function clampCropRect(rect: NormalizedCropRect): NormalizedCropRect {
  const left = clamp(rect.left, 0, 1 - MIN_CROP_FRACTION);
  const top = clamp(rect.top, 0, 1 - MIN_CROP_FRACTION);
  const right = clamp(rect.right, left + MIN_CROP_FRACTION, 1);
  const bottom = clamp(rect.bottom, top + MIN_CROP_FRACTION, 1);
  return { left, top, right, bottom };
}

export function adjustCropRect(
  start: NormalizedCropRect,
  handle: CropDragHandle,
  dxNorm: number,
  dyNorm: number,
): NormalizedCropRect {
  if (handle === "none") return start;
  if (handle === "move") {
    const w = Math.max(MIN_CROP_FRACTION, start.right - start.left);
    const h = Math.max(MIN_CROP_FRACTION, start.bottom - start.top);
    const left = clamp(start.left + dxNorm, 0, 1 - w);
    const top = clamp(start.top + dyNorm, 0, 1 - h);
    return { left, top, right: left + w, bottom: top + h };
  }
  let { left, top, right, bottom } = start;
  if (handle === "left" || handle === "top-left" || handle === "bottom-left") {
    left = clamp(start.left + dxNorm, 0, start.right - MIN_CROP_FRACTION);
  }
  if (handle === "right" || handle === "top-right" || handle === "bottom-right") {
    right = clamp(start.right + dxNorm, start.left + MIN_CROP_FRACTION, 1);
  }
  if (handle === "top" || handle === "top-left" || handle === "top-right") {
    top = clamp(start.top + dyNorm, 0, start.bottom - MIN_CROP_FRACTION);
  }
  if (handle === "bottom" || handle === "bottom-left" || handle === "bottom-right") {
    bottom = clamp(start.bottom + dyNorm, start.top + MIN_CROP_FRACTION, 1);
  }
  return { left, top, right, bottom };
}

export function toPixelCropBounds(
  rect: NormalizedCropRect,
  bitmapWidth: number,
  bitmapHeight: number,
): { x: number; y: number; width: number; height: number } {
  const w = Math.max(1, Math.floor(bitmapWidth));
  const h = Math.max(1, Math.floor(bitmapHeight));
  const c = clampCropRect(rect);
  const left = Math.min(w - 1, Math.max(0, Math.floor(c.left * w)));
  const top = Math.min(h - 1, Math.max(0, Math.floor(c.top * h)));
  const right = Math.min(w, Math.max(left + 1, Math.round(c.right * w)));
  const bottom = Math.min(h, Math.max(top + 1, Math.round(c.bottom * h)));
  return { x: left, y: top, width: right - left, height: bottom - top };
}
