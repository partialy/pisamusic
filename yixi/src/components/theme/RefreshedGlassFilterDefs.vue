<template>
  <svg width="0" height="0" class="refreshed-svg-defs" aria-hidden="true">
    <defs>
      <!-- 正圆按钮：轻量 1-pass SDF 引力透镜折射 -->
      <filter
        id="yixi-refreshed-btn-lens"
        x="-12%"
        y="-12%"
        width="124%"
        height="124%"
        color-interpolation-filters="sRGB"
      >
        <feImage ref="btnLensRef" result="dBtn" preserveAspectRatio="none" />
        <feDisplacementMap
          in="SourceGraphic"
          in2="dBtn"
          scale="14"
          xChannelSelector="R"
          yChannelSelector="G"
        />
      </filter>

      <!-- 全圆弧药丸胶囊：轻量 1-pass SDF 引力透镜折射 -->
      <filter
        id="yixi-refreshed-pill-lens"
        x="-10%"
        y="-14%"
        width="120%"
        height="128%"
        color-interpolation-filters="sRGB"
      >
        <feImage ref="pillLensRef" result="dPill" preserveAspectRatio="none" />
        <feDisplacementMap
          in="SourceGraphic"
          in2="dPill"
          scale="11"
          xChannelSelector="R"
          yChannelSelector="G"
        />
      </filter>

      <!-- 底栏宽玻璃窗：保留兼容滤镜（1-pass SDF） -->
      <filter
        id="yixi-refreshed-bar-lens"
        x="-4%"
        y="-10%"
        width="108%"
        height="120%"
        color-interpolation-filters="sRGB"
      >
        <feImage ref="barLensRef" result="dBar" preserveAspectRatio="none" />
        <feDisplacementMap
          in="SourceGraphic"
          in2="dBar"
          scale="8"
          xChannelSelector="R"
          yChannelSelector="G"
        />
      </filter>

      <filter
        id="yixi-refreshed-frost-lens"
        x="-10%"
        y="-10%"
        width="120%"
        height="120%"
        color-interpolation-filters="sRGB"
      >
        <feTurbulence
          type="fractalNoise"
          baseFrequency="0.16"
          numOctaves="2"
          seed="7"
          result="iceNoise"
        />
        <feDisplacementMap
          in="SourceGraphic"
          in2="iceNoise"
          scale="5"
          xChannelSelector="R"
          yChannelSelector="G"
        />
      </filter>
    </defs>
  </svg>
</template>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import {
  getLiquidCircleLensDataUrl,
  getLiquidPillLensDataUrl,
  getLiquidWideBarLensDataUrl,
} from "@/theme/refreshed/liquidGlassLens";

const btnLensRef = ref<SVGFEImageElement | null>(null);
const pillLensRef = ref<SVGFEImageElement | null>(null);
const barLensRef = ref<SVGFEImageElement | null>(null);

function applyHref(el: SVGFEImageElement | null, url: string): void {
  if (!el || !url) return;
  el.setAttribute("href", url);
  el.setAttributeNS("http://www.w3.org/1999/xlink", "xlink:href", url);
}

onMounted(() => {
  applyHref(btnLensRef.value, getLiquidCircleLensDataUrl());
  applyHref(pillLensRef.value, getLiquidPillLensDataUrl());
  applyHref(barLensRef.value, getLiquidWideBarLensDataUrl());
});
</script>

<style scoped>
.refreshed-svg-defs {
  position: fixed;
  width: 0;
  height: 0;
  pointer-events: none;
}
</style>
