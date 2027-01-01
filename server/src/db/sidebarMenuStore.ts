import { getAppDb } from "./appDb";
import { parseBinding, type ActionBinding } from "../shared/pmAction/protocol";
import { migrateSidebarConfig } from "../shared/pmAction/migrationMapper";

export type SidebarIconType = "none" | "image" | "svg" | "preset";
export type SidebarBuiltinIconType = "default" | SidebarIconType;
export type SidebarBadgeType = "none" | "text" | "dot_once" | "dot_always";
export type SidebarGridPosition = "top" | "bottom";
export const SIDEBAR_GRID_COLUMNS = 4;
export type SidebarGridColumns = typeof SIDEBAR_GRID_COLUMNS;

export type SidebarBadgeMode = "off" | "always" | "scheduled";
export type SidebarBadgePeriod = "hourly" | "daily" | "weekly" | "monthly";

/** item 级定时红点规则：红点显隐只依据本规则 + 当前时间，与入口承载的业务无关。 */
export type SidebarBadgeRule = {
  mode: SidebarBadgeMode;
  period: SidebarBadgePeriod;
  /** 周期内起始分钟（含），范围 0..44640 */
  startMinute: number;
  /** 周期内结束分钟（不含），0 表示「到周期结束」，范围 0..44640 */
  endMinute: number;
};

export const SIDEBAR_BADGE_MODES: readonly SidebarBadgeMode[] = ["off", "always", "scheduled"];
export const SIDEBAR_BADGE_PERIODS: readonly SidebarBadgePeriod[] = ["hourly", "daily", "weekly", "monthly"];
export const SIDEBAR_BADGE_MAX_MINUTE = 44640;

/** 缺省规则：关闭，回退旧 badgeType 判定；服务端总是下发，旧配置 JSON 缺失时用此兜底。 */
export const DEFAULT_SIDEBAR_BADGE_RULE: Readonly<SidebarBadgeRule> = Object.freeze({
  mode: "off",
  period: "daily",
  startMinute: 0,
  endMinute: 0,
});

export const SIDEBAR_BUILTIN_KEYS = [
  "import_playlists",
  "firefly",
  "kl_auto",
  "contact_author",
  "link_import",
  "sleep_timer",
  "theme",
] as const;
export type SidebarBuiltinKey = typeof SIDEBAR_BUILTIN_KEYS[number];

export function sidebarBuiltinEnabled(key: SidebarBuiltinKey, value?: unknown): boolean {
  if (key === "kl_auto" || key === "contact_author") {
    return value === true;
  }
  return value === undefined || Boolean(value);
}

export type SidebarBuiltinItemStored = {
  key: SidebarBuiltinKey;
  enabled: boolean;
  name: string;
  iconType: SidebarBuiltinIconType;
  iconFileId: string | null;
  iconValue: string;
  iconColor?: string;
};

export type SidebarMenuStoredItem = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  name: string;
  iconType: SidebarIconType;
  iconFileId: string | null;
  iconValue: string;
  iconColor?: string;
  badgeType: SidebarBadgeType;
  badgeRule: SidebarBadgeRule;
  subtitleText: string;
  badgeVersion: number;
  action: ActionBinding;
};

export type SidebarListSectionStored = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  title: string;
  items: SidebarMenuStoredItem[];
};

export type SidebarGridSectionStored = {
  enabled: boolean;
  position: SidebarGridPosition;
  columns: SidebarGridColumns;
  items: SidebarMenuStoredItem[];
};

export type SidebarMenuStoredConfig = {
  builtinItems: SidebarBuiltinItemStored[];
  listSections: SidebarListSectionStored[];
  gridSection: SidebarGridSectionStored;
  updatedAt: number;
};

export function createDefaultBuiltinItems(): SidebarBuiltinItemStored[] {
  return SIDEBAR_BUILTIN_KEYS.map((key) => ({
    key,
    enabled: sidebarBuiltinEnabled(key),
    name: "",
    iconType: "default",
    iconFileId: null,
    iconValue: "",
    iconColor: "",
  }));
}

export const SIDEBAR_MENU_DEFAULTS: SidebarMenuStoredConfig = {
  builtinItems: createDefaultBuiltinItems(),
  listSections: [],
  gridSection: {
    enabled: false,
    position: "top",
    columns: SIDEBAR_GRID_COLUMNS,
    items: [],
  },
  updatedAt: 0,
};

// 旧配置 JSON 读取时的宽松归一化：非安全整数视为非法归 0，合法整数 clamp 到 0..44640。
function normalizeStoredBadgeMinute(value: unknown): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value)) return 0;
  return Math.min(SIDEBAR_BADGE_MAX_MINUTE, Math.max(0, value));
}

