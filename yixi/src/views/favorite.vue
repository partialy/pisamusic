<template>
  <div ref="favoriteScrollRef" class="favorite-page">
    <div class="favorite-header" :class="{ collapsed: isHeaderCollapsed }">
      <h1>我的收藏</h1>
      <div class="favorite-tabs">
        <button
          class="tab-btn"
          :class="{ active: activeTab === 'songs' }"
          @click="switchFavoriteTab('songs')"
        >
          单曲 <span>{{ songs.length }}</span>
        </button>
        <button
          class="tab-btn"
          :class="{ active: activeTab === 'playlists' }"
          @click="switchFavoriteTab('playlists')"
        >
          歌单 <span>{{ playlists.length }}</span>
        </button>
        <button
          class="tab-btn"
          :class="{ active: activeTab === 'artists' }"
          @click="switchFavoriteTab('artists')"
        >
          收藏歌手 <span>{{ favoriteArtists.length }}</span>
        </button>
        <button
          v-for="tp in THIRD_PARTY_TAB_META"
          :key="tp.source"
          class="tab-btn tab-btn--source"
          :class="{ active: activeTab === tp.source }"
          :style="activeTab === tp.source ? { color: tp.color } : undefined"
          @click="switchFavoriteTab(tp.source)"
        >
          <i class="tab-source-dot" :style="{ background: tp.color }" aria-hidden="true" />
          {{ tp.label }}
          <span v-if="tpSummary(tp.source).loggedIn && tpSummary(tp.source).hasSynced">
            {{ tpSummary(tp.source).songCount }}
          </span>
        </button>
      </div>
    </div>

    <div class="toolbar batch-operation-toolbar">
      <div class="toolbar-left">
        <BatchSegmentedActions
          v-show="!isBatchMode && showDefaultActions"
          data-batch-trigger
          always-show-label
          aria-label="收藏操作"
          :actions="defaultActions"
          @action="handleDefaultAction"
        />
        <div ref="batchToolbarTarget" v-show="isBatchMode" class="favorite-batch-target">
          <template v-if="isBatchMode && activeTab === 'playlists'">
            <BatchSegmentedActions :actions="playlistActions" @action="handlePlaylistAction" />
            <span class="selected-count">已选择 {{ selectedKeys.size }} 个歌单</span>
          </template>
        </div>
        <LibrarySortMenu
          v-if="activeTab === 'songs'"
          :mode="sortState.mode"
          :disabled="sortDisabled || !songs.length"
          @select="choose"
        />
        <template v-else-if="activeThirdPartySource && currentTpSnapshot?.loggedIn">
          <LibrarySortMenu
            hide-manual
            :mode="thirdPartyFavStore.sortModes[activeThirdPartySource]"
            :disabled="!currentTpRawSongs.length"
            @select="(mode) => thirdPartyFavStore.setSortMode(activeThirdPartySource!, mode)"
          />
          <n-button
            round
            quaternary
            :loading="thirdPartyFavStore.refreshing[activeThirdPartySource]"
            :title="tpRefreshTooltip"
            @click="handleManualRefreshThirdParty(activeThirdPartySource)"
          >
            <template #icon><n-icon :component="RefreshCw" /></template>
            刷新
          </n-button>
          <span v-if="currentTpSnapshot.expired" class="tp-expired-inline">
            凭证已过期
            <n-button text type="primary" size="small" @click="openThirdPartyLogin(activeThirdPartySource)">
              重新登录
            </n-button>
          </span>
        </template>
      </div>
      <ExpandableSearchInput v-model:value="searchKey" />
    </div>

    <div class="favorite-content" @wheel.passive="handleScrollableContentWheel">
      <Transition :name="tabTransitionName" mode="out-in">
        <div v-if="activeTab === 'songs'" key="songs" class="favorite-tab-panel">
          <SongList
            v-if="songs.length || isBatchMode"
            ref="songListRef"
            batch-external
            :batch-toolbar-target="batchToolbarTarget"
            @batch-mode-change="isBatchMode = $event"
            :songs="songs"
            :search-key="searchKey"
            :min-size="64"
            batch-enabled
            batch-context="favorites"
            :sortable="!sortDisabled"
            @reorder="reorder"
            show-footer
            show-header
            @scroll="handleScrollableContentScroll"
            @scroll-to-top="handleScrollableContentTop"
          />
          <n-empty v-else class="empty-state" description="暂无收藏内容" />
        </div>

        <div v-else-if="activeTab === 'playlists'" key="playlists" class="favorite-tab-panel">
          <div
            v-if="filteredPlaylists.length || isBatchMode"
            class="favorite-playlist-scroll"
            @scroll.passive="handleScrollableContentScroll"
          >
            <PlaylistCollect
              :playlist="filteredPlaylists"
              :selectable="isBatchMode"
              :selected-keys="selectedKeys"
              @toggle-select="toggleSelectPlaylist"
              @context-select="openPlaylistBatchContext"
            />
            <ListEndState v-if="filteredPlaylists.length" />
          </div>
          <n-empty v-else class="empty-state" description="暂无收藏歌单" />
        </div>

        <div v-else-if="activeTab === 'artists'" key="artists" class="favorite-tab-panel">
          <div
            v-if="filteredArtists.length"
            class="favorite-artists-scroll"
            @scroll.passive="handleScrollableContentScroll"
          >
            <div class="favorite-artists-list">
              <div
                v-for="artist in filteredArtists"
                :key="`${artist.source}:${artist.artistId}`"
                class="favorite-artist-row"
                @click="handleOpenFavoriteArtist(artist)"
              >
                <img
                  class="favorite-artist-avatar"
                  :src="resolveArtistImageUrl(artist.avatarUrl, 240) || defaultArtistImg"
                  :alt="artist.name"
                  loading="lazy"
                  @error="handleArtistAvatarError"
                />
                <div class="favorite-artist-info">
                  <div class="favorite-artist-name-line">
                    <span class="favorite-artist-name">{{ artist.name }}</span>
                    <span
                      class="favorite-artist-badge"
                      :style="{
                        color: getSourceTagColor(artist.source),
                        borderColor: getSourceTagColor(artist.source),
                      }"
                    >
                      {{ getSourceTagLabel(artist.source) }}
                    </span>
                  </div>
                </div>
                <n-button
                  size="small"
                  round
                  secondary
                  @click.stop="handleUnfavoriteArtist(artist)"
                >
                  <template #icon>
                    <n-icon :component="Heart" :size="14" style="color: #ff5d6c; fill: #ff5d6c" />
                  </template>
                  取消收藏
                </n-button>
              </div>
            </div>
            <ListEndState compact />
          </div>
          <n-empty v-else class="empty-state" description="暂无收藏歌手" />
        </div>

        <div
          v-else-if="activeThirdPartySource"
          :key="`tp-${activeThirdPartySource}`"
          class="favorite-tab-panel"
        >
          <div v-if="!currentTpSnapshot?.loggedIn" class="tp-empty-card">
            <n-empty :description="`尚未登录${currentTpMeta?.name ?? ''}账号，登录后可同步红心收藏`">
              <template #extra>
                <n-button type="primary" round @click="openThirdPartyLogin(activeThirdPartySource)">
                  <template #icon><n-icon :component="LogIn" /></template>
                  登录{{ currentTpMeta?.name }}
                </n-button>
              </template>
            </n-empty>
          </div>

          <div
            v-else-if="currentTpSnapshot.expired && !currentTpRawSongs.length"
            class="tp-empty-card"
          >
            <n-empty :description="`${currentTpMeta?.name ?? ''}登录凭证已过期，请重新登录后同步红心收藏`">
              <template #extra>
                <n-button type="primary" round @click="openThirdPartyLogin(activeThirdPartySource)">
                  <template #icon><n-icon :component="LogIn" /></template>
                  重新登录{{ currentTpMeta?.name }}
                </n-button>
              </template>
            </n-empty>
          </div>

          <div
            v-else-if="(thirdPartyFavStore.loading[activeThirdPartySource] || thirdPartyFavStore.refreshing[activeThirdPartySource]) && !currentTpRawSongs.length"
            class="tp-empty-card"
          >
            <n-spin size="medium">
              <template #description>正在同步{{ currentTpMeta?.name }}红心收藏…</template>
            </n-spin>
          </div>

          <SongList
            v-else-if="currentTpSortedSongs.length || isBatchMode"
            ref="songListRef"
            batch-external
            :batch-toolbar-target="batchToolbarTarget"
            @batch-mode-change="isBatchMode = $event"
            :songs="currentTpSortedSongs"
            :search-key="searchKey"
            :min-size="64"
            batch-enabled
            batch-context="songs"
            show-footer
            show-header
            @scroll="handleScrollableContentScroll"
            @scroll-to-top="handleScrollableContentTop"
          />

          <div v-else class="tp-empty-card">
            <n-empty
              :description="
                thirdPartyFavStore.errors[activeThirdPartySource] ||
                `暂无${currentTpMeta?.name ?? ''}红心收藏`
              "
            >
              <template #extra>
                <n-button
                  round
                  secondary
                  :loading="thirdPartyFavStore.refreshing[activeThirdPartySource]"
                  @click="handleManualRefreshThirdParty(activeThirdPartySource)"
                >
                  <template #icon><n-icon :component="RefreshCw" /></template>
                  立即同步
                </n-button>
              </template>
            </n-empty>
          </div>
        </div>
      </Transition>
    </div>
    <AppConfirmDialog ref="confirmDialogRef" />
    <n-dropdown
      :show="playlistBatchMenu.show"
      :x="playlistBatchMenu.x"
      :y="playlistBatchMenu.y"
      trigger="manual"
      :options="[{ key: 'remove', label: '取消收藏所选歌单' }]"
      @clickoutside="playlistBatchMenu.show = false"
      @select="playlistBatchMenu.show = false; handleBatchDelete()"
    />
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, h, onActivated, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";

