<template>
  <div ref="stageRef" class="pm-ed-stage">
    <canvas
      ref="canvasRef"
      class="pm-ed-canvas"
      :style="{ cursor: canvasCursor }"
      @pointerdown="handlePointerDown"
      @pointermove="handlePointerMove"
      @pointerup="handlePointerUp"
      @pointercancel="handlePointerUp"
    />
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import {
  adjustCropRect,
  fullCropRect,
  isFullCropRect,
  toPixelCropBounds,
  type CropDragHandle,
  type NormalizedCropRect,
  type NormalizedPoint,
  type PmEditorToolMode,
} from "./imageEditorMath";
import {
  cloneHtmlCanvas,
  createPixelatedCanvas,
  drawNormalizedPath,
  renderItemComposite,
  type EditorCanvasItem,
} from "./imageEditorCanvasEngine";

const props = defineProps<{
  item: EditorCanvasItem | null;
  toolMode: PmEditorToolMode;
  doodleColor: string;
  doodleWidth: number;
  mosaicWidth: number;
}>();

const emit = defineEmits<{
  stateChanged: [];
}>();

const stageRef = ref<HTMLDivElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);
const canvasCursor = ref("default");

let cropRect: NormalizedCropRect = fullCropRect();
let imageRect = { x: 0, y: 0, w: 0, h: 0 };
let dragging = false;
let activeStroke: NormalizedPoint[] = [];
let activeHandle: CropDragHandle = "none";
let dragStart = { x: 0, y: 0 };
let cropStart: NormalizedCropRect = fullCropRect();
let resizeObserver: ResizeObserver | null = null;

function resizeCanvas() {
  const stage = stageRef.value;
  const canvas = canvasRef.value;
  if (!stage || !canvas) return;
  const w = stage.clientWidth;
  const h = stage.clientHeight;
  if (!w || !h) return;
  const dpr = window.devicePixelRatio || 1;
  canvas.width = Math.round(w * dpr);
  canvas.height = Math.round(h * dpr);
  const ctx = canvas.getContext("2d");
  ctx?.setTransform(dpr, 0, 0, dpr, 0, 0);
  redraw();
}

function computeImageRect(sw: number, sh: number, item: EditorCanvasItem) {
  const pad = 22;
  const availW = Math.max(1, sw - pad * 2);
  const availH = Math.max(1, sh - pad * 2);
  const scale = Math.min(availW / item.workingCanvas.width, availH / item.workingCanvas.height);
  const dw = item.workingCanvas.width * scale;
  const dh = item.workingCanvas.height * scale;
  imageRect = { x: (sw - dw) / 2, y: (sh - dh) / 2, w: dw, h: dh };
}

