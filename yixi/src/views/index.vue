<template>
  <div ref="indexContainerRef" class="index-container mw1600">
    <div class="title-card">
      <WelcomeCard
        :hot-songs="topPreviewSongs"
        :hot-loading="topSongsLoading"
        @show-more-hot-songs="goRecommendSongs('kg-top', '热门歌曲')"
        @play="handlePlay" />
    </div>

    <HomeSectionTitle title="推荐歌单" show-more show-refresh :refreshing="homeLoading" @refresh="refreshHomePlaylists" @more="goRecommendPlaylists('kg-top', '推荐歌单')" />
    <PlaylistCollect public-only :playlist="recPlaylist" :loading="homeLoading && !recPlaylist.length" :skeleton-count="24" :max-rows="4" />
    
    <HomeReveal>
      <HomeSectionTitle title="推荐音乐" show-more @more="goRecommendSongs('kg-daily', '推荐音乐')" />
      <HomeSongGrid
        :songs="recSong"
        :loading="homeLoading && !recSong.length"
        :skeleton-count="9"
        :is-collected="isSongCollected"
        @play="handlePlay"
        @collect="handleCollectSong" />
    </HomeReveal>

    <HomeReveal>
      <HomeSectionTitle title="热门歌曲" show-more @more="goRecommendSongs('kg-top', '热门歌曲')" />
      <HomeSongGrid
        :songs="topSectionSongs"
        :loading="topSongsLoading"
        :skeleton-count="12"
        :is-collected="isSongCollected"
        @play="handlePlay"
        @collect="handleCollectSong" />
    </HomeReveal>

    <HomeReveal>
      <HomeSectionTitle title="网友精选碟" show-more @more="goRecommendPlaylists('wy-top', '网友精选碟')" />
      <PlaylistCollect public-only :playlist="wyTopPlaylists" :loading="wyTopPlaylistLoading" :skeleton-count="24" :max-rows="4" />
    </HomeReveal>

    <HomeReveal>
      <HomeSectionTitle title="WY推荐歌曲" show-more @more="goRecommendSongs('wy-new', 'WY推荐歌曲')" />
      <HomeSongGrid
        :songs="wyNewSongs"
        :loading="wyNewSongsLoading"
        :skeleton-count="12"
        :is-collected="isSongCollected"
        @play="handlePlay"
        @collect="handleCollectSong" />
    </HomeReveal>

    <HomeReveal>
      <HomeSectionTitle title="WY推荐歌单" show-more @more="goRecommendPlaylists('wy-personalized', 'WY推荐歌单')" />
      <PlaylistCollect public-only
        :playlist="wyPersonalizedPlaylists"
        :loading="wyPersonalizedPlaylistLoading"
        :skeleton-count="24"
        :max-rows="4" />
    </HomeReveal>

    <AppBackTop :listen-to="getBackTopTarget" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, onActivated, onDeactivated, ref } from "vue";

defineOptions({ name: "HomeIndex" });
import { useRouter } from "vue-router";
import AppBackTop from "@/components/common/AppBackTop.vue";
import PlaylistCollect from "@/components/list/PlaylistCollect.vue";
import WelcomeCard from "@/components/home/WelcomeCard.vue";
import HomeSongGrid from "@/components/home/HomeSongGrid.vue";
import HomeSectionTitle from "@/components/home/HomeSectionTitle.vue";
import HomeReveal from "@/components/home/HomeReveal.vue";
import type { CommonPlaylist, Song } from "@/types/song";
import { useCollectStore, useRuntimeConfigStore } from "@/store";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { convertor } from "@/utils/convertor";
import {
  getHomeRecommendations,
  getTopPlaylists,
  getTopSongs,
  getWyPersonalizedNewSongs,
  getWyPersonalizedPlaylists,
} from "@/utils/api/musicAPI";
import type {
  RecommendPlaylistType,
  RecommendSongType,
} from "@/views/recommend/recommendSources";
import { showLimitedWarning } from "@/utils/limitedMessage";
import electronAPI from "@/utils/electron";

const playbackCommands = usePlaybackCommands();
const collector = useCollectStore();
const runtimeConfig = useRuntimeConfigStore();
const router = useRouter();
const recPlaylist = ref<CommonPlaylist[]>([]);
const recSong = ref<Song[]>([]);
const topSongs = ref<Song[]>([]);
const wyTopPlaylists = ref<CommonPlaylist[]>([]);
const wyNewSongs = ref<Song[]>([]);
const wyPersonalizedPlaylists = ref<CommonPlaylist[]>([]);
const homeLoading = ref(false);
const topSongsLoading = ref(false);
const wyTopPlaylistLoading = ref(false);
const wyNewSongsLoading = ref(false);
const wyPersonalizedPlaylistLoading = ref(false);
const homeDataLoaded = ref(false);
const shanghaiDay = () => Math.floor((Date.now() + 28800000) / 86400000);
let homeDay = shanghaiDay();
let dayTimer: ReturnType<typeof setTimeout> | undefined;
let homeRequest = 0;
function checkDay() {
  const day = shanghaiDay();
  if (day !== homeDay) {
    homeDay = day;
    recSong.value = [];
    if (homeDataLoaded.value) void getHomeRecommend().catch(() => showLimitedWarning("每日推荐加载失败"));
  }
  if (dayTimer) clearTimeout(dayTimer);
  dayTimer = setTimeout(checkDay, Math.min(60000, Math.max(100, (day + 1) * 86400000 - 28800000 - Date.now())));
}
function stopDayWatcher() {
  if (dayTimer) clearTimeout(dayTimer);
  dayTimer = undefined;
  window.removeEventListener("focus", checkDay);
}
function startDayWatcher() {
  stopDayWatcher();
  window.addEventListener("focus", checkDay);
  checkDay();
}