defineOptions({ name: "FavoriteView" });
import { NButton, NDropdown, NEmpty, NIcon, NSpin } from "naive-ui";
import { SquarePen, Play, Trash2, ListChecks, ArrowLeftRight, LogOut, Square, Heart, RefreshCw, LogIn } from "lucide-vue-next";
import { storeToRefs } from "pinia";
import defaultArtistImg from "@/assets/images/artist.jpg";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import ListEndState from "@/components/common/ListEndState.vue";
import PlaylistCollect from "@/components/list/PlaylistCollect.vue";
import { useBatchToolbarMorph } from "@/composables/useBatchToolbarMorph";
import BatchSegmentedActions, { type SegmentedActionItem } from "@/components/batch/BatchSegmentedActions.vue";
import LibrarySortMenu from "@/components/list/LibrarySortMenu.vue";
import { useLibrarySort } from "@/composables/useLibrarySort";
import { sortLibraryTracks } from "@/utils/librarySort";
import SongList from "@/components/list/SongList.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import ThirdPartyLoginModal from "@/components/setting/account/ThirdPartyLoginModal.vue";
import { useCollectStore, useFavoriteArtistsStore, useThirdPartyFavoritesStore, useThemeStore } from "@/store";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useCollapsiblePageHeader } from "@/composables/useCollapsiblePageHeader";
import { useKeepAliveScroll } from "@/composables/useKeepAliveScroll";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { navigateToArtist, resolveArtistImageUrl } from "@/composables/useArtistNavigation";
import { getSourceTagColor, getSourceTagLabel, getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import { getPageTransitionMeta } from "@/theme/pageTransitionOptions";
import type { FavoriteArtistItem } from "@/types/artist";
import type { CommonPlaylist, Song } from "@/types/song";
import type { ThirdPartyFavoriteSource } from "@/types/thirdPartyFavorites";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { runBatchAction } from "@/batch/BatchActionCoordinator";
import { useBatchSelection } from "@/composables/useBatchSelection";
import electronAPI from "@/utils/electron";

type FavoriteTab = "songs" | "playlists" | "artists" | ThirdPartyFavoriteSource;

const THIRD_PARTY_TAB_META: readonly {
  source: ThirdPartyFavoriteSource;
  label: string;
  name: string;
  color: string;
}[] = [
  { source: "kg", label: "KG", name: getSourceDisplayName("kg"), color: "#2d8cf0" },
  { source: "wy", label: "WY", name: getSourceDisplayName("wy"), color: "#ec4141" },
  { source: "qq", label: "QQ", name: getSourceDisplayName("qq"), color: "#31c27c" },
];

const VALID_TABS = new Set<FavoriteTab>(["songs", "playlists", "artists", "kg", "wy", "qq"]);

const favoriteScrollRef = ref<HTMLElement | null>(null);
useKeepAliveScroll(favoriteScrollRef);

const route = useRoute();
const router = useRouter();
const playbackCommands = usePlaybackCommands();
const collector = useCollectStore();
const favoriteArtistsStore = useFavoriteArtistsStore();
const thirdPartyFavStore = useThirdPartyFavoritesStore();
const themeStore = useThemeStore();
const { refreshCookieAccountStatus } = useCookieAccountStatus();

const tabTransitionName = computed(
  () => getPageTransitionMeta(themeStore.pageTransition).transitionName || undefined,
);

const { songs, playlists } = storeToRefs(collector);
const { state: sortState, disabled: sortDisabled, choose, reorder } = useLibrarySort(() => "favorites", () => songs.value);
const { artists: favoriteArtists } = storeToRefs(favoriteArtistsStore);

const activeTab = ref<FavoriteTab>("songs");
const activeThirdPartySource = computed<ThirdPartyFavoriteSource | null>(() =>
  activeTab.value === "kg" || activeTab.value === "wy" || activeTab.value === "qq"
    ? activeTab.value
    : null,
);
const currentTpMeta = computed(() =>
  activeThirdPartySource.value
    ? THIRD_PARTY_TAB_META.find((item) => item.source === activeThirdPartySource.value) ?? null
    : null,
);
const currentTpSnapshot = computed(() =>
  activeThirdPartySource.value ? thirdPartyFavStore.snapshots[activeThirdPartySource.value] : null,
);
const currentTpRawSongs = computed<Song[]>(() => currentTpSnapshot.value?.songs ?? []);
const currentTpSortedSongs = computed<Song[]>(() => {
  const source = activeThirdPartySource.value;
  if (!source) return [];
  const mode = thirdPartyFavStore.sortModes[source];
  if (mode === "default") return currentTpRawSongs.value;
  return sortLibraryTracks(
    currentTpRawSongs.value,
    { mode, orderedKeys: [], revision: "" },
    (song) => song,
  );
});

function tpSummary(source: ThirdPartyFavoriteSource) {
  return thirdPartyFavStore.summaries[source];
}

const tpRefreshTooltip = computed(() => {
  const snap = currentTpSnapshot.value;
  if (!snap || !snap.lastRefreshedAt) return "立即同步红心收藏";
  const d = new Date(snap.lastRefreshedAt);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `上次同步：${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}，点击立即刷新`;
});

function syncFavoriteTabFromRoute() {
  const raw = Array.isArray(route.query.tab) ? route.query.tab[0] : route.query.tab;
  if (typeof raw === "string" && VALID_TABS.has(raw as FavoriteTab)) {
    switchFavoriteTab(raw as FavoriteTab);
  }
}
watch(() => route.query.tab, syncFavoriteTabFromRoute, { immediate: true });
onActivated(() => {
  syncFavoriteTabFromRoute();
  void thirdPartyFavStore.loadSummaries();
  if (activeThirdPartySource.value) {
    void ensureThirdPartyLoaded(activeThirdPartySource.value);
  }
});

const searchKey = ref("");
const isBatchMode = ref(false);
const batchToolbarTarget = ref<HTMLElement | null>(null);
const batchMorph = useBatchToolbarMorph(isBatchMode, batchToolbarTarget);
const songListRef = ref<InstanceType<typeof SongList> | null>(null);
const selectedKeys = ref<Set<string>>(new Set());
const isBatchDeleting = ref(false);
const playlistBatchMenu = ref({ show: false, x: 0, y: 0 });
let deleteController: AbortController | undefined;
const stopIdentity = onLibraryIdentityChanged(() => {
  deleteController?.abort();
  selectedKeys.value = new Set();
  isBatchMode.value = false;
  playlistBatchMenu.value.show = false;
  void thirdPartyFavStore.loadSummaries();
});
onBeforeUnmount(() => {
  deleteController?.abort();
  stopIdentity();
});

const confirmDialogRef = ref<InstanceType<typeof AppConfirmDialog> | null>(null);

const {
  isHeaderCollapsed,
  expandHeader,
  handleScrollableContentScroll,
  handleScrollableContentTop,
  handleScrollableContentWheel,
} = useCollapsiblePageHeader();

const normalizedSearch = computed(() => searchKey.value.trim().toLowerCase());

const filteredSongs = computed(() => {
  const keyword = normalizedSearch.value;
  if (!keyword) return songs.value;
  return songs.value.filter((song) =>
    [song.name, song.singer, song.album]
      .filter(Boolean)
      .some((text) => text.toLowerCase().includes(keyword)),
  );
});

const filteredThirdPartySongs = computed(() => {
  const keyword = normalizedSearch.value;
  if (!keyword) return currentTpSortedSongs.value;
  return currentTpSortedSongs.value.filter((song) =>
    [song.name, song.singer, song.album]
      .filter(Boolean)
      .some((text) => text.toLowerCase().includes(keyword)),
  );
});

const filteredPlaylists = computed(() => {
  const keyword = normalizedSearch.value;
  if (!keyword) return playlists.value;
  return playlists.value.filter((playlist) =>
    [playlist.name, playlist.desc, playlist.source]
      .filter(Boolean)
      .some((text) => String(text).toLowerCase().includes(keyword)),
  );
});

const filteredArtists = computed(() => {
  const keyword = normalizedSearch.value;
  if (!keyword) return favoriteArtists.value;
  return favoriteArtists.value.filter((artist) =>
    [artist.name, artist.source]
      .filter(Boolean)
      .some((text) => String(text).toLowerCase().includes(keyword)),
  );
});

const currentItemsCount = computed(() => {
  if (activeTab.value === "songs") return filteredSongs.value.length;
  if (activeTab.value === "playlists") return filteredPlaylists.value.length;
  if (activeTab.value === "artists") return filteredArtists.value.length;
  return filteredThirdPartySongs.value.length;
});

const showDefaultActions = computed(() => {
  if (activeTab.value === "artists") return false;
  if (activeThirdPartySource.value) return Boolean(currentTpSnapshot.value?.loggedIn);
  return true;
});

const playlistSelection = useBatchSelection(playlists, filteredPlaylists, selectedKeys);
watch(playlists, (items) => {
  const available = new Set(items.map((item) => `${item.source}:${item.id}`));
  selectedKeys.value = new Set([...selectedKeys.value].filter((key) => available.has(key)));
});

const defaultActions = computed<SegmentedActionItem[]>(() => {
  const items: SegmentedActionItem[] = [];
  if (activeTab.value === "songs" || activeThirdPartySource.value) {
    items.push({
      key: "playAll",
      label: "播放全部",
      icon: Play,
      primary: true,
      disabled: !currentItemsCount.value,
    });
  }
  items.push({
    key: "batch",
    label: "多选",
    icon: SquarePen,
    disabled: !currentItemsCount.value,
  });
  return items;
});

function handleDefaultAction(key: string, event: MouseEvent) {
  if (key === "playAll") playAll();
  else if (key === "batch") enterBatchMode(event);
}

const playlistActions = computed(() => [
  { key: "all", label: "全选", icon: ListChecks, disabled: isBatchDeleting.value },
  { key: "invert", label: "反选", icon: ArrowLeftRight, disabled: isBatchDeleting.value },
  { key: "remove", label: "移除", icon: Trash2, disabled: !selectedKeys.value.size || isBatchDeleting.value },
  { key: "exit", label: isBatchDeleting.value ? "停止后续操作" : "退出", icon: isBatchDeleting.value ? Square : LogOut },
]);
function handlePlaylistAction(key: string) {
  if (key === "exit") {
    if (isBatchDeleting.value) deleteController?.abort();
    else exitBatchMode();
    return;
  }
  if (isBatchDeleting.value) return;
  if (key === "all") playlistSelection.selectVisible(true);
  else if (key === "invert") playlistSelection.invertVisible();
  else if (key === "remove") void handleBatchDelete();
}

function enterBatchMode(event: MouseEvent) {
  batchMorph.captureOrigin(event);
  if (activeTab.value === "songs" || activeThirdPartySource.value) {
    void songListRef.value?.enterBatch();
    return;
  }
  isBatchMode.value = true;
  playlistSelection.clear();
}

function exitBatchMode() {
  songListRef.value?.exitBatch();
  isBatchMode.value = false;
  playlistSelection.clear();
  playlistBatchMenu.value.show = false;
}

function toggleSelectPlaylist(playlist: CommonPlaylist, event?: MouseEvent) {
  if (!isBatchDeleting.value) playlistSelection.toggle(playlist, event);
}
function openPlaylistBatchContext(playlist: CommonPlaylist, event: MouseEvent) {
  if (isBatchDeleting.value) return;
  playlistSelection.selectForContext(playlist);
  playlistBatchMenu.value = { show: true, x: event.clientX, y: event.clientY };
}

async function handleBatchDelete() {
  if (isBatchDeleting.value) return;
  const revision = await captureLibraryRevision();
  const targets = JSON.parse(
    JSON.stringify(playlists.value.filter((p) => selectedKeys.value.has(`${p.source}:${p.id}`))),
  ) as CommonPlaylist[];
  const count = targets.length;
  if (!count) return;
  const typeText = activeTab.value === "songs" ? "首歌曲" : "个歌单";

  const confirmed = await confirmDialogRef.value?.open({
    title: "提示",
    content: `确定要执行此操作吗？将取消收藏选中的 ${count} ${typeText}，执行后将无法撤回。`,
    confirmText: "确认",
    cancelText: "取消",
    confirmColor: "#ff4d4f",
  });

  if (!confirmed || !isCurrentLibraryRevision(revision)) return;

  isBatchDeleting.value = true;
  deleteController = new AbortController();
  try {
    const result = await runBatchAction(
      targets,
      async (playlist) => {
        if (!isCurrentLibraryRevision(revision)) throw new Error("账号已变化");
        const payload = { source: playlist.source, id: playlist.id, identityRevision: revision };
        return (await electronAPI.removeFavoritePlaylist(payload)) ? "succeeded" : "skipped";
      },
      { signal: deleteController.signal },
    );
    if (!isCurrentLibraryRevision(revision)) return;
    await collector.reload();
    window.$message?.info?.(
      `已取消 ${result.succeeded} 个，跳过 ${result.skipped} 个，失败 ${result.failed} 个，未执行 ${result.unexecuted} 个`,
    );
    playlistBatchMenu.value.show = false;
  } catch (error: unknown) {
    window.$message?.error?.(getUserErrorMessage(error));
  } finally {
    isBatchDeleting.value = false;
  }
}

function playAll() {
  const list = activeThirdPartySource.value ? filteredThirdPartySongs.value : filteredSongs.value;
  if (!list.length) return;
  playbackCommands.playAll(list);
}

async function ensureThirdPartyLoaded(source: ThirdPartyFavoriteSource) {
  const snap = await thirdPartyFavStore.loadSnapshot(source);
  if (snap.loggedIn && !snap.expired) {
    void thirdPartyFavStore.refreshIfDue(source);
  }
}

async function handleManualRefreshThirdParty(source: ThirdPartyFavoriteSource) {
  const outcome = await thirdPartyFavStore.refreshNow(source);
  if (outcome.skipped) return;
  if (!outcome.ok) {
    if (outcome.authExpired) {
      window.$message?.warning?.(outcome.error || "登录凭证已过期，请重新登录");
    } else {
      window.$message?.error?.(getUserErrorMessage(outcome.error || "刷新红心收藏失败"));
    }
    return;
  }
  const r = outcome.result;
  if (!r) return;
  if (r.changed) {
    window.$message?.success?.(
      `已同步 ${r.totalCount} 首（新增 ${r.addedCount}，更新 ${r.updatedCount}，移除 ${r.removedCount}）`,
    );
  } else {
    window.$message?.success?.(`已是最新，共 ${r.totalCount} 首`);
  }
}

function openThirdPartyLogin(source: ThirdPartyFavoriteSource) {
  const meta = THIRD_PARTY_TAB_META.find((item) => item.source === source);
  const modal = window.$modal.create({
    title: `登录${meta?.name ?? ""}`,
    preset: "dialog",
    closable: true,
    content: () =>
      h(ThirdPartyLoginModal, {
        source,
        onSuccess: () => {
          modal.destroy();
          if (source === "kg" || source === "wy") {
            void refreshCookieAccountStatus(source, true);
          }
          void handleManualRefreshThirdParty(source);
        },
      }),
    show: true,
    style: { borderRadius: "var(--radius-control)" },
    closeOnEsc: true,
  });
}

function switchFavoriteTab(tab: FavoriteTab) {
  if (isBatchDeleting.value) return;
  if (activeTab.value !== tab) {
    batchMorph.reset();
    exitBatchMode();
  }
  activeTab.value = tab;
  if (tab === "artists" && !favoriteArtistsStore.loaded) {
    void favoriteArtistsStore.initStore();
  } else if (tab === "kg" || tab === "wy" || tab === "qq") {
    void ensureThirdPartyLoaded(tab);
  }
  expandHeader();
}

function handleOpenFavoriteArtist(artist: FavoriteArtistItem) {
  void navigateToArtist(router, {
    source: artist.source,
    id: artist.artistId,
    name: artist.name,
    avatarUrl: artist.avatarUrl || undefined,
  });
}

async function handleUnfavoriteArtist(artist: FavoriteArtistItem) {
  await favoriteArtistsStore.removeFavorite(artist.source, artist.artistId);
}

function handleArtistAvatarError(event: Event) {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultArtistImg) {
    target.src = defaultArtistImg;
  }
}

