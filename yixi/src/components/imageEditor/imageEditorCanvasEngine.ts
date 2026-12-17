import type { NormalizedPoint, NormalizedStroke } from "./imageEditorMath";

export interface EditorUndoStep {
  type: "stroke" | "base";
  prevCanvas?: HTMLCanvasElement;
  prevStrokes?: NormalizedStroke[];
  prevHasBase?: boolean;
}

export interface EditorCanvasItem {
  sourceFile: File;
  initialCanvas: HTMLCanvasElement;
  workingCanvas: HTMLCanvasElement;
  mosaicCanvas: HTMLCanvasElement;
  strokes: NormalizedStroke[];
  undoStack: EditorUndoStep[];
  hasBaseChanges: boolean;
}

export function createPixelatedCanvas(source: HTMLCanvasElement): HTMLCanvasElement {
  const shortSide = Math.max(1, Math.min(source.width, source.height));
  const factor = Math.max(8, shortSide / 26);
  const sw = Math.max(1, Math.round(source.width / factor));
  const sh = Math.max(1, Math.round(source.height / factor));
  const small = document.createElement("canvas");
  small.width = sw;
  small.height = sh;
  const sctx = small.getContext("2d");
  if (sctx) {
    sctx.imageSmoothingEnabled = false;
    sctx.drawImage(source, 0, 0, sw, sh);
  }
  const full = document.createElement("canvas");
  full.width = source.width;
  full.height = source.height;
  const fctx = full.getContext("2d");
  if (fctx) {
    fctx.imageSmoothingEnabled = false;
    fctx.drawImage(small, 0, 0, full.width, full.height);
  }
  return full;
}

export function cloneHtmlCanvas(source: HTMLCanvasElement): HTMLCanvasElement {
  const out = document.createElement("canvas");
  out.width = source.width;
  out.height = source.height;
  out.getContext("2d")?.drawImage(source, 0, 0);
  return out;
}

export function drawNormalizedPath(
  ctx: CanvasRenderingContext2D,
  pts: NormalizedPoint[],
  strokeWidthPx: number,
  originX: number,
  originY: number,
  width: number,
  height: number,
) {
  if (!pts.length) return;
  ctx.lineWidth = Math.max(2, strokeWidthPx);
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  ctx.beginPath();
  if (pts.length === 1) {
    const x = originX + pts[0].x * width;
    const y = originY + pts[0].y * height;
    ctx.moveTo(x, y);
    ctx.lineTo(x + 0.1, y + 0.1);
    ctx.stroke();
    return;
  }
  let px = originX + pts[0].x * width;
  let py = originY + pts[0].y * height;
  ctx.moveTo(px, py);
  for (let i = 1; i < pts.length; i++) {
    const cx = originX + pts[i].x * width;
    const cy = originY + pts[i].y * height;
    ctx.quadraticCurveTo(px, py, (px + cx) / 2, (py + cy) / 2);
    px = cx;
    py = cy;
  }
  ctx.lineTo(px, py);
  ctx.stroke();
}

export function renderItemComposite(item: EditorCanvasItem): HTMLCanvasElement {
  const out = cloneHtmlCanvas(item.workingCanvas);
  if (!item.strokes.length) return out;
  const octx = out.getContext("2d");
  if (!octx) return out;
  const w = out.width;
  const h = out.height;
  const shortSide = Math.min(w, h);

  if (item.strokes.some((s) => s.isMosaic)) {
    const mLayer = document.createElement("canvas");
    mLayer.width = w;
    mLayer.height = h;
    const mctx = mLayer.getContext("2d");
    if (mctx) {
      mctx.strokeStyle = "#ffffff";
      for (const s of item.strokes) {
        if (s.isMosaic) drawNormalizedPath(mctx, s.points, s.widthFraction * shortSide, 0, 0, w, h);
      }
      mctx.globalCompositeOperation = "source-in";
      mctx.imageSmoothingEnabled = false;
      mctx.drawImage(item.mosaicCanvas, 0, 0, w, h);
      octx.drawImage(mLayer, 0, 0);
    }
  }

  for (const s of item.strokes) {
    if (!s.isMosaic) {
      octx.strokeStyle = s.color;
      drawNormalizedPath(octx, s.points, s.widthFraction * shortSide, 0, 0, w, h);
    }
  }
  return out;
}
