<template>
  <svg width="0" height="0" class="refreshed-svg-defs" aria-hidden="true">
    <defs>
      <filter
        id="yixi-refreshed-btn-lens"
        x="-15%"
        y="-15%"
        width="130%"
        height="130%"
        color-interpolation-filters="sRGB"
      >
        <feImage ref="btnLensRef" result="d1" preserveAspectRatio="none" />
        <feDisplacementMap
          in="SourceGraphic"
          in2="d1"
          scale="13"
          xChannelSelector="R"
          yChannelSelector="G"
        />
      </filter>
      <filter
        id="yixi-refreshed-bar-lens"
        x="-5%"
        y="-10%"
        width="110%"
        height="120%"
        color-interpolation-filters="sRGB"
      >
        <feImage ref="barLensRef" result="d2" preserveAspectRatio="none" />
        <feDisplacementMap
          in="SourceGraphic"
          in2="d2"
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
import { getLiquidBarLensDataUrl, getLiquidButtonLensDataUrl } from "@/theme/refreshed/sprites";

const btnLensRef = ref<SVGFEImageElement | null>(null);
const barLensRef = ref<SVGFEImageElement | null>(null);

function applyHref(el: SVGFEImageElement | null, url: string): void {
  if (!el || !url) return;
  el.setAttribute("href", url);
  el.setAttributeNS("http://www.w3.org/1999/xlink", "xlink:href", url);
}

onMounted(() => {
  applyHref(btnLensRef.value, getLiquidButtonLensDataUrl());
  applyHref(barLensRef.value, getLiquidBarLensDataUrl());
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
