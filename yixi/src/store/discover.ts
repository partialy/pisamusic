import { defineStore } from "pinia";
import type { ListeningSummary, ListeningTrackStat, ListeningInsights } from "@/types/listening";
import type { Song } from "@/types/song";
import {
  createDefaultDiscoverNativeLayout,
  type DiscoverHotKeyword,
  type DiscoverNativeLayout,
  type DiscoverServiceEntry,
} from "@/types/discoverNative";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { useUserStore } from "@/store/user";
import { getKgHotSearch, getTopSongs, getWyPersonalizedNewSongs } from "@/utils/api/musicAPI";
import { convertor } from "@/utils/convertor";
import { reportError } from "@/utils/errorReporter";
import electronAPI from "@/utils/electron";
import {
  resolveSidebarBadgeVisible,
  sidebarBadgeDismissKey,
  sidebarBadgeKey,
} from "@/utils/sidebarBadgeRule";

const DISMISSED_DISCOVER_BADGES_KEY = "discover-service-dismissed-badges";

export type DiscoverNewSongEntry = {
  sourceKey: "kg" | "wy";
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
    listeningSummary: null as ListeningSummary | null,
    listeningInsights: null as ListeningInsights | null,
    listeningTrackCount: null as number | null,
    listeningGeneration: 0,
    pageGeneration: 0,
    pageActive: false,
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
        const stored = await electronAPI.getSetting<string[]>(DISMISSED_DISCOVER_BADGES_KEY);
        const list = Array.isArray(stored) ? stored : stored?.value;
        if (Array.isArray(list)) {
          this.dismissedBadgeKeys = list.filter((item): item is string => typeof item === "string");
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
        await electronAPI.setSetting(DISMISSED_DISCOVER_BADGES_KEY, next);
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

    enterPage() { this.pageActive = true; void this.loadListeningPart(false); },
    leavePage() { this.pageActive = false; this.pageGeneration++; this.loading = false; this.refreshing = false; void this.loadListeningPart(false); },

    async loadAll(options?: { silent?: boolean }) {
      const generation = ++this.pageGeneration;
      const silent = Boolean(options?.silent);
      if (silent) {
        this.refreshing = true;
      } else {
        this.loading = true;
      }
      this.refreshBadgeClock();

      const runtime = useRuntimeConfigStore();

      await this.loadLayoutPart(generation);
      if (!this.pageActive || generation !== this.pageGeneration) return;
      await Promise.allSettled([
        this.loadDismissedBadges(),
        this.refreshAccountScoped(),
        this.loadHotKeywordsPart(runtime.can("kg", "search")),
        this.loadNewSongsPart(runtime.can("kg", "play"), runtime.can("wy", "play")),
      ]);

      if (!this.pageActive || generation !== this.pageGeneration) return;
      this.initialized = true;
      this.loading = false;
      this.refreshing = false;
    },

    async refreshAccountScoped() {
      const userStore = useUserStore();
      await this.loadListeningPart(this.pageActive && userStore.isLogin && this.layout.modules.some(mod => mod.id === "listening_digest" && mod.enabled));
    },

    async loadLayoutPart(generation: number) {
      try {
        const layout = await electronAPI.getDiscoverLayout();
        if (generation !== this.pageGeneration || !this.pageActive) return;
        this.layout = layout;
        delete this.moduleErrors.layout;
      } catch (err) {
        if (generation !== this.pageGeneration || !this.pageActive) return;
        this.moduleErrors.layout = "发现页布局加载失败";
        void reportError(err, { scope: "discover", action: "loadLayout" });
      }
    },

    async loadListeningPart(loggedIn: boolean) {
      const generation = ++this.listeningGeneration;
      this.listeningSummary = null;
      this.listeningTracks = [];
      this.listeningInsights = null;
      this.listeningTrackCount = null;
      delete this.moduleErrors.listening;
      if (!loggedIn) return;
      try {
        const insights = await electronAPI.getListeningInsights(7);
        if (generation !== this.listeningGeneration) return;
        if (insights) {
          this.listeningInsights = insights;
          this.listeningSummary = insights.summary;
          this.listeningTrackCount = insights.overview.trackCount;
          return;
        }
        const [summary, tracks] = await Promise.all([
          electronAPI.getListeningSummary({ forceRefresh: false }),
          electronAPI.getListeningTracks({ offset: 0, limit: 1 }),
        ]);
        if (generation !== this.listeningGeneration) return;
        this.listeningSummary = summary;
        this.listeningTracks = tracks.list;
        this.listeningTrackCount = tracks.total;
      } catch (err) {
        if (generation !== this.listeningGeneration) return;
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
  },
});
