<template>
  <div class="search-container">
    <div class="title-info">
      <div class="title-left">
        <strong class="keywords-text">{{ keywords }}</strong>
        <span class="keywords-description">的搜索结果</span>
      </div>
      <div class="origin-select">
        <n-select
          style="width: 112px"
          v-model:value="origin"
          :options="originOptions"
          :render-label="renderOriginLabel"
          @update:value="handleChangeOrigin" />
        <n-select
          style="width: 86px"
          v-model:value="searchType"
          :options="searchTypeOptions"
          @update:value="handleChangeType" />
      </div>
    </div>

    <div ref="resultListRef" class="result-list" @scroll.passive="handleResultScroll">
      <SongList
        v-show="change"
        v-if="searchType === 'song'"
        :loading="searchLoading"
        :songs="songList"
        play-mode="append"
        show-footer
        show-header
        :has-more="hasMore"
        @scroll-to-bottom="handleToBottom" />

      <template v-else-if="searchType === 'playlist'">
        <PlaylistCollect
          style="margin-top: 1rem"
          :playlist="playlist"
          :loading="playlistLoading" />
        <ListEndState v-if="!playlistLoading && playlist.length" />
      </template>

      <div v-else-if="searchType === 'artist'" class="artist-search-panel">
        <div v-if="artistLoading && !artistList.length" class="artist-skeleton-list">
          <div v-for="i in 8" :key="i" class="artist-skeleton-row">
            <n-skeleton circle height="52px" width="52px" />
            <div class="artist-skeleton-meta">
              <n-skeleton text width="180px" />
              <n-skeleton text width="120px" />
            </div>
          </div>
        </div>
        <template v-else-if="artistList.length">
          <div class="artist-result-list">
            <button
              v-for="item in artistList"
              :key="`${item.ref.source}:${item.ref.id}`"
              type="button"
              class="artist-result-row"
              @click="handleOpenArtist(item)"
            >
              <img
                class="artist-result-avatar"
                :src="resolveArtistImageUrl(item.ref.avatarUrl, 240) || defaultArtistImg"
                :alt="item.ref.name"
                loading="lazy"
                @error="handleArtistAvatarError"
              />
              <div class="artist-result-info">
                <div class="artist-result-name-line">
                  <span class="artist-result-name">{{ item.ref.name }}</span>
                  <span
                    class="artist-source-badge"
                    :style="{
                      color: getSourceTagColor(item.ref.source),
                      borderColor: getSourceTagColor(item.ref.source),
                    }"
                  >
                    {{ getSourceTagLabel(item.ref.source) }}
                  </span>
                </div>
                <div v-if="formatArtistStats(item.stats)" class="artist-result-stats">
                  {{ formatArtistStats(item.stats) }}
                </div>
              </div>
              <ChevronRight :size="18" class="artist-result-arrow" />
            </button>
          </div>
          <div v-if="artistHasMore" class="artist-load-more">
            <n-button
              size="small"
              round
              secondary
              :loading="artistMoreLoading"
              @click="loadMoreArtists"
            >
              加载更多歌手
            </n-button>
          </div>
          <ListEndState v-else compact />
        </template>
        <n-empty v-else class="artist-empty" description="未找到相关歌手" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, h, nextTick, onMounted, reactive, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useKeepAliveScroll } from "@/composables/useKeepAliveScroll";
