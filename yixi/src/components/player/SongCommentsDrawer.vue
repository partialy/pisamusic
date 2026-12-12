<template>
  <aside class="comments-drawer" aria-label="查看评论" @keydown.esc.stop.prevent="emit('close')">
    <header class="drawer-header" :class="{ scrolled }">
      <div class="header-title-wrap">
        <h2 class="header-title">查看评论</h2>
        <div class="header-mini-song">
          <img v-if="cover && !coverFailed" :src="cover" alt="" @error="coverFailed = true" />
          <span>{{ miniSongTitle }}</span>
        </div>
      </div>
      <button ref="closeButton" class="close-button" type="button" aria-label="关闭评论" @click="emit('close')">
        <X :size="20" aria-hidden="true" />
      </button>
    </header>
    <div ref="scrollArea" class="scroll-area" @scroll.passive="handleScroll">
      <div ref="songBanner" class="song-banner">
        <div class="song-card">
          <img v-if="cover && !coverFailed" :src="cover" alt="" @error="coverFailed = true" />
          <div class="song-meta">
            <strong><SongTitle :name="song.name" :song="song" /></strong>
            <span>{{ song.singer }}</span>
          </div>
        </div>
      </div>
      <div class="sticky-sort">
        <div class="count-title">
          <strong>评论</strong>
          <span v-if="total !== null" class="count-num">{{ totalLabel }}</span>
        </div>
        <div v-if="source !== 'kg'" class="sort-options" aria-label="评论排序">
          <button v-for="item in sorts" :key="item.id" type="button" :aria-pressed="sort === item.id" @click="selectSort(item.id)">
            {{ item.label }}
          </button>
        </div>
      </div>
      <div class="comment-list">
        <SongCommentItem
          v-for="comment in main.items"
          :key="comment.id"
          :comment="comment"
          :voice-state="voice.statusFor(comment)"
          :voice-elapsed-sec="voice.elapsedFor(comment)"
          @voice="voice.toggle(comment)"
        >
          <div
            v-if="comment.replyCount && (source !== 'kg' || comment.specialId)"
            class="replies-slot"
            :class="{ 'replies-box': expanded.has(comment.id) || comment.inlineReplies?.length }"
          >
            <SongCommentItem
              v-for="reply in visibleReplies(comment)"
              :key="reply.id"
              :comment="reply"
              :parent-comment="comment"
              :is-reply="true"
            />
            <button v-if="!expanded.has(comment.id)" class="expand-trigger" type="button" @click="toggleReplies(comment)">
              <span class="expand-lead-line" />
              <span>{{ source === 'qq' ? '共' : '展开' }} {{ comment.replyCount }} 条回复</span>
              <ChevronDown :size="14" aria-hidden="true" />
            </button>
            <template v-else>
              <p v-if="replyFeeds.get(comment.id)?.error" class="status compact">{{ replyFeeds.get(comment.id)?.error }}</p>
              <p v-else-if="!replyFeeds.get(comment.id)?.hasMore && !replyFeeds.get(comment.id)?.items.length" class="status compact">
                暂无回复
              </p>
              <div class="reply-actions">
                <button
                  v-if="replyFeeds.get(comment.id)?.hasMore"
                  class="reply-action-btn"
                  type="button"
                  :disabled="replyFeeds.get(comment.id)?.loading"
                  @click="loadReplies(comment)"
                >
                  <span v-if="replyFeeds.get(comment.id)?.loading">加载中…</span>
                  <span v-else-if="replyFeeds.get(comment.id)?.error">重试</span>
                  <template v-else>
                    <span>展开更多回复</span>
                    <ChevronDown :size="13" aria-hidden="true" />
                  </template>
                </button>
                <span v-else class="reply-count-hint">{{ replyCountHint(comment) }}</span>
                <button class="reply-action-btn muted" type="button" @click="toggleReplies(comment)">
                  <span>收起</span>
                  <ChevronUp :size="13" aria-hidden="true" />
                </button>
              </div>
            </template>
          </div>
        </SongCommentItem>
        <button v-if="main.hasMore && !unavailable" class="text-button load-more" type="button" :disabled="main.loading" @click="load(main)">
          {{ main.loading ? '加载中…' : main.error || '加载更多评论' }}
        </button>
        <p v-else-if="unavailable" class="status">暂时无法确定这首歌曲的评论</p>
        <p v-else-if="!main.items.length" class="status">暂无评论</p>
      </div>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import SongTitle from "@/components/common/SongTitle.vue";
