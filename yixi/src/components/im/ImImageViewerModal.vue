<template>
  <n-modal
    :show="visible"
    :z-index="2600"
    :mask-closable="true"
    :close-on-esc="true"
    transform-origin="center"
    @update:show="handleVisibleChange"
  >
    <section
      v-if="visible"
      class="im-viewer-shell"
      role="dialog"
      aria-modal="true"
      aria-label="图片预览"
    >
      <header class="viewer-header">
        <div class="viewer-meta">
          <span class="viewer-counter">{{ counterText }}</span>
          <span v-if="currentMessage?.payload?.isOriginal" class="viewer-orig-badge">原图</span>
          <span v-if="currentFileName" class="viewer-name" :title="currentFileName">
            {{ currentFileName }}
          </span>
        </div>

        <div class="viewer-actions">
          <button type="button" class="viewer-btn" title="缩小" @click="zoomBy(-0.25)">
            <n-icon :component="ZoomOut" :size="16" />
          </button>
          <span class="viewer-zoom-label">{{ Math.round(scale * 100) }}%</span>
          <button type="button" class="viewer-btn" title="放大" @click="zoomBy(0.25)">
            <n-icon :component="ZoomIn" :size="16" />
          </button>
          <button type="button" class="viewer-btn" title="重置视图" @click="resetTransform">
            <n-icon :component="RotateCcw" :size="15" />
          </button>
          <button
            v-if="currentMessage?.payload?.url"
            type="button"
            class="viewer-btn is-text"
            :disabled="saving"
            @click="handleSaveAs"
          >
            <n-icon :component="Download" :size="15" />
            <span>另存为</span>
          </button>
          <button type="button" class="viewer-btn" title="关闭" @click="close">
            <n-icon :component="X" :size="17" />
          </button>
        </div>
      </header>

      <div
        class="viewer-stage"
        :class="{ 'is-dragging': dragging, 'is-zoomed': scale > 1 }"
        @wheel.prevent="handleWheel"
        @pointerdown="handlePointerDown"
        @pointermove="handlePointerMove"
        @pointerup="handlePointerUp"
        @pointercancel="handlePointerUp"
        @dblclick="handleDoubleClick"
      >
        <img
          v-if="currentSrc"
          :src="currentSrc"
          :alt="currentFileName || '图片'"
          class="viewer-img"
          :style="imageStyle"
          draggable="false"
        />

        <button
          v-if="canPrev"
          type="button"
          class="nav-btn prev"
          title="上一张"
          @click.stop="step(-1)"
        >
          <n-icon :component="ChevronLeft" :size="22" />
        </button>

        <button
          v-if="canNext"
          type="button"
          class="nav-btn next"
          title="下一张"
          @click.stop="step(1)"
        >
          <n-icon :component="ChevronRight" :size="22" />
        </button>
      </div>
    </section>
  </n-modal>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { NIcon, NModal } from "naive-ui";
import {
  ChevronLeft,
  ChevronRight,
  Download,
  RotateCcw,
  X,
  ZoomIn,
  ZoomOut,
} from "lucide-vue-next";
import { useImStore } from "@/store";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import electronAPI from "@/utils/electron";

defineOptions({ name: "ImImageViewerModal" });

const imStore = useImStore();

const currentIndex = ref(0);
const scale = ref(1);
const offsetX = ref(0);
const offsetY = ref(0);
const dragging = ref(false);
const saving = ref(false);

let dragStartX = 0;
let dragStartY = 0;
let originX = 0;
let originY = 0;

const visible = computed(() => imStore.previewImageState.visible);

const imageMessages = computed(() => {
  const convId = imStore.previewImageState.conversationId;
  if (!convId) return [];
  const list = imStore.messagesByConv[convId] ?? [];
  return list.filter(
    (m) => m.messageType === "image" && Boolean(m.payload?.url || m.localPreviewUrl),
  );
});

const currentMessage = computed(() => imageMessages.value[currentIndex.value] ?? null);
const currentSrc = computed(
  () => currentMessage.value?.payload?.url || currentMessage.value?.localPreviewUrl || "",
);
const currentFileName = computed(() => currentMessage.value?.payload?.fileName || "");
const counterText = computed(() =>
  imageMessages.value.length ? `${currentIndex.value + 1} / ${imageMessages.value.length}` : "0 / 0",
);
const canPrev = computed(() => currentIndex.value > 0);
const canNext = computed(() => currentIndex.value < imageMessages.value.length - 1);

const imageStyle = computed(() => ({
  transform: `translate3d(${offsetX.value}px, ${offsetY.value}px, 0) scale(${scale.value})`,
}));

function resetTransform() {
  scale.value = 1;
  offsetX.value = 0;
  offsetY.value = 0;
}

function clampScale(next: number): number {
  return Math.min(5, Math.max(0.5, Math.round(next * 100) / 100));
}

function zoomBy(delta: number) {
  const next = clampScale(scale.value + delta);
  scale.value = next;
  if (next <= 1) {
    offsetX.value = 0;
    offsetY.value = 0;
  }
}

function step(delta: number) {
  const target = currentIndex.value + delta;
  if (target < 0 || target >= imageMessages.value.length) return;
  currentIndex.value = target;
  resetTransform();
}

