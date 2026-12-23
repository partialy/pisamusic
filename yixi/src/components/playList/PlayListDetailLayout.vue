<template>
  <div class="play-list-detail-shell">
    <div class="play-list-detail-layout" v-if="!loading && listDetail">
    <div class="detail-header" :style="{ height: isMini ? '120px' : '220px' }">
      <div class="detail-header-left" :style="{ width: isMini ? '100px' : '200px' }">
        <div class="detail-header-left-img" :style="{ width: isMini ? '100px' : '200px' }">
          <img :src="detailCover" alt="detailHeader" @error="playlistCoverFallback($event, listDetail)" />
        </div>
      </div>
      <div class="detail-header-right">
        <div class="list-title">
          <span>{{ listDetail?.name }}</span>
        </div>
        <div class="list-info">
          <div class="list-intro text-line-2" v-show="!isMini">
            <n-tooltip trigger="click" placement="top" style="max-width: 300px">
              <template #trigger>
                <n-text class="truncate-text">{{ listDetail?.desc }}</n-text>
              </template>
              <template #default>
                <span>{{ listDetail?.desc }}</span>
              </template>
            </n-tooltip>
          </div>
          <div class="list-tag-time" v-show="!isMini">
            <n-tag round :type="ramdomTagType()" v-for="item in listDetail?.tags" :key="item.id"
              style="margin-right: 8px">{{
              item.name }}</n-tag>
          </div>
          <div class="operate-btn batch-operation-toolbar">
            <BatchSegmentedActions
              v-show="!batchMode"
              data-batch-trigger
              always-show-label
              aria-label="歌单操作"
              :actions="toolbarActions"
              @action="handleToolbarAction"
              @dropdown-select="handleToolbarDropdownSelect"
            />

            <div ref="batchToolbarTarget" v-show="batchMode" class="detail-batch-target" />
            <LibrarySortMenu v-if="sortScope" :mode="sortState.mode" :disabled="sortDisabled || !allSong.length" @select="choose" />
            <n-input round :style="{
              width: searchFocus ? '150px' : '80px',
              display: 'flex',
              'align-items': 'center',
              transition: 'width 0.3s',
            }" v-model:value="searchText" @blur="searchFocus = false" @focus="searchFocus = true" placeholder="搜索">
              <template #prefix>
                <n-icon :component="SearchIcon"></n-icon>
              </template>
            </n-input>
          </div>
        </div>
      </div>
    </div>
    <div class="scroll-list">
      <SongList ref="songListRef" :batch-external="true" :batch-toolbar-target="batchToolbarTarget" @batch-mode-change="batchMode = $event" :songs="songList" :loading="loading" :has-more="!allTracksLoaded" :search-key="searchText"
        :sortable="!!sortScope && !sortDisabled" @reorder="reorder"
        batch-enabled batch-context="playlist" :batch-snapshot-mode="getDetailOrigin() !== 'local'" :batch-removable="getDetailOrigin() === 'local'" :prepare-batch="isBatchSongsReady ? undefined : prepareBatchSongs" @batch-remove="removeBatchSongs"
        show-footer show-header @scroll="onScroll" @scroll-to-bottom="onToBottom" />
    </div>
    <PlaylistEditDialog ref="editDialogRef" />
    <ShareDialog ref="shareDialogRef" />
    <OnlinePlaylistConversionDialog v-model:show="conversionVisible" :playlist="listDetail" :songs="allSong" :snapshot-ready="allTracksLoaded" :partial="partialTracks" :prepare="prepareBatchSongs" />
  </div>
  <!-- 骨架屏 -->
  <div class="play-list-detail-layout" v-else-if="loading">
    <div class="detail-header" style="height: 220px; display: flex; padding: 20px">
      <div class="detail-header-left" style="margin-right: 20px">
        <n-skeleton height="200px" width="200px" />
      </div>
      <div class="detail-header-right" style="flex: 1">
        <n-skeleton text :repeat="1" style="margin-bottom: 20px" />
        <n-skeleton text :repeat="2" style="margin-bottom: 20px" />
        <div style="display: flex; gap: 8px; margin-bottom: 20px">
          <n-skeleton height="22px" width="60px" round />
          <n-skeleton height="22px" width="80px" round />
          <n-skeleton height="22px" width="70px" round />
        </div>
        <div style="display: flex; gap: 12px">
          <n-skeleton height="34px" width="140px" round />
          <n-skeleton height="34px" width="80px" round />
          <n-skeleton height="34px" width="150px" round />
        </div>
      </div>
    </div>
    <div style="margin-top: 10px">
      <n-skeleton text style="margin: 8px 0" :repeat="10" />
    </div>
  </div>
    <AppBackTop v-if="!loading && listDetail" :listen-to="getBackTopTarget" />
    <n-empty v-else-if="!loading" :description="loadError || '歌单暂不可用'" />
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { useRoute, useRouter } from "vue-router";
import {
  NInput,
  NTooltip,
  NText,
  NTag,
  NSkeleton,
  NEmpty,
  useMessage,
} from "naive-ui";
import { computed, h, nextTick, onActivated, onDeactivated, onMounted, onUnmounted, ref, watch } from "vue";

