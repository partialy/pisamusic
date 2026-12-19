<template>
  <n-modal
    :show="Boolean(activeSession)"
    :mask-closable="false"
    :close-on-esc="false"
    transform-origin="center"
    @update:show="handleModalUpdate"
  >
    <section
      v-if="activeSession"
      class="pm-editor-shell"
      role="dialog"
      aria-modal="true"
      aria-label="编辑图片"
    >
      <header class="ed-header">
        <div class="ed-header-side">
          <button type="button" class="ed-ghost-btn" :disabled="exporting" @click="handleCancel">
            取消
          </button>
        </div>
        <div class="ed-title">
          {{ items.length > 1 ? `${currentIndex + 1} / ${items.length}` : "编辑图片" }}
        </div>
        <div class="ed-header-side right">
          <button
            type="button"
            class="ed-ghost-btn"
            :disabled="!canUndo || exporting"
            title="撤销 (Ctrl+Z)"
            @click="handleUndo"
          >
            <n-icon :component="Undo2" :size="15" />
            <span>撤销</span>
          </button>
          <button
            type="button"
            class="ed-ghost-btn"
            :disabled="!isCurrentEdited || exporting"
            @click="handleReset"
          >
            <n-icon :component="RotateCcw" :size="15" />
            <span>还原</span>
          </button>
        </div>
      </header>

      <div class="ed-canvas-wrap">
        <PmImageEditorCanvas
          ref="canvasCompRef"
          :item="currentItem"
          :tool-mode="toolMode"
          :doodle-color="doodleColor"
          :doodle-width="doodleWidth"
          :mosaic-width="mosaicWidth"
          @state-changed="handleCanvasStateChanged"
        />
        <div v-if="loading || exporting" class="ed-loading-mask">
          <n-spin size="medium" />
        </div>
      </div>

      <div v-if="toolMode === 'doodle'" class="ed-subbar">
        <div class="color-row">
          <button
            v-for="hex in PALETTE"
            :key="hex"
            type="button"
            class="color-dot"
            :class="{ active: doodleColor === hex }"
            :style="{ backgroundColor: hex }"
            :aria-label="hex"
            @click="doodleColor = hex"
          />
        </div>
        <span class="subbar-sep" />
        <div class="size-row">
          <button
            v-for="opt in DOODLE_SIZES"
            :key="opt.label"
            type="button"
            class="sub-pill"
            :class="{ active: doodleWidth === opt.value }"
            @click="doodleWidth = opt.value"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div v-else-if="toolMode === 'mosaic'" class="ed-subbar">
        <div class="size-row">
          <button
            v-for="opt in MOSAIC_SIZES"
            :key="opt.label"
            type="button"
            class="sub-pill"
            :class="{ active: mosaicWidth === opt.value }"
            @click="mosaicWidth = opt.value"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div v-else-if="toolMode === 'crop'" class="ed-subbar">
        <button type="button" class="sub-pill" @click="handleRotate90">
          <n-icon :component="RotateCw" :size="14" />
          <span>旋转 90°</span>
        </button>
        <button type="button" class="sub-pill" @click="canvasCompRef?.resetCropBox()">
          重置选框
        </button>
        <button type="button" class="sub-pill primary" @click="handleApplyCrop">
          <n-icon :component="Check" :size="14" />
          <span>应用裁剪</span>
        </button>
      </div>

      <div
        v-if="items.length > 1 || (activeSession.request.allowAdd && items.length < activeSession.request.maxCount)"
        class="ed-thumbs"
      >
        <button
          v-for="(it, idx) in items"
          :key="idx"
          type="button"
          class="thumb-box"
          :class="{ active: idx === currentIndex }"
          @click="selectIndex(idx)"
        >
          <img :src="thumbUrls[idx]" alt="" />
          <span v-if="isItemEdited(it)" class="thumb-dot" />
        </button>
        <button
          v-if="activeSession.request.allowAdd && items.length < activeSession.request.maxCount"
          type="button"
          class="thumb-add"
          title="添加图片"
          @click="handleAppendImages"
        >
          <n-icon :component="Plus" :size="18" />
        </button>
      </div>

      <footer class="ed-footer">
        <div class="tool-row">
          <button
            v-if="activeSession.request.enableDoodle"
            type="button"
            class="tool-btn"
            :class="{ active: toolMode === 'doodle' }"
            @click="toggleTool('doodle')"
          >
            <n-icon :component="Pencil" :size="16" />
            <span>涂鸦</span>
          </button>
          <button
            v-if="activeSession.request.enableMosaic"
            type="button"
            class="tool-btn"
            :class="{ active: toolMode === 'mosaic' }"
            @click="toggleTool('mosaic')"
          >
            <n-icon :component="Grid2x2" :size="16" />
            <span>打码</span>
          </button>
          <button
            v-if="activeSession.request.enableCrop"
            type="button"
            class="tool-btn"
            :class="{ active: toolMode === 'crop' }"
            @click="toggleTool('crop')"
          >
            <n-icon :component="Crop" :size="16" />
            <span>裁剪</span>
          </button>
        </div>

        <div class="confirm-row">
          <button
            v-if="activeSession.request.allowOriginalToggle"
            type="button"
            class="orig-pill"
            :class="{ checked: sendOriginal }"
            @click="sendOriginal = !sendOriginal"
          >
            <span class="orig-dot" />
            <span>原图</span>
          </button>
          <button
            type="button"
            class="confirm-btn"
            :disabled="loading || exporting || !items.length"
            @click="handleConfirm"
          >
            {{ confirmLabel }}
          </button>
        </div>
      </footer>
    </section>
  </n-modal>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from "vue";