import { computed, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { X, ChevronDown, ChevronUp } from "lucide-vue-next";
import electronAPI from "@/utils/electron";
import { getSongCoverUrl } from "@/utils/songCoverUrl";
import type { Song } from "@/types/song";
import { isSongCommentSource, type CommentSort, type CommentSource, type SongComment } from "@/types/songComments";
import SongCommentItem from "./SongCommentItem.vue";
import { useCommentVoice } from "@/composables/useCommentVoice";
import { formatCommentLikes } from "@/utils/commentFormatter";

interface Feed {
  items: SongComment[];
  page: number;
  cursor?: string;
  hasMore: boolean;
  loading: boolean;
  error: string;
}

const createFeed = (): Feed => ({ items: [], page: 1, hasMore: true, loading: false, error: "" });
const props = defineProps<{ song: Song }>();
const voice = useCommentVoice(props.song.source + ":" + props.song.id);
const emit = defineEmits<{ close: [] }>();
const source: CommentSource = isSongCommentSource(props.song.source) ? props.song.source : "kg";
const sorts: { id: CommentSort; label: string }[] = [{ id: "hot", label: "最热" }, { id: "latest", label: "最新" }];
if (source === "wy") sorts.unshift({ id: "recommend", label: "推荐" });
const cover = computed(() => getSongCoverUrl(props.song));
const coverFailed = ref(false);
const closeButton = ref<HTMLButtonElement>();
const scrollArea = ref<HTMLDivElement>();
const songBanner = ref<HTMLDivElement>();
const scrolled = ref(false);
const sort = ref<CommentSort>(source === "qq" ? "hot" : "recommend");
const main = ref<Feed>(createFeed());
const replyFeeds = reactive(new Map<string, Feed>());
const expanded = reactive(new Set<string>());
const total = ref<number | null>(null);
const unavailable = ref(false);
const idPattern = /^[1-9][0-9]{0,18}$/;
let songId = source === "kg" ? props.song.kgMixSongId ?? ""
  : source === "qq" ? props.song.musicServiceExtra?.song_id ?? props.song.id : props.song.id;
let revision = 0;

const miniSongTitle = computed(() => [props.song.name, props.song.singer].filter(Boolean).join(" · "));
const totalLabel = computed(() => (total.value === null ? "" : formatCommentLikes(total.value)));

async function load(feed: Feed, parent?: SongComment) {
  if (feed.loading || (!feed.hasMore && !feed.error) || unavailable.value) return;
  const requestRevision = revision;
  feed.loading = true;
  feed.error = "";
  try {
    if (source === "kg" && !idPattern.test(songId)) {
      songId = await electronAPI.resolveKgCommentId({
        id: props.song.id, playRef: props.song.urlParam, title: props.song.name, artist: props.song.singer,
      }) ?? "";
    } else if (source === "qq" && !idPattern.test(songId)) {
      const extra = props.song.musicServiceExtra;
      songId = await electronAPI.resolveQqCommentId({
        id: props.song.id, songId: extra?.song_id, songMid: extra?.songmid, songType: extra?.song_type,
      }) ?? "";
    }
    if (revision !== requestRevision) return;
    if (!idPattern.test(songId)) {
      unavailable.value = true;
      return;
    }
    const result = await electronAPI.listSongComments({
      source, songId, sort: sort.value, page: feed.page, cursor: feed.cursor,
      parent: parent ? { id: parent.id, specialId: parent.specialId } : undefined,
    });
    if (revision !== requestRevision) return;
    const combined = new Map(feed.items.map((item) => [item.id, item]));
    for (const item of result.items) combined.set(item.id, item);
    feed.items = [...combined.values()];
    feed.hasMore = result.hasMore;
    feed.cursor = result.cursor;
    if (!parent) total.value = result.total;
    else if (source === "qq" && feed.page === 1 && result.total > 0) parent.replyCount = result.total;
    feed.page++;
  } catch (error) {
    if (revision === requestRevision) feed.error = getUserErrorMessage(error);
  } finally {
    if (revision === requestRevision) feed.loading = false;
  }
}

function selectSort(next: CommentSort) {
  if (sort.value === next) return;
  voice.stop(true);
  revision++;
  sort.value = next;
  main.value = createFeed();
  expanded.clear();
  replyFeeds.clear();
  const scroll = scrollArea.value;
  const bannerHeight = songBanner.value?.offsetHeight ?? 0;
  if (scroll) scroll.scrollTop = Math.min(scroll.scrollTop, bannerHeight);
  void load(main.value);
}

function loadReplies(comment: SongComment) {
  if (!replyFeeds.has(comment.id)) replyFeeds.set(comment.id, createFeed());
  const feed = replyFeeds.get(comment.id);
  if (feed) void load(feed, comment);
}

function visibleReplies(comment: SongComment) {
  const feed = replyFeeds.get(comment.id);
  return expanded.has(comment.id) && feed && feed.page > 1 ? feed.items : comment.inlineReplies;
}

function replyCountHint(comment: SongComment) {
  const shown = replyFeeds.get(comment.id)?.items.length ?? 0;
  const total = `共 ${comment.replyCount} 条回复`;
  return source === "qq" && shown < comment.replyCount ? `已展示 ${shown} 条，${total}` : total;
}

function toggleReplies(comment: SongComment) {
  if (expanded.delete(comment.id)) return;
  expanded.add(comment.id);
  if (!replyFeeds.has(comment.id)) loadReplies(comment);
}

function handleScroll() {
  const area = scrollArea.value;
  if (!area) return;
  const bannerHeight = songBanner.value?.offsetHeight ?? 0;
  scrolled.value = area.scrollTop > Math.max(36, bannerHeight - 12);
  // 吸顶后裁掉滚到透明排序栏下方的列表内容。
  const clippedTop = Math.max(0, area.scrollTop - bannerHeight);
  area.style.setProperty("--comment-list-clip", clippedTop + "px");
  if (!main.value.error && area.scrollHeight - area.scrollTop - area.clientHeight < 100) {
    void load(main.value);
  }
}

onMounted(() => {
  closeButton.value?.focus({ preventScroll: true });
  void load(main.value);
});
onBeforeUnmount(() => { revision++; voice.release(); });
</script>

<style scoped>
.comments-drawer {
  --comment-text: #fff;
  --comment-muted: rgb(255 255 255 / 78%);
  --comment-divider: rgb(255 255 255 / 16%);
  --comment-subtle: rgb(255 255 255 / 8%);
  --comment-text-shadow: 0 1px 2px rgb(0 0 0 / 88%), 0 0 5px rgb(0 0 0 / 65%);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  color: var(--comment-text);
  background: transparent;
  text-shadow: var(--comment-text-shadow);
  scrollbar-color: rgb(255 255 255 / 32%) transparent;
  -webkit-app-region: no-drag;
}
.comments-drawer :deep(svg) { filter: drop-shadow(0 1px 2px rgb(0 0 0 / 72%)); }

.drawer-header, .sticky-sort {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
}
.drawer-header { border-bottom: 1px solid var(--comment-divider); }
.header-title-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
  height: 26px;
  display: flex;
  align-items: center;
}
.header-title {
  margin: 0;
  font-size: 16px;
  transition: opacity 0.2s ease, transform 0.2s ease;
}
.header-mini-song {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  opacity: 0;
  transform: translateY(6px);
  pointer-events: none;
  transition: opacity 0.2s ease, transform 0.2s ease;
}
.header-mini-song img { width: 22px; height: 22px; border-radius: 6px; object-fit: cover; flex: none; }
.header-mini-song span { font-size: 13px; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.drawer-header.scrolled .header-title { opacity: 0; transform: translateY(-6px); }
.drawer-header.scrolled .header-mini-song { opacity: 1; transform: translateY(0); }

.close-button, .sort-options button, .text-button {
  border: 0;
  background: transparent;
  color: var(--comment-muted);
  cursor: pointer;
  font: inherit;
  text-shadow: inherit;
}
.close-button { width: 30px; height: 30px; display: grid; place-items: center; flex: none; }
.close-button:hover, .sort-options button:hover, .text-button:hover { color: var(--comment-text); }
.scroll-area { overflow: auto; min-height: 0; overscroll-behavior: contain; }

.song-banner { padding: 10px 14px 6px; }
.song-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 11px;
  border-radius: 14px;
  background: var(--comment-subtle);
}
.song-card img { width: 40px; height: 40px; border-radius: 9px; object-fit: cover; flex: none; }
.song-meta { flex: 1; min-width: 0; display: grid; gap: 2px; }
.song-meta strong, .song-meta span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.song-meta strong { font-size: 13.5px; }
.song-meta span { font-size: 12px; color: var(--comment-muted); }