defineOptions({ name: "PlayListDetailLayout" });

import type { KGPlaylistDetailData } from "@/utils/webapi";
import { debounce, getSongCover } from "@/utils/common";
import SearchIcon from "@/icons/header/SearchIcon.vue";
import { CollectIcon, PlayStatic } from "@/icons";
import { useAudioStore, useCollectStore, useRuntimeConfigStore } from "@/store";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { convertor } from "@/utils/convertor";
import type { CommonPlaylist, Song } from "@/types/song";
import electronAPI from "@/utils/electron";
import type { WYPlaylistDetail } from "@/utils/webapi";
import { getPlaylistDetail, getPlaylistTracks } from "@/utils/api/musicAPI";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { listMinePlaylistSongs, listMinePlaylists } from "@/utils/api/mineLibraryAPI";
import PlaylistEditDialog from "@/components/mine/PlaylistEditDialog.vue";
import { usePlaylistManagement } from "@/composables/usePlaylistManagement";
import { getPlaylistCover, playlistCoverFallback } from "@/playlist/playlistCover";
import defaultPlaylistCover from "@/assets/images/default-playlist-cover.webp";
import { EllipsisVertical, FolderInput, Info, RefreshCw, Share2, SquarePen, Trash2 } from "lucide-vue-next";
import ShareDialog from "@/components/common/ShareDialog.vue";
import OnlinePlaylistConversionDialog from "./OnlinePlaylistConversionDialog.vue";
import { openPlaylistDetail } from "@/share/mediaDetailRoute";

import AppBackTop from "@/components/common/AppBackTop.vue";
import BatchSegmentedActions, { type SegmentedActionItem } from "@/components/batch/BatchSegmentedActions.vue";
import { useBatchToolbarMorph } from "@/composables/useBatchToolbarMorph";
import { useLibrarySort } from "@/composables/useLibrarySort";
import LibrarySortMenu from "@/components/list/LibrarySortMenu.vue";
import SongList from "@/components/list/SongList.vue";
import { resolveDynamicBatchSize, fetchPlaylistTrackPageResult } from "@/utils/playlistTracks";
import { PLAYLIST_ACCOUNT_LOAD_FAILED } from "@/playlist/playlistLoadError";

import { getParsedPlaylist } from "@/playlist/parsedPlaylistSnapshot";
import { isMusicServiceSource, type MusicServiceSource } from "@/musicQuality/musicSourceRuntime";
type DetailOrigin = "kg" | "wy" | "local" | MusicServiceSource;

const playbackCommands = usePlaybackCommands();
const collector = useCollectStore();
const runtimeConfig = useRuntimeConfigStore();
const audio = useAudioStore();
const isPlayingAllFromHere = ref(false);
const message = useMessage();
const route = useRoute();
const router = useRouter();
const searchText = ref("");
const songListRef = ref<InstanceType<typeof SongList> | null>(null);
const batchToolbarTarget = ref<HTMLElement | null>(null);
const batchMode = ref(false);
const batchMorph = useBatchToolbarMorph(batchMode, batchToolbarTarget);
function enterPlaylistBatch(event: MouseEvent) { batchMorph.captureOrigin(event); void songListRef.value?.enterBatch(); }
watch(() => [route.query.id, route.query.origin, route.query.publicOnly], () => {
  if (route.path !== "/playlist/detail") return;
  batchMorph.reset();
  batchMode.value = false;
  songListRef.value?.exitBatch();
});
const conversionVisible = ref(false);
const searchFocus = ref(false);
const loading = ref(false);
const loadError = ref("");
const moreLoading = ref(false);
const allLoading = ref(false);
const allTracksLoaded = ref(false);
const partialTracks = ref(false);
const kgListDetail = ref<KGPlaylistDetailData>();
const wyListDetail = ref<WYPlaylistDetail>();

