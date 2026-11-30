<template>
  <div ref="target" class="comment-media-image">
    <n-image v-if="src" :src="src" width="84" height="84" object-fit="cover" />
    <span v-else class="comment-media-placeholder">{{ failed ? "加载失败" : "图片" }}</span>
  </div>
</template>
<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import { fetchCommentMedia } from "@/utils/commentMedia";
import type { CommentImage } from "@/types/songComments";
const props = defineProps<{ image: CommentImage }>();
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
    // Decode once, limit actual display dimensions, and keep the preview on a local object URL.
    const declaredWidth = props.image.width ?? 0, declaredHeight = props.image.height ?? 0;
    const declaredMax = Math.max(declaredWidth, declaredHeight);
    const resize = declaredWidth > 0 && declaredHeight > 0 && declaredMax > 2048
      ? { resizeWidth: Math.max(1, Math.round(declaredWidth * 2048 / declaredMax)), resizeHeight: Math.max(1, Math.round(declaredHeight * 2048 / declaredMax)) }
      : undefined;
    const bitmap = await createImageBitmap(raw, resize);
    let blob = raw;
    try {
      const maxDimension = Math.max(bitmap.width, bitmap.height);
      if (resize || maxDimension > 2048) {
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
.comment-media-image { width: 84px; height: 84px; overflow: hidden; border-radius: 8px; background: var(--comment-subtle); flex: none; }
.comment-media-placeholder { display: grid; height: 100%; place-items: center; color: var(--comment-muted); font-size: 12px; }
</style>
