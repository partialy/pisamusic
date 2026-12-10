<template><canvas ref="canvas" class="analysis-plot" :aria-label="label" role="img" /></template>
<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from "vue";
const props = defineProps<{ label: string; values: ArrayLike<number>; kind: "wave" | "spectrum" | "history"; events?: ArrayLike<number>; beats?: ArrayLike<number> }>();
const canvas = ref<HTMLCanvasElement>();
let observer: ResizeObserver | undefined;
function draw() {
  const el = canvas.value, ctx = el?.getContext("2d");
  if (!el || !ctx) return;
  const w = el.clientWidth, h = el.clientHeight, dpr = Math.min(2, window.devicePixelRatio || 1);
  if (!w || !h) return;
  if (el.width !== Math.round(w * dpr) || el.height !== Math.round(h * dpr)) {
    el.width = Math.round(w * dpr); el.height = Math.round(h * dpr);
  }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, w, h);
  const style = getComputedStyle(el);
  const accent = style.getPropertyValue("--text-accent").trim() || style.color;
  const border = style.getPropertyValue("--border-default").trim() || style.color;
  ctx.strokeStyle = border; ctx.lineWidth = 1;
  for (let i = 1; i < 4; i++) { ctx.beginPath(); ctx.moveTo(0, h * i / 4); ctx.lineTo(w, h * i / 4); ctx.stroke(); }
  const n = props.values.length;
  if (!n) return;
  ctx.strokeStyle = accent; ctx.fillStyle = accent; ctx.lineWidth = 1.5;
  if (props.kind === "spectrum") {
    const bars = Math.min(80, n);
    for (let i = 0; i < bars; i++) {
      const start = Math.floor(i * n / bars), end = Math.max(start + 1, Math.floor((i + 1) * n / bars));
      let peak = 0; for (let k = start; k < end; k++) peak = Math.max(peak, props.values[k]);
      const y = Math.max(0, Math.min(1, (20 * Math.log10(Math.max(1e-5, peak)) + 80) / 80));
      ctx.fillRect(i * w / bars, h * (1 - y), Math.max(1, w / bars - 2), h * y);
    }
  } else {
    ctx.beginPath();
    for (let i = 0; i < n; i++) {
      const v = props.values[i], x = i * w / Math.max(1, n - 1);
      const y = props.kind === "wave" ? h * (.5 - Math.max(-1, Math.min(1, v)) * .48) : h * (1 - Math.min(1, Math.max(0, v)));
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.stroke();
    for (let i = 0; i < n; i++) {
      const x = i * w / Math.max(1, n - 1);
      if (props.events?.[i]) ctx.fillRect(x, 0, 1, h * .28);
      if (props.beats?.[i]) ctx.fillRect(x, h * .65, 3, h * .35);
    }
  }
}
watch(() => [props.values, props.events, props.beats], draw, { flush: "post" });
onMounted(() => { if (canvas.value) { observer = new ResizeObserver(draw); observer.observe(canvas.value); } draw(); });
onBeforeUnmount(() => observer?.disconnect());
</script>
<style scoped>
.analysis-plot { display:block; width:100%; height:112px; color:var(--text-primary); }
</style>
