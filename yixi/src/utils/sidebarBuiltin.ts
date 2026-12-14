import type { PublicSidebarBuiltinItem, SidebarBuiltinKey } from "@/types/sidebarMenu";
import { normalizeSidebarIconColor } from "./sidebarIconColor";

/** 本地模式下不消费远端配置，保留 PC 本地功能的默认入口；在线专属萤火除外。 */
export function resolveSidebarBuiltin(
  items: readonly PublicSidebarBuiltinItem[] | undefined,
  key: SidebarBuiltinKey,
  localMode: boolean,
): PublicSidebarBuiltinItem | null {
  if (localMode || !Array.isArray(items)) return null;
  const item = items.find((entry) => entry?.key === key);
  if (!item) return null;
  return { ...item, iconColor: normalizeSidebarIconColor(item.iconColor) ?? "" };
}

export function isSidebarBuiltinVisible(item: PublicSidebarBuiltinItem | null, key: SidebarBuiltinKey, localMode: boolean): boolean {
  if (key === "kl_auto") return !localMode && item?.enabled === true;
  return !(localMode && key === "firefly") && item?.enabled !== false;
}

export function sidebarBuiltinLabel(item: PublicSidebarBuiltinItem | null, fallback: string): string {
  return item?.name?.trim() || fallback;
}
