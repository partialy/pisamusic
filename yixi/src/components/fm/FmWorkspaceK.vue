<template>
  <section class="fm-workspace-k">
    <div class="sec-row">
      <h3><i class="sec-pip" />精选频道</h3>
      <div v-if="featuredCanScrollLeft || featuredCanScrollRight" class="strip-nav">
        <button
          type="button"
          class="strip-nav-btn"
          :disabled="!featuredCanScrollLeft"
          aria-label="向左翻页"
          @click="scrollFeatured(-1)"
        >
          <ChevronLeft :size="15" />
        </button>
        <button
          type="button"
          class="strip-nav-btn"
          :disabled="!featuredCanScrollRight"
          aria-label="向右翻页"
          @click="scrollFeatured(1)"
        >
          <ChevronRight :size="15" />
        </button>
      </div>
    </div>

    <div
      v-if="featuredStations.length"
      ref="featuredStripRef"
      class="kg-gallery-strip"
      :class="{ 'is-single-row': featuredStations.length <= 7 }"
      @scroll="updateFeaturedScrollState"
      @wheel="handleHorizontalWheel"
    >
      <button
        v-for="(station, idx) in featuredStations"
        :key="station.fmId"
        type="button"
        class="kg-poster-card"
        :class="{ active: fmStore.kActiveStation?.fmId === station.fmId }"
        @click="fmStore.startKgStation(station)"
      >
        <span class="kg-poster-cover-wrap">
          <img
            v-if="station.coverUrl && !failedPosterUrls.has(station.coverUrl)"
            :src="station.coverUrl"
            :alt="station.name"
            class="kg-poster-img"
            loading="lazy"
            @error="markPosterFailed(station.coverUrl)"
          />
          <span v-else class="kg-poster-fallback" :style="fallbackBgStyle(idx)">
            <Radio :size="26" />
          </span>
          <span class="poster-play" aria-hidden="true">
            <Play :size="11" fill="currentColor" />
          </span>
        </span>
        <span class="poster-name">{{ station.name }}</span>
      </button>
    </div>
    <div v-else class="empty-tip">
      {{ fmStore.loadingSource ? "正在加载精选频道…" : "暂无精选频道" }}
    </div>

    <div class="sec-row mt">
      <h3><i class="sec-pip" />分类电台</h3>
    </div>
    <div
      v-if="fmStore.kCatalog.categories.length"
      ref="categoryTabsRef"
      class="kg-cat-tabs"
      role="tablist"
      aria-label="电台分类"
      @wheel="handleHorizontalWheel"
    >
      <button
        v-for="cat in fmStore.kCatalog.categories"
        :key="cat.className"
        type="button"
        role="tab"
        :aria-selected="activeCategoryName === cat.className"
        class="kg-cat-tab"
        :class="{ active: activeCategoryName === cat.className }"
        @click="selectCategory(cat.className, $event)"
      >
        {{ cat.className }}
      </button>
    </div>

    <div v-if="activeCategoryStations.length" class="kg-dir-grid">
      <button
        v-for="(station, idx) in activeCategoryStations"
        :key="`${station.className}-${station.fmId}`"
        type="button"
        class="kg-dir-item"
        :class="{ active: fmStore.kActiveStation?.fmId === station.fmId }"
        @click="fmStore.startKgStation(station)"
      >
        <span class="kg-dir-cover-wrap">
          <img
            v-if="station.coverUrl && !failedDirUrls.has(station.coverUrl)"
            :src="station.coverUrl"
            :alt="station.name"
            class="kg-dir-cover"
            loading="lazy"
            @error="markDirFailed(station.coverUrl)"
          />
          <span v-else class="kg-dir-art" :style="fallbackBgStyle(idx)">FM</span>
        </span>
        <span class="kg-dir-meta">
          <span class="kg-dir-title">{{ station.name }}</span>
          <span class="kg-dir-sub">{{ station.previewSongName || station.className }}</span>
        </span>
      </button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from "vue";
import { ChevronLeft, ChevronRight, Play, Radio } from "lucide-vue-next";
import { useFmStore } from "@/store/fm";

const fmStore = useFmStore();

const BLUE_GRADIENTS: [string, string][] = [
  ["#7ec4ff", "#2b8cff"],
  ["#93cfff", "#3b95ff"],
  ["#a6d8ff", "#4aa1ff"],
  ["#b8e0ff", "#56a8ff"],
  ["#88cbff", "#2684f5"],
];

