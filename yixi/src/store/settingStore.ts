import { defineStore } from "pinia";
import electronAPI from "@/utils/electron";
import { toRaw } from "vue";
import {DEFAULT_PLAYBACK_TUNING,normalizePlaybackTuning,PLAYBACK_TUNING_SETTING_KEY,type PlaybackTuningConfig} from "@/player/playbackTuning";
import { normalizeDownloadSettings, type DownloadLyricsMode } from "@/utils/downloadSettings";

export type SongNamingMode =
  | "artist-title"
  | "title-artist"
  | "title"
  | "index-title-artist";

export type CloseAppAction = "ask" | "tray" | "quit";

export type BasicSetting = {
  closeAppAction: CloseAppAction;
  autoSkipNoSource: boolean;
  defaultSearchOrigin: string;
};

export type LocalSetting = {
  scanDirectories: string[];
  cacheDirectory: string;
  cacheLimitGb: number;
  downloadDirectory: string;
  downloadConcurrency: number;
  songNamingMode: SongNamingMode;
  embedDownloadCover: boolean;
  embedDownloadLyrics: boolean;
  embedDownloadTags: boolean;
  downloadLyricsMode: DownloadLyricsMode;
};

const BASIC_SETTING_KEY = "basic-setting";
const LEGACY_CLOSE_TYPE_KEY = "closeType";
const DEFAULT_BASIC_SETTING: BasicSetting = {
  closeAppAction: "ask",
  autoSkipNoSource: true,
  defaultSearchOrigin: "kg",
};

const LOCAL_SETTING_KEY = "local-setting";
const MAX_SCAN_DIRECTORIES = 10;
const DEFAULT_LOCAL_SETTING: LocalSetting = {
  scanDirectories: [],
  cacheDirectory: "",
  cacheLimitGb: 10,
  downloadDirectory: "",
  downloadConcurrency: 2,
  songNamingMode: "artist-title",
  embedDownloadCover: true,
  embedDownloadLyrics: true,
  embedDownloadTags: true,
  downloadLyricsMode: "off",
};

