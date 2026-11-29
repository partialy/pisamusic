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
      <p>{{ comment.content }}</p>
      <slot />
    </div>
  </article>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ThumbsUp } from "lucide-vue-next";
import type { SongComment } from "@/types/songComments";

const props = defineProps<{ comment: SongComment }>();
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
</style>