const featuredStripRef = ref<HTMLElement | null>(null);
const categoryTabsRef = ref<HTMLElement | null>(null);
const featuredCanScrollLeft = ref(false);
const featuredCanScrollRight = ref(false);
const failedPosterUrls = reactive(new Set<string>());
const failedDirUrls = reactive(new Set<string>());

const featuredStations = computed(() => fmStore.kCatalog.recommended);

const activeCategoryName = computed(
  () => fmStore.kSelectedCategory || fmStore.kCatalog.categories[0]?.className || "",
);

const activeCategoryStations = computed(() => {
  const cat = fmStore.kCatalog.categories.find(
    (item) => item.className === activeCategoryName.value,
  );
  return cat?.stations ?? [];
});

let resizeObserver: ResizeObserver | null = null;

function fallbackBgStyle(idx: number): Record<string, string> {
  const [c1, c2] = BLUE_GRADIENTS[idx % BLUE_GRADIENTS.length];
  return {
    background: `linear-gradient(135deg, ${c1}, ${c2})`,
  };
}

function markPosterFailed(url: string): void {
  if (url) failedPosterUrls.add(url);
}

function markDirFailed(url: string): void {
  if (url) failedDirUrls.add(url);
}

function updateFeaturedScrollState(): void {
  const el = featuredStripRef.value;
  if (!el) {
    featuredCanScrollLeft.value = false;
    featuredCanScrollRight.value = false;
    return;
  }
  const maxScroll = el.scrollWidth - el.clientWidth;
  featuredCanScrollLeft.value = el.scrollLeft > 2;
  featuredCanScrollRight.value = maxScroll > 2 && el.scrollLeft < maxScroll - 2;
}

function scrollFeatured(direction: -1 | 1): void {
  const el = featuredStripRef.value;
  if (!el) return;
  const step = Math.max(264, Math.floor(el.clientWidth * 0.72));
  el.scrollBy({ left: direction * step, behavior: "smooth" });
}

function handleHorizontalWheel(event: WheelEvent): void {
  const el = event.currentTarget as HTMLElement | null;
  if (!el || Math.abs(event.deltaY) <= Math.abs(event.deltaX)) return;
  const maxScroll = el.scrollWidth - el.clientWidth;
  if (maxScroll <= 1) return;
  const atStart = el.scrollLeft <= 0 && event.deltaY < 0;
  const atEnd = el.scrollLeft >= maxScroll - 1 && event.deltaY > 0;
  if (atStart || atEnd) return;
  event.preventDefault();
  el.scrollLeft += event.deltaY;
}

function selectCategory(name: string, event: MouseEvent): void {
  fmStore.kSelectedCategory = name;
  const target = event.currentTarget as HTMLElement | null;
  if (target) {
    target.scrollIntoView({ inline: "center", block: "nearest", behavior: "smooth" });
  }
}

watch(
  () => featuredStations.value.length,
  async () => {
    await nextTick();
    updateFeaturedScrollState();
  },
);

onMounted(() => {
  updateFeaturedScrollState();
  if (typeof ResizeObserver !== "undefined" && featuredStripRef.value) {
    resizeObserver = new ResizeObserver(() => updateFeaturedScrollState());
    resizeObserver.observe(featuredStripRef.value);
  }
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  resizeObserver = null;
});
</script>

<style scoped lang="scss">
.sec-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;

  &.mt {
    margin-top: 20px;
    margin-bottom: 6px;
  }

  h3 {
    margin: 0;
    font-size: 16px;
    font-weight: 800;
    color: var(--text-primary);
    display: inline-flex;
    align-items: center;
    gap: 7px;
  }
}

.sec-pip {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--fm-primary, var(--text-accent));
  display: inline-block;
}

.strip-nav {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.strip-nav-btn {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: color 0.15s ease, border-color 0.15s ease, opacity 0.15s ease;

  &:hover:not(:disabled) {
    color: var(--text-primary);
    border-color: var(--fm-border, var(--border-strong));
  }

  &:disabled {
    opacity: 0.4;
    cursor: default;
  }
}

.kg-gallery-strip {
  display: grid;
  grid-auto-flow: column;
  grid-template-rows: repeat(2, auto);
  grid-auto-columns: 132px;
  gap: 12px;
  overflow-x: auto;
  overflow-y: hidden;
  padding: 2px 2px 4px;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }

  &.is-single-row {
    grid-template-rows: auto;
  }
}

