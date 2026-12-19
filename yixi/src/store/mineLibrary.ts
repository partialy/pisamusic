import { getUserErrorMessage } from "../utils/userErrorMessage";
import {
  captureLibraryRevision,
  isCurrentLibraryRevision,
  onLibraryIdentityChanged,
} from "@/utils/libraryIdentity";
import { computed, ref } from "vue";
import { defineStore } from "pinia";
import type { CommonPlaylist, Song } from "@/types/song";
import {
  addSongToMinePlaylist,
  createMinePlaylist,
  importMinePlaylists,
  listMinePlaylistSongs,
  listMinePlaylists,
  removeMinePlaylist,
  retryMinePlaylistCover,
  saveMinePlaylistEdit,
  type CreatePlaylistPayload,
  type MineCloudSource,
} from "@/utils/api/mineLibraryAPI";
import {
  getCookieUserPlaylists,
  getUserCookie,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";
import { hasLoginCookie } from "@/composables/useCookieAccountStatus";
import { parseCookieUserPlaylistPage } from "@/utils/cookiePlaylist";
import { normalizePlaylist } from "@/utils/playlist";
import { showLimitedWarning } from "@/utils/limitedMessage";

const PLAYLIST_PAGE_SIZE = 30;
const MAX_PLAYLIST_PAGES = 500;
const CANDIDATE_CACHE_SETTING_KEY = "mine-third-party-playlist-candidates";

export type ThirdPartyPlaylistCandidateCache = {
  kg: CommonPlaylist[];
  wy: CommonPlaylist[];
  updatedAt: string;
};

export const useMineLibraryStore = defineStore("mineLibrary", () => {
  const playlists = ref<CommonPlaylist[]>([]);
  const cloudSongs = ref<Song[]>([]);
  const playlistSongs = ref<Record<string, Song[]>>({});
  const candidateCache = ref<ThirdPartyPlaylistCandidateCache>({
    kg: [],
    wy: [],
    updatedAt: "",
  });
  const candidateCacheLoaded = ref(false);
  const candidatePulling = ref(false);
  const candidateError = ref("");
  const qqCandidates = ref<CommonPlaylist[] | null>(null);
  const qqSessionKey = ref<string | null>(null);
  const initialized = ref(false);
  const cloudRefreshing = ref(false);
  const playlistError = ref("");
  const cloudError = ref("");
  let stopMineLibraryListener: (() => void) | null = null;

  let cacheGeneration = 0;
  onLibraryIdentityChanged(() => {
    cacheGeneration++;
    playlists.value = [];
    playlistSongs.value = {};
    playlistError.value = "";
    qqCandidates.value = null;
    qqSessionKey.value = null;
    void loadCache();
  });

  const localPlaylists = computed(() => playlists.value.filter((item) => item.source === "local"));
  const kgPlaylists = computed(() => playlists.value.filter((item) => item.source === "kg"));
  const wyPlaylists = computed(() => playlists.value.filter((item) => item.source === "wy"));
  const wyCloudSongs = computed(() => cloudSongs.value.filter((item) => item.source === "wy"));
  const playlistRefreshing = computed(() => candidatePulling.value);

  const candidatePlaylists = computed(() => [
    ...candidateCache.value.kg,
    ...candidateCache.value.wy,
    ...(qqCandidates.value ?? []),
  ]);
  const hasCandidateCache = computed(() => candidatePlaylists.value.length > 0);
  const qqNeedsCandidatePull = computed(() => qqSessionKey.value !== null && qqCandidates.value === null);
  const importedPlaylistKeySet = computed(
    () => new Set(playlists.value.map((item) => `${item.source}:${item.id}`))
  );

  async function init() {
    if (initialized.value) return;
    initialized.value = true;
    await Promise.allSettled([loadCache(), loadCandidateCache()]);
    if (!stopMineLibraryListener && window.electronAPI.onMineLibraryChanged) {
      stopMineLibraryListener = window.electronAPI.onMineLibraryChanged(() => {
        playlistSongs.value = {};
        void loadCache();
      });
    }

  }

  async function loadCache() {
    const generation = ++cacheGeneration;
    const revision = await captureLibraryRevision();
    const [playlistCache] = await Promise.all([
      listMinePlaylists("all"),

    ]);
    if (!isCurrentLibraryRevision(revision) || generation !== cacheGeneration) return;
    playlists.value = playlistCache;
    cloudSongs.value = [];
  }

  async function loadCandidateCache(force = false) {
    if (candidateCacheLoaded.value && !force) return candidateCache.value;
    try {
      const record = await window.electronAPI.getSetting<ThirdPartyPlaylistCandidateCache>(
        CANDIDATE_CACHE_SETTING_KEY
      );
      const raw = record?.value;
      candidateCache.value = {
        kg: normalizeCandidateList("kg", raw?.kg),
        wy: normalizeCandidateList("wy", raw?.wy),
        updatedAt: typeof raw?.updatedAt === "string" ? raw.updatedAt : "",
      };
    } catch {
      candidateCache.value = { kg: [], wy: [], updatedAt: "" };
    } finally {
      candidateCacheLoaded.value = true;
    }
    return candidateCache.value;
  }

  async function loadQqCandidateCache() {
    const revision = await captureLibraryRevision();
    const snapshot = await window.electronAPI.getQqPlaylistCandidates();
    if (!isCurrentLibraryRevision(revision)) return;
    qqSessionKey.value = snapshot.sessionKey;
    qqCandidates.value = snapshot.items;
  }

  async function saveCandidateCache(next: ThirdPartyPlaylistCandidateCache) {
    // 另一音源的候选列表可能来自响应式状态，跨 contextBridge 前转成普通 DTO。
    const snapshot: ThirdPartyPlaylistCandidateCache = {
      kg: normalizeCandidateList("kg", next.kg),
      wy: normalizeCandidateList("wy", next.wy),
      updatedAt: next.updatedAt,
    };
    candidateCache.value = snapshot;
    candidateCacheLoaded.value = true;
    await window.electronAPI.setSetting(CANDIDATE_CACHE_SETTING_KEY, snapshot, 1);
  }

  async function clearCandidateCache(source?: CookieSource) {
    await loadCandidateCache();
    if (!source) {
      candidateCache.value = { kg: [], wy: [], updatedAt: "" };
      await window.electronAPI.deleteSetting(CANDIDATE_CACHE_SETTING_KEY);
      return;
    }
    const next: ThirdPartyPlaylistCandidateCache = {
      kg: source === "kg" ? [] : candidateCache.value.kg,
      wy: source === "wy" ? [] : candidateCache.value.wy,
      updatedAt: new Date().toISOString(),
    };
    await saveCandidateCache(next);
  }

  async function pullCandidatePlaylists(sources?: (CookieSource | "qq")[]) {
    if (candidatePulling.value) return candidatePlaylists.value;
    candidatePulling.value = true;
    candidateError.value = "";
    try {
      const revision = await captureLibraryRevision();
      const [kgCookie, wyCookie] = await Promise.all([
        getUserCookie("kg"),
        getUserCookie("wy"),
        loadCandidateCache(),
        loadQqCandidateCache(),
      ]);
      if (!isCurrentLibraryRevision(revision)) return candidatePlaylists.value;
      const canFetchKg = hasLoginCookie("kg", kgCookie);
      const canFetchWy = hasLoginCookie("wy", wyCookie);
      const canFetchQq = qqSessionKey.value !== null;
      const requested = new Set(sources?.length ? sources : ["kg", "wy", "qq"]);
      const pullKg = canFetchKg && requested.has("kg");
      const pullWy = canFetchWy && requested.has("wy");
      const pullQq = canFetchQq && requested.has("qq");

      if (!canFetchKg && !canFetchWy && !canFetchQq) {
        await clearCandidateCache();
        throw new Error("请先登录酷狗、网易云或 QQ 音乐账号");
      }

      const [kgResult, wyResult, qqResult] = await Promise.allSettled([
        pullKg ? fetchCookiePlaylists("kg") : Promise.resolve(null),
        pullWy ? fetchCookiePlaylists("wy") : Promise.resolve(null),
        pullQq ? window.electronAPI.getQqPlaylistCandidates(true) : Promise.resolve(null),
      ]);
      if (!isCurrentLibraryRevision(revision)) return candidatePlaylists.value;
      if (pullQq) await loadQqCandidateCache();
      if (!isCurrentLibraryRevision(revision)) return candidatePlaylists.value;

      const nextKg = !canFetchKg
        ? []
        : pullKg && kgResult.status === "fulfilled" && kgResult.value
          ? kgResult.value
          : candidateCache.value.kg;
      const nextWy = !canFetchWy
        ? []
        : pullWy && wyResult.status === "fulfilled" && wyResult.value
          ? wyResult.value
          : candidateCache.value.wy;

      await saveCandidateCache({
        kg: nextKg,
        wy: nextWy,
        updatedAt: new Date().toISOString(),
      });

      const rejectedReasons = [
        pullKg && kgResult.status === "rejected" ? kgResult.reason : null,
        pullWy && wyResult.status === "rejected" ? wyResult.reason : null,
        pullQq && qqResult.status === "rejected" ? qqResult.reason : null,
      ].filter(Boolean);
      const totalAttempted = Number(pullKg) + Number(pullWy) + Number(pullQq);
      if (totalAttempted > 0 && rejectedReasons.length === totalAttempted) {
        throw rejectedReasons[0];
      }
      if (rejectedReasons.length > 0) {
        showLimitedWarning("部分平台歌单拉取失败，请检查对应账号登录状态");
      }
      return candidatePlaylists.value;
    } catch (error) {
      candidateError.value = getUserErrorMessage(error);
      throw error;
    } finally {
      candidatePulling.value = false;
    }
  }

  async function importCandidatePlaylists(targets: CommonPlaylist[]) {
    const expectedQqSession = qqSessionKey.value;
    const revision = await captureLibraryRevision();
    const validTargets = targets.filter(
      (item) => item.source === "kg" || item.source === "wy" || item.source === "qq"
    );
    if (!validTargets.length) {
      return { added: 0, skipped: 0 };
    }
    const importsQq = validTargets.some((item) => item.source === "qq");
    const qqImportSession = importsQq ? expectedQqSession : undefined;
    if (qqImportSession === null) throw new Error("QQ 账号已变化，请重新拉取歌单");
    const result = await importMinePlaylists(validTargets, revision, qqImportSession);
    await loadCache();
    return result;
  }

  function isPlaylistImported(playlist: Pick<CommonPlaylist, "source" | "id">) {
    return importedPlaylistKeySet.value.has(`${playlist.source}:${playlist.id}`);
  }

  async function refreshAll() {
    await Promise.allSettled([
      pullCandidatePlaylists().catch(() => null),
      refreshCloudSongs(true),
    ]);
  }

  async function refreshPlaylists(force = false) {
    if (!force && hasCandidateCache.value) return candidatePlaylists.value;
    return pullCandidatePlaylists();
  }

  async function refreshCloudSongs(_force = false) { cloudSongs.value = []; }

  async function createPlaylist(payload: CreatePlaylistPayload) {
    const revision = await captureLibraryRevision();
    const playlist = await createMinePlaylist(payload);
    if (!playlist) throw new Error("创建歌单失败");
    const next = await listMinePlaylists("all");
    if (!isCurrentLibraryRevision(revision)) throw new Error("账号已变化，请重试");
    playlists.value = next;
    return playlist;
  }

  async function savePlaylistEdit(input: import("@/types/playlistCover").PlaylistEditInput) {
    const playlist = await saveMinePlaylistEdit(input);
    await loadCache();
    if (!isCurrentLibraryRevision(input.identityRevision)) {
      throw new Error("账号已变化，请重新编辑");
    }
    return playlist;
  }

  async function removePlaylist(
    target: Pick<CommonPlaylist, "source" | "id"> | string,
    revision: number
  ) {
    const removed = await removeMinePlaylist(target, revision);
    await loadCache();
    if (!isCurrentLibraryRevision(revision)) throw new Error("账号已变化，请重新确认");
    const playlistId = typeof target === "string" ? target : target.id;
    const source = typeof target === "string" ? "local" : target.source;
    if (source === "local") {
      delete playlistSongs.value[playlistId];
    }
    return removed;
  }

  async function retryPlaylistCover(playlistId: string, revision: number) {
    await retryMinePlaylistCover(playlistId, revision);
    await loadCache();
  }

  async function addSongToPlaylist(playlistId: string, song: Song) {
    const revision = await captureLibraryRevision();
    const songs = await addSongToMinePlaylist(playlistId, song);
    if (!isCurrentLibraryRevision(revision)) throw new Error("账号已变化，请重试");
    playlistSongs.value = {
      ...playlistSongs.value,
      [playlistId]: songs,
    };
    const next = await listMinePlaylists("all");
    if (!isCurrentLibraryRevision(revision)) throw new Error("账号已变化，请重试");
    playlists.value = next;
    return songs;
  }

  async function loadPlaylistSongs(playlistId: string, force = false) {
    const revision = await captureLibraryRevision();
    if (!force && playlistSongs.value[playlistId]) return playlistSongs.value[playlistId];
    const songs = await listMinePlaylistSongs(playlistId);
    if (!isCurrentLibraryRevision(revision)) return [];
    playlistSongs.value = {
      ...playlistSongs.value,
      [playlistId]: songs,
    };
    return songs;
  }

  function getPlaylistsBySource(source: CommonPlaylist["source"] | "all") {
    if (source === "all") return playlists.value;
    return playlists.value.filter((item) => item.source === source);
  }

  function getCloudSongsBySource(source: MineCloudSource) {
    if (source === "all") return cloudSongs.value;
    if (source === "wy") return wyCloudSongs.value;
    return [];
  }

  async function fetchCookiePlaylists(source: CookieSource) {
    const result: CommonPlaylist[] = [];
    const seenKeys = new Set<string>();

    if (source === "kg") {
      let rawAccumulated = 0;
      for (let page = 1; page <= MAX_PLAYLIST_PAGES; page += 1) {
        const response = await getCookieUserPlaylists({
          source: "kg",
          page,
          pageSize: PLAYLIST_PAGE_SIZE,
        });
        const pageResult = parseCookieUserPlaylistPage("kg", response);
        if (pageResult.rawCount === 0) break;

        for (const item of pageResult.items) {
          const key = `${item.source}:${item.id}`;
          if (!seenKeys.has(key)) {
            seenKeys.add(key);
            result.push(item);
          }
        }
        rawAccumulated += pageResult.rawCount;
        const total = pageResult.totalCount ?? rawAccumulated;
        if (rawAccumulated >= total) break;
      }
      return result;
    }

    let offset = 0;
    for (let page = 1; page <= MAX_PLAYLIST_PAGES; page += 1) {
      const response = await getCookieUserPlaylists({
        source: "wy",
        pageSize: PLAYLIST_PAGE_SIZE,
        offset,
      });
      const pageResult = parseCookieUserPlaylistPage("wy", response);
      for (const item of pageResult.items) {
        const key = `${item.source}:${item.id}`;
        if (!seenKeys.has(key)) {
          seenKeys.add(key);
          result.push(item);
        }
      }
      if (!pageResult.hasMore || pageResult.rawCount === 0) break;
      offset += pageResult.rawCount;
    }
    return result;
  }



  function normalizeCandidateList(source: CookieSource, list: unknown): CommonPlaylist[] {
    if (!Array.isArray(list)) return [];
    const items: CommonPlaylist[] = [];
    const seen = new Set<string>();
    for (const raw of list) {
      try {
        if (!raw || typeof raw !== "object") continue;
        const normalized = normalizePlaylist({ ...(raw as Record<string, unknown>), source });
        const key = `${normalized.source}:${normalized.id}`;
        if (!seen.has(key)) {
          seen.add(key);
          items.push(normalized);
        }
      } catch {
        // 忽略无效缓存项
      }
    }
    return items;
  }

  return {
    playlists,
    cloudSongs,
    playlistSongs,
    candidateCache,
    candidatePlaylists,
    candidateCacheLoaded,
    candidatePulling,
    candidateError,
    hasCandidateCache,
    importedPlaylistKeySet,
    initialized,
    playlistRefreshing,
    cloudRefreshing,
    playlistError,
    cloudError,
    localPlaylists,
    kgPlaylists,
    wyPlaylists,
    wyCloudSongs,
    init,
    loadCache,
    loadCandidateCache,
    loadQqCandidateCache,
    qqCandidates,
    qqSessionKey,
    qqNeedsCandidatePull,
    clearCandidateCache,
    pullCandidatePlaylists,
    importCandidatePlaylists,
    isPlaylistImported,
    refreshAll,
    refreshPlaylists,
    refreshCloudSongs,
    createPlaylist,
    savePlaylistEdit,
    removePlaylist,
    retryPlaylistCover,
    addSongToPlaylist,
    loadPlaylistSongs,
    getPlaylistsBySource,
    getCloudSongsBySource,
  };
});
