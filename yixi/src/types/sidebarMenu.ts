import type { ActionBinding } from "@/action/protocol";
import type { SidebarBadgeRule } from "@/utils/sidebarBadgeRule";

export type SidebarIconType = "none" | "image" | "svg" | "preset";
export type SidebarBuiltinIconType = "default" | SidebarIconType;
export type SidebarBadgeType = "none" | "text" | "dot_once" | "dot_always";
export type SidebarGridPosition = "top" | "bottom";
export type SidebarBuiltinKey = "import_playlists" | "link_import" | "sleep_timer" | "theme" | "firefly" | "kl_auto";

export type PublicSidebarBuiltinItem = {
  key: SidebarBuiltinKey;
  enabled: boolean;
  name: string;
  iconType: SidebarBuiltinIconType;
  iconValue: string;
  iconColor?: string;
};

export type PublicSidebarMenuItem = {
  id: string;
  sortOrder: number;
  name: string;
  iconType: SidebarIconType;
  iconValue: string;
  iconColor?: string;
  badgeType: SidebarBadgeType;
  subtitleText: string;
  badgeVersion: number;
  badgeRule?: SidebarBadgeRule;
  action: ActionBinding;
};

export type PublicSidebarListSection = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  title: string;
  items: PublicSidebarMenuItem[];
};

export type PublicSidebarMenuConfig = {
  schemaVersion: number;
  builtinItems?: PublicSidebarBuiltinItem[];
  listSections?: PublicSidebarListSection[];
  listSection: {
    enabled: boolean;
    title: string;
    items: PublicSidebarMenuItem[];
  };
  gridSection: {
    enabled: boolean;
    position: SidebarGridPosition;
    columns?: 3 | 4;
    items: PublicSidebarMenuItem[];
  };
  updatedAt: number;
};

export type WebHostPrepareResult = {
  url: string;
  trustedHost: boolean;
};

export type WebHostThemeState = {
  isDark: boolean;
  surfaceScheme: "light" | "dark";
  colorScheme: "light" | "dark";
  backgroundMode: "color" | "image";
  imageTone: "light" | "dark";
  accentColor: string;
};

export type WebHostOpenRoutePayload = {
  url: string;
  title?: string;
};

export function createEmptySidebarMenuConfig(): PublicSidebarMenuConfig {
  return {
    schemaVersion: 3,
    builtinItems: [],
    listSections: [],
    listSection: {
      enabled: false,
      title: "",
      items: [],
    },
    gridSection: {
      enabled: false,
      position: "top",
      columns: 3,
      items: [],
    },
    updatedAt: 0,
  };
}