function redraw() {
  const stage = stageRef.value;
  const canvas = canvasRef.value;
  const item = props.item;
  if (!stage || !canvas) return;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  const sw = stage.clientWidth;
  const sh = stage.clientHeight;
  ctx.clearRect(0, 0, sw, sh);
  if (!item || !sw || !sh) return;

  computeImageRect(sw, sh, item);
  const r = imageRect;

  ctx.drawImage(item.workingCanvas, r.x, r.y, r.w, r.h);

  const shortSide = Math.min(r.w, r.h);
  const activeMosaic = props.toolMode === "mosaic" && activeStroke.length > 0;
  if (activeMosaic || item.strokes.some((s) => s.isMosaic)) {
    const mLayer = document.createElement("canvas");
    mLayer.width = Math.max(1, Math.round(r.w));
    mLayer.height = Math.max(1, Math.round(r.h));
    const mctx = mLayer.getContext("2d");
    if (mctx) {
      mctx.strokeStyle = "#ffffff";
      for (const s of item.strokes) {
        if (s.isMosaic) {
          drawNormalizedPath(mctx, s.points, s.widthFraction * shortSide, 0, 0, mLayer.width, mLayer.height);
        }
      }
      if (activeMosaic) {
        drawNormalizedPath(mctx, activeStroke, props.mosaicWidth * shortSide, 0, 0, mLayer.width, mLayer.height);
      }
      mctx.globalCompositeOperation = "source-in";
      mctx.imageSmoothingEnabled = false;
      mctx.drawImage(item.mosaicCanvas, 0, 0, mLayer.width, mLayer.height);
      ctx.drawImage(mLayer, r.x, r.y, r.w, r.h);
    }
  }

  for (const s of item.strokes) {
    if (!s.isMosaic) {
      ctx.strokeStyle = s.color;
      drawNormalizedPath(ctx, s.points, s.widthFraction * shortSide, r.x, r.y, r.w, r.h);
    }
  }
  if (props.toolMode === "doodle" && activeStroke.length > 0) {
    ctx.strokeStyle = props.doodleColor;
    drawNormalizedPath(ctx, activeStroke, props.doodleWidth * shortSide, r.x, r.y, r.w, r.h);
  }

  if (props.toolMode === "crop") {
    const l = r.x + cropRect.left * r.w;
    const t = r.y + cropRect.top * r.h;
    const cr = r.x + cropRect.right * r.w;
    const b = r.y + cropRect.bottom * r.h;
    const cw = cr - l;
    const ch = b - t;

    ctx.fillStyle = "rgba(0, 0, 0, 0.62)";
    ctx.fillRect(r.x, r.y, r.w, t - r.y);
    ctx.fillRect(r.x, b, r.w, r.y + r.h - b);
    ctx.fillRect(r.x, t, l - r.x, ch);
    ctx.fillRect(cr, t, r.x + r.w - cr, ch);

    ctx.strokeStyle = "rgba(255, 255, 255, 0.36)";
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(l + cw / 3, t); ctx.lineTo(l + cw / 3, b);
    ctx.moveTo(l + (cw * 2) / 3, t); ctx.lineTo(l + (cw * 2) / 3, b);
    ctx.moveTo(l, t + ch / 3); ctx.lineTo(cr, t + ch / 3);
    ctx.moveTo(l, t + (ch * 2) / 3); ctx.lineTo(cr, t + (ch * 2) / 3);
    ctx.stroke();

    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 1.5;
    ctx.strokeRect(l, t, cw, ch);

    const cornerLen = Math.min(20, Math.min(cw, ch) * 0.35);
    ctx.lineWidth = 3.5;
    ctx.beginPath();
    ctx.moveTo(l, t + cornerLen); ctx.lineTo(l, t); ctx.lineTo(l + cornerLen, t);
    ctx.moveTo(cr - cornerLen, t); ctx.lineTo(cr, t); ctx.lineTo(cr, t + cornerLen);
    ctx.moveTo(l, b - cornerLen); ctx.lineTo(l, b); ctx.lineTo(l + cornerLen, b);
    ctx.moveTo(cr - cornerLen, b); ctx.lineTo(cr, b); ctx.lineTo(cr, b - cornerLen);
    ctx.stroke();
  }
}

function hitCropHandle(mx: number, my: number): CropDragHandle {
  const r = imageRect;
  const l = r.x + cropRect.left * r.w;
  const t = r.y + cropRect.top * r.h;
  const cr = r.x + cropRect.right * r.w;
  const b = r.y + cropRect.bottom * r.h;
  const tol = 16;
  const near = (x: number, y: number) => Math.abs(mx - x) <= tol && Math.abs(my - y) <= tol;
  if (near(l, t)) return "top-left";
  if (near(cr, t)) return "top-right";
  if (near(l, b)) return "bottom-left";
  if (near(cr, b)) return "bottom-right";
  if (Math.abs(mx - l) <= tol && my >= t && my <= b) return "left";
  if (Math.abs(mx - cr) <= tol && my >= t && my <= b) return "right";
  if (Math.abs(my - t) <= tol && mx >= l && mx <= cr) return "top";
  if (Math.abs(my - b) <= tol && mx >= l && mx <= cr) return "bottom";
  if (mx >= l && mx <= cr && my >= t && my <= b) return "move";
  return "none";
}

