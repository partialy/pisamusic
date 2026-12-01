<template>
  <aside class="comments-drawer" aria-label="查看评论" @keydown.esc.stop.prevent="emit('close')">
    <header class="drawer-header">
      <h2>查看评论</h2>
      <button ref="closeButton" class="close-button" type="button" aria-label="关闭评论" @click="emit('close')">
        <X :size="20" aria-hidden="true" />
      </button>
    </header>
    <div ref="scrollArea" class="scroll-area" @scroll.passive="handleScroll">
      <div ref="songBanner" class="song-banner">
        <img v-if="cover && !coverFailed" :src="cover" alt="" @error="coverFailed = true" />
        <div>
          <strong><SongTitle :name="song.name" :song="song" /></strong>
          <span>{{ song.singer }}</span>
        </div>
      </div>
      <div class="sticky-sort">
        <strong>{{ total === null ? '评论' : '评论（' + total.toLocaleString() + '）' }}</strong>
        <div v-if="source === 'wy'" class="sort-options" aria-label="评论排序">
          <button v-for="item in sorts" :key="item.id" type="button" :aria-pressed="sort === item.id" @click="selectSort(item.id)">
            {{ item.label }}
          </button>
        </div>
      </div>
      <div class="comment-list">
        <SongCommentItem v-for="comment in main.items" :key="comment.id" :comment="comment" :voice-state="voice.statusFor(comment)" @voice="voice.toggle(comment)">
          <template v-if="comment.replyCount && (source === 'wy' || comment.specialId)">
            <button v-if="!expanded.has(comment.id)" class="text-button" type="button" @click="toggleReplies(comment)">
              展开 {{ comment.replyCount }} 条回复
            </button>
            <div v-else class="replies">
              <SongCommentItem v-for="reply in replyFeeds.get(comment.id)?.items" :key="reply.id" :comment="reply" />
              <p v-if="!replyFeeds.get(comment.id)?.hasMore && !replyFeeds.get(comment.id)?.items.length" class="status">暂无回复</p>
              <div class="reply-actions">
                <button v-if="replyFeeds.get(comment.id)?.hasMore" class="text-button" type="button"
                  :disabled="replyFeeds.get(comment.id)?.loading" @click="loadReplies(comment)">
                  {{ replyFeeds.get(comment.id)?.loading ? '加载中…' : replyFeeds.get(comment.id)?.error || '加载更多回复' }}
                </button>
                <button class="text-button" type="button" @click="toggleReplies(comment)">收起回复</button>
              </div>
            </div>
          </template>
        </SongCommentItem>
        <button v-if="main.hasMore && !unavailable" class="text-button load-more" type="button" :disabled="main.loading" @click="load(main)">
          {{ main.loading ? '加载中…' : main.error || '加载更多评论' }}
        </button>
        <p v-else-if="unavailable" class="status">暂时无法确定这首酷狗歌曲的评论</p>
        <p v-else-if="!main.items.length" class="status">暂无评论</p>
      </div>
    </div>
  </aside>
</template>

