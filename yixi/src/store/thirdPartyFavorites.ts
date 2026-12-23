import { defineStore } from "pinia";
import { reactive, ref } from "vue";
import electronAPI from "@/utils/electron";
import type { LibrarySortMode } from "@/utils/librarySort";
import {
  THIRD_PARTY_FAVORITE_SOURCES,
  type ThirdPartyFavoriteRefreshOutcome,
  type ThirdPartyFavoriteSnapshot,
  type ThirdPartyFavoriteSource,
  type ThirdPartyFavoriteSummary,
} from "@/types/thirdPartyFavorites";

function emptySummary(source: ThirdPartyFavoriteSource): ThirdPartyFavoriteSummary {
  return {
    source,
    loggedIn: false,
    expired: false,
    hasSynced: false,
    songCount: 0,
    lastRefreshedAt: 0,
  };
}

function emptySnapshot(source: ThirdPartyFavoriteSource): ThirdPartyFavoriteSnapshot {
  return {
    source,
    loggedIn: false,
    expired: false,
    hasSynced: false,
    lastRefreshedAt: 0,
    songs: [],
  };
}

export const useThirdPartyFavoritesStore = defineStore("thirdPartyFavorites", () => {
  const initialized = ref(false);
  let unsubscribeChanged: (() => void) | null = null;

  const summaries = reactive<Record<ThirdPartyFavoriteSource, ThirdPartyFavoriteSummary>>({
    kg: emptySummary("kg"),
    wy: emptySummary("wy"),
    qq: emptySummary("qq"),
  });

  const snapshots = reactive<Record<ThirdPartyFavoriteSource, ThirdPartyFavoriteSnapshot>>({
    kg: emptySnapshot("kg"),
    wy: emptySnapshot("wy"),
    qq: emptySnapshot("qq"),
  });

  const loading = reactive<Record<ThirdPartyFavoriteSource, boolean>>({
    kg: false,
    wy: false,
    qq: false,
  });

  const refreshing = reactive<Record<ThirdPartyFavoriteSource, boolean>>({
    kg: false,
    wy: false,
    qq: false,
  });

  const errors = reactive<Record<ThirdPartyFavoriteSource, string>>({
    kg: "",
    wy: "",
    qq: "",
  });

  const sortModes = reactive<Record<ThirdPartyFavoriteSource, Exclude<LibrarySortMode, "manual">>>({
    kg: "default",
    wy: "default",
    qq: "default",
  });

  function applySnapshot(snapshot: ThirdPartyFavoriteSnapshot) {
    snapshots[snapshot.source] = snapshot;
    summaries[snapshot.source] = {
      source: snapshot.source,
      loggedIn: snapshot.loggedIn,
      expired: snapshot.expired,
      hasSynced: snapshot.hasSynced,
      songCount: snapshot.songs.length,
      lastRefreshedAt: snapshot.lastRefreshedAt,
    };
  }

  async function loadSummaries() {
    try {
      const list = await electronAPI.getThirdPartyFavoriteSummaries();
      for (const item of list) {
        summaries[item.source] = item;
      }
    } catch {
      // 忽略静默摘要拉取错误
    }
  }

  async function loadSnapshot(source: ThirdPartyFavoriteSource) {
    loading[source] = true;
    try {
      const snap = await electronAPI.getThirdPartyFavoriteSnapshot(source);
      applySnapshot(snap);
      return snap;
    } finally {
      loading[source] = false;
    }
  }

  async function refreshIfDue(source: ThirdPartyFavoriteSource): Promise<ThirdPartyFavoriteRefreshOutcome> {
    if (refreshing[source]) {
      return { ok: true, skipped: true, snapshot: snapshots[source] };
    }
    refreshing[source] = true;
    errors[source] = "";
    try {
      const outcome = await electronAPI.refreshThirdPartyFavoritesIfDue(source);
      applySnapshot(outcome.snapshot);
      if (!outcome.ok && outcome.error) {
        errors[source] = outcome.error;
      }
      return outcome;
    } catch (err) {
      const msg = err instanceof Error ? err.message : "刷新失败";
      errors[source] = msg;
      return { ok: false, error: msg, snapshot: snapshots[source] };
    } finally {
      refreshing[source] = false;
    }
  }

  async function refreshNow(source: ThirdPartyFavoriteSource): Promise<ThirdPartyFavoriteRefreshOutcome> {
    if (refreshing[source]) {
      return { ok: true, skipped: true, snapshot: snapshots[source] };
    }
    refreshing[source] = true;
    errors[source] = "";
    try {
      const outcome = await electronAPI.refreshThirdPartyFavoritesNow(source);
      applySnapshot(outcome.snapshot);
      if (!outcome.ok && outcome.error) {
        errors[source] = outcome.error;
      }
      return outcome;
    } catch (err) {
      const msg = err instanceof Error ? err.message : "刷新失败";
      errors[source] = msg;
      return { ok: false, error: msg, snapshot: snapshots[source] };
    } finally {
      refreshing[source] = false;
    }
  }

  function setSortMode(source: ThirdPartyFavoriteSource, mode: LibrarySortMode) {
    if (mode === "manual") return;
    sortModes[source] = mode;
  }

  async function initStore() {
    if (!unsubscribeChanged) {
      unsubscribeChanged = electronAPI.onThirdPartyFavoritesChanged((changedSource) => {
        void loadSummaries();
        if (changedSource === "all") {
          THIRD_PARTY_FAVORITE_SOURCES.forEach((s) => {
            void loadSnapshot(s);
          });
        } else {
          void loadSnapshot(changedSource);
        }
      });
    }
    await loadSummaries();
    initialized.value = true;
  }

  return {
    initialized,
    summaries,
    snapshots,
    loading,
    refreshing,
    errors,
    sortModes,
    initStore,
    loadSummaries,
    loadSnapshot,
    refreshIfDue,
    refreshNow,
    setSortMode,
  };
});
