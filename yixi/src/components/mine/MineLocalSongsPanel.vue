<template>
  <div class="mine-local-panel">
    <div class="toolbar batch-operation-toolbar">
      <div class="toolbar-left">
        <BatchSegmentedActions
          v-show="!isBatchMode"
          data-batch-trigger
          always-show-label
          aria-label="本地歌曲操作"
          :actions="defaultActions"
          @action="handleDefaultAction"
        />
        <span v-show="!isBatchMode" class="local-count-status">{{ localStatusText }}</span>
        <div ref="batchToolbarTarget" v-show="isBatchMode" class="batch-toolbar-target" />
        <LibrarySortMenu :mode="sortState.mode" :disabled="sortDisabled || busy || !mergedLocalSongs.length" @select="choose" />
      </div>
      <ExpandableSearchInput v-model:value="searchKey" placeholder="搜索歌名、歌手" />
    </div>

    <n-alert v-if="loadError" type="error" class="feedback" :bordered="false">
      {{ loadError }}，可点击刷新重试。
    </n-alert>
    <n-alert v-if="deleteResult" type="info" class="feedback" closable :bordered="false" @close="deleteResult = null">
      删除结果：移除记录 {{ deleteResult.recordsRemoved }}；删除文件 {{ deleteResult.filesDeleted }}；共享跳过 {{ deleteResult.sharedSkipped }}；占用 {{ deleteResult.occupied }}；失败 {{ deleteResult.failed }}；未执行 {{ deleteResult.notExecuted }}。
      <div v-if="deleteResult.items.some((item) => item.message)" class="result-items">
        <div v-for="(item, index) in deleteResult.items.filter((item) => item.message)" :key="index">
          {{ item.fileId || item.taskId }}：{{ item.message }}
        </div>
      </div>
      <n-button
        v-if="failedDeleteTargets.length || failedScanPaths.length"
        round
        size="small"
        :disabled="busy"
        @click="retryUnfinishedDelete"
      >
        <template #icon><n-icon :component="RefreshCw" /></template>
        重新预览未完成项
      </n-button>
    </n-alert>

    <div class="panel-content" @wheel.passive="emit('wheel', $event)">
      <SongList
        v-if="mergedLocalSongs.length || isBatchMode"
        ref="songListRef"
        :songs="mergedLocalSongs"
        :search-key="searchKey"
        :min-size="64"
        play-mode="append"
        removable
        lyric-match-enabled
        :is-lyric-matched="isLyricMatched"
        @match-lyric="openLyricMatch"
        @unmatch-lyric="unmatchLyric"
        show-footer
        show-header
        batch-enabled
        batch-external
        :batch-toolbar-target="batchToolbarTarget"
        :batch-refreshing="refreshing"
        :batch-disabled="busy"
        :batch-media-match-enabled="matchEnabled"
        batch-context="local"
        :sortable="!sortDisabled" @reorder="reorder"
        batch-removable
        @batch-mode-change="isBatchMode = $event"
        @batch-preparing-change="batchPreparing = $event"
        @batch-refresh="refreshData(true)"
        @batch-media-match="openMediaTasks"
        @scroll="emit('scroll', $event)"
        @scroll-to-top="emit('scrollToTop', $event)"
        @remove-song="prepareSongDelete([$event], 'local')"
        @batch-remove="prepareSongDelete($event, 'local')"
      />
      <n-empty v-else class="empty-state" description="暂无本地歌曲" />
    </div>

    <LocalMediaTaskModal v-model:show="mediaTaskShow" :all-songs="mergedLocalSongs" :search-songs="currentSongs" :selected-songs="mediaSelected" @changed="onMediaChanged" />
    <LocalLyricMatchModal v-model:show="lyricMatchShow" :target="lyricTarget" @saved="onLyricSaved" />
    <DownloadRecordDetail v-model:show="detailShown" :target="detailTarget" @changed="reloadDownloadData" />
    <DownloadDeleteConfirm
      v-model:show="deleteShown"
      :count="deleteCount"
      :busy="deleting"
      :all="deleteAll"
      @confirm="confirmDelete"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch, onMounted, onActivated, onBeforeUnmount } from "vue";
