<template>
  <article class="comment-item" :class="{ 'is-reply': isReply }">
    <img v-if="comment.avatar && !imageFailed" class="avatar" :src="comment.avatar" alt="" loading="lazy" @error="imageFailed = true" />
    <span v-else class="avatar avatar-fallback" aria-hidden="true">{{ (comment.author || '匿').slice(0, 1) }}</span>
    <div class="comment-content">
      <div class="comment-meta">
        <div class="author">
          <div class="author-line">
            <strong>{{ comment.author || '匿名用户' }}</strong>
            <span v-if="isOp" class="op-badge">楼主</span>
          </div>
          <time v-if="!isReply && displayTime">{{ displayTime }}</time>
        </div>
        <span class="likes" :title="comment.likes.toLocaleString() + ' 赞'">
          {{ likeLabel }} <ThumbsUp :size="isReply ? 13 : 14" aria-hidden="true" />
        </span>
      </div>
      <p v-if="hasBody" class="comment-body">
        <template v-if="parsed.replyTo">
          <span class="reply-kw">回复</span>&#32;<span class="reply-target">{{ parsed.replyTo }}</span><span class="reply-colon">：</span>
        </template>
        <template v-for="(seg, idx) in bodySegments" :key="idx">
          <span v-if="seg.type === 'badge'" class="comment-sticker-badge">{{ seg.value }}</span>
          <template v-else>{{ seg.value }}</template>
        </template>
      </p>
      <n-image-group v-if="comment.images?.length">
        <div class="comment-images">
          <CommentMediaImage
            v-for="(image, i) in comment.images"
            :key="image.url + i"
            :image="image"
            :single="comment.images.length === 1"
          />
        </div>
      </n-image-group>
      <div v-if="comment.audioUrl" class="voice-wrap">
        <button
          type="button"
          class="voice-pill"
          :class="{ playing: voiceState === 'PLAYING' }"
          :aria-label="voiceLabel"
          @click="emit('voice')"
        >
          <span class="voice-play-circle">
            <LoaderCircle v-if="voiceState === 'LOADING'" :size="12" class="voice-loading" />
            <Pause v-else-if="voiceState === 'PLAYING'" :size="11" />
            <Play v-else :size="11" />
          </span>
          <span class="voice-bars" aria-hidden="true">
            <span class="voice-bar" />
            <span class="voice-bar" />
            <span class="voice-bar" />
            <span class="voice-bar" />
            <span class="voice-bar" />
          </span>
          <span class="voice-time">{{ voiceTimeText }}</span>
        </button>
        <div v-if="comment.transcript" class="voice-transcript">
          <span class="voice-transcript-tag">转写</span>{{ comment.transcript }}
        </div>
      </div>
      <time v-if="isReply && displayTime" class="reply-time">{{ displayTime }}</time>
      <div v-if="interactive" class="comment-write-actions">
        <button type="button" :disabled="busy" @click="emit('reply')">回复</button>
        <button
          v-if="comment.ownedByMe === true"
          type="button"
          :disabled="busy"
          class="comment-delete"
          @click="deleteConfirmVisible = true"
        >
          删除
        </button>
      </div>
      <slot />
    </div>
    <AppConfirmDialog
      v-if="interactive && comment.ownedByMe === true"
      v-model:show="deleteConfirmVisible"
      title="删除评论"
      content="确定删除这条本人评论？"
      confirm-text="确认"
      confirm-type="error"
      @confirm="emit('delete')"
    />
  </article>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ThumbsUp, Play, Pause, LoaderCircle } from "lucide-vue-next";
import CommentMediaImage from "./CommentMediaImage.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import type { SongComment, CommentVoiceState } from "@/types/songComments";
import {
  formatCommentLikes,
  formatCommentTime,
  formatVoiceDuration,
  parseReplyContent,
  isByThreadOwner,
  isReplyToThreadOwner,
  tokenizeCommentText,
} from "@/utils/commentFormatter";

const props = withDefaults(
  defineProps<{
    comment: SongComment;
    voiceState?: CommentVoiceState;
    voiceElapsedSec?: number;
    parentComment?: Pick<SongComment, "id" | "authorId">;
    replyToName?: string;
    isReply?: boolean;
    interactive?: boolean;

    busy?: boolean;
  }>(),
  {
    voiceState: "IDLE",
    voiceElapsedSec: 0,
    isReply: false,
  },
);
const emit = defineEmits<{ voice: []; reply: []; delete: [] }>();

const imageFailed = ref(false);
const deleteConfirmVisible = ref(false);
watch(() => props.comment.avatar, () => { imageFailed.value = false; });

const isOp = computed(() => props.isReply && isByThreadOwner(props.comment, props.parentComment));

const parsed = computed(() => {
  if (!props.isReply) {
    return { replyTo: null, body: props.comment.content };
  }
  return parseReplyContent(
    props.comment.content,
    isReplyToThreadOwner(props.comment, props.parentComment),
    props.replyToName,
    Boolean(props.comment.replyToAuthorId || props.comment.replyToCommentId),
  );
});

const bodySegments = computed(() => tokenizeCommentText(parsed.value.body));
const hasBody = computed(() => Boolean(parsed.value.replyTo || parsed.value.body));

const likeLabel = computed(() => formatCommentLikes(props.comment.likes));
const displayTime = computed(() => formatCommentTime(props.comment.time));

const totalDurationText = computed(() => {
  const ms = props.comment.durationMs;
  if (!ms || !Number.isFinite(ms)) return "时长未知";
  return formatVoiceDuration(Math.max(1, Math.floor(ms / 1000)));
});