import { NButton, NEmpty, NSelect, NSkeleton, NTag, type SelectOption } from "naive-ui";
import { ChevronRight } from "lucide-vue-next";
import defaultArtistImg from "@/assets/images/artist.jpg";
import type { CommonPlaylist, Song } from "../types/song";
import {
  ARTIST_SOURCES,
  isArtistSource,
  type ArtistSource,
  type ArtistSummary,
} from "@/types/artist";
import { convertor } from "../utils/convertor";
import { searchMusic, searchPlaylists } from "@/utils/api/musicAPI";
import { searchArtists } from "@/utils/api/artistAPI";
import { useRuntimeConfigStore, useSettingStore } from "@/store";
import {
  formatArtistStats,
  navigateToArtist,
  resolveArtistImageUrl,
} from "@/composables/useArtistNavigation";
import {
  TRIAL_MUSIC_SOURCES,
  MUSIC_SERVICE_SOURCES,
  isMusicServiceSource,
  getSourceTagColor,
  getSourceTagLabel,
  type OnlineMusicSource,
} from "@/musicQuality/musicSourceRuntime";
import type {
  WYCloudSearchListItem,
  WYCloudSearchListResponse,
} from "@/utils/webapi/types/WY/WYCloudSearchList";

import ListEndState from "@/components/common/ListEndState.vue";
import PlaylistCollect from "@/components/list/PlaylistCollect.vue";
import SongList from "@/components/list/SongList.vue";

defineOptions({ name: "SearchView" });

const resultListRef = ref<HTMLElement | null>(null);
useKeepAliveScroll(resultListRef);

type SearchOriginKey = Exclude<OnlineMusicSource, "cloud"> | "kw:ms";
type PlaylistOrigin = Exclude<SearchOriginKey, "kw:ms" | "kg-lite">;
type SearchType = "song" | "playlist" | "artist";
type OriginOptionItem = {
  label: string;
  value: SearchOriginKey;
  tag: string;
  color: string;
  trialLabel: string | null;
};

const SEARCH_PAGE_SIZE = 20;

const route = useRoute();
const router = useRouter();
const runtimeConfig = useRuntimeConfigStore();
const settingStore = useSettingStore();

const keywords = ref("");
const origin = ref<SearchOriginKey>("kg");
const searchType = ref<SearchType>("song");

const songOriginOptions = computed<OriginOptionItem[]>(() => {
  const options: OriginOptionItem[] = [];
  if (runtimeConfig.can("kg", "search")) {
    const tag = getSourceTagLabel("kg");
    options.push({
      value: "kg",
      label: tag,
      tag,
      color: getSourceTagColor("kg"),
      trialLabel: runtimeConfig.trialLabel("kg"),
    });
  }
  if (runtimeConfig.can("kg-lite", "search")) {
    const tag = getSourceTagLabel("kg-lite");
    options.push({
      value: "kg-lite",
      label: tag,
      tag,
      color: getSourceTagColor("kg-lite"),
      trialLabel: runtimeConfig.trialLabel("kg-lite"),
    });
  }
  if (runtimeConfig.can("wy", "search")) {
    const tag = getSourceTagLabel("wy");
    options.push({
      value: "wy",
      label: tag,
      tag,
      color: getSourceTagColor("wy"),
      trialLabel: runtimeConfig.trialLabel("wy"),
    });
  }
  if (runtimeConfig.can("kw", "search")) {
    const kuwo = runtimeConfig.kuwoRoutes();
    if (kuwo.legacySearch) {
      options.push({
        value: "kw",
        label: "W",
        tag: "W",
        color: getSourceTagColor("kw"),
        trialLabel: null,
      });
    }
    if (kuwo.musicServiceSearch) {
      options.push({
        value: "kw:ms",
        label: "WN",
        tag: "WN",
        color: getSourceTagColor("kw"),
        trialLabel: runtimeConfig.trialLabel("kw", "新"),
      });
    }
  }
  for (const source of TRIAL_MUSIC_SOURCES) {
    if (!runtimeConfig.can(source, "search")) continue;
    const tag = getSourceTagLabel(source);
    options.push({
      value: source,
      label: tag,
      tag,
      color: getSourceTagColor(source),
      trialLabel: runtimeConfig.trialLabel(source),
    });
  }
  return options;
});

const isPlaylistOrigin = (value: string): value is PlaylistOrigin => {
  return value === "kg" || value === "wy"
    ? runtimeConfig.can(value, "playlist")
    : isMusicServiceSource(value) &&
        runtimeConfig.can(value, "playlistSearch") &&
        runtimeConfig.can(value, "playlistTracks");
};