onMounted(() => {
  if (!favoriteArtistsStore.loaded) {
    void favoriteArtistsStore.initStore();
  }
  void thirdPartyFavStore.initStore();
  if (activeThirdPartySource.value) {
    void ensureThirdPartyLoaded(activeThirdPartySource.value);
  }
});

watch(searchKey, () => {
  expandHeader();
});
</script>

<style lang="scss" scoped>
.favorite-batch-target { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.selected-count { color: var(--text-secondary); font-size: 12px; white-space: nowrap; }
.toolbar-left { min-width: 0; flex-wrap: wrap; }
.favorite-page {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  color: var(--text-primary);
}

.favorite-header {
  max-height: 120px;
  overflow: hidden;
  opacity: 1;
  transform: translateY(0);
  transition:
    max-height 0.28s ease,
    opacity 0.2s ease,
    transform 0.28s ease;

  &.collapsed {
    max-height: 0;
    opacity: 0;
    transform: translateY(-10px);
    pointer-events: none;
  }

  h1 {
    margin: 0 0 22px;
    font-size: 30px;
    font-weight: 800;
    letter-spacing: 0;
    color: var(--text-primary);
  }
}

.favorite-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 32px;
  margin-bottom: 26px;
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--text-secondary);
  font-size: 18px;
  cursor: pointer;
  transition: color 0.2s ease;

  span {
    margin-left: 4px;
    font-size: 14px;
    font-variant-numeric: tabular-nums;
  }

  &:hover {
    color: var(--color-primary-hover);
  }

  &.active {
    color: var(--color-primary);
    font-weight: 600;
  }
}