const listDetail = ref<CommonPlaylist>();
const editDialogRef = ref<InstanceType<typeof PlaylistEditDialog> | null>(null);
const { confirmDelete } = usePlaylistManagement();
function deleteCurrentPlaylist() {
  const playlist = listDetail.value;
  if (playlist?.source === "local") void confirmDelete(playlist, () => {
    if (getDetailOrigin() !== "local" || String(route.query.id) !== playlist.id) return;
    loadVersion.value++; listDetail.value = undefined; songList.value = []; allSong.value = []; localSongCache.value = [];
    void router.replace({ path: "/mine", query: { tab: "playlist" } });
  });
}

const shareDialogRef = ref<InstanceType<typeof ShareDialog> | null>(null);
const isBatchSongsReady = computed(() => {
  if (loading.value || allLoading.value) return false;
  if (getDetailOrigin() === "local") return Boolean(listDetail.value);
  return allTracksLoaded.value;
});
async function prepareBatchSongs(signal?: AbortSignal): Promise<Song[]> {
  if (signal?.aborted) throw new DOMException("已取消加载", "AbortError");
  if (isBatchSongsReady.value) return [...allSong.value];
  const request = captureDetailRequest();
  const revision = await captureLibraryRevision();
  if (signal?.aborted) throw new DOMException("已取消加载", "AbortError");
  if (!isCurrentDetailRequest(request) || !isCurrentLibraryRevision(revision)) {
    throw new Error("歌单或账号已变化，已停止读取");
  }

  const loadPromise = loadAll(page.value.size);
  if (signal) {
    await Promise.race([
      loadPromise,
      new Promise<never>((_, reject) => {
        if (signal.aborted) {
          reject(new DOMException("已取消加载", "AbortError"));
          return;
        }
        signal.addEventListener(
          "abort",
          () => reject(new DOMException("已取消加载", "AbortError")),
          { once: true }
        );
      }),
    ]);
  } else {
    await loadPromise;
  }

  if (signal?.aborted) throw new DOMException("已取消加载", "AbortError");
  if (!isCurrentDetailRequest(request) || !isCurrentLibraryRevision(revision)) {
    throw new Error("歌单或账号已变化，已停止读取");
  }
  if (!allTracksLoaded.value && allSong.value.length === 0) {
    throw new Error("读取歌单歌曲失败，请稍后重试");
  }
  return [...allSong.value];
}
async function removeBatchSongs(songs: Song[]) {
  const request = captureDetailRequest();
  if (request.origin !== "local" || !songs.length) return;
  const revision = await captureLibraryRevision();
  const keys = songs.map(song => ({ source: song.source, id: song.id }));
  window.$dialog.warning({ title: "移除所选歌曲？", content: `从当前自建歌单移除 ${keys.length} 首歌曲，不删除音频文件。`, positiveText: "移除", negativeText: "取消", onPositiveClick: async () => {
    if (!isCurrentDetailRequest(request) || !isCurrentLibraryRevision(revision)) return false;
    try {
      const payload = { playlistId: request.id, keys, identityRevision: revision };
      const result = await electronAPI.bulkRemoveUserPlaylistTracks(payload);
      if (!isCurrentDetailRequest(request) || !isCurrentLibraryRevision(revision)) return;
      const remaining = await listMinePlaylistSongs(request.id);
      if (!isCurrentDetailRequest(request)) return;
      localSongCache.value = remaining; allSong.value = remaining; songList.value = remaining; page.value.total = remaining.length;
      window.$message.success(`已移除 ${result.removed.length} 首`);
    } catch (error) { if (isCurrentDetailRequest(request)) window.$message.error(getUserErrorMessage(error)); return false; }
  } });
}
const detailCover = computed(() => {
  const origin = getDetailOrigin();
  if (origin === "local") {
    return getPlaylistCover(listDetail.value, 720);
  }
  return listDetail.value ? getSongCover(listDetail.value, 720, defaultPlaylistCover) : defaultPlaylistCover;
});

function getDetailOrigin(): DetailOrigin {
  const origin = typeof route.query.origin === "string" ? route.query.origin : null;
  return origin === "wy" || origin === "local" || isMusicServiceSource(origin) ? origin : "kg";
}

const convertDetail = (origin: "kg" | "wy") => {
  if (origin != "wy") {
    if (!kgListDetail.value) return;
    listDetail.value = convertor.KG.convertKGPlaylist(
      kgListDetail.value,
      "detail"
    );
  } else {
    if (!wyListDetail.value) return;
    listDetail.value = convertor.WY.convertWYPlaylist(wyListDetail.value);
  }
};