import { useRoute, useRouter } from "vue-router";
import { NAlert, NButton, NEmpty, NIcon } from "naive-ui";
import { Play, RefreshCw, Sparkles, SquarePen } from "lucide-vue-next";
import BatchSegmentedActions, { type SegmentedActionItem } from "@/components/batch/BatchSegmentedActions.vue";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import DownloadDeleteConfirm from "@/components/download/DownloadDeleteConfirm.vue";
import DownloadRecordDetail from "@/components/download/DownloadRecordDetail.vue";
import { useLibrarySort } from "@/composables/useLibrarySort";
import { sortLibraryTracks } from "@/utils/librarySort";
import LibrarySortMenu from "@/components/list/LibrarySortMenu.vue";
import SongList from "@/components/list/SongList.vue";
import { notifyLocalMediaChanged } from "@/lyricMatch/localMediaRevision";
import LocalMediaTaskModal from "@/components/lyricMatch/LocalMediaTaskModal.vue";
import LocalLyricMatchModal from "@/components/lyricMatch/LocalLyricMatchModal.vue";
import { useLyricStore } from "@/store/lyricStore";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { resolveLyricMatchSources, normalizeLocalPath } from "@/lyricMatch/lyricMatchPolicy";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import type { Song } from "@/types/song";
import { useBatchToolbarMorph } from "@/composables/useBatchToolbarMorph";
import { useLocalDownloadLibrary } from "@/composables/useLocalDownloadLibrary";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import electronAPI from "@/utils/electron";

const emit = defineEmits<{
  scroll: [event: Event];
  scrollToTop: [event: Event];
  wheel: [event: WheelEvent];
  expandHeader: [];
}>();

const playbackCommands = usePlaybackCommands();
const {
  mergedLocalSongs: rawLocalSongs,
  refreshing,
  busy,
  loadError,
  deleteResult,
  deleteShown,
  deleting,
  deleteAll,
  deleteCount,
  detailShown,
  detailTarget,
  failedDeleteTargets,
  failedScanPaths,
  localStatusText,
  refreshData,
  reloadDownloadData,
  prepareSongDelete,
  retryUnfinishedDelete,
  confirmDelete,
} = useLocalDownloadLibrary();

const searchKey = ref("");
const lyricMatchShow=ref(false), lyricTarget=ref<Song|null>(null);
const matchKeys=ref(new Set<string>()), matchPaths=ref(new Set<string>());
const lyricStore=useLyricStore(), runtime=useRuntimeConfigStore();
let keysRevision=0;
async function refreshLyricKeys(){
  const rev=++keysRevision;
  try{const result=await electronAPI.listLocalLyricMatchKeys();if(rev!==keysRevision)return;
    matchKeys.value=new Set(result.songKeys);matchPaths.value=new Set(result.filePaths.map(normalizeLocalPath));
  }catch{/* retain last successful index */}
}
const stopLyricIdentity=onLibraryIdentityChanged(()=>{lyricMatchShow.value=false;lyricTarget.value=null;mediaTaskShow.value=false;void refreshLyricKeys();});
onMounted(()=>void refreshLyricKeys());
onBeforeUnmount(()=>{keysRevision++;stopLyricIdentity();});
function isLyricMatched(song:Song){return matchKeys.value.has("local:"+song.id)||Boolean(song.filePath&&matchPaths.value.has(normalizeLocalPath(song.filePath)));}
function openLyricMatch(song:Song){
  if(runtime.localMode){window.$message.warning("联网后查找歌词");return;}
  if(!resolveLyricMatchSources(runtime.bootstrapSnapshot,runtime.localMode).length){window.$message.warning("暂无可用歌词音源");return;}
  lyricTarget.value=song;lyricMatchShow.value=true;
}
async function onLyricSaved(song:Song){await refreshLyricKeys();await lyricStore.reloadLocalSongLyric(song);}
function unmatchLyric(song:Song){
  window.$dialog.warning({title:"解除匹配？",content:"解除匹配后将恢复原本地歌词读取方式。",positiveText:"确认解除",negativeText:"取消",onPositiveClick:async()=>{
    try{await electronAPI.removeLocalLyricMatch({id:song.id});await onLyricSaved(song);window.$message.success("已解除歌词匹配");}
    catch{window.$message.error("解除匹配失败，请重试");return false;}
  }});
}
const route = useRoute();
const router = useRouter();
const matchEnabled=ref(false),mediaTaskShow=ref(false),mediaSelected=ref<Song[]>([]);
onMounted(()=>void electronAPI.localMediaMatchEnabled().then(v=>matchEnabled.value=v));
async function syncLocalMediaRouteAction() {
  if (route.path !== "/mine" || route.query.action !== "media-match") return;
  const nextQuery = { ...route.query };
  delete nextQuery.action;
  void router.replace({ path: "/mine", query: nextQuery });
  const enabled = matchEnabled.value || await electronAPI.localMediaMatchEnabled().catch(() => false);
  matchEnabled.value = enabled;
  if (enabled) openMediaTasks();
}
watch(() => [route.path, route.query.action], () => { void syncLocalMediaRouteAction(); }, { immediate: true });
onActivated(() => { void syncLocalMediaRouteAction(); });
function openMediaTasks(){mediaSelected.value=[...(songListRef.value?.getSelectedSongs()||[])];mediaTaskShow.value=true;}
async function onMediaChanged(){notifyLocalMediaChanged();await refreshLyricKeys();await refreshData(true);const song=lyricStore.currentSong;if(song?.source==="local")await lyricStore.reloadLocalSongLyric(song);}
const isBatchMode = ref(false);
const batchPreparing = ref(false);
const songListRef = ref<InstanceType<typeof SongList> | null>(null);
const batchToolbarTarget = ref<HTMLElement | null>(null);
const batchMorph = useBatchToolbarMorph(isBatchMode, batchToolbarTarget);