const playlistOriginOptions = computed<OriginOptionItem[]>(() => {
  return (["kg", "wy", ...MUSIC_SERVICE_SOURCES] as PlaylistOrigin[])
    .filter(isPlaylistOrigin)
    .map((source) => ({
      value: source,
      label: getSourceTagLabel(source),
      tag: getSourceTagLabel(source),
      color: getSourceTagColor(source),
      trialLabel: runtimeConfig.trialLabel(source),
    }));
});

const artistOriginOptions = computed<OriginOptionItem[]>(() => {
  return ARTIST_SOURCES.filter((source) => runtimeConfig.can(source, "search")).map(
    (source) => ({
      value: source,
      label: getSourceTagLabel(source),
      tag: getSourceTagLabel(source),
      color: getSourceTagColor(source),
      trialLabel: runtimeConfig.trialLabel(source),
    }),
  );
});

const originOptions = computed<SelectOption[]>(() => {
  const source =
    searchType.value === "playlist"
      ? playlistOriginOptions.value
      : searchType.value === "artist"
        ? artistOriginOptions.value
        : songOriginOptions.value;
  return source as unknown as SelectOption[];
});

const supportsArtistForCurrentOrigin = computed(
  () => isArtistSource(origin.value) && runtimeConfig.can(origin.value, "search"),
);

const searchTypeOptions = computed(() => {
  const options: Array<{ label: string; value: SearchType }> = [
    { label: "单曲", value: "song" },
    { label: "歌单", value: "playlist" },
  ];
  if (supportsArtistForCurrentOrigin.value) {
    options.push({ label: "歌手", value: "artist" });
  }
  return options;
});

const renderOriginLabel = (option: SelectOption) => {
  const item = option as unknown as OriginOptionItem;
  return h(
    "div",
    {
      style:
        "display: flex; align-items: center; justify-content: space-between; gap: 6px; width: 100%;",
    },
    [
      h(
        "span",
        {
          style: `display: inline-flex; align-items: center; justify-content: center; min-width: 24px; height: 18px; padding: 0 5px; border-radius: 4px; font-size: 11px; font-weight: 700; color: ${item.color}; border: 1px solid ${item.color}; line-height: 1; flex-shrink: 0;`,
        },
        item.tag,
      ),
      item.trialLabel
        ? h(
            NTag,
            { size: "tiny", bordered: false, type: "warning", style: "flex-shrink: 0;" },
            { default: () => item.trialLabel },
          )
        : null,
    ],
  );
};

const songs = reactive<Partial<Record<SearchOriginKey, Song[]>>>({});
const pageState = reactive<
  Partial<Record<SearchOriginKey, { page: number; hasMore: boolean }>>
>({});

const artistResults = reactive<Partial<Record<ArtistSource, ArtistSummary[]>>>({});
const artistPageState = reactive<
  Partial<Record<ArtistSource, { nextKey: string | null; hasMore: boolean }>>
>({});

const change = ref(true);

const songList = computed(() => songs[origin.value] ?? []);
const hasMore = computed(() => Boolean(pageState[origin.value]?.hasMore));

const artistList = computed(() =>
  isArtistSource(origin.value) ? artistResults[origin.value] ?? [] : [],
);
const artistHasMore = computed(() =>
  isArtistSource(origin.value) ? Boolean(artistPageState[origin.value]?.hasMore) : false,
);

const searchLoading = ref(false);
const moreLoading = ref(false);
const artistLoading = ref(false);
const artistMoreLoading = ref(false);
let activeSearchSeq = 0;
let activeArtistSearchSeq = 0;

const normalizePlaylistOrigin = (value: string): PlaylistOrigin => {
  if (isPlaylistOrigin(value)) return value;
  return (playlistOriginOptions.value[0]?.value as PlaylistOrigin | undefined) ?? "kg";
};

