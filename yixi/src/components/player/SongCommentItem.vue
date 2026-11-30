<template>
  <article class="comment-item">
    <img v-if="comment.avatar && !imageFailed" class="avatar" :src="comment.avatar" alt="" loading="lazy" @error="imageFailed = true" />
    <span v-else class="avatar avatar-fallback" aria-hidden="true">{{ (comment.author || '匿').slice(0, 1) }}</span>
    <div class="comment-content">
      <div class="comment-meta">
        <div class="author">
          <strong>{{ comment.author || '匿名用户' }}</strong>
          <time>{{ displayTime }}</time>
        </div>
        <span class="likes" :title="comment.likes.toLocaleString() + ' 赞'">
          {{ likeLabel }} <ThumbsUp :size="14" aria-hidden="true" />
        </span>
      </div>
      <p v-if="comment.content">{{ comment.content }}</p>
      <n-image-group v-if="comment.images?.length">
        <div class="comment-images"><CommentMediaImage v-for="(image, i) in comment.images" :key="image.url + i" :image="image" /></div>
      </n-image-group>
      <button v-if="comment.audioUrl" type="button" class="voice-pill" :aria-label="voiceLabel" @click="emit('voice')">
        <LoaderCircle v-if="voiceState === 'LOADING'" :size="16" class="voice-loading" />
        <Pause v-else-if="voiceState === 'PLAYING'" :size="16" />
        <Play v-else :size="16" />
        <span>{{ durationLabel }}</span><span v-if="voiceState === 'ERROR'">播放失败，重试</span>
      </button>
      <p v-if="comment.transcript" class="voice-transcript">{{ comment.transcript }}</p>
      <slot />
    </div>
  </article>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ThumbsUp, Play, Pause, LoaderCircle } from "lucide-vue-next";
import CommentMediaImage from "./CommentMediaImage.vue";
import type { SongComment, CommentVoiceState } from "@/types/songComments";

const props = withDefaults(defineProps<{ comment: SongComment; voiceState?: CommentVoiceState }>(), { voiceState: "IDLE" });
const emit = defineEmits<{ voice: [] }>();
const durationLabel = computed(() => {
  const ms = props.comment.durationMs;
  if (!ms || !Number.isFinite(ms)) return "时长未知";
  const secs = Math.max(1, Math.floor(ms / 1000));
  return Math.floor(secs / 60).toString().padStart(2, "0") + ":" + (secs % 60).toString().padStart(2, "0");
});
const voiceLabel = computed(() => props.voiceState === "PLAYING" ? "暂停语音" : props.voiceState === "LOADING" ? "取消加载" : "播放语音");
const imageFailed = ref(false);
const likeLabel = computed(() => {
  const likes = props.comment.likes;
  return likes < 10_000 ? likes.toLocaleString() : (likes / 10_000).toFixed(1).replace(/\.0$/, "") + "w";
});
watch(() => props.comment.avatar, () => { imageFailed.value = false; });
const displayTime = computed(() => {
  if (!/^\d{12,14}$/.test(props.comment.time)) return props.comment.time;
  return new Intl.DateTimeFormat("zh-CN", { dateStyle: "medium" }).format(Number(props.comment.time));
});
</script>

<style scoped>
.comment-item { display: flex; gap: 10px; padding: 12px 0; }
.avatar { width: 34px; height: 34px; flex: none; border-radius: 50%; object-fit: cover; }
.avatar-fallback { display: grid; place-items: center; background: var(--comment-subtle); }
.comment-content { flex: 1; min-width: 0; }
.comment-meta { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
.author { min-width: 0; display: grid; gap: 2px; }
.author strong { font-size: 13px; overflow-wrap: anywhere; }
time, .likes { color: var(--comment-muted); font-size: 12px; }
.likes { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
.comment-content p { margin: 5px 0 0; font-size: 13px; line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere; }
.comment-images { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 8px; }
.voice-pill { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--comment-divider); border-radius: 99px; padding: 7px 12px; margin-top: 6px; background: var(--comment-subtle); color: inherit; cursor: pointer; font: inherit; font-size: 12px; }
.voice-transcript { color: var(--comment-muted); font-size: 12px !important; }
.voice-loading { animation: voice-spin 0.9s linear infinite; }
@keyframes voice-spin { to { transform: rotate(360deg); } }
</style>
