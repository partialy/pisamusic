<template>
  <div ref="target" class="comment-media-image" :class="{ single }">
    <n-image v-if="src" :src="src" :width="single ? 152 : 82" :height="single ? 114 : 82" object-fit="cover" />
    <span v-else class="comment-media-placeholder">{{ failed ? "加载失败" : "图片" }}</span>
  </div>
</template>
<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import { fetchCommentMedia } from "@/utils/commentMedia";
import type { CommentImage } from "@/types/songComments";
const props = withDefaults(defineProps<{ image: CommentImage; single?: boolean }>(), { single: false });
const target = ref<HTMLDivElement>();
const src = ref("");
const failed = ref(false);
let observer: IntersectionObserver | null = null;
let controller: AbortController | null = null;
let generation = 0;
function clear() {
  generation++;
  observer?.disconnect(); observer = null;
  controller?.abort(); controller = null;
  if (src.value) URL.revokeObjectURL(src.value);
  src.value = ""; failed.value = false;
}
async function load() {
  const g = generation;
  observer?.disconnect(); observer = null;
  const aborter = new AbortController();
  controller = aborter;
  const timer = setTimeout(() => aborter.abort(), 15_000);
  try {
    const raw = await fetchCommentMedia(props.image.url, "image", aborter.signal);
    if (generation !== g) return;
    const bitmap = await createImageBitmap(raw);
    let blob = raw;
    try {
      const maxDimension = Math.max(bitmap.width, bitmap.height);
      if (maxDimension > 2048) {
        const ratio = Math.min(1, 2048 / maxDimension);
        const canvas = document.createElement("canvas");
        canvas.width = Math.max(1, Math.round(bitmap.width * ratio));
        canvas.height = Math.max(1, Math.round(bitmap.height * ratio));
        const ctx = canvas.getContext("2d");
        if (!ctx) throw new Error("Image decode failed");
        ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
        blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(b => b ? resolve(b) : reject(new Error("Image decode failed")), "image/webp", 0.9));
      }
    } finally { bitmap.close(); }
    if (generation === g) src.value = URL.createObjectURL(blob);
  } catch { if (generation === g) failed.value = true; }
  finally { clearTimeout(timer); if (controller === aborter) controller = null; }
}
function observe() {
  clear();
  if (!target.value) return;
  observer = new IntersectionObserver(entries => { if (entries.some(entry => entry.isIntersecting)) void load(); }, { rootMargin: "160px" });
  observer.observe(target.value);
}
onMounted(observe);
watch(() => props.image.url, observe);
onBeforeUnmount(clear);
</script>
<style scoped>
.comment-media-image { width: 82px; height: 82px; overflow: hidden; border-radius: 10px; border: 1px solid var(--comment-divider); background: var(--comment-subtle); flex: none; }
.comment-media-image.single { width: 152px; height: 114px; }
.comment-media-placeholder { display: grid; height: 100%; place-items: center; color: var(--comment-muted); font-size: 12px; }
</style>