const TagType = {
  default: "default",
  primary: "primary",
  info: "info",
  success: "success",
  warning: "warning",
  error: "error",
};

const songList = ref<Song[]>([]);
const allSong = ref<Song[]>([]);
const localSongCache = ref<Song[]>([]);
const sortScope = computed(() => getDetailOrigin() === "local" && route.query.id ? "local:" + route.query.id : "");
const { state: sortState, disabled: sortDisabled, choose, reorder } = useLibrarySort(() => sortScope.value, () => allSong.value);
const loadVersion = ref(0);
const VISIBLE_CHUNK_SIZE = 60;
const page = ref({
  currentPage: 1,
  size: 50,
  total: 0,
});

const ramdomTagType = ():
  | "default"
  | "primary"
  | "info"
  | "success"
  | "warning"
  | "error" => {
  const key = Math.floor(Math.random() * 6) + 1;
  return Object.values(TagType)[key] as
    | "default"
    | "primary"
    | "info"
    | "success"
    | "warning"
    | "error";
};

type DetailRequest = { version: number; id: string; origin: DetailOrigin; forceRefresh?: boolean; publicOnly: boolean };
let forcePlaylistRefresh = false;
const refreshingPlaylist = ref(false);
const captureDetailRequest = (): DetailRequest => ({ version: loadVersion.value, id: String(route.query.id || ""), origin: getDetailOrigin(), forceRefresh: forcePlaylistRefresh, publicOnly: route.query.publicOnly === "1" });
const isCurrentDetailRequest = (request: DetailRequest) => request.version === loadVersion.value && request.id === route.query.id && request.origin === getDetailOrigin() && request.publicOnly === (route.query.publicOnly === "1");

const getListDetail = async (request: DetailRequest) => {
  const { origin, id } = request;
  if (origin === "local") {
    const playlists = await listMinePlaylists("local");
    if (!isCurrentDetailRequest(request)) return;
    const playlist = playlists.find((item) => item.id === id);
    if (!playlist) throw new Error("自建歌单不存在");
    const songs = await listMinePlaylistSongs(id);
    if (!isCurrentDetailRequest(request)) return;
    listDetail.value = playlist;
    localSongCache.value = songs;
    page.value.total = localSongCache.value.length;
    return;
  }

  if (isMusicServiceSource(origin)) {
    const sessionKey = origin === "qq" && !request.forceRefresh ? await electronAPI.getPlaylistSessionKey("qq") : undefined;
    if (!isCurrentDetailRequest(request)) return;
    const parsed = request.forceRefresh ? undefined : getParsedPlaylist(origin, id, sessionKey);
    const result = parsed ? { items: parsed.songs } : await getPlaylistTracks<{ items: Song[] }>({ source: origin, id });
    if (!isCurrentDetailRequest(request)) return;
    const saved = parsed?.playlist ?? collector.playlists.find(item => item.id === id && item.source === origin);
    listDetail.value = { id, source: origin, name: String(route.query.name || saved?.name || id), desc: String(route.query.desc || saved?.desc || ""), cover: String(route.query.cover || saved?.cover || ""), tags: saved?.tags || [], song_count: result.items.length };
    localSongCache.value = result.items;
    page.value.total = result.items.length;
    return;
  }

  if (origin == "wy") {
    const res: any = await getPlaylistDetail({
      source: "wy",
      id: id as string,
      forceRefresh: request.forceRefresh,
      publicOnly: request.publicOnly,
    });
    if (!isCurrentDetailRequest(request)) return;
    if (String(res?.playlist?.id) !== id) throw new Error("歌单不存在或身份不匹配");
    wyListDetail.value = res?.playlist;
    page.value.total = res?.playlist.trackCount!!;
  } else {
    const res: any = await getPlaylistDetail({
      source: "kg",
      id: id as string,
      forceRefresh: request.forceRefresh,
      publicOnly: request.publicOnly,
    });
    if (!isCurrentDetailRequest(request)) return;
    if (String(res?.data?.[0]?.global_collection_id) !== id) throw new Error("歌单不存在或身份不匹配");
    kgListDetail.value = res?.data[0];
    page.value.total = kgListDetail.value?.count || 0;
  }
  convertDetail(origin);
};