const { state: sortState, disabled: sortDisabled, choose, reorder } = useLibrarySort(() => "device", (): Song[] => mergedLocalSongs.value);
const mergedLocalSongs = computed<Song[]>(() => sortLibraryTracks(rawLocalSongs.value, sortState.value, song => song));

const currentSongs = computed(() => {
  const query = searchKey.value.trim().toLowerCase();
  if (!query) return mergedLocalSongs.value;
  return mergedLocalSongs.value.filter((song) =>
    [song.name, song.singer, song.album].some((val) =>
      val?.toLowerCase().includes(query)
    )
  );
});

const defaultActions = computed<SegmentedActionItem[]>(() => {
  const items: SegmentedActionItem[] = [
    {
      key: "playAll",
      label: "播放全部",
      icon: Play,
      primary: true,
      disabled: !currentSongs.value.length || busy.value,
    },
    {
      key: "refresh",
      label: "刷新",
      icon: RefreshCw,
      loading: refreshing.value,
      spinIcon: true,
      disabled: busy.value,
    },
  ];
  if (matchEnabled.value) {
    items.push({
      key: "mediaMatch",
      label: "批量词图",
      icon: Sparkles,
      disabled: busy.value,
    });
  }
  items.push({
    key: "batch",
    label: "多选",
    icon: SquarePen,
    disabled: busy.value || !mergedLocalSongs.value.length,
  });
  return items;
});

function handleDefaultAction(key: string, event: MouseEvent) {
  if (key === "playAll") {
    if (currentSongs.value.length) playbackCommands.playAll(currentSongs.value);
  } else if (key === "refresh") {
    void refreshData(true);
  } else if (key === "mediaMatch") {
    openMediaTasks();
  } else if (key === "batch") {
    if (busy.value || batchPreparing.value) return;
    batchMorph.captureOrigin(event);
    void songListRef.value?.enterBatch();
  }
}

watch(searchKey, () => emit("expandHeader"));
</script>

<style scoped lang="scss">
.mine-local-panel {
  width: 100%;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  flex-wrap: wrap;
}

.local-count-status {
  color: var(--text-secondary);
  font-size: 13px;
  white-space: nowrap;
}

.batch-toolbar-target {
  display: flex;
  align-items: center;
  gap: 10px;
}

.feedback {
  margin-bottom: 12px;
}

.result-items {
  max-height: 130px;
  overflow: auto;
  margin-top: 8px;
  font-size: 12px;
}

.panel-content {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.empty-state {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
}
</style>