.tab-btn--source {
  gap: 6px;
}

.tab-source-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
  opacity: 0.85;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 22px;
  gap: 16px;

  .toolbar-left {
    display: flex;
    align-items: center;
    gap: 14px;

    &.batch-actions {
      display: flex;
      align-items: center;
      gap: 20px;

      .selected-count {
        font-size: 14px;
        color: var(--color-text-secondary);

        strong {
          color: var(--color-primary);
          font-weight: 700;
        }
      }
    }
  }

  .toolbar-right {
    display: flex;
    align-items: center;
    gap: 12px;
  }
}

.tp-expired-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.favorite-content {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.favorite-tab-panel {
  width: 100%;
  height: 100%;
  min-height: 0;
}

.favorite-playlist-scroll,
.favorite-artists-scroll {
  height: 100%;
  overflow-y: auto;
}

.favorite-artists-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-bottom: 12px;
}

.favorite-artist-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    border-color: var(--border-default);
  }
}

.favorite-artist-avatar {
  width: 50px;
  height: 50px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
  background: var(--surface-skeleton);
}

.favorite-artist-info {
  flex: 1;
  min-width: 0;
}

.favorite-artist-name-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.favorite-artist-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.favorite-artist-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 18px;
  padding: 0 5px;
  border-radius: 4px;
  border: 1px solid currentColor;
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
  flex-shrink: 0;
}

.empty-state,
.tp-empty-card {
  height: 100%;
  display: flex;
  justify-content: center;
  align-items: center;
}
</style>