import { NIcon, NModal, NSpin } from "naive-ui";
import { Check, Crop, Grid2x2, Pencil, Plus, RotateCcw, RotateCw, Undo2 } from "lucide-vue-next";
import PmImageEditorCanvas from "./PmImageEditorCanvas.vue";
import {
  cloneHtmlCanvas,
  createPixelatedCanvas,
  renderItemComposite,
  type EditorCanvasItem,
} from "./imageEditorCanvasEngine";
import type { PmEditorToolMode } from "./imageEditorMath";
import {
  pickLocalImageFiles,
  useImageEditorHost,
  type PmEditedImageResultItem,
} from "./useImageEditor";

defineOptions({ name: "PmImageEditorModal" });

const MAX_WORKING_EDGE = 2048;
const PALETTE = ["#FFFFFF", "#181B22", "#FF3B30", "#FFCC00", "#34C759", "#007AFF", "#AF52DE"];
const DOODLE_SIZES = [
  { label: "细", value: 0.008 },
  { label: "中", value: 0.015 },
  { label: "粗", value: 0.026 },
];
const MOSAIC_SIZES = [
  { label: "细", value: 0.032 },
  { label: "中", value: 0.056 },
  { label: "粗", value: 0.09 },
];

const { activeSession, settle } = useImageEditorHost();

const canvasCompRef = ref<InstanceType<typeof PmImageEditorCanvas> | null>(null);
const items = shallowRef<EditorCanvasItem[]>([]);
const thumbUrls = ref<string[]>([]);
const currentIndex = ref(0);
const toolMode = ref<PmEditorToolMode>("none");
const doodleColor = ref("#FF3B30");
const doodleWidth = ref(0.015);
const mosaicWidth = ref(0.056);
const sendOriginal = ref(false);
const loading = ref(false);
const exporting = ref(false);
const revision = ref(0);
let loadSeq = 0;

const currentItem = computed<EditorCanvasItem | null>(() => {
  void revision.value;
  return items.value[currentIndex.value] ?? null;
});

function isItemEdited(item: EditorCanvasItem | null): boolean {
  return Boolean(item && (item.hasBaseChanges || item.strokes.length > 0));
}

const isCurrentEdited = computed(() => {
  void revision.value;
  return isItemEdited(currentItem.value);
});

