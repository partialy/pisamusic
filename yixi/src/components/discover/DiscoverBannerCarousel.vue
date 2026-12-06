<template>
  <div
    v-if="slides.length > 0"
    class="banner-carousel"
    @mouseenter="paused = true"
    @mouseleave="paused = false">
    <div class="banner-viewport">
      <div
        class="banner-track"
        :style="{ transform: `translate3d(-${activeIndex * 100}%, 0, 0)` }">
        <div
          v-for="slide in slides"
          :key="slide.id"
          class="banner-slide"
          :class="[
            slideHasImage(slide) ? 'has-bg-image' : `tone-${slide.bgGradient || 'sky'}`,
            { clickable: Boolean(slide.action) },
          ]"
          @click="handleBannerClick(slide)">
          <img
            v-if="slideHasImage(slide) && slide.bgImageUrl"
            class="banner-bg-image"
            :src="slide.bgImageUrl"
            alt="" />
          <div v-if="slideHasImage(slide)" class="banner-scrim" />

          <div class="banner-content">
            <div class="banner-text">
              <span
                v-if="slide.capsule"
                class="banner-capsule"
                :class="slideHasImage(slide) ? 'on-image' : `tone-${slide.bgGradient || 'sky'}`">
                {{ slide.capsule }}
              </span>
              <div class="banner-title">{{ slide.title }}</div>
              <div v-if="slide.subtitle" class="banner-subtitle">{{ slide.subtitle }}</div>
            </div>

            <img
              v-if="slide.thumbUrl"
              class="banner-thumb"
              :src="slide.thumbUrl"
              alt="" />
          </div>
        </div>
      </div>

      <button
        v-if="slides.length > 1"
        type="button"
        class="banner-nav prev"
        aria-label="上一张"
        @click.stop="step(-1)">
        <ChevronLeft :size="16" />
      </button>
      <button
        v-if="slides.length > 1"
        type="button"
        class="banner-nav next"
        aria-label="下一张"
        @click.stop="step(1)">
        <ChevronRight :size="16" />
      </button>
    </div>

    <div v-if="slides.length > 1" class="banner-dots">
      <button
        v-for="(slide, idx) in slides"
        :key="slide.id"
        type="button"
        class="banner-dot"
        :class="{ active: idx === activeIndex }"
        :aria-label="`切换到第 ${idx + 1} 张`"
        @click="goToSlide(idx)" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { ChevronLeft, ChevronRight } from "lucide-vue-next";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { parseBinding, selectAction } from "@/action/protocol";
import type { DiscoverBannerConfig, DiscoverBannerItem } from "@/types/discoverNative";

const props = defineProps<{
  banner: DiscoverBannerConfig;
}>();

const router = useRouter();
const activeIndex = ref(0);
const paused = ref(false);
let timer: ReturnType<typeof setInterval> | null = null;

const slides = computed(() => props.banner.items ?? []);

function slideHasImage(slide: DiscoverBannerItem | undefined): boolean {
  return slide?.bgType === "image" && Boolean(slide?.bgImageUrl);
}

function step(delta: number) {
  if (slides.value.length <= 1) return;
  activeIndex.value = (activeIndex.value + delta + slides.value.length) % slides.value.length;
  restartTimer();
}

function goToSlide(idx: number) {
  if (idx < 0 || idx >= slides.value.length) return;
  activeIndex.value = idx;
  restartTimer();
}

function restartTimer() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  if (!props.banner.autoPlay || slides.value.length <= 1) return;
  const interval = Math.min(15_000, Math.max(2_000, props.banner.intervalMs || 4500));
  timer = setInterval(() => {
    if (!paused.value && slides.value.length > 1) {
      activeIndex.value = (activeIndex.value + 1) % slides.value.length;
    }
  }, interval);
}

async function handleBannerClick(slide: DiscoverBannerItem | undefined) {
  if (!slide?.action) return;
  try {
    const uri = selectAction(parseBinding(slide.action), "desktop");
    const res = await executeDesktopAction(uri, router);
    if (!res.success && res.message) {
      window.$message?.warning?.(res.message);
    }
  } catch (err) {
    window.$message?.warning?.(err instanceof Error ? err.message : "暂无法执行该操作");
  }
}

