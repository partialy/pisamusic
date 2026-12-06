import { defineStore } from "pinia";
import type { ListeningSummary, ListeningTrackStat } from "@/types/listening";
import type { SongDownloadQuotaSnapshot } from "@/types/download";
import type { Song } from "@/types/song";
import {
  createDefaultDiscoverNativeLayout,
  type CheckinStatus,
  type DiscoverHotKeyword,
  type DiscoverNativeLayout,
  type DiscoverServiceEntry,
} from "@/types/discoverNative";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { useUserStore } from "@/store/user";
import { getKgHotSearch, getTopSongs, getWyPersonalizedNewSongs } from "@/utils/api/musicAPI";
import { convertor } from "@/utils/convertor";
import { reportError } from "@/utils/errorReporter";
import {
  resolveSidebarBadgeVisible,
  sidebarBadgeDismissKey,
  sidebarBadgeKey,
} from "@/utils/sidebarBadgeRule";

const DISMISSED_DISCOVER_BADGES_KEY = "discover-service-dismissed-badges";

export type DiscoverNewSongEntry = {
  sourceKey: "kg" | "wy";
  sourceLabel: string;
  song: Song;
};

function parseKgHotKeywords(res: any): DiscoverHotKeyword[] {
  const pool = Array.isArray(res?.data?.info)
    ? res.data.info
    : Array.isArray(res?.data?.list)
      ? res.data.list
      : Array.isArray(res?.info)
        ? res.info
        : [];
  const seen = new Set<string>();
  const out: DiscoverHotKeyword[] = [];
  for (const group of pool) {
    const keywords = Array.isArray(group?.keywords) ? group.keywords : [group];
    for (const item of keywords) {
      const kw = String(item?.keyword ?? item?.name ?? "").trim();
      if (!kw || seen.has(kw)) continue;
      seen.add(kw);
      out.push({
        keyword: kw,
        reason: typeof item?.reason === "string" ? item.reason.trim() : "",
      });
      if (out.length >= 14) return out;
    }
  }
  return out;
}