const topPreviewSongs = computed(() => topSongs.value.slice(0, 4));
const topSectionSongs = computed(() => topSongs.value.slice(0, 12));

const getHomeRecommend = async (forceRefresh = false) => {
  const request = ++homeRequest;
  const day = shanghaiDay();
  try {
    homeLoading.value = true;
    const res: any = await getHomeRecommendations(forceRefresh);
    if (request !== homeRequest || day !== shanghaiDay()) return;
    recPlaylist.value = (res?.playlists?.data?.special_list || []).map((i: any) =>
      convertor.KG.convertKGPlaylist(i, "item")
    );
    recSong.value = (res?.songs?.data?.song_list || []).map((i: any) =>
      convertor.KG.convertKGRecommendSong(i)
    );
  } finally {
    if (request === homeRequest) homeLoading.value = false;
  }
};

const refreshHomePlaylists = () => { void getHomeRecommend(true).catch(() => showLimitedWarning('刷新失败')); };

const getHotSongs = async () => {
  try {
    topSongsLoading.value = true;
    const res: any = await getTopSongs();
    topSongs.value = (res?.data || []).map((item: any) =>
      convertor.KG.convertKGTopSong(item)
    );
  } catch (error) {
    showLimitedWarning("热门歌曲加载失败");
    void electronAPI.reportError(error, {
      scope: "home",
      action: "getHotSongs",
    });
  } finally {
    topSongsLoading.value = false;
  }
};

const getWyTopPlaylists = async () => {
  try {
    wyTopPlaylistLoading.value = true;
    const res: any = await getTopPlaylists({
      source: "wy",
      page: 1,
      pageSize: 24,
      order: "hot",
      cat: "全部",
    });
    wyTopPlaylists.value = (res?.playlists || []).map((item: any) =>
      convertor.WY.convertWYTopPlaylist(item)
    );
  } catch (error) {
    showLimitedWarning("网友精选碟加载失败");
    void electronAPI.reportError(error, {
      scope: "home",
      action: "getWyTopPlaylists",
    });
  } finally {
    wyTopPlaylistLoading.value = false;
  }
};

const getWyNewSongs = async () => {
  try {
    wyNewSongsLoading.value = true;
    const res: any = await getWyPersonalizedNewSongs({ limit: 12 });
    wyNewSongs.value = (res?.result || []).map((item: any) =>
      convertor.WY.convertWYPersonalizedNewSong(item)
    );
  } catch (error) {
    showLimitedWarning("WY推荐歌曲加载失败");
    void electronAPI.reportError(error, {
      scope: "home",
      action: "getWyNewSongs",
    });
  } finally {
    wyNewSongsLoading.value = false;
  }
};

const getWyPersonalizedPlaylist = async () => {
  try {
    wyPersonalizedPlaylistLoading.value = true;
    const res: any = await getWyPersonalizedPlaylists({ limit: 24 });
    wyPersonalizedPlaylists.value = (res?.result || []).map((item: any) =>
      convertor.WY.convertWYPersonalizedPlaylist(item)
    );
  } catch (error) {
    showLimitedWarning("WY推荐歌单加载失败");
    void electronAPI.reportError(error, {
      scope: "home",
      action: "getWyPersonalizedPlaylist",
    });
  } finally {
    wyPersonalizedPlaylistLoading.value = false;
  }
};

const handlePlay = (song: Song) => {
  playbackCommands.playSingle(song);
};

const handleCollectSong = (song: Song) => {
  collector.collectSong(song);
};

const isSongCollected = (song: Song) => collector.containsSong(song);

const goRecommendPlaylists = (type: RecommendPlaylistType, title: string) => {
  router.push({
    path: "/recommend/playlists",
    query: { type, title },
  });
};

const goRecommendSongs = (type: RecommendSongType, title: string) => {
  router.push({
    path: "/recommend/songs",
    query: { type, title },
  });
};

const ensureRuntimeReady = async () => {
  if (runtimeConfig.loaded) return true;
  const endpoints = await runtimeConfig.refresh();
  return Boolean(endpoints || runtimeConfig.loaded);
};

const loadHomeData = async () => {
  if (homeDataLoaded.value) return;
  const ready = await ensureRuntimeReady();
  if (!ready) return;
  homeDataLoaded.value = true;
  await Promise.allSettled([
    getHomeRecommend(),
    getHotSongs(),
    getWyTopPlaylists(),
    getWyNewSongs(),
    getWyPersonalizedPlaylist(),
  ]);
};

const indexContainerRef = ref<HTMLElement | null>(null);

function getBackTopTarget() {
  return (indexContainerRef.value?.closest(".content") as HTMLElement | null) || document;
}

onMounted(() => {
  startDayWatcher();
  void loadHomeData();
});
onActivated(startDayWatcher);
onDeactivated(stopDayWatcher);
onUnmounted(stopDayWatcher);
</script>

<style lang="scss" scoped>
.index-container {
  min-height: 100%;
  width: 100%;
  padding-bottom: 16px;
  box-sizing: border-box;
  will-change: transform;

  .title-card {
    margin-bottom: 1.5rem;
  }
}
</style>