let initialRawCount = 0;
let wyTrackSessionKey: string | null | undefined;
const seenPlaylistPages = new Set<string>();
function finishLoadedTracks() {
  allTracksLoaded.value = true;
  page.value.total = allSong.value.length;
  if (listDetail.value) listDetail.value = { ...listDetail.value, song_count: allSong.value.length };
}
const getSongList = async (batchSize: number, request: DetailRequest) => {
  const origin = request.origin;
  const snapshot = origin === "local" || isMusicServiceSource(origin);
  const result = snapshot ? { items: localSongCache.value, rawCount: localSongCache.value.length, fingerprint: "" } : await fetchPlaylistTrackPageResult(
    request.id, origin, 0, batchSize, request.forceRefresh, request.publicOnly, wyTrackSessionKey,
  );
  if (!isCurrentDetailRequest(request)) return;
  initialRawCount = result.rawCount;
  if ("totalHint" in result && result.totalHint !== undefined) page.value.total = result.totalHint;
  seenPlaylistPages.clear();
  if (result.rawCount) seenPlaylistPages.add(result.fingerprint);
  if (!snapshot && result.rawCount > batchSize) throw new Error("分页响应异常");
  const unique = [...new Map(result.items.map(song => [song.source + ":" + song.id, song])).values()];
  songList.value = unique;
  allSong.value = unique;
  if (snapshot || result.rawCount < batchSize) finishLoadedTracks();
};

const appendUniqueSongs = (songs: Song[]) => {
  const songKeys = new Set(allSong.value.map((song) => `${song.source}:${song.id}`));
  const newSongs = songs.filter((song) => {
    const key = `${song.source}:${song.id}`;
    if (songKeys.has(key)) return false;
    songKeys.add(key);
    return true;
  });

  if (newSongs.length) {
    allSong.value = [...allSong.value, ...newSongs];
    songList.value = allSong.value;

    // 若当前正在播放此歌单，静默补全播放队列
    if (isPlayingAllFromHere.value && audio.currentSong) {
      const isCurrentInList = allSong.value.some(
        (s) => s.source === audio.currentSong?.source && String(s.id) === String(audio.currentSong?.id)
      );
      if (isCurrentInList) {
        void audio.setPlaylist(newSongs);
      }
    }
  }
};

const playAll = async () => {
  if (allSong.value.length === 0) {
    if (loading.value) {
      message.info("正在加载歌单歌曲，请稍候...");
      return;
    }
    if (page.value.total === 0) {
      message.info("歌单中暂无歌曲");
      return;
    }
  }

  isPlayingAllFromHere.value = true;
  songList.value = allSong.value;
  void playbackCommands.playAll(allSong.value);

  if (!allLoading.value && !allTracksLoaded.value) {
    void loadAll(page.value.size).catch(error => window.$message.error(getUserErrorMessage(error)));
  }
};

function openDetailPage() {
  if (!listDetail.value) return;
  void openPlaylistDetail(router, listDetail.value);
}

const moreOptions = computed(() => {
  const isCollected = Boolean(listDetail.value && collector.containsPlaylist(listDetail.value));
  const canCollect = !!listDetail.value && (!isMusicServiceSource(listDetail.value.source) || runtimeConfig.can(listDetail.value.source, "playlistTracks"));
  return [
    ...(listDetail.value && ["kg", "wy"].includes(listDetail.value.source) ? [{ label: "刷新歌单", key: "refresh", disabled: refreshingPlaylist.value, icon: () => h(RefreshCw, { size: 16 }) }] : []),
    ...(isCollected || canCollect ? [{
      label: isCollected ? "取消收藏" : "收藏",
      key: "collect",
      icon: () =>
        h(CollectIcon, {
          style: {
            width: "16px",
            height: "16px",
            color: isCollected ? "#ff5d6c" : "var(--text-secondary)",
          },
        }),
    }] : []),
    ...(listDetail.value && listDetail.value.source !== "local" && runtimeConfig.can(listDetail.value.source, "playlist")
      ? [{ label: "转为本地歌单", key: "convert", icon: () => h(FolderInput, { size: 16 }) }]
      : []),
    ...(listDetail.value?.source === "local"
      ? [
          { label: "编辑", key: "edit", icon: () => h(SquarePen, { size: 16 }) },
          { label: "删除", key: "delete", icon: () => h(Trash2, { size: 16 }) },
        ]
      : []),
    { label: "详情", key: "detail", icon: () => h(Info, { size: 16 }) },
    ...(listDetail.value && runtimeConfig.can(listDetail.value.source, "share")
      ? [{ label: "分享", key: "share", icon: () => h(Share2, { size: 16 }) }]
      : []),
  ];
});