const normalizeArtistOrigin = (value: string): ArtistSource => {
  if (isArtistSource(value) && runtimeConfig.can(value, "search")) return value;
  return (artistOriginOptions.value[0]?.value as ArtistSource | undefined) ?? "kg";
};

const normalizeSongOrigin = (value: string | undefined): SearchOriginKey => {
  const options = songOriginOptions.value;
  if (value && options.some((item) => item.value === value)) {
    return value as SearchOriginKey;
  }
  return options[0]?.value ?? "kg";
};

const handleChangeOrigin = (value: SearchOriginKey) => {
  change.value = false;
  void settingStore.updateDefaultSearchOrigin(value);
  if (searchType.value === "artist" && !isArtistSource(value)) {
    searchType.value = "song";
  }
  if (searchType.value === "playlist") {
    searchList(normalizePlaylistOrigin(value));
  } else if (searchType.value === "artist") {
    void runArtistSearch(normalizeArtistOrigin(value), false);
  } else {
    void search(value);
  }
  nextTick(() => {
    change.value = true;
  });
};

const handleChangeType = (value: SearchType) => {
  if (value === "playlist") {
    const nextOrigin = normalizePlaylistOrigin(origin.value);
    if (origin.value !== nextOrigin) origin.value = nextOrigin;
    void searchList(nextOrigin);
    return;
  }
  if (value === "artist") {
    if (!artistOriginOptions.value.length) {
      searchType.value = "song";
      return;
    }
    const nextOrigin = normalizeArtistOrigin(origin.value);
    if (origin.value !== nextOrigin) origin.value = nextOrigin;
    void runArtistSearch(nextOrigin, false);
    return;
  }
  void search(origin.value);
};

const getWyPlaylistResult = (response: WYCloudSearchListResponse) => {
  const result = response?.result;
  if (!result || !("playlists" in result) || !Array.isArray(result.playlists)) {
    return { playlists: [] as WYCloudSearchListItem[], total: 0 };
  }

  return {
    playlists: result.playlists,
    total: Number(result.playlistCount ?? 0),
  };
};

const searchByCurrentType = () => {
  if (searchType.value === "playlist") {
    void searchList(normalizePlaylistOrigin(origin.value));
    return;
  }
  if (searchType.value === "artist") {
    if (!supportsArtistForCurrentOrigin.value) {
      searchType.value = "song";
      void search(origin.value);
      return;
    }
    void runArtistSearch(origin.value as ArtistSource, false);
    return;
  }
  void search(origin.value);
};