// 兼容旧配置：字段缺失/非法时逐项回落缺省值，保证读出的每个 item 都有合法 badgeRule。
export function normalizeStoredBadgeRule(raw: unknown): SidebarBadgeRule {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return { ...DEFAULT_SIDEBAR_BADGE_RULE };
  }
  const obj = raw as Record<string, unknown>;
  const mode: SidebarBadgeMode =
    typeof obj.mode === "string" && SIDEBAR_BADGE_MODES.includes(obj.mode as SidebarBadgeMode)
      ? (obj.mode as SidebarBadgeMode)
      : DEFAULT_SIDEBAR_BADGE_RULE.mode;
  const period: SidebarBadgePeriod =
    typeof obj.period === "string" && SIDEBAR_BADGE_PERIODS.includes(obj.period as SidebarBadgePeriod)
      ? (obj.period as SidebarBadgePeriod)
      : DEFAULT_SIDEBAR_BADGE_RULE.period;
  return {
    mode,
    period,
    startMinute: normalizeStoredBadgeMinute(obj.startMinute),
    endMinute: normalizeStoredBadgeMinute(obj.endMinute),
  };
}

function normalizeStoredIconColor(value: unknown): string {
  return typeof value === "string" && /^#[0-9a-f]{6}$/i.test(value.trim()) ? value.trim().toUpperCase() : "";
}

function normalizeStoredItem(raw: Partial<SidebarMenuStoredItem>, index: number): SidebarMenuStoredItem {
  return {
    id: typeof raw.id === "string" ? raw.id : "",
    enabled: raw.enabled === undefined ? true : Boolean(raw.enabled),
    sortOrder: typeof raw.sortOrder === "number" && Number.isFinite(raw.sortOrder) ? Math.trunc(raw.sortOrder) : index,
    name: typeof raw.name === "string" ? raw.name : "",
    iconType:
      raw.iconType === "image" || raw.iconType === "svg" || raw.iconType === "preset" ? raw.iconType : "none",
    iconFileId: typeof raw.iconFileId === "string" && raw.iconFileId ? raw.iconFileId : null,
    iconValue: typeof raw.iconValue === "string" ? raw.iconValue : "",
    iconColor: normalizeStoredIconColor(raw.iconColor),
    badgeType:
      raw.badgeType === "text" || raw.badgeType === "dot_once" || raw.badgeType === "dot_always"
        ? raw.badgeType
        : "none",
    badgeRule: normalizeStoredBadgeRule(raw.badgeRule),
    subtitleText: typeof raw.subtitleText === "string" ? raw.subtitleText : "",
    badgeVersion:
      typeof raw.badgeVersion === "number" && Number.isSafeInteger(raw.badgeVersion) && raw.badgeVersion >= 1
        ? raw.badgeVersion
        : 1,
    action: parseBinding(raw.action),
  };
}

export function normalizeStoredBuiltinItems(rawList: unknown): SidebarBuiltinItemStored[] {
  const byKey = new Map<SidebarBuiltinKey, Partial<SidebarBuiltinItemStored>>();
  if (Array.isArray(rawList)) {
    for (const entry of rawList) {
      if (!entry || typeof entry !== "object") continue;
      const item = entry as Partial<SidebarBuiltinItemStored>;
      if (item.key && SIDEBAR_BUILTIN_KEYS.includes(item.key)) {
        byKey.set(item.key, item);
      }
    }
  }
  return SIDEBAR_BUILTIN_KEYS.map((key) => {
    const raw = byKey.get(key);
    const iconType: SidebarBuiltinIconType =
      raw?.iconType === "none" ||
      raw?.iconType === "image" ||
      raw?.iconType === "svg" ||
      raw?.iconType === "preset"
        ? raw.iconType
        : "default";
    return {
      key,
      enabled: sidebarBuiltinEnabled(key, raw?.enabled),
      name: typeof raw?.name === "string" ? raw.name : "",
      iconType,
      iconFileId: typeof raw?.iconFileId === "string" && raw.iconFileId ? raw.iconFileId : null,
      iconValue: typeof raw?.iconValue === "string" ? raw.iconValue : "",
      iconColor: normalizeStoredIconColor(raw?.iconColor),
    };
  });
}

type LegacyStoredConfig = Partial<SidebarMenuStoredConfig> & {
  listSection?: {
    enabled?: boolean;
    title?: string;
    items?: Partial<SidebarMenuStoredItem>[];
  };
};