watch(
  () => [props.banner.autoPlay, props.banner.intervalMs, slides.value.length],
  () => {
    if (activeIndex.value >= slides.value.length) {
      activeIndex.value = 0;
    }
    restartTimer();
  },
);

onMounted(restartTimer);
onBeforeUnmount(() => {
  if (timer) clearInterval(timer);
});
</script>

<style scoped>
.banner-carousel {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.banner-viewport {
  position: relative;
  min-height: 152px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  overflow: hidden;
  transition: border-color 0.2s ease, background-color 0.2s ease;
}

.banner-viewport:hover {
  border-color: var(--border-strong);
}

.banner-track {
  display: flex;
  width: 100%;
  transition: transform 0.42s cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.banner-slide {
  position: relative;
  flex: 0 0 100%;
  width: 100%;
  min-height: 152px;
  overflow: hidden;
}

.banner-slide.clickable {
  cursor: pointer;
}

.banner-slide.tone-sky {
  background: linear-gradient(135deg, rgba(14, 165, 233, 0.14) 0%, rgba(14, 165, 233, 0.03) 60%, transparent 100%);
}

.banner-slide.tone-violet {
  background: linear-gradient(135deg, rgba(139, 92, 246, 0.14) 0%, rgba(139, 92, 246, 0.03) 60%, transparent 100%);
}

.banner-slide.tone-emerald {
  background: linear-gradient(135deg, rgba(16, 185, 129, 0.14) 0%, rgba(16, 185, 129, 0.03) 60%, transparent 100%);
}

.banner-slide.tone-amber {
  background: linear-gradient(135deg, rgba(245, 158, 11, 0.14) 0%, rgba(245, 158, 11, 0.03) 60%, transparent 100%);
}

.banner-slide.tone-rose {
  background: linear-gradient(135deg, rgba(244, 63, 94, 0.14) 0%, rgba(244, 63, 94, 0.03) 60%, transparent 100%);
}

.banner-bg-image {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.banner-scrim {
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, rgba(15, 23, 42, 0.78) 0%, rgba(15, 23, 42, 0.42) 60%, rgba(15, 23, 42, 0.16) 100%);
}

.banner-content {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  min-height: 152px;
  padding: 20px 44px;
}

.banner-text {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
}

.banner-capsule {
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  font-weight: 700;
}

.banner-capsule.on-image {
  background: rgba(255, 255, 255, 0.22);
  color: #ffffff;
}

.banner-capsule.tone-sky {
  background: rgba(14, 165, 233, 0.14);
  color: #0ea5e9;
}

.banner-capsule.tone-violet {
  background: rgba(139, 92, 246, 0.14);
  color: #8b5cf6;
}

.banner-capsule.tone-emerald {
  background: rgba(16, 185, 129, 0.14);
  color: #10b981;
}

.banner-capsule.tone-amber {
  background: rgba(245, 158, 11, 0.14);
  color: #f59e0b;
}

.banner-capsule.tone-rose {
  background: rgba(244, 63, 94, 0.14);
  color: #f43f5e;
}

.banner-title {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.3;
}

.banner-subtitle {
  font-size: 13px;
  color: var(--text-secondary);
  line-height: 1.5;
  max-width: 680px;
}

.has-bg-image .banner-title {
  color: #ffffff;
}

.has-bg-image .banner-subtitle {
  color: rgba(255, 255, 255, 0.88);
}

.banner-thumb {
  width: 96px;
  height: 96px;
  flex-shrink: 0;
  border-radius: var(--radius-control);
  object-fit: cover;
  border: 1px solid var(--border-subtle);
}

.banner-nav {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  z-index: 2;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 50%;
  background: var(--surface-control-hover);
  color: var(--text-primary);
  cursor: pointer;
  opacity: 0;
  transition: opacity 0.2s ease, background-color 0.2s ease;
}

.banner-viewport:hover .banner-nav {
  opacity: 1;
}

.banner-nav.prev {
  left: 10px;
}

.banner-nav.next {
  right: 10px;
}

.banner-dots {
  display: flex;
  justify-content: center;
  gap: 6px;
}

.banner-dot {
  width: 6px;
  height: 5px;
  padding: 0;
  border: none;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  cursor: pointer;
  transition: width 0.2s ease, background-color 0.2s ease;
}

.banner-dot.active {
  width: 18px;
  background: var(--text-accent);
}
</style>