const toolbarActions = computed<SegmentedActionItem[]>(() => [
  {
    key: "playAll",
    label: `播放全部(${page.value.total}首)`,
    icon: PlayStatic,
    primary: true,
    loading: moreLoading.value,
  },
  {
    key: "batch",
    label: "多选",
    icon: SquarePen,
  },
  {
    key: "more",
    label: "更多",
    icon: EllipsisVertical,
    dropdownOptions: moreOptions.value,
  },
]);

function handleToolbarAction(key: string, event: MouseEvent) {
  if (key === "playAll") void playAll();
  else if (key === "batch") enterPlaylistBatch(event);
}

function handleToolbarDropdownSelect(actionKey: string, optionKey: string) {
  if (actionKey === "more") handleMoreAction(optionKey);
}

function handleMoreAction(key: string) {
  if (key === "collect" && listDetail.value && (collector.containsPlaylist(listDetail.value) || !isMusicServiceSource(listDetail.value.source) || runtimeConfig.can(listDetail.value.source, "playlistTracks"))) void collector.collectList(listDetail.value);
  else if (key === "refresh") void refreshPlaylist();
  else if (key === "convert") conversionVisible.value = true;
  else if (key === "edit" && listDetail.value) editDialogRef.value?.open(listDetail.value);
  else if (key === "delete") deleteCurrentPlaylist();
  else if (key === "detail") openDetailPage();
  else if (key === "share") openShareDialog();
}

function openShareDialog() {
  if (!listDetail.value) return;
  shareDialogRef.value?.openForPlaylist(listDetail.value);
}

let activeLoadAllPromise: Promise<void> | null = null;
const loadAll = async (batchSize: number = page.value.size) => {
  if (allTracksLoaded.value) return;
  if (activeLoadAllPromise) return activeLoadAllPromise;
  const currentVersion = loadVersion.value;
  allLoading.value = true;
  activeLoadAllPromise = (async () => {
    const request = captureDetailRequest();
    try {
      const origin = request.origin;
      if (origin !== "kg" && origin !== "wy") return;
      for (let guard = 0; guard < 10000 && isCurrentDetailRequest(request); guard++) {
        const result = await fetchPlaylistTrackPageResult(request.id, origin, initialRawCount, batchSize, request.forceRefresh, request.publicOnly, wyTrackSessionKey);
        if (!isCurrentDetailRequest(request)) return;
        if (result.rawCount > batchSize || (result.rawCount && seenPlaylistPages.has(result.fingerprint))) throw new Error("重复或异常分页");
        if (result.rawCount) seenPlaylistPages.add(result.fingerprint);
        appendUniqueSongs(result.items);
        initialRawCount += result.rawCount;
        if (result.rawCount < batchSize) { finishLoadedTracks(); return; }
      }
      if (isCurrentDetailRequest(request)) throw new Error("达到分页读取上限");
    } catch (error) {
      if (isCurrentDetailRequest(request)) {
        if (allSong.value.length) {
          partialTracks.value = true;
          finishLoadedTracks();
          window.$message.warning(request.origin === "wy" ? PLAYLIST_ACCOUNT_LOAD_FAILED : "部分曲目读取失败，仍可使用已加载歌曲");
        } else throw error;
      }
    } finally {
      if (currentVersion === loadVersion.value) {
        allLoading.value = false;
        activeLoadAllPromise = null;
      }
    }
  })();
  return activeLoadAllPromise;
};

async function refreshPlaylist() {
  const origin = getDetailOrigin();
  if (refreshingPlaylist.value || (origin !== "kg" && origin !== "wy")) return;
  refreshingPlaylist.value = true;
  forcePlaylistRefresh = true;
  loadVersion.value++;
  const request = captureDetailRequest();
  activeLoadAllPromise = null;
  allLoading.value = false;
  const previous = { detail: listDetail.value, total: page.value.total, kg: kgListDetail.value, wy: wyListDetail.value, complete: allTracksLoaded.value, partial: partialTracks.value };
  try {
    await getListDetail(request);
    if (!isCurrentDetailRequest(request)) return;
    const batchSize = resolveDynamicBatchSize(page.value.total);
    allTracksLoaded.value = false;
    partialTracks.value = false;
    await getSongList(batchSize, request);
    if (!isCurrentDetailRequest(request)) return;
    page.value.size = batchSize;
    if (!allTracksLoaded.value) await loadAll(batchSize);
  } catch (error) {
    if (isCurrentDetailRequest(request)) {
      listDetail.value = previous.detail;
      page.value.total = previous.total;
      kgListDetail.value = previous.kg;
      wyListDetail.value = previous.wy;
      allTracksLoaded.value = previous.complete;
      partialTracks.value = previous.partial;
      message.warning(getUserErrorMessage(error));
    }
  } finally {
    if (isCurrentDetailRequest(request)) {
      refreshingPlaylist.value = false;
      forcePlaylistRefresh = false;
    }
  }
}