.kg-poster-card {
  width: 100%;
  min-width: 0;
  padding: 0;
  border: none;
  background: transparent;
  text-align: left;
  color: var(--text-primary);
  cursor: pointer;
  display: flex;
  flex-direction: column;

  &:hover .kg-poster-img,
  &:hover .kg-poster-fallback {
    transform: scale(1.03);
  }

  &.active {
    .kg-poster-cover-wrap {
      box-shadow: 0 0 0 2px var(--fm-primary);
    }

    .poster-name {
      color: var(--fm-primary);
    }
  }

  &:focus-visible {
    outline: 2px solid var(--fm-primary);
    outline-offset: 2px;
    border-radius: 12px;
  }
}

.kg-poster-cover-wrap {
  position: relative;
  width: 100%;
  aspect-ratio: 1 / 1;
  border-radius: 12px;
  overflow: hidden;
  background: var(--surface-input);
  transition: box-shadow 0.16s ease;
}

.kg-poster-img,
.kg-poster-fallback {
  width: 100%;
  height: 100%;
  display: block;
  transition: transform 0.22s ease;
}

.kg-poster-img {
  object-fit: cover;
}

.kg-poster-fallback {
  display: grid;
  place-items: center;
  color: rgba(255, 255, 255, 0.92);
}

.poster-play {
  position: absolute;
  right: 6px;
  bottom: 6px;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: rgba(15, 23, 42, 0.38);
  backdrop-filter: blur(4px);
  color: #ffffff;
  display: grid;
  place-items: center;
}

.poster-name {
  margin-top: 6px;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.35;
  min-height: 36px;
  color: var(--text-primary);
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  word-break: break-word;
  transition: color 0.15s ease;
}

.kg-cat-tabs {
  display: flex;
  flex-wrap: nowrap;
  align-items: center;
  gap: 6px;
  overflow-x: auto;
  overflow-y: hidden;
  border-bottom: 1px solid var(--border-subtle);
  margin-bottom: 10px;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }
}

.kg-cat-tab {
  position: relative;
  flex-shrink: 0;
  height: 38px;
  padding: 0 10px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  font-size: 13.5px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: color 0.15s ease;

  &:hover {
    color: var(--text-primary);
  }

  &.active {
    color: var(--text-primary);
    font-weight: 700;

    &::after {
      content: "";
      position: absolute;
      left: 50%;
      bottom: 2px;
      width: 18px;
      height: 3px;
      transform: translateX(-50%);
      border-radius: 3px;
      background: var(--fm-primary);
    }
  }
}

.kg-dir-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  column-gap: 12px;
  row-gap: 4px;
}

@media (max-width: 900px) {
  .kg-dir-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 620px) {
  .kg-dir-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.kg-dir-item {
  width: 100%;
  min-width: 0;
  height: 64px;
  padding: 6px 8px;
  border: none;
  border-radius: 10px;
  background: transparent;
  text-align: left;
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--text-primary);
  cursor: pointer;
  transition: background-color 0.15s ease;

  &:hover {
    background: var(--surface-row-hover);
  }

  &.active {
    .kg-dir-cover-wrap {
      box-shadow: 0 0 0 1.5px var(--fm-primary);
    }

    .kg-dir-title {
      color: var(--fm-primary);
    }
  }
}

.kg-dir-cover-wrap {
  width: 46px;
  height: 46px;
  border-radius: 10px;
  overflow: hidden;
  flex-shrink: 0;
  transition: box-shadow 0.15s ease;
}

.kg-dir-cover,
.kg-dir-art {
  width: 100%;
  height: 100%;
  display: block;
}

.kg-dir-cover {
  object-fit: cover;
}

.kg-dir-art {
  display: grid;
  place-items: center;
  color: #ffffff;
  font-size: 12px;
  font-weight: 800;
}

.kg-dir-meta {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
}

.kg-dir-title {
  font-size: 13.5px;
  font-weight: 700;
  line-height: 1.25;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  transition: color 0.15s ease;
}

.kg-dir-sub {
  margin-top: 4px;
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.empty-tip {
  padding: 20px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
}
</style>