export const useSettingStore = defineStore("setting", {
  state: () => ({
    language: "zh-CN",
    quality: "128",
    directRequest: true,
    basic: { ...DEFAULT_BASIC_SETTING } as BasicSetting,
    basicLoaded: false,
    playbackTuning: {...DEFAULT_PLAYBACK_TUNING} as PlaybackTuningConfig,
    playbackTuningLoaded:false,
    local: { ...DEFAULT_LOCAL_SETTING } as LocalSetting,
    localLoaded: false,
  }),
  actions: {
    async initPlaybackTuning(){
      if(this.playbackTuningLoaded)return;
      const record=await electronAPI.getSetting<Partial<PlaybackTuningConfig>>(PLAYBACK_TUNING_SETTING_KEY);
      if(this.playbackTuningLoaded)return;
      this.playbackTuning=normalizePlaybackTuning(record?.value);
      this.playbackTuningLoaded=true;
    },
    async updatePlaybackTuning(patch:Partial<PlaybackTuningConfig>){
      this.playbackTuning=normalizePlaybackTuning({...this.playbackTuning,...patch});
      this.playbackTuningLoaded=true;
      await electronAPI.setSetting(PLAYBACK_TUNING_SETTING_KEY,{...toRaw(this.playbackTuning)},1);
    },
    async initBasicSetting() {
      if (this.basicLoaded) return;
      const record = await electronAPI.getSetting<Partial<BasicSetting>>(BASIC_SETTING_KEY);
      if (record?.value) {
        this.basic = normalizeBasicSetting(record.value);
        this.basicLoaded = true;
        if (record.value.closeAppAction !== this.basic.closeAppAction) {
          await this.persistBasicSetting();
        }
        return;
      }
      // 兼容迁移旧版 localStorage("closeType")
      const legacy = typeof localStorage !== "undefined" ? localStorage.getItem(LEGACY_CLOSE_TYPE_KEY) : null;
      this.basic = {
        closeAppAction: normalizeCloseAppAction(legacy),
        autoSkipNoSource: true,
        defaultSearchOrigin: "kg",
      };
      this.basicLoaded = true;
      await this.persistBasicSetting();
    },

    async updateCloseAppAction(action: CloseAppAction) {
      this.basic.closeAppAction = normalizeCloseAppAction(action);
      this.basicLoaded = true;
      await this.persistBasicSetting();
    },

    async updateAutoSkipNoSource(enabled: boolean) {
      this.basic.autoSkipNoSource = enabled;
      await this.persistBasicSetting();
    },

    async updateDefaultSearchOrigin(origin: string) {
      this.basic.defaultSearchOrigin = normalizeSearchOrigin(origin);
      this.basicLoaded = true;
      await this.persistBasicSetting();
    },
    async persistBasicSetting() {
      const normalized = normalizeBasicSetting(toRaw(this.basic));
      this.basic = normalized;
      await electronAPI.setSetting(BASIC_SETTING_KEY, normalized, 1);
    },

    async initLocalSetting() {
      if (this.localLoaded) return;
      const record = await electronAPI.getSetting<Partial<LocalSetting> & { scanDirectory?: string }>(LOCAL_SETTING_KEY);
      this.local = normalizeLocalSetting(record?.value);
      this.localLoaded = true;
      if (!record?.value || shouldPersistNormalizedSetting(record.value)) {
        await this.persistLocalSetting();
      }
    },

    addScanDirectory() {
      if (this.local.scanDirectories.length >= MAX_SCAN_DIRECTORIES) return;
      this.local.scanDirectories = [...this.local.scanDirectories, ""];
    },

    async chooseScanDirectory(index: number) {
      const selected = await electronAPI.selectDirectory("选择本地扫描目录");
      if (!selected) return;
      const next = [...this.local.scanDirectories];
      next[index] = selected;
      await this.updateScanDirectories(next);
    },

    async removeScanDirectory(index: number) {
      await this.updateScanDirectories(
        this.local.scanDirectories.filter((_, itemIndex) => itemIndex !== index)
      );
    },

    async updateScanDirectories(paths: string[]) {
      this.local.scanDirectories = normalizeScanDirectories(paths);
      await this.persistLocalSetting();
      await electronAPI.refreshLocalLibrary();
    },

    async updateCacheDirectory(path: string) {
      this.local.cacheDirectory = normalizePath(path);
      await this.persistLocalSetting();
      await electronAPI.refreshMediaCachePolicy().catch(() => null);
    },

    async updateDownloadDirectory(path: string) {
      this.local.downloadDirectory = normalizePath(path);
      await this.persistLocalSetting();
    },

    async updateCacheLimitGb(value: number | null) {
      this.local.cacheLimitGb = normalizeCacheLimit(value);
      await this.persistLocalSetting();
      await electronAPI.refreshMediaCachePolicy().catch(() => null);
    },

    async updateDownloadConcurrency(value: number) {
      const previous = this.local.downloadConcurrency;
      this.local.downloadConcurrency = normalizeDownloadConcurrency(value);
      try { await this.persistLocalSetting(); }
      catch (error) { this.local.downloadConcurrency = previous; throw error; }
    },

    async updateSongNamingMode(value: SongNamingMode) {
      this.local.songNamingMode = isSongNamingMode(value)
        ? value
        : DEFAULT_LOCAL_SETTING.songNamingMode;
      await this.persistLocalSetting();
    },

    async updateEmbedDownloadCover(value: boolean) {
      this.local.embedDownloadCover = Boolean(value);
      await this.persistLocalSetting();
    },

    async updateEmbedDownloadLyrics(value: boolean) {
      this.local.embedDownloadLyrics = Boolean(value);
      await this.persistLocalSetting();
    },

    async updateEmbedDownloadTags(value: boolean) {
      this.local.embedDownloadTags = Boolean(value);
      await this.persistLocalSetting();
    },

    async updateDownloadLyricsMode(value: DownloadLyricsMode) {
      this.local.downloadLyricsMode = value;
      await this.persistLocalSetting();
    },

    async chooseCacheDirectory() {
      const selected = await electronAPI.selectDirectory("选择缓存目录");
      if (selected) {
        await this.updateCacheDirectory(selected);
      }
    },

    async chooseDownloadDirectory() {
      const selected = await electronAPI.selectDirectory("选择下载目录");
      if (selected) {
        await this.updateDownloadDirectory(selected);
      }
    },

    async persistLocalSetting() {
      const normalized = normalizeLocalSetting(toRaw(this.local));
      this.local = normalized;
      await electronAPI.setSetting(LOCAL_SETTING_KEY, normalized, 1);
    },
  },
});

