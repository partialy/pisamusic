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
        <div v-if="source !== 'kg' && source !== 'kg-lite'" class="sort-options" aria-label="评论排序">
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
          :interactive="canInteract"

          :busy="writeBusy || writeUnknown"
          @reply="beginReply(comment, comment)"
          @delete="submitWrite('delete', comment, comment)"

        >
          <div
            v-if="comment.replyCount && ((source !== 'kg' && source !== 'kg-lite') || comment.specialId)"
            class="replies-slot"
            :class="{ 'replies-box': expanded.has(comment.id) }"
          >
            <button v-if="!expanded.has(comment.id)" class="expand-trigger" type="button" @click="toggleReplies(comment)">
              <span class="expand-lead-line" />
              <span>{{ source === 'qq' ? '共' : '展开' }} {{ comment.replyCount }} 条回复</span>
              <ChevronDown :size="14" aria-hidden="true" />
            </button>
            <template v-else>
              <SongCommentItem
                v-for="reply in replyFeeds.get(comment.id)?.items"
                :key="reply.id"
                :comment="reply"
                :parent-comment="comment"
                :is-reply="true"
                :interactive="canInteract"

                :busy="writeBusy || writeUnknown"
                @reply="beginReply(comment, reply)"
                @delete="submitWrite('delete', comment, reply)"

              />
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
    <div v-if="writeEnabled" class="comment-composer" @keydown.stop>
      <div class="composer-meta">
        <span>{{ composerStatus }}</span>
        <n-select v-if="source === 'kg-lite' && liteAccounts.length" size="small" :value="selectedLiteId ?? null"
          :options="liteOptions" placeholder="选择 KL 账号" :disabled="writeBusy" @update:value="selectLiteAccount" />
        <n-button size="tiny" quaternary :disabled="writeBusy" @click="refreshAction">{{ writeUnknown ? '核对后解锁' : '刷新' }}</n-button>
      </div>
      <button v-if="replyTarget" class="reply-target-line" type="button" :disabled="writeBusy" @click="replyTarget = null">回复 @{{ replyTarget.target.author }} · 点击取消</button>
      <div class="composer-input">
        <n-input ref="draftInput" v-model:value="draft" type="textarea" placeholder="写下你的评论" :autosize="{ minRows: 1, maxRows: 3 }"
          :disabled="!accountRevision || writeBusy || writeUnknown" :maxlength="1000" @keydown.ctrl.enter.prevent="sendDraft" />
        <n-button v-if="!accountRevision" type="primary" size="small" :disabled="writeBusy || writeUnknown || main.loading" @click="openCommentLogin">{{ source === 'kg-lite' && liteAccounts.length > 1 ? '管理账号' : '去登录' }}</n-button>
        <n-button v-else type="primary" size="small" :disabled="!canSubmit" @click="sendDraft">发送</n-button>
      </div>
      <p v-if="writeFeedback" class="composer-feedback" role="status">{{ writeFeedback }}</p>
    </div>
    <AppModal v-model:show="unlockVisible" title="确认评论状态" :width="360">
      <p>上一次操作结果未确认。请先核对列表，确认不会重复提交后再解锁。</p>
      <template #footer><n-button @click="unlockVisible = false">取消</n-button><n-button type="primary" @click="unlockAfterCheck">已核对</n-button></template>
    </AppModal>
  </aside>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import SongTitle from "@/components/common/SongTitle.vue";