<script setup lang="ts">
import SongTitle from "@/components/common/SongTitle.vue";
import { computed, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { X } from "lucide-vue-next";
import electronAPI from "@/utils/electron";
import { getSongCoverUrl } from "@/utils/songCoverUrl";
import type { Song } from "@/types/song";
import type { CommentSort, CommentSource, SongComment } from "@/types/songComments";
import SongCommentItem from "./SongCommentItem.vue";
import { useCommentVoice } from "@/composables/useCommentVoice";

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
const sorts: { id: CommentSort; label: string }[] = [
  { id: "recommend", label: "推荐" }, { id: "hot", label: "最热" }, { id: "latest", label: "最新" },
];
const source: CommentSource = props.song.source === "wy" ? "wy" : "kg";
const cover = computed(() => getSongCoverUrl(props.song));
const coverFailed = ref(false);
const closeButton = ref<HTMLButtonElement>();
const scrollArea = ref<HTMLDivElement>();
const songBanner = ref<HTMLDivElement>();
const sort = ref<CommentSort>("recommend");
const main = ref<Feed>(createFeed());
const replyFeeds = reactive(new Map<string, Feed>());
const expanded = reactive(new Set<string>());
const total = ref<number | null>(null);
const unavailable = ref(false);
const idPattern = /^[1-9][0-9]{0,18}$/;
let songId = source === "wy" ? props.song.id : props.song.kgMixSongId ?? "";
let revision = 0;

async function load(feed: Feed, parent?: SongComment) {
  if (feed.loading || !feed.hasMore || unavailable.value) return;
  const requestRevision = revision;
  feed.loading = true;
  feed.error = "";
  try {
    if (source === "kg" && !idPattern.test(songId)) {
      songId = await electronAPI.resolveKgCommentId({
        id: props.song.id, playRef: props.song.urlParam, title: props.song.name, artist: props.song.singer,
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
    feed.page++;
    if (!parent) total.value = result.total;
  } catch {
    if (revision === requestRevision) feed.error = "加载失败，点击重试";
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

function toggleReplies(comment: SongComment) {
  if (expanded.delete(comment.id)) return;
  expanded.add(comment.id);
  if (!replyFeeds.has(comment.id)) loadReplies(comment);
}

function handleScroll() {
  const area = scrollArea.value;
  if (!area) return;
  // 吸顶后裁掉滚到透明排序栏下方的列表内容。
  const clippedTop = Math.max(0, area.scrollTop - (songBanner.value?.offsetHeight ?? 0));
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
  --comment-muted: rgb(255 255 255 / 84%);
  --comment-divider: rgb(255 255 255 / 20%);
  --comment-subtle: rgb(0 0 0 / 26%);
  --comment-text-shadow: 0 1px 2px rgb(0 0 0 / 92%), 0 0 5px rgb(0 0 0 / 72%);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  color: var(--comment-text);
  background: transparent;
  text-shadow: var(--comment-text-shadow);
  scrollbar-color: rgb(255 255 255 / 32%) transparent;
  -webkit-app-region: no-drag;
}
.comments-drawer :deep(svg) { filter: drop-shadow(0 1px 2px rgb(0 0 0 / 82%)); }
.drawer-header, .sticky-sort, .song-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
}
.drawer-header { border-bottom: 1px solid var(--comment-divider); }
.drawer-header h2 { margin: 0; font-size: 17px; }
.close-button, .sort-options button, .text-button {
  border: 0;
  background: transparent;
  color: var(--comment-muted);
  cursor: pointer;
  font: inherit;
  text-shadow: inherit;
}
.close-button { width: 30px; height: 30px; display: grid; place-items: center; }
.close-button:hover, .sort-options button:hover, .text-button:hover { color: var(--comment-text); }
.scroll-area { overflow: auto; min-height: 0; overscroll-behavior: contain; }
.song-banner { justify-content: flex-start; min-height: 62px; }
.song-banner img { width: 40px; height: 40px; border-radius: 6px; object-fit: cover; }
.song-banner div { min-width: 0; display: grid; gap: 2px; }
.song-banner strong, .song-banner span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13px; }
.song-banner span { color: var(--comment-muted); }
.sticky-sort {
  position: sticky;
  z-index: 1;
  top: 0;
  border-block: 1px solid var(--comment-divider);
  font-size: 13px;
}
.sort-options { display: flex; flex: none; }
.sort-options button { padding: 4px; }
.sort-options button[aria-pressed="true"] { color: var(--comment-text); font-weight: 700; }
.comment-list {
  clip-path: inset(var(--comment-list-clip, 0px) 0 0);
  padding: 0 14px 12px;
}
.comment-list > .comment-item + .comment-item { border-top: 1px solid var(--comment-divider); }
.text-button { padding: 8px 0; font-size: 12px; }
.text-button:disabled { cursor: default; opacity: 0.7; }
.replies { border-inline-start: 1px solid var(--comment-divider); margin-top: 6px; padding-inline-start: 8px; }
.reply-actions { display: flex; flex-wrap: wrap; column-gap: 12px; }
.replies :deep(.avatar) { width: 24px; height: 24px; }
.load-more { width: 100%; }
.status { color: var(--comment-muted); text-align: center; margin: 12px 0; font-size: 13px; }
</style>