const runSongSearch = async (tab: SearchOriginKey, requestPage: number, append: boolean) => {
  const seq = ++activeSearchSeq;
  const trimmedKeyword = (keywords.value || "").trim();
  if (!trimmedKeyword) return;

  try {
    if (append) {
      moreLoading.value = true;
    } else {
      moreLoading.value = false;
      searchLoading.value = true;
      songs[tab] = [];
      pageState[tab] = { page: 1, hasMore: false };
    }

    const requestSource: Exclude<OnlineMusicSource, "cloud"> = tab === "kw:ms" ? "kw" : tab;
    const response: any = await searchMusic({
      source: requestSource,
      keywords: trimmedKeyword,
      page: requestPage,
      pageSize: SEARCH_PAGE_SIZE,
      ...(tab === "kw:ms"
        ? { searchRoute: "music-service" as const }
        : tab === "kw"
          ? { searchRoute: "legacy" as const }
          : {}),
    });
    if (seq !== activeSearchSeq) return;

    let incoming: Song[] = [];
    let resolvedPage = requestPage;
    let nextHasMore = false;

    if (response?.route === "kg-lite" || tab === "kg-lite") {
      const items = Array.isArray(response?.items) ? response.items : [];
      incoming = items.map((item: any) => ({
        id: String(item.id || ""),
        source: "kg-lite" as const,
        urlParam: String(item.urlParam || item.id || ""),
        name: String(item.name || ""),
        singer: String(item.singer || ""),
        album: String(item.album || ""),
        cover: String(item.cover || ""),
        duration: Number(item.durationMs || item.duration || 0),
        durationMs: Number(item.durationMs || item.duration || 0),
        vip: Boolean(item.vip),
        playable: true,
        ...(item.musicServiceExtra ? { musicServiceExtra: item.musicServiceExtra } : {}),
      }));
      resolvedPage = typeof response?.nextPage === "number" ? response.nextPage : requestPage;
      nextHasMore = Boolean(response?.hasMore) && incoming.length > 0;
    } else if (response?.route === "music-service") {
      const items = Array.isArray(response.items) ? response.items : [];
      incoming = items.map((item: any) => ({
        id: String(item.id || ""),
        source: item.source,
        urlParam: String(item.urlParam || item.id || ""),
        name: String(item.name || ""),
        singer: String(item.singer || ""),
        album: String(item.album || ""),
        cover: String(item.cover || ""),
        duration: Number(item.durationMs || item.duration || 0),
        durationMs: Number(item.durationMs || item.duration || 0),
        playable: true,
        ...(item.showKuwoMusicServiceLabel ? { showKuwoMusicServiceLabel: true } : {}),
        ...(item.musicServiceExtra ? { musicServiceExtra: item.musicServiceExtra } : {}),
        ...(Array.isArray(item.artists) && item.artists.length ? { artists: item.artists } : {}),
      }));
      resolvedPage = typeof response.nextPage === "number" ? response.nextPage : requestPage;
      nextHasMore = Boolean(response.hasMore) && incoming.length > 0;
    } else if (tab === "kg") {
      const kgList = response?.data?.lists ?? response?.data?.songs ?? [];
      incoming = Array.isArray(kgList)
        ? kgList.map((item: any) => convertor.KG.convertKGSearchSong(item))
        : [];
      const total = Number(response?.data?.total || 0);
      const currentCount = (append ? (songs[tab]?.length ?? 0) : 0) + incoming.length;
      nextHasMore = currentCount < total && incoming.length > 0;
    } else if (tab === "wy") {
      const wyList = response?.result?.songs ?? [];
      incoming = Array.isArray(wyList)
        ? wyList.map((item: any) => convertor.WY.convertCloudSearchSong(item))
        : [];
      const total = Number(response?.result?.songCount || 0);
      const currentCount = (append ? (songs[tab]?.length ?? 0) : 0) + incoming.length;
      nextHasMore = currentCount < total && incoming.length > 0;
    } else if (tab === "kw") {
      const kwList = Array.isArray(response?.data) ? response.data : [];
      incoming = kwList.map((item: any) => convertor.KW(item));
      nextHasMore =
        typeof response?.hasMore === "boolean"
          ? response.hasMore
          : incoming.length >= SEARCH_PAGE_SIZE;
    }

    if (append) {
      const existing = songs[tab] ?? [];
      const seen = new Set(existing.map((item) => `${item.source}:${item.id}`));
      const deduped = incoming.filter((item) => !seen.has(`${item.source}:${item.id}`));
      songs[tab] = [...existing, ...deduped];
      if (
        tab === "kw" ||
        (response?.route === "music-service" && incoming.some((item) => item.source === "kw"))
      ) {
        if (!deduped.length) nextHasMore = false;
      }
    } else {
      songs[tab] = incoming;
    }
    pageState[tab] = { page: resolvedPage, hasMore: nextHasMore };
  } catch (error: any) {
    if (seq !== activeSearchSeq) return;
    console.log(error);
    window.$notification.error({
      title: "搜索失败",
      duration: 2000,
      content: getUserErrorMessage(error),
    });
  } finally {
    if (seq === activeSearchSeq) {
      if (append) {
        moreLoading.value = false;
      } else {
        searchLoading.value = false;
      }
    }
  }
};