const initData = debounce(async () => {
  forcePlaylistRefresh = false;
  refreshingPlaylist.value = false;
  batchMode.value = false;
  songListRef.value?.exitBatch();
  loadVersion.value += 1;
  const request = captureDetailRequest();
  const revision = await captureLibraryRevision();
  if (!isCurrentDetailRequest(request)) return;
  try {
    listDetail.value = undefined;
    kgListDetail.value = undefined;
    wyListDetail.value = undefined;
    loadError.value = "";
    isPlayingAllFromHere.value = false;
    allLoading.value = false;
    allTracksLoaded.value = false;
    partialTracks.value = false;
    activeLoadAllPromise = null;
    initialRawCount = 0;
    allSong.value = [];
    songList.value = [];
    localSongCache.value = [];
    page.value.currentPage = 1;
    page.value.size = 50;
    page.value.total = 0;
    const sessionKey = request.origin === "wy" ? await electronAPI.getPlaylistSessionKey("wy") : undefined;
    if (!isCurrentDetailRequest(request)) return;
    wyTrackSessionKey = sessionKey;
    await getListDetail(request);
    if (!isCurrentDetailRequest(request)) return;
    const batchSize = resolveDynamicBatchSize(page.value.total);
    page.value.size = batchSize;
    await getSongList(batchSize, request);
    if (!isCurrentDetailRequest(request)) return;
    loading.value = false;
    if (!allTracksLoaded.value) {
      setTimeout(() => { if (isCurrentDetailRequest(request) && !allTracksLoaded.value) void loadAll(batchSize).catch(error => window.$message.error(getUserErrorMessage(error))); }, 100);
    }
  } catch (error) {
    if ((request.origin === "local" && !isCurrentLibraryRevision(revision)) || !isCurrentDetailRequest(request)) return;
    listDetail.value = undefined;
    loadError.value = request.origin === "wy" || request.origin === "qq" ? PLAYLIST_ACCOUNT_LOAD_FAILED : getUserErrorMessage(error);
    loading.value = false;
    window.$message.error(loadError.value);
    void electronAPI.reportError(error, { scope: "playlist-detail", action: "load" });
  }
}, 300);

const stopIdentityListener = onLibraryIdentityChanged(() => {
  if (getDetailOrigin() !== "local") return;
  loadVersion.value++;
  listDetail.value = undefined;
  localSongCache.value = [];
  songList.value = [];
  allSong.value = [];
  page.value.total = 0;
  isPlayingAllFromHere.value = false;
  void router.replace({ path: "/mine", query: { tab: "playlist" } });
});
let metadataGeneration = 0;
const stopPlaylistChanges = electronAPI.onMineLibraryChanged(async () => {
  if (getDetailOrigin() !== "local") return;
  const request = captureDetailRequest();
  const revision = await captureLibraryRevision();
  const generation = ++metadataGeneration;
  try {
    const playlists = await listMinePlaylists("local");
    if (generation !== metadataGeneration || !isCurrentLibraryRevision(revision) || !isCurrentDetailRequest(request)) return;
    const playlist = playlists.find(item => item.id === request.id);
    if (playlist) {
      const songs = await listMinePlaylistSongs(request.id);
      if (generation !== metadataGeneration || !isCurrentLibraryRevision(revision) || !isCurrentDetailRequest(request)) return;
      listDetail.value = playlist; localSongCache.value = songs; allSong.value = songs; songList.value = songs; page.value.total = songs.length;
    }
    else { loadVersion.value++; listDetail.value = undefined; songList.value = []; allSong.value = []; localSongCache.value = []; void router.replace({ path: "/mine", query: { tab: "playlist" } }); }
  } catch { /* 保留当前详情；下次成功通知或重新进入时恢复。 */ }
});
onUnmounted(() => { loadVersion.value++; metadataGeneration++; stopIdentityListener(); stopPlaylistChanges(); });

onMounted(async () => {
  loading.value = true;
  initData();
});