function handleWheel(e: WheelEvent) {
  const delta = e.deltaY < 0 ? 0.2 : -0.2;
  zoomBy(delta);
}

function handleDoubleClick() {
  if (scale.value > 1.05) {
    resetTransform();
  } else {
    scale.value = 2;
  }
}

function handlePointerDown(e: PointerEvent) {
  if (scale.value <= 1 || e.button !== 0) return;
  dragging.value = true;
  dragStartX = e.clientX;
  dragStartY = e.clientY;
  originX = offsetX.value;
  originY = offsetY.value;
  (e.currentTarget as HTMLElement)?.setPointerCapture?.(e.pointerId);
}

function handlePointerMove(e: PointerEvent) {
  if (!dragging.value) return;
  offsetX.value = originX + (e.clientX - dragStartX);
  offsetY.value = originY + (e.clientY - dragStartY);
}

function handlePointerUp() {
  dragging.value = false;
}

async function handleSaveAs() {
  const msg = currentMessage.value;
  const url = msg?.payload?.url;
  if (!url || saving.value) return;
  saving.value = true;
  try {
    const res = await electronAPI.handleImAttachmentFileAction({
      url,
      fileName: msg.payload?.fileName || `image_${msg.seq || Date.now()}.png`,
      fileId: msg.payload?.fileId,
      action: "save-as",
    });
    if (res?.ok && !res.canceled) {
      window.$message?.success("已保存图片");
    }
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    saving.value = false;
  }
}

function close() {
  imStore.closeImagePreview();
}

function handleVisibleChange(val: boolean) {
  if (!val) close();
}

function handleKeydown(e: KeyboardEvent) {
  if (!visible.value) return;
  if (e.key === "ArrowLeft") {
    e.preventDefault();
    step(-1);
  } else if (e.key === "ArrowRight") {
    e.preventDefault();
    step(1);
  } else if (e.key === "Escape") {
    e.preventDefault();
    close();
  }
}

watch(
  () => [imStore.previewImageState.visible, imStore.previewImageState.messageId] as const,
  ([isOpen, messageId]) => {
    if (isOpen) {
      const idx = imageMessages.value.findIndex(
        (m) => m.id === messageId || m.clientMessageId === messageId,
      );
      currentIndex.value = idx >= 0 ? idx : 0;
      resetTransform();
      window.addEventListener("keydown", handleKeydown);
    } else {
      window.removeEventListener("keydown", handleKeydown);
    }
  },
  { immediate: true },
);

watch(
  () => imageMessages.value.length,
  (len) => {
    if (!visible.value) return;
    if (len === 0) {
      close();
    } else if (currentIndex.value >= len) {
      currentIndex.value = len - 1;
    }
  },
);

onBeforeUnmount(() => {
  window.removeEventListener("keydown", handleKeydown);
});
</script>

<style scoped lang="scss">
.im-viewer-shell {
  width: min(1040px, calc(100vw - 40px));
  height: min(760px, calc(100vh - 48px));
  border-radius: 16px;
  overflow: hidden;
  background: rgba(14, 18, 28, 0.94);
  border: 1px solid rgba(255, 255, 255, 0.12);
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.55);
  display: flex;
  flex-direction: column;
  color: #f8fafc;
}

.viewer-header {
  height: 52px;
  padding: 0 14px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.09);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
  user-select: none;
}

.viewer-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.viewer-counter {
  font-size: 13px;
  font-weight: 700;
  color: #ffffff;
  flex-shrink: 0;
}

.viewer-orig-badge {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(40, 151, 255, 0.24);
  border: 1px solid rgba(56, 189, 248, 0.45);
  color: #7dd3fc;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}

.viewer-name {
  font-size: 12.5px;
  color: rgba(255, 255, 255, 0.7);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.viewer-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.viewer-zoom-label {
  min-width: 44px;
  text-align: center;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.8);
}

.viewer-btn {
  height: 32px;
  min-width: 32px;
  padding: 0 8px;
  border: 1px solid transparent;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.06);
  color: rgba(255, 255, 255, 0.9);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  font-size: 12.5px;
  cursor: pointer;
  transition: background-color 0.16s ease, color 0.16s ease;

  &:hover:not(:disabled) {
    background: rgba(255, 255, 255, 0.14);
    color: #ffffff;
  }

  &:disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }
}

.viewer-stage {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  user-select: none;

  &.is-zoomed {
    cursor: grab;
  }

  &.is-dragging {
    cursor: grabbing;
  }
}

.viewer-img {
  max-width: calc(100% - 48px);
  max-height: calc(100% - 36px);
  object-fit: contain;
  transition: transform 0.08s linear;
  will-change: transform;
}

.nav-btn {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  width: 40px;
  height: 40px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  border-radius: 50%;
  background: rgba(15, 23, 42, 0.65);
  backdrop-filter: blur(8px);
  color: #ffffff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.16s ease, transform 0.16s ease;

  &.prev {
    left: 16px;
  }

  &.next {
    right: 16px;
  }

  &:hover {
    background: rgba(40, 151, 255, 0.72);
    transform: translateY(-50%) scale(1.05);
  }
}
</style>
