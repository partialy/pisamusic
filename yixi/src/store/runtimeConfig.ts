import { getUserErrorMessage } from "../utils/userErrorMessage";
import { defineStore } from "pinia";
import electronAPI from "@/utils/electron";
import { applyDirectApiEndpoints } from "@/utils/api/directAPI";
import {
  normalizeBatchDownloadPolicy,
  type BatchDownloadPolicy,
} from "@/batch/batchDownloadPolicy";
import {
  canMusicSource,
  canShareOnlineSong,
  getKuwoRouteConfig,
  getMusicSourceTrialLabel,
  PERMISSION_DENIED_MESSAGE,
  type BootstrapConfigLike,
  type BootstrapMusicSources,
  type BootstrapPlaybackSourceFallbackLike,
  type BootstrapVipPrivileges,
  type MusicCapability,
  type PermissionModuleKey,
} from "@/musicQuality/musicSourceRuntime";

type RuntimeEndpoints = {
  kgServer: string;
  wyServer: string;
  kwServer: string;
  kgProxy: string;
  wyProxy: string;
  kwProxy: string;
};

let pendingRefresh: Promise<RuntimeEndpoints | null> | null = null;
let runtimeListenerRegistered = false;

export const useRuntimeConfigStore = defineStore("runtimeConfig", {
  state: () => ({
    loaded: false,
    loading: false,
    error: "",
    endpoints: null as RuntimeEndpoints | null,
    batchDownloadPolicy: normalizeBatchDownloadPolicy(null) as BatchDownloadPolicy,
    playEnabled: true,
    downloadEnabled: true,
    permissionModules: {} as Partial<Record<PermissionModuleKey, boolean>>,
    vipPrivileges: {} as BootstrapVipPrivileges,
    nonVipQualityCount: 1,
    lowestQualityRouteEnabled: false,
    wyRealIp: "116.25.146.177",
    localMode: false,
    musicSources: null as BootstrapMusicSources | null,
    musicServiceEnabledSources: [] as string[],
    msBaseUrl: "",
    playbackSourceFallback: null as BootstrapPlaybackSourceFallbackLike | null,
    isDev: true,
  }),
  getters: {
    bootstrapSnapshot(state): BootstrapConfigLike {
      return {
        endpoints: state.msBaseUrl ? { msBaseUrl: state.msBaseUrl } : {},
        musicService: { enabledSources: state.musicServiceEnabledSources },
        musicSources: state.musicSources ?? undefined,
        userPermissions: {
          playEnabled: state.playEnabled,
          downloadEnabled: state.downloadEnabled,
          modules: state.permissionModules,
          vipPrivileges: state.vipPrivileges,
        },
        playbackQuality: {
          nonVipQualityCount: state.nonVipQualityCount,
          lowestQualityRouteEnabled: state.lowestQualityRouteEnabled,
          wyRealIp: state.wyRealIp,
        },
        playbackSourceFallback: state.playbackSourceFallback ?? undefined,
      };
    },
  },
  actions: {
    ensureRuntimeListener() {
      if (runtimeListenerRegistered) return;
      runtimeListenerRegistered = true;
      electronAPI.onRuntimeConfigChanged?.(() => {
        void this.refresh(false);
      });
    },

    can(source: string | null | undefined, capability: MusicCapability): boolean {
      return canMusicSource(source, capability, this.bootstrapSnapshot, this.localMode);
    },

    canShareSong(source: string | null | undefined, id: string): boolean {
      return canShareOnlineSong(source, id, this.bootstrapSnapshot, this.localMode);
    },

    trialLabel(source: string | null | undefined, defaultLabel = "试运行"): string | null {
      return getMusicSourceTrialLabel(source, this.bootstrapSnapshot, defaultLabel);
    },

    kuwoRoutes() {
      return getKuwoRouteConfig(this.bootstrapSnapshot);
    },

    hasModule(key: PermissionModuleKey): boolean {
      const val = this.permissionModules[key];
      return val !== false;
    },

    guardModule(key: PermissionModuleKey): boolean {
      if (this.hasModule(key)) return true;
      window.$message?.warning?.(PERMISSION_DENIED_MESSAGE);
      return false;
    },

    applyBootstrap(bootstrap: (BootstrapConfigLike & { batchDownload?: { standardMax?: number; vipLevelMax?: Record<string, number> } | null }) | null | undefined) {
      if (!bootstrap) return;
      if (bootstrap.batchDownload) {
        this.batchDownloadPolicy = normalizeBatchDownloadPolicy(bootstrap.batchDownload);
      }
      this.playEnabled = bootstrap.userPermissions?.playEnabled !== false;
      this.downloadEnabled = bootstrap.userPermissions?.downloadEnabled !== false;
      this.permissionModules = bootstrap.userPermissions?.modules
        ? { ...bootstrap.userPermissions.modules }
        : {};
      this.vipPrivileges = bootstrap.userPermissions?.vipPrivileges
        ? { ...bootstrap.userPermissions.vipPrivileges }
        : {};
      if (bootstrap.playbackSourceFallback !== undefined) {
        this.playbackSourceFallback = bootstrap.playbackSourceFallback ?? null;
      }
      const count = bootstrap.playbackQuality?.nonVipQualityCount;
      this.nonVipQualityCount = typeof count === 'number' && Number.isInteger(count) && count >= 1 && count <= 5 ? count : 1;
      this.lowestQualityRouteEnabled = bootstrap.playbackQuality?.lowestQualityRouteEnabled === true;
      if (typeof bootstrap.playbackQuality?.wyRealIp === "string") {
        this.wyRealIp = bootstrap.playbackQuality.wyRealIp.trim();
      } else if (!bootstrap.playbackQuality || bootstrap.playbackQuality.wyRealIp === undefined) {
        this.wyRealIp = "116.25.146.177";
      }
      this.musicSources = bootstrap.musicSources ?? null;
      this.musicServiceEnabledSources = Array.isArray(bootstrap.musicService?.enabledSources)
        ? [...bootstrap.musicService.enabledSources]
        : [];
      const msBase = typeof bootstrap.endpoints?.msBaseUrl === "string"
        ? bootstrap.endpoints.msBaseUrl.trim()
        : "";
      this.msBaseUrl = msBase;
    },

    async refresh(force = false) {
      this.ensureRuntimeListener();
      if (pendingRefresh) return pendingRefresh;
      this.loading = true;
      this.error = "";
      pendingRefresh = (async () => {
        try {
          const endpoints = await electronAPI.getRuntimeEndpoints(force);
          const [isDev, bootstrap, startupState] = await Promise.all([
            electronAPI.isDevelopmentRuntime(),
            electronAPI.getBootstrapConfig().catch(() => null),
            electronAPI.getStartupServiceState?.().catch(() => null),
          ]);
          this.localMode = Boolean(startupState?.localMode);
          this.applyEndpoints(endpoints);
          this.applyBootstrap(bootstrap);
          this.loaded = true;
          this.isDev = isDev;
          return endpoints;
        } catch (error) {
          const message = getUserErrorMessage(error);
          this.error = message;
          return this.endpoints;
        } finally {
          this.loading = false;
          pendingRefresh = null;
        }
      })();
      return pendingRefresh;
    },

    applyEndpoints(endpoints: RuntimeEndpoints) {
      this.endpoints = endpoints;
      applyDirectApiEndpoints(endpoints);
    },
  },
});