export const useDiscoverStore = defineStore("discover", {
  state: () => ({
    layout: createDefaultDiscoverNativeLayout() as DiscoverNativeLayout,
    loading: false,
    refreshing: false,
    initialized: false,
    checkinStatus: null as CheckinStatus | null,
    checkinSubmitting: false,
    quota: null as SongDownloadQuotaSnapshot | null,
    listeningSummary: null as ListeningSummary | null,
    listeningTracks: [] as ListeningTrackStat[],
    hotKeywords: [] as DiscoverHotKeyword[],
    newSongs: [] as DiscoverNewSongEntry[],
    selectedNewSongSource: "all" as "all" | "kg" | "wy",
    expandedFaqId: null as string | null,
    dismissedBadgeKeys: [] as string[],
    nowMs: Date.now(),
    moduleErrors: {} as Record<string, string>,
  }),
  actions: {
    refreshBadgeClock() {
      this.nowMs = Date.now();
    },

    async loadDismissedBadges() {
      try {
        const stored = await window.electronAPI.getSetting(DISMISSED_DISCOVER_BADGES_KEY);
        if (Array.isArray(stored)) {
          this.dismissedBadgeKeys = stored.filter((item): item is string => typeof item === "string");
        }
      } catch {
        // 忽略读取失败
      }
    },

    shouldShowServiceBadge(entry: DiscoverServiceEntry): boolean {
      return resolveSidebarBadgeVisible(entry, this.nowMs, this.dismissedBadgeKeys, false);
    },

    async markServiceBadgeClicked(entry: DiscoverServiceEntry) {
      const rule = entry.badgeRule;
      if (rule?.mode === "always") return;
      const key =
        rule?.mode === "scheduled"
          ? sidebarBadgeDismissKey(entry, rule, this.nowMs)
          : sidebarBadgeKey(entry);
      if (!key) return;
      const prefix = `${entry.id}:`;
      const next = [...this.dismissedBadgeKeys.filter((item) => !item.startsWith(prefix)), key];
      this.dismissedBadgeKeys = next;
      try {
        await window.electronAPI.setSetting(DISMISSED_DISCOVER_BADGES_KEY, next);
      } catch {
        // 忽略持久化失败
      }
    },

    setNewSongSource(source: "all" | "kg" | "wy") {
      this.selectedNewSongSource = source;
    },

    toggleFaq(faqId: string) {
      this.expandedFaqId = this.expandedFaqId === faqId ? null : faqId;
    },

    async loadAll(options?: { silent?: boolean }) {
      const silent = Boolean(options?.silent);
      if (silent) {
        this.refreshing = true;
      } else {
        this.loading = true;
      }
      this.refreshBadgeClock();

      const userStore = useUserStore();
      const runtime = useRuntimeConfigStore();

      await Promise.allSettled([
        this.loadDismissedBadges(),
        this.loadLayoutPart(),
        this.loadCheckinPart(),
        this.loadQuotaPart(),
        this.loadListeningPart(userStore.isLogin),
        this.loadHotKeywordsPart(runtime.can("kg", "search")),
        this.loadNewSongsPart(runtime.can("kg", "play"), runtime.can("wy", "play")),
      ]);

      this.initialized = true;
      this.loading = false;
      this.refreshing = false;
    },

    async refreshAccountScoped() {
      const userStore = useUserStore();
      await Promise.allSettled([
        this.loadCheckinPart(),
        this.loadQuotaPart(),
        this.loadListeningPart(userStore.isLogin),
      ]);
    },

    async loadLayoutPart() {
      try {
        const layout = await window.electronAPI.getDiscoverLayout();
        this.layout = layout;
        delete this.moduleErrors.layout;
      } catch (err) {
        this.moduleErrors.layout = "发现页布局加载失败";
        void reportError(err, { scope: "discover", action: "loadLayout" });
      }
    },

    async loadCheckinPart() {
      try {
        this.checkinStatus = await window.electronAPI.getCheckinStatus();
        delete this.moduleErrors.checkin;
      } catch (err) {
        this.moduleErrors.checkin = "签到状态加载失败";
        void reportError(err, { scope: "discover", action: "loadCheckinStatus" });
      }
    },

    async loadQuotaPart() {
      try {
        this.quota = await window.electronAPI.getSongDownloadQuota();
        delete this.moduleErrors.quota;
      } catch (err) {
        this.moduleErrors.quota = "配额信息加载失败";
        void reportError(err, { scope: "discover", action: "loadQuota" });
      }
    },

    async loadListeningPart(loggedIn: boolean) {
      if (!loggedIn) {
        this.listeningSummary = null;
        this.listeningTracks = [];
        return;
      }
      try {
        const [summary, tracks] = await Promise.all([
          window.electronAPI.getListeningSummary({ forceRefresh: false }),
          window.electronAPI.getListeningTracks({ offset: 0, limit: 12 }),
        ]);
        this.listeningSummary = summary;
        this.listeningTracks = Array.isArray(tracks?.list) ? tracks.list : [];
        delete this.moduleErrors.listening;
      } catch (err) {
        this.moduleErrors.listening = "听歌足迹加载失败";
        void reportError(err, { scope: "discover", action: "loadListening" });
      }
    },

    async loadHotKeywordsPart(canSearchKg: boolean) {
      if (!canSearchKg) {
        this.hotKeywords = [];
        return;
      }
      try {
        const res = await getKgHotSearch();
        this.hotKeywords = parseKgHotKeywords(res);
        delete this.moduleErrors.hotKeywords;
      } catch (err) {
        this.moduleErrors.hotKeywords = "热搜加载失败";
        void reportError(err, { scope: "discover", action: "loadHotKeywords" });
      }
    },

    async loadNewSongsPart(canKg: boolean, canWy: boolean) {
      const kgList: DiscoverNewSongEntry[] = [];
      const wyList: DiscoverNewSongEntry[] = [];
      await Promise.allSettled([
        canKg
          ? getTopSongs({ source: "kg" }).then((res: any) => {
              const items = Array.isArray(res?.data) ? res.data.slice(0, 8) : [];
              for (const raw of items) {
                kgList.push({
                  sourceKey: "kg",
                  sourceLabel: "KG",
                  song: convertor.KG.convertKGTopSong(raw),
                });
              }
            })
          : Promise.resolve(),
        canWy
          ? getWyPersonalizedNewSongs({ limit: 8 }).then((res: any) => {
              const items = Array.isArray(res?.result) ? res.result.slice(0, 8) : [];
              for (const raw of items) {
                wyList.push({
                  sourceKey: "wy",
                  sourceLabel: "WY",
                  song: convertor.WY.convertWYPersonalizedNewSong(raw),
                });
              }
            })
          : Promise.resolve(),
      ]);

      const merged: DiscoverNewSongEntry[] = [];
      const max = Math.max(kgList.length, wyList.length);
      for (let i = 0; i < max; i += 1) {
        if (i < wyList.length) merged.push(wyList[i]);
        if (i < kgList.length) merged.push(kgList[i]);
      }
      this.newSongs = merged;
    },

    async performCheckin() {
      if (this.checkinSubmitting) return;
      this.checkinSubmitting = true;
      try {
        const result = await window.electronAPI.submitCheckin();
        await Promise.allSettled([this.loadCheckinPart(), this.loadQuotaPart()]);
        const label = result.reward?.label || result.todayReward?.label;
        const msg = label
          ? `签到成功，已获得 ${label}`
          : `签到成功！已连续签到 ${result.currentStreak} 天`;
        window.$message?.success?.(msg);
      } catch (err) {
        const msg = err instanceof Error && err.message ? err.message : "签到失败，请稍后重试";
        window.$message?.error?.(msg);
        throw err;
      } finally {
        this.checkinSubmitting = false;
      }
    },
  },
});