import { computed, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { useCommonStore } from "@/store";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { NButton, NInput, NSelect, type InputInst } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import { X, ChevronDown, ChevronUp } from "lucide-vue-next";
import electronAPI from "@/utils/electron";
import { getSongCoverUrl } from "@/utils/songCoverUrl";
import type { Song } from "@/types/song";
import { isSongCommentSource, type CommentSort, type CommentSource, type SongComment, type CommentAccountChoice, type CommentWriteRequest } from "@/types/songComments";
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
const commonStore = useCommonStore();
const { openSettingsDialog } = useSettingsDialog();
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
  : source === "kg-lite" ? props.song.musicServiceExtra?.album_audio_id ?? props.song.kgMixSongId ?? ""
  : source === "qq" ? props.song.musicServiceExtra?.song_id ?? props.song.id : props.song.id;
let revision = 0;
let disposed = false;
const writeEnabled = ref(false);
const accountRevision = ref<string>();
const canSend = ref(false);
const liteAccounts = ref<CommentAccountChoice[]>([]);
const selectedLiteId = ref<string>();
const liteOptions = computed(() => liteAccounts.value.map(a=>({label:a.nickname || a.id,value:a.id})));
const draft = ref("");
const draftInput = ref<InputInst>();
const replyTarget = ref<{root:SongComment; target:SongComment}|null>(null);
const writeBusy = ref(false);
const writeUnknown = ref(false);
const writeFeedback = ref("");
const unlockVisible = ref(false);
const canInteract = computed(() => writeEnabled.value && !!accountRevision.value && !writeBusy.value && !writeUnknown.value);
const canSubmit = computed(() => canInteract.value && (canSend.value || !!replyTarget.value) && !!draft.value.trim() && [...draft.value.trim()].length<=500);
const composerStatus = computed(() => writeBusy.value ? "提交中…" : writeUnknown.value ? "结果未确认，请核对" : !accountRevision.value ? "登录对应音源账号后发表评论" : !canSend.value && !replyTarget.value ? "无法确认歌曲评论资源" : "原生直连 · 联调");

const miniSongTitle = computed(() => [props.song.name, props.song.singer].filter(Boolean).join(" · "));
const totalLabel = computed(() => (total.value === null ? "" : formatCommentLikes(total.value)));

async function load(feed: Feed, parent?: SongComment) {
  if (feed.loading || (!feed.hasMore && !feed.error) || unavailable.value) return;
  const requestRevision = revision;
  feed.loading = true;
  feed.error = "";
  try {
    if ((source === "kg" || source === "kg-lite") && !idPattern.test(songId)) {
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
      selectedLiteId: selectedLiteId.value,
    });
    if (revision !== requestRevision || disposed) return;
    if ((parent || feed.page > 1) && result.accountRevision !== accountRevision.value) {
      accountRevision.value = undefined; canSend.value = false; feed.hasMore = false; feed.error = "评论账号已变化，请刷新"; return;
    }
    if (!parent) { accountRevision.value = result.accountRevision; canSend.value = !!result.canSend; }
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
  if (sort.value === next || writeBusy.value) return;
  voice.stop(true);
  revision++;
  sort.value = next;
  accountRevision.value = undefined; canSend.value = false; replyTarget.value = null;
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

async function refreshComments(clearDraft=false,reopenRoot?:string) {
  revision++;
  voice.stop(true);
  main.value=createFeed(); expanded.clear(); replyFeeds.clear(); unavailable.value=false;
  accountRevision.value=undefined; canSend.value=false; replyTarget.value=null;
  if(clearDraft){draft.value="";writeUnknown.value=false;}
  const feed=main.value;
  await load(feed);
  if(!disposed&&feed===main.value&&reopenRoot){
    const root=feed.items.find(c=>c.id===reopenRoot);
    if(root&&root.replyCount>0)toggleReplies(root);
  }
}
async function refreshAction(){
  if(writeBusy.value)return;
  if(writeUnknown.value){unlockVisible.value=true;return;}
  if(source==="kg-lite"){
    try{liteAccounts.value=await electronAPI.listCommentAccounts();}catch{liteAccounts.value=[];}
    if(selectedLiteId.value&&!liteAccounts.value.some(a=>a.id===selectedLiteId.value))selectedLiteId.value=undefined;
  }
  if(!disposed)await refreshComments();
}
function unlockAfterCheck(){unlockVisible.value=false;writeUnknown.value=false;void refreshComments();}
function selectLiteAccount(id:string|null){
  if(writeBusy.value||!id||id===selectedLiteId.value)return;
  selectedLiteId.value=id;writeFeedback.value="";void refreshComments(true);
}
function beginReply(root:SongComment,target:SongComment){
  if(!canInteract.value)return;
  replyTarget.value={root,target};draftInput.value?.focus();
}
async function openCommentLogin() {
  if (writeBusy.value || writeUnknown.value) return;
  // KL uses its independent personal account store in the third-party settings.
  emit("close");
  if (commonStore.showPlayer) await commonStore.hidePlayer();
  openSettingsDialog({ group: "account", anchor: source === "kg-lite" ? "kl-accounts" : "third-party" });
}
function sendDraft(){
  if(!canSubmit.value)return;
  const reply=replyTarget.value;
  void submitWrite(reply?"reply":"send",reply?.root,reply?.target);
}
async function submitWrite(action:CommentWriteRequest["action"],root?:SongComment,target?:SongComment){
  if(!canInteract.value||!accountRevision.value)return;
  const posting=action==="send"||action==="reply";
  const value=posting?draft.value.trim():undefined;
  if(posting&&(!value||[...value].length>500))return;
  const started=revision;
  writeBusy.value=true;writeFeedback.value="";
  try{
    const result=await electronAPI.writeSongComment({source,songId,accountRevision:accountRevision.value,
      selectedLiteId:selectedLiteId.value,action,rootId:root?.id,commentId:target?.id,content:value});
    if(disposed||started!==revision)return;
    switch(result.status){
      case "SUCCESS":
        if(posting)draft.value="";
        writeFeedback.value="操作成功";await refreshComments(false,root?.id);break;
      case "UNKNOWN_OUTCOME":
        writeUnknown.value=true;writeFeedback.value="结果未确认，请核对评论后再操作";await refreshComments(false,root?.id);break;
      case "ACCOUNT_CHANGED":case "AUTH_REQUIRED":
        writeFeedback.value="评论账号已变化或登录失效";await refreshComments(true);break;
      case "VERIFICATION_REQUIRED":writeFeedback.value="平台要求验证，请通过官方客户端完成";break;
      case "RATE_LIMITED":writeFeedback.value="操作过于频繁，请稍后再试";break;
      case "PERMISSION_DENIED":writeFeedback.value="无法确认本人评论，请刷新";break;
      default:writeFeedback.value="操作未成功，请检查账号或刷新评论";break;
    }
  }catch{if(!disposed&&started===revision){writeUnknown.value=true;writeFeedback.value="操作结果未确认，请核对";await refreshComments(false,root?.id);}}
  finally{if(!disposed)writeBusy.value=false;}
}
onMounted(async () => {
  closeButton.value?.focus({ preventScroll: true });
  try{
    writeEnabled.value=await electronAPI.isDevelopmentRuntime();
    if(writeEnabled.value&&source==="kg-lite"){
      liteAccounts.value=await electronAPI.listCommentAccounts();
      if(liteAccounts.value.length===1)selectedLiteId.value=liteAccounts.value[0].id;
    }
  }catch{writeEnabled.value=false;}
  if(!disposed)void load(main.value);
});
onBeforeUnmount(() => { disposed=true;revision++;voice.release(); });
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
.scroll-area { overflow: auto; min-height: 0; flex:1; overscroll-behavior: contain; }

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
.comment-composer { flex:none; padding:10px 14px; border-top:1px solid var(--border-default); background:var(--surface-card); color:var(--text-primary); text-shadow:none; display:grid; gap:6px; }
.composer-meta { display:flex; align-items:center; gap:8px; font-size:12px; color:var(--text-secondary); }
.composer-meta > span { flex:1; min-width:0; }
.composer-meta :deep(.n-select) { width:126px; }
.composer-input { display:flex; align-items:flex-end; gap:8px; }
.composer-input :deep(.n-input) { flex:1; min-width:0; }
.reply-target-line { font:inherit; font-size:12px; border:0; background:transparent; color:var(--text-accent); text-align:left; cursor:pointer; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.composer-feedback { font-size:12px; margin:0; color:var(--text-secondary); }
</style>