const isMini = ref(false);
let listScrollContainer: HTMLElement | null = null;
let savedListScrollTop = 0;

// 列表滚动
const onScroll = (event: Event) => {
  const container = event.target as HTMLElement;
  listScrollContainer = container;
  const scrollTop = container.scrollTop;
  savedListScrollTop = scrollTop;
  isMini.value = true;

  // 检测是否滚动到顶部
  if (scrollTop === 0) {
    onToTop();
  }
};

onDeactivated(() => {
  if (listScrollContainer) {
    savedListScrollTop = listScrollContainer.scrollTop;
  }
});

onActivated(() => {
  const targetScrollTop = savedListScrollTop;
  if (targetScrollTop <= 0) return;

  void nextTick(() => {
    requestAnimationFrame(() => {
      if (listScrollContainer) {
        listScrollContainer.scrollTop = targetScrollTop;
      }
    });
  });
});

// 列表触底
const onToBottom = () => {
  if (loading.value || allLoading.value) return;
  loadSongsInChunks();
};

const loadSongsInChunks = async () => {
  let loadedCount = songList.value.length;

  const loadNextChunk = () => {
    if (loadedCount >= allSong.value.length) return;

    const remaining = allSong.value.length - loadedCount;
    const currentChunkSize = Math.min(VISIBLE_CHUNK_SIZE, remaining);
    const nextChunk = allSong.value.slice(
      loadedCount,
      loadedCount + currentChunkSize
    );

    songList.value = [...songList.value, ...nextChunk];
    loadedCount += currentChunkSize;

    requestAnimationFrame(loadNextChunk);
  };

  requestAnimationFrame(loadNextChunk);
};

const getBackTopTarget = () => {
  return songListRef.value?.getScrollElement() || listScrollContainer || document;
};

// 列表触顶
const onToTop = () => {
  isMini.value = false;
};

watch(
  () => [route.query.id, route.query.origin, route.query.publicOnly],
  async () => {
    if (route.path !== "/playlist/detail") return;
    savedListScrollTop = 0;
    loadVersion.value++;
    listDetail.value = undefined;
    conversionVisible.value = false;
    loading.value = true;
    initData();
  }
);
</script>

<style scoped lang="scss">
.detail-batch-target { min-width: 0; flex: 1; max-height: 100px; overflow-y: auto; }
@keyframes moveUp {
  0% {
    transform: translateY(0);
  }

  100% {
    transform: translateY(-100px);
  }
}

* {
  transition: all 0.4s;
}

.active {
  background-color: var(--surface-control-active) !important;
  border-radius: var(--radius-control);
  box-shadow: var(--shadow-card);
}

.play-list-detail-shell {
  width: 100%;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.play-list-detail-layout {
  margin: 0 auto;
  width: 100%;
  height: 100%;
  max-width: 1400px;
  background: transparent;
  position: relative;
  display: flex;
  flex-direction: column;

  .detail-header {
    width: 100%;
    background: transparent;
    display: flex;
    padding-bottom: 20px;
    position: sticky;
    top: 0;
    z-index: 90;

    .detail-header-left {
      width: 200px;
      height: 100%;
      box-shadow: 0 0 10px 0 rgba(0, 0, 0, 0.1);
      border-radius: var(--radius-control);
      overflow: hidden;

      .detail-header-left-img {
        width: 100%;
        height: 100%;

        img {
          width: 100%;
          height: 100%;
        }
      }
    }

    .detail-header-right {
      flex: 1;
      margin-left: 20px;
      background: transparent;
      display: flex;
      flex-direction: column;

      .list-title {
        height: 60px;
        font-size: 26px;
        font-weight: 600;
        color: var(--text-primary);
      }

      .list-info {
        display: flex;
        flex: 1;
        flex-direction: column;
        position: relative;
        transition: all 0.3s ease-in-out;

        .list-intro {
          height: 35%;
          font-size: 16px;
          color: var(--text-secondary);
          cursor: pointer;
        }

        .list-tag-time {
          height: 30%;
          display: flex;
          align-items: center;
          font-size: 14px;
          color: var(--text-secondary);
        }

        .operate-btn {
          display: flex;
          gap: 10px;
          align-items: center;
          justify-content: space-between;
          position: absolute;
          bottom: 5px;
          left: 0;
          right: 0;
        }
      }
    }
  }

  .scroll-list {
    width: 100%;
    flex: 1;
    min-height: 0;
    overflow: hidden;
  }
}
</style>