function getLocalPos(e: PointerEvent) {
  const rect = canvasRef.value?.getBoundingClientRect();
  if (!rect) return { x: 0, y: 0 };
  return { x: e.clientX - rect.left, y: e.clientY - rect.top };
}

function handlePointerDown(e: PointerEvent) {
  const item = props.item;
  if (!item || !imageRect.w || !imageRect.h) return;
  const pos = getLocalPos(e);
  const r = imageRect;
  if (props.toolMode === "doodle" || props.toolMode === "mosaic") {
    if (pos.x < r.x || pos.x > r.x + r.w || pos.y < r.y || pos.y > r.y + r.h) return;
    canvasRef.value?.setPointerCapture(e.pointerId);
    dragging = true;
    activeStroke = [{ x: (pos.x - r.x) / r.w, y: (pos.y - r.y) / r.h }];
    redraw();
  } else if (props.toolMode === "crop") {
    const handle = hitCropHandle(pos.x, pos.y);
    if (handle === "none") return;
    canvasRef.value?.setPointerCapture(e.pointerId);
    dragging = true;
    activeHandle = handle;
    dragStart = pos;
    cropStart = { ...cropRect };
  }
}

function handlePointerMove(e: PointerEvent) {
  const pos = getLocalPos(e);
  const r = imageRect;
  if (!dragging) {
    if (props.toolMode === "crop") {
      const h = hitCropHandle(pos.x, pos.y);
      const cursors: Record<CropDragHandle, string> = {
        "top-left": "nwse-resize",
        "bottom-right": "nwse-resize",
        "top-right": "nesw-resize",
        "bottom-left": "nesw-resize",
        left: "ew-resize",
        right: "ew-resize",
        top: "ns-resize",
        bottom: "ns-resize",
        move: "move",
        none: "default",
      };
      canvasCursor.value = cursors[h];
    } else if (props.toolMode === "doodle" || props.toolMode === "mosaic") {
      canvasCursor.value = "crosshair";
    } else {
      canvasCursor.value = "default";
    }
    return;
  }

  if (props.toolMode === "doodle" || props.toolMode === "mosaic") {
    const nx = Math.max(0, Math.min(1, (pos.x - r.x) / r.w));
    const ny = Math.max(0, Math.min(1, (pos.y - r.y) / r.h));
    const last = activeStroke[activeStroke.length - 1];
    if (!last || Math.hypot(nx - last.x, ny - last.y) >= 0.002) {
      activeStroke.push({ x: nx, y: ny });
      redraw();
    }
  } else if (props.toolMode === "crop") {
    const dx = (pos.x - dragStart.x) / Math.max(1, r.w);
    const dy = (pos.y - dragStart.y) / Math.max(1, r.h);
    cropRect = adjustCropRect(cropStart, activeHandle, dx, dy);
    redraw();
  }
}

function handlePointerUp() {
  if (!dragging) return;
  dragging = false;
  const item = props.item;
  if ((props.toolMode === "doodle" || props.toolMode === "mosaic") && activeStroke.length && item) {
    const isMosaic = props.toolMode === "mosaic";
    item.strokes.push({
      isMosaic,
      color: isMosaic ? "#ffffff" : props.doodleColor,
      widthFraction: isMosaic ? props.mosaicWidth : props.doodleWidth,
      points: activeStroke.slice(),
    });
    item.undoStack.push({ type: "stroke" });
    activeStroke = [];
    redraw();
    emit("stateChanged");
  }
  activeHandle = "none";
}

function pushBaseReplacement(item: EditorCanvasItem, nextCanvas: HTMLCanvasElement) {
  item.undoStack.push({
    type: "base",
    prevCanvas: item.workingCanvas,
    prevStrokes: item.strokes.slice(),
    prevHasBase: item.hasBaseChanges,
  });
  item.workingCanvas = nextCanvas;
  item.mosaicCanvas = createPixelatedCanvas(nextCanvas);
  item.strokes = [];
  item.hasBaseChanges = true;
  cropRect = fullCropRect();
  redraw();
  emit("stateChanged");
}