const canUndo = computed(() => {
  void revision.value;
  return Boolean(currentItem.value && currentItem.value.undoStack.length > 0);
});

const confirmLabel = computed(() => {
  const base = activeSession.value?.request.confirmText || "完成";
  return items.value.length > 1 ? `${base} (${items.value.length})` : base;
});

async function decodeFileToCanvas(file: File): Promise<HTMLCanvasElement> {
  const objectUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => reject(new Error("无法读取图片"));
      el.src = objectUrl;
    });
    let w = img.naturalWidth || img.width;
    let h = img.naturalHeight || img.height;
    const longest = Math.max(w, h);
    if (longest > MAX_WORKING_EDGE) {
      const ratio = MAX_WORKING_EDGE / longest;
      w = Math.max(1, Math.round(w * ratio));
      h = Math.max(1, Math.round(h * ratio));
    }
    const c = document.createElement("canvas");
    c.width = w;
    c.height = h;
    c.getContext("2d")?.drawImage(img, 0, 0, w, h);
    return c;
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

async function createEditorItem(file: File): Promise<EditorCanvasItem> {
  const initialCanvas = await decodeFileToCanvas(file);
  const workingCanvas = cloneHtmlCanvas(initialCanvas);
  return {
    sourceFile: file,
    initialCanvas,
    workingCanvas,
    mosaicCanvas: createPixelatedCanvas(workingCanvas),
    strokes: [],
    undoStack: [],
    hasBaseChanges: false,
  };
}

function makeThumbDataUrl(item: EditorCanvasItem): string {
  const composite = renderItemComposite(item);
  const thumb = document.createElement("canvas");
  const size = 96;
  thumb.width = size;
  thumb.height = size;
  const ctx = thumb.getContext("2d");
  if (ctx) {
    const scale = Math.max(size / composite.width, size / composite.height);
    const dw = composite.width * scale;
    const dh = composite.height * scale;
    ctx.drawImage(composite, (size - dw) / 2, (size - dh) / 2, dw, dh);
  }
  return thumb.toDataURL("image/jpeg", 0.65);
}

function refreshCurrentThumb() {
  const item = items.value[currentIndex.value];
  if (!item) return;
  const next = thumbUrls.value.slice();
  next[currentIndex.value] = makeThumbDataUrl(item);
  thumbUrls.value = next;
}

watch(activeSession, async (session) => {
  const seq = ++loadSeq;
  items.value = [];
  thumbUrls.value = [];
  exporting.value = false;
  if (!session) return;

  sendOriginal.value = session.request.initialSendOriginal;
  toolMode.value = "none";
  currentIndex.value = session.request.initialIndex;
  loading.value = true;
  try {
    const loaded: EditorCanvasItem[] = [];
    for (const file of session.request.files) {
      try {
        loaded.push(await createEditorItem(file));
      } catch {
        // 单张解码失败忽略
      }
    }
    if (seq !== loadSeq) return;
    if (!loaded.length) {
      window.$message?.error("无法读取所选图片");
      settle(null);
      return;
    }
    items.value = loaded;
    thumbUrls.value = loaded.map(makeThumbDataUrl);
    currentIndex.value = Math.min(loaded.length - 1, session.request.initialIndex);
    revision.value += 1;
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
});

function selectIndex(idx: number) {
  if (idx === currentIndex.value || exporting.value) return;
  if (toolMode.value === "crop") toolMode.value = "none";
  currentIndex.value = idx;
  revision.value += 1;
}

function toggleTool(mode: PmEditorToolMode) {
  toolMode.value = toolMode.value === mode ? "none" : mode;
}

function handleCanvasStateChanged() {
  revision.value += 1;
  refreshCurrentThumb();
}

function handleUndo() {
  if (canvasCompRef.value?.undo()) {
    revision.value += 1;
    refreshCurrentThumb();
  }
}

function handleReset() {
  if (canvasCompRef.value?.resetToOriginal()) {
    revision.value += 1;
    refreshCurrentThumb();
  }
}

function handleRotate90() {
  if (canvasCompRef.value?.rotateClockwise90()) {
    revision.value += 1;
    refreshCurrentThumb();
  }
}

function handleApplyCrop() {
  canvasCompRef.value?.applyCurrentCrop();
  toolMode.value = "none";
  revision.value += 1;
  refreshCurrentThumb();
}

async function handleAppendImages() {
  const session = activeSession.value;
  if (!session || exporting.value) return;
  const remain = session.request.maxCount - items.value.length;
  if (remain <= 0) return;
  const picked = await pickLocalImageFiles({ accept: session.request.accept, multiple: remain > 1 });
  if (!picked.length) return;
  loading.value = true;
  try {
    const added: EditorCanvasItem[] = [];
    for (const file of picked.slice(0, remain)) {
      try {
        added.push(await createEditorItem(file));
      } catch {
        // 跳过坏图
      }
    }
    if (!added.length) return;
    items.value = [...items.value, ...added];
    thumbUrls.value = [...thumbUrls.value, ...added.map(makeThumbDataUrl)];
    currentIndex.value = items.value.length - 1;
    revision.value += 1;
  } finally {
    loading.value = false;
  }
}

function canvasToBlob(canvas: HTMLCanvasElement, mime: string, quality?: number): Promise<Blob> {
  return new Promise<Blob>((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (blob) resolve(blob);
      else reject(new Error("导出编辑图片失败"));
    }, mime, quality);
  });
}