const runArtistSearch = async (source: ArtistSource, append: boolean) => {
  const seq = ++activeArtistSearchSeq;
  const trimmedKeyword = (keywords.value || "").trim();
  if (!trimmedKeyword) return;
  const currentCursor = append ? artistPageState[source]?.nextKey ?? null : null;
  if (append && (!currentCursor || artistMoreLoading.value || artistLoading.value)) return;

  try {
    if (append) {
      artistMoreLoading.value = true;
    } else {
      artistMoreLoading.value = false;
      artistLoading.value = true;
      artistResults[source] = [];
      artistPageState[source] = { nextKey: null, hasMore: false };
    }

    const page = await searchArtists({
      source,
      keyword: trimmedKeyword,
      nextKey: currentCursor,
      pageSize: SEARCH_PAGE_SIZE,
    });
    if (seq !== activeArtistSearchSeq) return;

    const existing = append ? artistResults[source] ?? [] : [];
    const seen = new Set(existing.map((item) => `${item.ref.source}:${item.ref.id}`));
    const merged = [...existing];
    for (const item of page.items) {
      const k = `${item.ref.source}:${item.ref.id}`;
      if (!seen.has(k)) {
        seen.add(k);
        merged.push(item);
      }
    }
    const progressed = !append || (merged.length > existing.length && page.nextKey !== currentCursor);
    artistResults[source] = merged;
    artistPageState[source] = {
      nextKey: page.hasMore && progressed ? page.nextKey : null,
      hasMore: Boolean(page.hasMore && progressed),
    };
  } catch (error: any) {
    if (seq !== activeArtistSearchSeq) return;
    window.$notification.error({
      title: "歌手搜索失败",
      duration: 2000,
      content: getUserErrorMessage(error),
    });
  } finally {
    if (seq === activeArtistSearchSeq) {
      if (append) artistMoreLoading.value = false;
      else artistLoading.value = false;
    }
  }
};

const search = async (tab: SearchOriginKey) => {
  await runSongSearch(tab, 1, false);
};

const handleToBottom = async () => {
  if (searchLoading.value || moreLoading.value) return;
  if (hasMore.value) {
    await loadMore();
  }
};

const loadMore = async () => {
  const tab = origin.value;
  const currentPage = pageState[tab]?.page ?? 1;
  await runSongSearch(tab, currentPage + 1, true);
};

const loadMoreArtists = () => {
  if (!isArtistSource(origin.value) || !artistHasMore.value) return;
  void runArtistSearch(origin.value, true);
};

const handleResultScroll = () => {
  if (searchType.value !== "artist" || !artistHasMore.value) return;
  const el = resultListRef.value;
  if (!el) return;
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 120) {
    loadMoreArtists();
  }
};

const handleOpenArtist = (item: ArtistSummary) => {
  void navigateToArtist(router, item.ref);
};

const handleArtistAvatarError = (event: Event) => {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultArtistImg) {
    target.src = defaultArtistImg;
  }
};

const init = async () => {
  if (route.path !== "/search") return;
  await settingStore.initBasicSetting();
  keywords.value = (route.query.key as string) || "";
  const queryOrigin = route.query.tab as string | undefined;
  const queryType = route.query.type as string | undefined;
  if (route.query.actionSearch) {
    searchType.value = "song";
    if (queryOrigin && !songOriginOptions.value.some((item) => item.value === queryOrigin)) {
      window.$message?.warning("当前音源不可搜索");
      return;
    }
  } else if (queryType === "song" || queryType === "playlist" || queryType === "artist") {
    searchType.value = queryType;
  }
  const preferredOrigin = queryOrigin || settingStore.basic.defaultSearchOrigin || undefined;
  origin.value = normalizeSongOrigin(preferredOrigin);
  if (searchType.value === "artist" && !supportsArtistForCurrentOrigin.value) {
    searchType.value = "song";
  }
  if (!keywords.value) return;
  searchByCurrentType();
};

// 歌单
const list = reactive<Partial<Record<PlaylistOrigin, CommonPlaylist[]>>>({});
const playlist = computed(() => (isPlaylistOrigin(origin.value) ? list[origin.value] ?? [] : []));
const page = reactive({
  page: 1,
  pageSize: SEARCH_PAGE_SIZE,
  total: 0,
});
const playlistLoading = ref(false);

