import type { DbTransaction } from "./core/types";
import { normalizeStoredBuiltinItems, type SidebarBuiltinItemStored } from "./sidebarMenuStore";

export function getLegacySidebarPermissions(items: readonly SidebarBuiltinItemStored[]) {
  return {
    firefly: items.find(({ key }) => key === "firefly")?.enabled ?? true,
    kl_auto: items.find(({ key }) => key === "kl_auto")?.enabled ?? false,
  };
}

export async function readLegacyAccessModuleDefaults(db: DbTransaction) {
  const [im, sidebar] = await Promise.all([
    db.queryOne<{ enabled: number }>("SELECT enabled FROM im_settings WHERE id = 1"),
    db.queryOne<{ config_json: string }>("SELECT config_json FROM sidebar_menu_config WHERE id = 1"),
  ]);
  let builtinItems: unknown;
  if (sidebar) {
    try {
      const config = JSON.parse(sidebar.config_json) as { builtinItems?: unknown } | null;
      builtinItems = config?.builtinItems;
    } catch (error) {
      console.warn("[权限中心] 无法读取旧侧栏开关，使用初始配置", error);
    }
  }
  return {
    contact_author: Number(im?.enabled) === 1,
    ...getLegacySidebarPermissions(normalizeStoredBuiltinItems(builtinItems)),
  };
}