async function handleConfirm() {
  if (exporting.value || !items.value.length) return;
  if (toolMode.value === "crop") {
    canvasCompRef.value?.applyCurrentCrop();
    toolMode.value = "none";
  }
  exporting.value = true;
  try {
    const results: PmEditedImageResultItem[] = [];
    for (const item of items.value) {
      const edited = isItemEdited(item);
      if (!edited) {
        results.push({
          sourceFile: item.sourceFile,
          file: item.sourceFile,
          edited: false,
          width: item.workingCanvas.width,
          height: item.workingCanvas.height,
        });
        continue;
      }
      const rendered = renderItemComposite(item);
      const preferPng = item.sourceFile.type === "image/png" || item.sourceFile.type === "image/webp";
      const outMime = preferPng ? "image/png" : "image/jpeg";
      const outExt = preferPng ? "png" : "jpg";
      const blob = await canvasToBlob(rendered, outMime, preferPng ? undefined : 0.92);
      const baseName = item.sourceFile.name.replace(/\.[^.]+$/, "") || "edited";
      const outFile = new File([blob], `${baseName}_edited.${outExt}`, {
        type: outMime,
        lastModified: Date.now(),
      });
      results.push({
        sourceFile: item.sourceFile,
        file: outFile,
        edited: true,
        width: rendered.width,
        height: rendered.height,
      });
    }
    settle({ items: results, sendOriginal: sendOriginal.value });
  } catch (error) {
    window.$message?.error(error instanceof Error ? error.message : "导出图片失败");
  } finally {
    exporting.value = false;
  }
}

function handleCancel() {
  if (exporting.value) return;
  if (toolMode.value === "crop") {
    toolMode.value = "none";
    return;
  }
  settle(null);
}

function handleModalUpdate(show: boolean) {
  if (!show) handleCancel();
}

function handleKeydown(e: KeyboardEvent) {
  if (!activeSession.value) return;
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "z") {
    e.preventDefault();
    handleUndo();
    return;
  }
  if (e.key === "Escape") {
    e.preventDefault();
    handleCancel();
  }
}

onMounted(() => window.addEventListener("keydown", handleKeydown));
onBeforeUnmount(() => window.removeEventListener("keydown", handleKeydown));
</script>

<style scoped lang="scss">
.pm-editor-shell {
  width: min(920px, calc(100vw - 44px));
  height: min(670px, calc(100vh - 56px));
  border-radius: 18px;
  background: #10131a;
  border: 1px solid rgba(255, 255, 255, 0.12);
  box-shadow: 0 30px 84px rgba(0, 0, 0, 0.62);
  color: #f8fafc;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  user-select: none;
}

