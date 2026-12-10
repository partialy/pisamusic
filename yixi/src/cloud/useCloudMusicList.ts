import { getUserErrorMessage } from "../utils/userErrorMessage";
import { onUnmounted, ref } from "vue";
import type { Song } from "@/types/song";
import type { CloudMusicSummary } from "@/types/cloudMusic";
import { toCloudSong } from "@/types/cloudMusic";
import { getCloudSummary, searchCloudMusic } from "@/utils/api/cloudMusicAPI";

const PAGE_SIZE = 20;

export function useCloudMusicList() {
  const summary = ref<CloudMusicSummary>({
    total: 0,
    latestUpdatedAt: null,
    myContributions: 0,
  });
  const songs = ref<Song[]>([]);
  const loading = ref(false);
  const loadingMore = ref(false);
  const total = ref(0);
  const keyword = ref("");
  const errorMessage = ref<string | null>(null);

  let searchToken = 0;
  let debounceTimer: ReturnType<typeof setTimeout> | null = null;
  let summaryInFlight: Promise<void> | null = null;

  const hasMore = ref(false);
  let nextOffset = 0;

  async function fetchSummary() {
    if (summaryInFlight) return summaryInFlight;
    summaryInFlight = (async () => {
      try {
        const data = await getCloudSummary();
        summary.value = data;
      } catch (error) {
        console.warn("获取云盘概览失败", error);
      } finally {
        summaryInFlight = null;
      }
    })();
    return summaryInFlight;
  }

  async function loadFirstPage(currentKeyword: string) {
    const currentToken = ++searchToken;
    loading.value = true;
    // 新搜索接管分页状态，旧请求的 finally 不再属于当前代次。
    loadingMore.value = false;
    errorMessage.value = null;
    hasMore.value = false;
    nextOffset = 0;

    try {
      const result = await searchCloudMusic({
        keyword: currentKeyword.trim() || undefined,
        offset: 0,
        limit: PAGE_SIZE,
      });

      if (currentToken !== searchToken) return;

      const items = result.list.map(toCloudSong);
      songs.value = items;
      total.value = result.total;
      hasMore.value = result.hasMore;
      nextOffset = result.offset + result.list.length;
    } catch (error) {
      if (currentToken !== searchToken) return;
      errorMessage.value = getUserErrorMessage(error);
      songs.value = [];
      total.value = 0;
    } finally {
      if (currentToken === searchToken) {
        loading.value = false;
      }
    }
  }

  async function loadMore() {
    if (debounceTimer || loading.value || loadingMore.value || !hasMore.value) return;

    loadingMore.value = true;
    const currentToken = searchToken;
    const currentKeyword = keyword.value;
    const currentOffset = nextOffset;

    try {
      const result = await searchCloudMusic({
        keyword: currentKeyword.trim() || undefined,
        offset: currentOffset,
        limit: PAGE_SIZE,
      });

      if (currentToken !== searchToken) return;

      const newSongs = result.list.map(toCloudSong);
      const existingIds = new Set(songs.value.map((s) => s.id));
      const filtered = newSongs.filter((s) => !existingIds.has(s.id));

      songs.value = [...songs.value, ...filtered];
      total.value = result.total;
      hasMore.value = result.hasMore;
      nextOffset = result.offset + result.list.length;
    } catch (error) {
      if (currentToken !== searchToken) return;
      console.error("加载更多云盘歌曲失败", error);
    } finally {
      if (currentToken === searchToken) {
        loadingMore.value = false;
      }
    }
  }

  function setKeyword(newKeyword: string) {
    const prevNormalized = keyword.value.trim();
    const nextNormalized = newKeyword.trim();
    keyword.value = newKeyword;
    if (prevNormalized === nextNormalized && (debounceTimer !== null || loading.value)) {
      return;
    }
    if (debounceTimer) {
      clearTimeout(debounceTimer);
      debounceTimer = null;
    }
    if (prevNormalized === nextNormalized && !errorMessage.value) {
      return;
    }
    debounceTimer = setTimeout(() => {
      debounceTimer = null;
      void loadFirstPage(newKeyword);
    }, 300);
  }

  onUnmounted(() => {
    if (debounceTimer) {
      clearTimeout(debounceTimer);
      debounceTimer = null;
    }
  });

  async function refresh() {
    void fetchSummary();
    await loadFirstPage(keyword.value);
  }

  return {
    summary,
    songs,
    loading,
    loadingMore,
    hasMore,
    total,
    keyword,
    errorMessage,
    setKeyword,
    loadMore,
    refresh,
    fetchSummary,
  };
}