let playlistSearchSeq = 0;
const searchList = async (tab: PlaylistOrigin = normalizePlaylistOrigin(origin.value)) => {
  const seq = ++playlistSearchSeq;
  if (!isPlaylistOrigin(tab)) return;
  list[tab] = [];
  page.page = 1;
  page.pageSize = SEARCH_PAGE_SIZE;
  page.total = 0;
  try {
    playlistLoading.value = true;
    switch (tab) {
      case "kg": {
        const kres: any = await searchPlaylists({
          source: "kg",
          keywords: keywords.value,
          page: page.page,
          pageSize: page.pageSize,
        });
        if (seq !== playlistSearchSeq) return;
        list.kg = kres?.data?.lists?.map((item: any) => convertor.KG.convertSearchList(item)) || [];
        page.total = kres?.data?.total || 0;
        break;
      }
      case "wy": {
        const wyres = await searchPlaylists<WYCloudSearchListResponse>({
          source: "wy",
          keywords: keywords.value,
          page: page.page,
          pageSize: page.pageSize,
        });
        if (seq !== playlistSearchSeq) return;
        const wyPlaylistResult = getWyPlaylistResult(wyres);
        list.wy =
          wyPlaylistResult.playlists.map((item) => convertor.WY.convertSearchList(item)) || [];
        page.total = wyPlaylistResult.total;
        break;
      }
      default: {
        const result = await searchPlaylists<{ items: CommonPlaylist[] }>({
          source: tab,
          keywords: keywords.value,
          page: 1,
          pageSize: SEARCH_PAGE_SIZE,
        });
        if (seq !== playlistSearchSeq) return;
        list[tab] = result.items;
        page.total = result.items.length;
      }
    }
  } catch (error) {
    console.log("搜索歌单失败：" + error);
  } finally {
    if (seq === playlistSearchSeq) playlistLoading.value = false;
  }
};

watch(originOptions, (options) => {
  if (!options.length) return;
  if (!options.some((item) => item.value === origin.value)) {
    origin.value = options[0].value as SearchOriginKey;
  }
});

watch(supportsArtistForCurrentOrigin, (supported) => {
  if (!supported && searchType.value === "artist") {
    searchType.value = "song";
  }
});

onMounted(() => {
  void init();
});

watch(
  () => [route.path, route.query.key, route.query.tab, route.query.type, route.query.actionSearch],
  () => {
    if (route.path === "/search") void init();
  },
);
</script>

<style lang="scss" scoped>
.search-container {
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: column;

  .title-info {
    height: 60px;
    display: flex;
    align-items: center;
    justify-content: space-between;

    .keywords-text {
      font-size: 2rem;
      font-weight: 700;
      padding: 0 1rem;
      color: var(--color-primary);
    }

    .keywords-description {
      font-weight: 400;
      color: var(--text-secondary);
    }

    .origin-select {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      flex-direction: row;
      gap: 1rem;
      padding: 0 1rem;
    }
  }

  .result-list {
    flex: 1;
    overflow-y: auto;
  }
}

.artist-search-panel {
  padding: 12px 16px 20px;
}

.artist-skeleton-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.artist-skeleton-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 14px;
}

.artist-skeleton-meta {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.artist-result-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.artist-result-row {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  padding: 12px 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    border-color: var(--border-default);
  }
}

.artist-result-avatar {
  width: 52px;
  height: 52px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
  background: var(--surface-skeleton);
}

.artist-result-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.artist-result-name-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.artist-result-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artist-source-badge {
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

.artist-result-stats {
  font-size: 12px;
  color: var(--text-secondary);
}

.artist-result-arrow {
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.artist-load-more {
  display: flex;
  justify-content: center;
  padding: 16px 0 8px;
}

.artist-empty {
  padding: 56px 0;
}
</style>