.ed-header {
  height: 50px;
  padding: 0 14px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.ed-header-side {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 140px;

  &.right {
    justify-content: flex-end;
  }
}

.ed-title {
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.ed-ghost-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.06);
  color: rgba(255, 255, 255, 0.9);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.14s ease;

  &:hover:not(:disabled) {
    background: rgba(255, 255, 255, 0.14);
  }

  &:disabled {
    opacity: 0.35;
    cursor: not-allowed;
  }
}

.ed-canvas-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
}

.ed-loading-mask {
  position: absolute;
  inset: 0;
  background: rgba(10, 12, 18, 0.56);
  display: grid;
  place-items: center;
  z-index: 5;
}

.ed-subbar {
  height: 44px;
  padding: 0 16px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  background: #141822;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  flex-shrink: 0;
}

.color-row,
.size-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.subbar-sep {
  width: 1px;
  height: 16px;
  background: rgba(255, 255, 255, 0.14);
}

.color-dot {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: 2px solid rgba(255, 255, 255, 0.45);
  cursor: pointer;
  transition: transform 0.12s ease;

  &.active {
    transform: scale(1.2);
    border: 3px solid #ffffff;
    box-shadow: 0 0 0 2px rgba(40, 151, 255, 0.8);
  }
}

.sub-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 11px;
  border-radius: 8px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: transparent;
  color: rgba(255, 255, 255, 0.82);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;

  &.active,
  &:hover {
    background: rgba(255, 255, 255, 0.16);
    color: #ffffff;
  }

  &.primary {
    background: var(--color-primary);
    border-color: var(--color-primary);
    color: #ffffff;
  }
}

.ed-thumbs {
  padding: 8px 14px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  background: #0f1219;
  display: flex;
  align-items: center;
  gap: 8px;
  overflow-x: auto;
  flex-shrink: 0;
}

.thumb-box {
  position: relative;
  width: 48px;
  height: 48px;
  padding: 0;
  border-radius: 8px;
  overflow: hidden;
  border: 2px solid transparent;
  background: #1c2230;
  cursor: pointer;
  flex-shrink: 0;

  &.active {
    border-color: #38bdf8;
  }

  img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
  }
}

.thumb-dot {
  position: absolute;
  top: 4px;
  right: 4px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #38bdf8;
  box-shadow: 0 0 0 1.5px #0f1219;
}

.thumb-add {
  width: 48px;
  height: 48px;
  border-radius: 8px;
  border: 1.5px dashed rgba(255, 255, 255, 0.26);
  background: transparent;
  color: rgba(255, 255, 255, 0.72);
  display: grid;
  place-items: center;
  cursor: pointer;
  flex-shrink: 0;

  &:hover {
    border-color: #38bdf8;
    color: #38bdf8;
  }
}

.ed-footer {
  height: 58px;
  padding: 0 14px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  background: #121620;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
}

.tool-row,
.confirm-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tool-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid transparent;
  background: transparent;
  color: rgba(255, 255, 255, 0.84);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.09);
    color: #ffffff;
  }

  &.active {
    background: rgba(40, 151, 255, 0.22);
    border-color: rgba(56, 189, 248, 0.52);
    color: #7dd3fc;
  }
}

.orig-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.06);
  color: rgba(255, 255, 255, 0.9);
  font-size: 12.5px;
  cursor: pointer;

  .orig-dot {
    width: 13px;
    height: 13px;
    border-radius: 50%;
    border: 2px solid rgba(255, 255, 255, 0.55);
  }

  &.checked .orig-dot {
    background: var(--color-primary);
    border-color: var(--color-primary);
    box-shadow: inset 0 0 0 2px #121620;
  }
}

.confirm-btn {
  height: 34px;
  min-width: 76px;
  padding: 0 16px;
  border: none;
  border-radius: 10px;
  background: var(--color-primary);
  color: #ffffff;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;

  &:disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }
}
</style>
