<template>
  <div v-if="cleanedImages.length > 0" class="gallery-strip-wrap">
    <button
      v-if="canScrollLeft"
      type="button"
      class="gallery-arrow is-left"
      aria-label="向左滚动"
      @click="scrollBy(-240)"
    >
      <n-icon :component="ChevronLeft" :size="16" />
    </button>

    <n-image-group>
      <div
        ref="trackRef"
        class="gallery-track"
        @wheel="handleWheel"
        @scroll="updateArrows"
      >
        <div
          v-for="(src, idx) in cleanedImages"
          :key="`${src}-${idx}`"
          class="gallery-card"
          :style="cardStyle"
        >
          <n-image
            :src="src"
            :alt="`${altPrefix} ${idx + 1}`"
            object-fit="cover"
            class="gallery-image"
            :img-props="{ loading: 'lazy' }"
          />
          <span class="gallery-zoom-badge" aria-hidden="true">
            <n-icon :component="Maximize2" :size="12" />
          </span>
        </div>
      </div>
    </n-image-group>

    <button
      v-if="canScrollRight"
      type="button"
      class="gallery-arrow is-right"
      aria-label="向右滚动"
      @click="scrollBy(240)"
    >
      <n-icon :component="ChevronRight" :size="16" />
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { NIcon, NImage, NImageGroup } from "naive-ui";
import { ChevronLeft, ChevronRight, Maximize2 } from "lucide-vue-next";

defineOptions({ name: "AppImageGalleryStrip" });

const props = withDefaults(
  defineProps<{
    images: string[];
    itemWidth?: number;
    aspectRatio?: string;
    altPrefix?: string;
  }>(),
  {
    itemWidth: 216,
    aspectRatio: "16 / 10",
    altPrefix: "预览图",
  },
);

const trackRef = ref<HTMLElement | null>(null);
const canScrollLeft = ref(false);
const canScrollRight = ref(false);

const cleanedImages = computed(() => {
  const seen = new Set<string>();
  const list: string[] = [];
  for (const raw of props.images ?? []) {
    const url = String(raw ?? "").trim();
    if (!url || seen.has(url)) continue;
    seen.add(url);
    list.push(url);
  }
  return list;
});

const cardStyle = computed(() => ({
  flex: `0 0 ${props.itemWidth}px`,
  aspectRatio: props.aspectRatio,
}));

function updateArrows() {
  const el = trackRef.value;
  if (!el) {
    canScrollLeft.value = false;
    canScrollRight.value = false;
    return;
  }
  canScrollLeft.value = el.scrollLeft > 6;
  canScrollRight.value = el.scrollLeft + el.clientWidth < el.scrollWidth - 6;
}

function scrollBy(delta: number) {
  trackRef.value?.scrollBy({ left: delta, behavior: "smooth" });
}

function handleWheel(event: WheelEvent) {
  const el = trackRef.value;
  if (!el) return;
  if (Math.abs(event.deltaY) > Math.abs(event.deltaX)) {
    event.preventDefault();
    el.scrollLeft += event.deltaY;
  }
}

watch(cleanedImages, () => {
  void nextTick(updateArrows);
});

onMounted(() => {
  void nextTick(updateArrows);
});
</script>

<style scoped lang="scss">
.gallery-strip-wrap {
  position: relative;
}

.gallery-track {
  display: flex;
  gap: 12px;
  overflow-x: auto;
  scroll-snap-type: x mandatory;
  scroll-behavior: smooth;
  padding: 2px 2px 6px;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }
}

.gallery-card {
  position: relative;
  border-radius: 14px;
  overflow: hidden;
  scroll-snap-align: start;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  cursor: zoom-in;
  transition: transform 0.16s ease, box-shadow 0.16s ease;

  &:hover {
    transform: translateY(-2px);
    box-shadow: var(--shadow-card);
  }
}

.gallery-image {
  display: block;
  width: 100%;
  height: 100%;

  :deep(img) {
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
  }
}

.gallery-zoom-badge {
  position: absolute;
  top: 8px;
  right: 8px;
  width: 24px;
  height: 24px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.48);
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  pointer-events: none;
}

.gallery-arrow {
  position: absolute;
  top: 50%;
  transform: translateY(-54%);
  z-index: 3;
  width: 32px;
  height: 32px;
  border-radius: 999px;
  border: 1px solid var(--border-modal);
  background: var(--surface-modal);
  color: var(--text-primary);
  box-shadow: var(--shadow-card);
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition: opacity 0.18s ease, background 0.15s ease;

  &.is-left {
    left: -10px;
  }

  &.is-right {
    right: -10px;
  }

  &:hover {
    background: var(--surface-hover);
  }
}

.gallery-strip-wrap:hover .gallery-arrow {
  opacity: 1;
}
</style>
