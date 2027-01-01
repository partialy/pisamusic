import type { DbTransaction } from "./core/types";
import { normalizeStoredBuiltinItems } from "./sidebarMenuStore";

export async function readLegacyAccessModuleDefaults(db: DbTransaction) {
  const [im, sidebar] = await Promise.all([
    db.queryOne<{ enabled: number }>("SELECT enabled FROM im_settings WHERE id = 1"),
    db.queryOne<{ config_json: string }>("SELECT config_json FROM sidebar_menu_config WHERE id = 1"),
  ]);
  const config = sidebar ? JSON.parse(sidebar.config_json) as { builtinItems?: unknown } | null : null;
  const items = normalizeStoredBuiltinItems(config?.builtinItems);
  return {
    contact_author: Number(im?.enabled) === 1,
    firefly: items.find(({ key }) => key === "firefly")?.enabled ?? true,
    kl_auto: items.find(({ key }) => key === "kl_auto")?.enabled ?? false,
  };
}
