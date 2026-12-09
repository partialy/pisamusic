import { parseAction, parseBinding, selectAction, supportsPlatform } from "@/action/protocol";
import { defineStore } from "pinia";
import electronAPI from "@/utils/electron";
import {
  createEmptySidebarMenuConfig,
  type PublicSidebarBuiltinItem,
  type PublicSidebarListSection,
  type PublicSidebarMenuConfig,
  type PublicSidebarMenuItem,
} from "@/types/sidebarMenu";
import {
  resolveSidebarBadgeVisible,
  sidebarBadgeDismissKey,
  sidebarBadgeKey,
} from "@/utils/sidebarBadgeRule";
import { normalizeSidebarIconColor } from "@/utils/sidebarIconColor";

export { sidebarBadgeKey }; // 保留原有导出名

const DISMISSED_BADGES_SETTING_KEY = "sidebar-menu-dismissed-badges";

// 红点时钟句柄：模块级单例，重复 load / 多组件调用只注册一次
let badgeClock: { timer: ReturnType<typeof setInterval>; cleanup: () => void } | null = null;

export function isSupportedPcSidebarItem(item: PublicSidebarMenuItem): boolean {
  if (!item || !item.id) return false;
  try { return supportsPlatform(parseAction(selectAction(parseBinding(item.action), "desktop")), "desktop"); }
  catch { return false; }
}

function normalizeSidebarItem(item: PublicSidebarMenuItem): PublicSidebarMenuItem {
  const iconColor = normalizeSidebarIconColor(item.iconColor) ?? "";
  if ((item.iconColor ?? "") === iconColor) return item;
  return { ...item, iconColor };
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
        .map(normalizeSidebarItem)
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
    .map(normalizeSidebarItem)
    .sort((a, b) => a.sortOrder - b.sortOrder);
}

export function isSidebarItemRedDotVisible(
  item: PublicSidebarMenuItem,
  nowMs: number,
  dismissedBadgeKeys: readonly string[],
  localMode: boolean,
): boolean {
  return resolveSidebarBadgeVisible(item, nowMs, dismissedBadgeKeys, localMode);
}

export const useSidebarMenuStore = defineStore("sidebarMenu", {
  state: () => ({
    loaded: false,
    loading: false,
    localMode: false,
    nowMs: Date.now(),
    rawConfig: createEmptySidebarMenuConfig() as PublicSidebarMenuConfig,
    dismissedBadgeKeys: [] as string[],
  }),
  getters: {
    fireflyBuiltinItem(state): PublicSidebarBuiltinItem | null {
      if (state.localMode) return null;
      const items = state.rawConfig.builtinItems;
      if (!Array.isArray(items)) return null;
      const item = items.find((entry) => entry?.key === "firefly");
      if (!item) return null;
      const iconColor = normalizeSidebarIconColor(item.iconColor) ?? "";
      return (item.iconColor ?? "") === iconColor ? item : { ...item, iconColor };
    },
    showFireflyEntry(state): boolean {
      if (state.localMode) return false;
      const items = state.rawConfig.builtinItems;
      if (!Array.isArray(items)) return true;
      const item = items.find((entry) => entry?.key === "firefly");
      return item ? item.enabled !== false : true;
    },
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
        isSidebarItemRedDotVisible(item, state.nowMs, state.dismissedBadgeKeys, state.localMode),
      ).length;
    },
    hasGridRedDot(): boolean {
      return this.gridRedDotCount > 0;
    },
  },
  actions: {
    shouldShowRedDot(item: PublicSidebarMenuItem): boolean {
      return isSidebarItemRedDotVisible(item, this.nowMs, this.dismissedBadgeKeys, this.localMode);
    },

    refreshBadgeClock() {
      this.nowMs = Date.now();
    },

    startBadgeClock() {
      if (badgeClock) return; // 幂等：重复调用不重复注册
      this.refreshBadgeClock();
      if (typeof window === "undefined" || typeof document === "undefined") return;
      const onFocus = () => this.refreshBadgeClock();
      const onVisibilityChange = () => {
        if (document.visibilityState === "visible") this.refreshBadgeClock();
      };
      const onOnline = () => this.refreshBadgeClock();
      const timer = setInterval(() => this.refreshBadgeClock(), 60_000);
      window.addEventListener("focus", onFocus);
      document.addEventListener("visibilitychange", onVisibilityChange);
      window.addEventListener("online", onOnline);
      badgeClock = {
        timer,
        cleanup: () => {
          window.removeEventListener("focus", onFocus);
          document.removeEventListener("visibilitychange", onVisibilityChange);
          window.removeEventListener("online", onOnline);
        },
      };
    },

    stopBadgeClock() {
      if (!badgeClock) return;
      clearInterval(badgeClock.timer);
      badgeClock.cleanup();
      badgeClock = null;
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
          this.rawConfig = menuConfig.schemaVersion === 3 ? menuConfig : createEmptySidebarMenuConfig();
        }
        this.loaded = true;
      } catch {
        // 加载失败时保留已有菜单，不阻断主界面使用
      } finally {
        this.loading = false;
        // 成功 / 失败 / 本地模式均刷新时钟并确保自刷新启动（start 幂等）
        this.refreshBadgeClock();
        this.startBadgeClock();
      }
    },

    markItemClicked(item: PublicSidebarMenuItem) {
      // 判定与写入使用同一时刻，避免 0 点 / 整点等周期边界前后不一致
      this.refreshBadgeClock();
      const ruleKey = sidebarBadgeDismissKey(item, item.badgeRule, this.nowMs);
      if (ruleKey) {
        // 同一 item 只保留当前周期消除键，跨周期旧键自动清理，集合不增长
        const prefix = `${sidebarBadgeKey(item)}:`;
        const next = [
          ...this.dismissedBadgeKeys.filter((key) => !key.startsWith(prefix)),
          ruleKey,
        ];
        this.dismissedBadgeKeys = next;
        void electronAPI.setSetting(DISMISSED_BADGES_SETTING_KEY, next, 1).catch(() => undefined);
        return;
      }
      if (item.badgeRule?.mode === "always") return;
      if (item.badgeType !== "dot_once") return;
      const key = sidebarBadgeKey(item);
      if (this.dismissedBadgeKeys.includes(key)) return;
      const next = [...this.dismissedBadgeKeys, key];
      this.dismissedBadgeKeys = next;
      void electronAPI.setSetting(DISMISSED_BADGES_SETTING_KEY, next, 1).catch(() => undefined);
    },
  },
});