export default useSettingStore;

function normalizeLocalSetting(
  input?: (Partial<LocalSetting> & { scanDirectory?: unknown }) | null
): LocalSetting {
  return {
    scanDirectories: normalizeScanDirectories(
      Array.isArray(input?.scanDirectories)
        ? input.scanDirectories
        : input?.scanDirectory
          ? [input.scanDirectory]
          : []
    ),
    cacheDirectory: normalizePath(input?.cacheDirectory),
    cacheLimitGb: normalizeCacheLimit(input?.cacheLimitGb ?? DEFAULT_LOCAL_SETTING.cacheLimitGb),
    downloadDirectory: normalizePath(input?.downloadDirectory),
    downloadConcurrency: normalizeDownloadConcurrency(input?.downloadConcurrency),
    songNamingMode: isSongNamingMode(input?.songNamingMode)
      ? input.songNamingMode
      : DEFAULT_LOCAL_SETTING.songNamingMode,
    ...normalizeDownloadSettings(input),
  };
}

function shouldPersistNormalizedSetting(
  input: (Partial<LocalSetting> & { scanDirectory?: unknown }) | null
) {
  return Boolean(
    input &&
      (!Array.isArray(input.scanDirectories) ||
        input.downloadConcurrency !== normalizeDownloadConcurrency(input.downloadConcurrency) ||
        input.scanDirectory ||
        typeof input.embedDownloadCover !== "boolean" ||
        typeof input.embedDownloadLyrics !== "boolean" ||
        typeof input.embedDownloadTags !== "boolean" ||
        !["off", "word", "line", "all"].includes(input.downloadLyricsMode ?? ""))
  );
}

function normalizeScanDirectories(paths: unknown) {
  if (!Array.isArray(paths)) return [];
  return Array.from(new Set(paths.map(normalizePath).filter(Boolean))).slice(0, MAX_SCAN_DIRECTORIES);
}

function normalizePath(value: unknown) {
  return typeof value === "string" ? value.trim() : "";
}

function normalizeCacheLimit(value: unknown) {
  const parsed = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(parsed)) return DEFAULT_LOCAL_SETTING.cacheLimitGb;
  return Math.max(0, Math.round(parsed * 10) / 10);
}

function isSongNamingMode(value: unknown): value is SongNamingMode {
  return (
    value === "artist-title" ||
    value === "title-artist" ||
    value === "title" ||
    value === "index-title-artist"
  );
}

function normalizeDownloadConcurrency(value: unknown) {
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) && value != null ? Math.min(5, Math.max(1, Math.round(parsed))) : 2;
}

function normalizeBasicSetting(input?: Partial<BasicSetting> | null): BasicSetting {
  return {
    closeAppAction: normalizeCloseAppAction(input?.closeAppAction),
    autoSkipNoSource: input?.autoSkipNoSource !== false,
    defaultSearchOrigin: normalizeSearchOrigin(input?.defaultSearchOrigin),
  };
}

function normalizeSearchOrigin(value: unknown): string {
  const trimmed = typeof value === "string" ? value.trim() : "";
  return /^[a-z0-9:_-]{1,32}$/i.test(trimmed) ? trimmed : "kg";
}

function normalizeCloseAppAction(value: unknown): CloseAppAction {
  if (value === "tray" || value === "minimize") return "tray";
  if (value === "quit" || value === "exit") return "quit";
  return "ask";
}