const voiceTimeText = computed(() => {
  if (props.voiceState === "LOADING") return `${totalDurationText.value} · 加载中`;
  if (props.voiceState === "ERROR") return `${totalDurationText.value} · 播放失败，重试`;
  if ((props.voiceState === "PLAYING" || props.voiceState === "PAUSED") && totalDurationText.value !== "时长未知") {
    return `${formatVoiceDuration(props.voiceElapsedSec)} / ${totalDurationText.value}`;
  }
  return totalDurationText.value;
});

const voiceLabel = computed(() =>
  props.voiceState === "PLAYING" ? "暂停语音" : props.voiceState === "LOADING" ? "取消加载" : "播放语音",
);
</script>

<style scoped>
.comment-item { display: flex; align-items: flex-start; gap: 10px; padding: 14px 0; }
.comment-item.is-reply { gap: 8px; padding: 7px 0; }
.comment-item.is-reply + .comment-item.is-reply {
  border-top: 1px solid rgb(255 255 255 / 10%);
  padding-top: 9px;
}

.avatar { width: 36px; height: 36px; flex: none; border-radius: 50%; object-fit: cover; margin-top: 1px; }
.comment-item.is-reply .avatar { width: 22px; height: 22px; }
.avatar-fallback { display: grid; place-items: center; background: var(--comment-subtle); font-size: 13px; font-weight: 700; }
.comment-item.is-reply .avatar-fallback { font-size: 10px; }

.comment-content { flex: 1; min-width: 0; }
.comment-meta { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
.author { min-width: 0; display: grid; gap: 2px; }
.author-line { display: flex; align-items: center; gap: 5px; min-width: 0; }
.author strong { font-size: 13px; color: var(--comment-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.comment-item.is-reply .author strong { font-size: 12.5px; }

.op-badge {
  flex: none;
  font-size: 10px;
  font-weight: 600;
  line-height: 1;
  padding: 2.5px 5px;
  border-radius: 5px;
  background: rgb(56 189 248 / 20%);
  color: #7dd3fc;
  text-shadow: none;
}

time, .likes { color: var(--comment-muted); font-size: 11.5px; font-variant-numeric: tabular-nums; opacity: 0.85; }
.likes { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; flex: none; }
.reply-time { display: block; margin-top: 4px; font-size: 11px; }

.comment-body {
  margin: 6px 0 0;
  font-size: 13.5px;
  line-height: 1.56;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.comment-item.is-reply .comment-body { margin-top: 3px; font-size: 13px; line-height: 1.54; }

.reply-kw { color: var(--comment-muted); font-weight: 400; opacity: 0.85; }
.reply-target { color: var(--comment-text); font-weight: 600; }
.reply-colon { color: var(--comment-muted); opacity: 0.85; }

.comment-sticker-badge {
  display: inline-block;
  font-size: 11px;
  line-height: 1.35;
  padding: 1px 6px;
  margin: 0 2px;
  border-radius: 5px;
  background: rgb(255 255 255 / 14%);
  color: var(--comment-text);
  vertical-align: 1px;
  text-shadow: none;
}

.comment-images { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 8px; }

.voice-wrap { margin-top: 8px; }
.voice-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 13px 0 8px;
  border-radius: 999px;
  border: 1px solid rgb(255 255 255 / 14%);
  background: rgb(255 255 255 / 10%);
  color: var(--comment-text);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  transition: background 0.18s ease, border-color 0.18s ease;
}
.voice-pill.playing {
  background: rgb(56 189 248 / 20%);
  border-color: rgb(56 189 248 / 38%);
}
.voice-play-circle {
  width: 20px;
  height: 20px;
  border-radius: 999px;
  background: #38bdf8;
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
}
.voice-bars { display: inline-flex; align-items: center; gap: 2.5px; height: 14px; }
.voice-bar {
  width: 2.5px;
  border-radius: 999px;
  background: currentColor;
  opacity: 0.45;
  transform-origin: center;
}
.voice-bar:nth-child(1) { height: 6px; }
.voice-bar:nth-child(2) { height: 11px; }
.voice-bar:nth-child(3) { height: 14px; }
.voice-bar:nth-child(4) { height: 9px; }
.voice-bar:nth-child(5) { height: 6px; }
.voice-pill.playing .voice-bar {
  opacity: 0.92;
  animation: eqPulse 0.85s ease-in-out infinite alternate;
}
.voice-pill.playing .voice-bar:nth-child(2) { animation-delay: 0.15s; }
.voice-pill.playing .voice-bar:nth-child(3) { animation-delay: 0.3s; }
.voice-pill.playing .voice-bar:nth-child(4) { animation-delay: 0.45s; }
.voice-pill.playing .voice-bar:nth-child(5) { animation-delay: 0.6s; }
@keyframes eqPulse {
  0% { transform: scaleY(0.45); }
  100% { transform: scaleY(1.08); }
}

.voice-transcript {
  margin-top: 6px;
  padding: 7px 10px;
  border-radius: 9px;
  background: rgb(255 255 255 / 7%);
  border-left: 2.5px solid rgb(255 255 255 / 26%);
  font-size: 12px;
  line-height: 1.5;
  color: var(--comment-muted);
}
.voice-transcript-tag { font-size: 10.5px; opacity: 0.72; margin-right: 5px; font-weight: 600; }

.voice-loading { animation: voice-spin 0.9s linear infinite; }
@keyframes voice-spin { to { transform: rotate(360deg); } }
.comment-write-actions { display:flex; gap:12px; align-items:center; margin-top:6px; }
.comment-write-actions button { border:0; background:none; color:var(--text-accent); font:inherit; font-size:12px; padding:6px 0; cursor:pointer; }
.comment-write-actions .comment-delete { color:var(--text-secondary); }
.comment-write-actions button:disabled { opacity:.55; cursor:default; }
</style>