function rotateClockwise90(): boolean {
  const item = props.item;
  if (!item) return false;
  const baked = renderItemComposite(item);
  const rotated = document.createElement("canvas");
  rotated.width = baked.height;
  rotated.height = baked.width;
  const rctx = rotated.getContext("2d");
  if (!rctx) return false;
  rctx.translate(rotated.width / 2, rotated.height / 2);
  rctx.rotate(Math.PI / 2);
  rctx.drawImage(baked, -baked.width / 2, -baked.height / 2);
  pushBaseReplacement(item, rotated);
  return true;
}

function applyCurrentCrop(): boolean {
  const item = props.item;
  if (!item || isFullCropRect(cropRect)) return false;
  const baked = renderItemComposite(item);
  const bounds = toPixelCropBounds(cropRect, baked.width, baked.height);
  const cropped = document.createElement("canvas");
  cropped.width = bounds.width;
  cropped.height = bounds.height;
  cropped.getContext("2d")?.drawImage(
    baked,
    bounds.x,
    bounds.y,
    bounds.width,
    bounds.height,
    0,
    0,
    bounds.width,
    bounds.height,
  );
  pushBaseReplacement(item, cropped);
  return true;
}

function resetCropBox() {
  cropRect = fullCropRect();
  redraw();
}

function undo(): boolean {
  const item = props.item;
  if (!item || !item.undoStack.length) return false;
  const step = item.undoStack.pop();
  if (!step) return false;
  if (step.type === "stroke") {
    item.strokes.pop();
  } else if (step.type === "base" && step.prevCanvas) {
    item.workingCanvas = step.prevCanvas;
    item.mosaicCanvas = createPixelatedCanvas(step.prevCanvas);
    item.strokes = step.prevStrokes ? step.prevStrokes.slice() : [];
    item.hasBaseChanges = Boolean(step.prevHasBase);
  }
  cropRect = fullCropRect();
  redraw();
  emit("stateChanged");
  return true;
}

function resetToOriginal(): boolean {
  const item = props.item;
  if (!item) return false;
  if (!item.hasBaseChanges && !item.strokes.length && !item.undoStack.length) return false;
  item.workingCanvas = cloneHtmlCanvas(item.initialCanvas);
  item.mosaicCanvas = createPixelatedCanvas(item.workingCanvas);
  item.strokes = [];
  item.undoStack = [];
  item.hasBaseChanges = false;
  cropRect = fullCropRect();
  redraw();
  emit("stateChanged");
  return true;
}

watch(
  () => [props.item, props.toolMode] as const,
  ([, mode]) => {
    activeStroke = [];
    activeHandle = "none";
    dragging = false;
    cropRect = mode === "crop" ? { left: 0.06, top: 0.06, right: 0.94, bottom: 0.94 } : fullCropRect();
    canvasCursor.value = mode === "doodle" || mode === "mosaic" ? "crosshair" : "default";
    requestAnimationFrame(resizeCanvas);
  },
);

onMounted(() => {
  if (stageRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(() => resizeCanvas());
    resizeObserver.observe(stageRef.value);
  }
  requestAnimationFrame(resizeCanvas);
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  resizeObserver = null;
});

defineExpose({
  rotateClockwise90,
  applyCurrentCrop,
  resetCropBox,
  undo,
  resetToOriginal,
  redraw,
});
</script>

<style scoped lang="scss">
.pm-ed-stage {
  position: relative;
  flex: 1;
  min-height: 0;
  width: 100%;
  background: #0b0d12;
  overflow: hidden;
  user-select: none;
}

.pm-ed-canvas {
  display: block;
  width: 100%;
  height: 100%;
  touch-action: none;
}
</style>