export async function readSidebarMenuConfig(): Promise<SidebarMenuStoredConfig> {
  // Existing JSON is migrated once under a database transaction; never emit old action fields.
  const db = getAppDb();
  const row = await db.transaction(async tx => {
    const locked = await tx.queryOne<{ config_json: string; updated_at: number }>(
      "SELECT config_json, updated_at FROM sidebar_menu_config WHERE id = 1" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [],
    );
    if (!locked) return null;
    const raw = JSON.parse(locked.config_json) as Record<string, unknown>;
    if (raw.actionSchemaVersion === 1) return locked;
    const next = JSON.stringify({ ...migrateSidebarConfig(raw), actionSchemaVersion: 1 });
    await tx.execute("UPDATE sidebar_menu_config SET config_json = ? WHERE id = 1", [next]);
    return { ...locked, config_json: next };
  });
  if (!row) {
    return {
      builtinItems: createDefaultBuiltinItems(),
      listSections: [],
      gridSection: { ...SIDEBAR_MENU_DEFAULTS.gridSection, items: [] },
      updatedAt: 0,
    };
  }
  const parsed = JSON.parse(row.config_json) as LegacyStoredConfig;
  let listSections: SidebarListSectionStored[] = [];
  if (Array.isArray(parsed.listSections)) {
    listSections = parsed.listSections.map((sec, idx) => ({
      id: typeof sec?.id === "string" && sec.id.trim() ? sec.id.trim() : `section_${idx + 1}`,
      enabled: Boolean(sec?.enabled),
      sortOrder:
        typeof sec?.sortOrder === "number" && Number.isFinite(sec.sortOrder) ? Math.trunc(sec.sortOrder) : idx,
      title: typeof sec?.title === "string" ? sec.title : "",
      items: Array.isArray(sec?.items) ? sec.items.map((it, itemIdx) => normalizeStoredItem(it, itemIdx)) : [],
    }));
  } else if (parsed.listSection) {
    // 兼容旧版单区块配置
    listSections = [
      {
        id: "section_1",
        enabled: Boolean(parsed.listSection.enabled),
        sortOrder: 0,
        title: typeof parsed.listSection.title === "string" ? parsed.listSection.title : "其他",
        items: Array.isArray(parsed.listSection.items)
          ? parsed.listSection.items.map((it, itemIdx) => normalizeStoredItem(it, itemIdx))
          : [],
      },
    ];
  }

  return {
    builtinItems: normalizeStoredBuiltinItems(parsed.builtinItems),
    listSections: listSections.sort((a, b) => a.sortOrder - b.sortOrder),
    gridSection: {
      enabled: Boolean(parsed.gridSection?.enabled),
      position: parsed.gridSection?.position === "bottom" ? "bottom" : "top",
      columns: SIDEBAR_GRID_COLUMNS,
      items: Array.isArray(parsed.gridSection?.items)
        ? parsed.gridSection.items.map((it, itemIdx) => normalizeStoredItem(it, itemIdx))
        : [],
    },
    updatedAt: Number(row.updated_at) || 0,
  };
}

export async function saveSidebarMenuConfig(
  input: Omit<SidebarMenuStoredConfig, "updatedAt">,
): Promise<SidebarMenuStoredConfig> {
  const db = getAppDb();
  return await db.transaction(async () => {
    const now = Date.now();
    await db.execute(
      "UPDATE file_records SET referenced_by = '[]' WHERE usage_type = 'sidebar-menu-icon'",
      [],
    );

    const refsByFileId = new Map<string, Array<{ type: string; id: string }>>();
    const collectRef = (fileId: string | null, refId: string) => {
      if (!fileId) return;
      const list = refsByFileId.get(fileId) ?? [];
      list.push({ type: "sidebar-menu-icon", id: refId });
      refsByFileId.set(fileId, list);
    };

    for (const builtin of input.builtinItems) {
      if (builtin.iconType === "image") {
        collectRef(builtin.iconFileId, `builtin:${builtin.key}`);
      }
    }
    for (const section of input.listSections) {
      for (const item of section.items) {
        if (item.iconType === "image") {
          collectRef(item.iconFileId, item.id);
        }
      }
    }
    for (const item of input.gridSection.items) {
      if (item.iconType === "image") {
        collectRef(item.iconFileId, item.id);
      }
    }

    for (const [fileId, refs] of refsByFileId.entries()) {
      await db.execute(
        "UPDATE file_records SET referenced_by = ? WHERE id = ?",
        [JSON.stringify(refs), fileId],
      );
    }

    const payloadJson = JSON.stringify({ ...input, actionSchemaVersion: 1 });
    const sql =
      db.dialect === "mysql"
        ? "INSERT INTO sidebar_menu_config(id, config_json, updated_at) VALUES (1, ?, ?) ON DUPLICATE KEY UPDATE config_json=VALUES(config_json), updated_at=VALUES(updated_at)"
        : "INSERT INTO sidebar_menu_config(id, config_json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET config_json=excluded.config_json, updated_at=excluded.updated_at";
    await db.execute(sql, [payloadJson, now]);
    return { ...input, updatedAt: now };
  });
}

export async function rememberSidebarMenuIconUpload(
  key: string,
  input: unknown,
  expiresAt: number,
): Promise<void> {
  const db = getAppDb();
  await db.execute(
    "DELETE FROM sidebar_menu_icon_uploads WHERE expires_at < ? AND file_id IS NULL",
    [Date.now()],
  );
  await db.execute(
    "INSERT INTO sidebar_menu_icon_uploads(object_key, input_json, expires_at) VALUES (?, ?, ?)",
    [key, JSON.stringify(input), expiresAt],
  );
}

export async function readSidebarMenuIconUpload(key: string) {
  return (await getAppDb().queryOne(
    "SELECT input_json, expires_at, file_id FROM sidebar_menu_icon_uploads WHERE object_key = ?",
    [key],
  )) as { input_json: string; expires_at: number; file_id: string | null } | undefined;
}

export async function completeSidebarMenuIconUpload(key: string, fileId: string): Promise<void> {
  await getAppDb().execute(
    "UPDATE sidebar_menu_icon_uploads SET file_id = ? WHERE object_key = ?",
    [fileId, key],
  );
}