.sticky-sort {
  position: sticky;
  z-index: 1;
  top: 0;
  border-bottom: 1px solid var(--comment-divider);
  font-size: 13.5px;
}
.count-title { display: flex; align-items: baseline; gap: 6px; }
.count-num { font-size: 12px; color: var(--comment-muted); font-variant-numeric: tabular-nums; }
.sort-options { display: flex; flex: none; gap: 4px; }
.sort-options button {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12.5px;
  transition: background 0.15s ease, color 0.15s ease;
}
.sort-options button[aria-pressed="true"] {
  color: #7dd3fc;
  background: rgb(56 189 248 / 20%);
  font-weight: 600;
  text-shadow: none;
}

.comment-list {
  clip-path: inset(var(--comment-list-clip, 0px) 0 0);
  padding: 0 14px 14px;
}
.comment-list > .comment-item + .comment-item { border-top: 1px solid var(--comment-divider); }

.replies-slot { margin-top: 8px; }
.expand-trigger {
  border: 0;
  background: transparent;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 6px 4px 0;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  color: var(--comment-muted);
  cursor: pointer;
  text-shadow: inherit;
}
.expand-trigger:hover { color: #7dd3fc; }
.expand-lead-line { width: 14px; height: 1.5px; border-radius: 999px; background: rgb(255 255 255 / 35%); }

.replies-box {
  border-radius: 12px;
  background: rgb(255 255 255 / 7%);
  padding: 8px 11px 5px;
}
.reply-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 0 3px;
  margin-top: 4px;
  border-top: 1px solid rgb(255 255 255 / 10%);
}
.reply-action-btn {
  border: 0;
  background: transparent;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px 2px;
  font: inherit;
  font-size: 11.5px;
  font-weight: 600;
  color: #7dd3fc;
  cursor: pointer;
  text-shadow: inherit;
}
.reply-action-btn.muted { color: var(--comment-muted); font-weight: 500; }
.reply-action-btn:disabled { opacity: 0.65; cursor: default; }
.reply-count-hint { font-size: 11px; color: var(--comment-muted); opacity: 0.8; }

.text-button { padding: 10px 0; font-size: 12.5px; }
.text-button:disabled { cursor: default; opacity: 0.7; }
.load-more { width: 100%; }
.status { color: var(--comment-muted); text-align: center; margin: 12px 0; font-size: 13px; }
.status.compact { margin: 6px 0; font-size: 12px; }
</style>
