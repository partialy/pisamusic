import { defineStore } from "pinia";
import electronAPI from "@/utils/electron";
import {
  createEmptySidebarMenuConfig,
  type PublicSidebarListSection,
  type PublicSidebarMenuConfig,
  type PublicSidebarMenuItem,
} from "@/types/sidebarMenu";

const DISMISSED_BADGES_SETTING_KEY = "sidebar-menu-dismissed-badges";

export const PC_FILTERED_APP_ACTIONS = new Set([
  "scan",
  "data_management",
  "playback_settings",
]);

export const PC_SUPPORTED_APP_ACTIONS = new Set([
  "discover",
  "announcements",
  "check_update",
  "download_settings",
  "settings",
  "about",
  "share_app",
  "feedback",
  "login",
  "profile",
]);

export function isSupportedPcSidebarItem(item: PublicSidebarMenuItem): boolean {
  if (!item || !item.id) return false;
  if (item.openType === "app_action") {
    return (
      PC_SUPPORTED_APP_ACTIONS.has(item.actionKey) &&
      !PC_FILTERED_APP_ACTIONS.has(item.actionKey)
    );
  }
  return Boolean(item.url && item.url.trim());
}

function normalizeListSections(config: PublicSidebarMenuConfig): PublicSidebarListSection[] {
  const sourceSections =
    Array.isArray(config.listSections) && config.listSections.length > 0
      ? config.listSections
      : config.listSection?.enabled && Array.isArray(config.listSection.items)
        ? [
            {
              id: "legacy_list_section",
              enabled: true,
              sortOrder: 0,
              title: config.listSection.title || "",
              items: config.listSection.items,
            },
          ]
        : [];

  return [...sourceSections]
    .filter((section) => section.enabled)
    .sort((a, b) => a.sortOrder - b.sortOrder)
    .map((section) => ({
      ...section,
      items: [...(section.items ?? [])]
        .filter(isSupportedPcSidebarItem)
        .sort((a, b) => a.sortOrder - b.sortOrder),
    }))
    .filter((section) => section.items.length > 0);
}

function normalizeGridItems(config: PublicSidebarMenuConfig): PublicSidebarMenuItem[] {
  if (!config.gridSection?.enabled || !Array.isArray(config.gridSection.items)) {
    return [];
  }
  return [...config.gridSection.items]
    .filter(isSupportedPcSidebarItem)
    .sort((a, b) => a.sortOrder - b.sortOrder);
}

export function sidebarBadgeKey(item: Pick<PublicSidebarMenuItem, "id" | "badgeVersion">): string {
  const version = Number.isFinite(item.badgeVersion) && item.badgeVersion >= 1
    ? Math.trunc(item.badgeVersion)
    : 1;
  return `${item.id}:${version}`;
}

export function isSidebarItemRedDotVisible(
  item: PublicSidebarMenuItem,
  dismissedBadgeKeys: readonly string[],
  localMode: boolean,
): boolean {
  if (localMode) return false;
  if (item.badgeType === "dot_always") return true;
  if (item.badgeType === "dot_once") {
    return !dismissedBadgeKeys.includes(sidebarBadgeKey(item));
  }
  return false;
}

export const useSidebarMenuStore = defineStore("sidebarMenu", {
  state: () => ({
    loaded: false,
    loading: false,
    localMode: false,
    rawConfig: createEmptySidebarMenuConfig() as PublicSidebarMenuConfig,
    dismissedBadgeKeys: [] as string[],
  }),
  getters: {
    listSections(state): PublicSidebarListSection[] {
      if (state.localMode) return [];
      return normalizeListSections(state.rawConfig);
    },
    gridItems(state): PublicSidebarMenuItem[] {
      if (state.localMode) return [];
      return normalizeGridItems(state.rawConfig);
    },
    gridColumns(state): 3 | 4 {
      return state.rawConfig.gridSection?.columns === 4 ? 4 : 3;
    },
    hasListSections(): boolean {
      return this.listSections.length > 0;
    },
    hasGridItems(): boolean {
      return this.gridItems.length > 0;
    },
    gridRedDotCount(state): number {
      if (state.localMode) return 0;
      return normalizeGridItems(state.rawConfig).filter((item) =>
        isSidebarItemRedDotVisible(item, state.dismissedBadgeKeys, state.localMode),
      ).length;
    },
    hasGridRedDot(): boolean {
      return this.gridRedDotCount > 0;
    },
  },
  actions: {
    shouldShowRedDot(item: PublicSidebarMenuItem): boolean {
      return isSidebarItemRedDotVisible(item, this.dismissedBadgeKeys, this.localMode);
    },

    async load(forceRefresh = false) {
      if (this.loading) return;
      this.loading = true;
      try {
        const startupState = await electronAPI.getStartupServiceState?.();
        if (startupState?.localMode) {
          this.localMode = true;
          this.rawConfig = createEmptySidebarMenuConfig();
          this.loaded = true;
          return;
        }
        this.localMode = false;

        const [badgeSetting, menuConfig] = await Promise.all([
          electronAPI.getSetting<string[]>(DISMISSED_BADGES_SETTING_KEY).catch(() => null),
          electronAPI.getSidebarMenu({ forceRefresh }),
        ]);

        if (Array.isArray(badgeSetting?.value)) {
          this.dismissedBadgeKeys = badgeSetting.value.filter(
            (v): v is string => typeof v === "string" && v.length > 0,
          );
        }
        if (menuConfig && typeof menuConfig === "object") {
          this.rawConfig = menuConfig;
        }
        this.loaded = true;
      } catch {
        // 加载失败时保留已有菜单，不阻断主界面使用
      } finally {
        this.loading = false;
      }
    },

    markItemClicked(item: PublicSidebarMenuItem) {
      if (item.badgeType !== "dot_once") return;
      const key = sidebarBadgeKey(item);
      if (this.dismissedBadgeKeys.includes(key)) return;
      const next = [...this.dismissedBadgeKeys, key];
      this.dismissedBadgeKeys = next;
      void electronAPI.setSetting(DISMISSED_BADGES_SETTING_KEY, next, 1).catch(() => undefined);
    },
  },
});
