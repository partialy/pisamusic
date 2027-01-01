import { randomUUID } from "node:crypto";
import { parseBinding, type ActionBinding } from "../shared/pmAction/protocol";
import path from "node:path";
import { getAccessPolicyDefaults, usesLegacyAccessPolicyDefaults } from "../config/accessPolicy";
import { configManager } from "../config/configManager";
import { createFileRecord, readFileRecordById } from "../db/configStore";
import { getLegacySidebarPermissions } from "../db/legacyAccessPolicyStore";
import { resolveUserPermissions, type ResolvedUserPermissions } from "../db/userPermissionStore";
import {
  DEFAULT_SIDEBAR_BADGE_RULE,
  SIDEBAR_BADGE_MAX_MINUTE,
  SIDEBAR_BADGE_MODES,
  SIDEBAR_BADGE_PERIODS,
  SIDEBAR_BUILTIN_KEYS,
  SIDEBAR_GRID_COLUMNS,
  completeSidebarMenuIconUpload,
  readSidebarMenuConfig,
  readSidebarMenuIconUpload,
  rememberSidebarMenuIconUpload,
  saveSidebarMenuConfig,
  sidebarBuiltinEnabled,
  type SidebarBadgeMode,
  type SidebarBadgePeriod,
  type SidebarBadgeRule,
  type SidebarBadgeType,
  type SidebarBuiltinIconType,
  type SidebarBuiltinItemStored,
  type SidebarBuiltinKey,
  type SidebarGridColumns,
  type SidebarGridPosition,
  type SidebarIconType,
  type SidebarListSectionStored,
  type SidebarMenuStoredConfig,
  type SidebarMenuStoredItem,
} from "../db/sidebarMenuStore";
import { publicStorageUrl } from "./storage/objectStorage";
import { preparePublicImageUpload, readPublicImageInfo, verifyPublicImageUpload } from "./storage/publicImages";

export const deletingSidebarMenuIcons = new Set<string>();

export const CURRENT_SIDEBAR_MENU_SCHEMA_VERSION = 3;

const MIME_BY_EXT: Record<string, string> = {
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".webp": "image/webp",
};

const MAX_ICON_BYTES = 2 * 1024 * 1024;
const MAX_SVG_BYTES = 16 * 1024;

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
  badgeRule: SidebarBadgeRule;
  subtitleText: string;
  badgeVersion: number;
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
    columns: SidebarGridColumns;
    items: PublicSidebarMenuItem[];
  };
  updatedAt: number;
};

export function projectSidebarMenuPermissions(
  menu: PublicSidebarMenuConfig,
  modules: ResolvedUserPermissions["modules"],
): PublicSidebarMenuConfig {
  if (!menu.builtinItems) return menu;
  const legacy = usesLegacyAccessPolicyDefaults(getAccessPolicyDefaults());
  return {
    ...menu,
    builtinItems: menu.builtinItems.map((item) => {
      switch (item.key) {
        case "firefly":
        case "kl_auto":
          return { ...item, enabled: modules[item.key] };
        case "contact_author":
          return { ...item, enabled: modules.contact_author && (!legacy || item.enabled) };
        default:
          return item;
      }
    }),
  };
}

export async function readSidebarMenuForUser(
  userId: string | null,
  absolutizeUrl: (url: string) => string,
  schemaVersion: number,
): Promise<PublicSidebarMenuConfig> {
  const [menu, permissions] = await Promise.all([
    readPublicSidebarMenu(absolutizeUrl, schemaVersion),
    resolveUserPermissions(userId),
  ]);
  return projectSidebarMenuPermissions(menu, permissions.modules);
}

export type AdminSidebarBuiltinItem = SidebarBuiltinItemStored & {
  iconUrl: string;
};

export type AdminSidebarMenuItem = SidebarMenuStoredItem & {
  iconUrl: string;
};

export type AdminSidebarListSection = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  title: string;
  items: AdminSidebarMenuItem[];
};

export type AdminSidebarMenuConfig = {
  builtinItems: AdminSidebarBuiltinItem[];
  listSections: AdminSidebarListSection[];
  gridSection: {
    enabled: boolean;
    position: SidebarGridPosition;
    columns: SidebarGridColumns;
    items: AdminSidebarMenuItem[];
  };
  updatedAt: number;
};

function requireObject(value: unknown, label: string): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new Error(`${label}格式不正确`);
  }
  return value as Record<string, unknown>;
}

function cleanText(value: unknown, label: string, max: number, required = false): string {
  if (value !== undefined && value !== null && typeof value !== "string") {
    throw new Error(`${label}必须是字符串`);
  }
  const trimmed = (value ?? "").trim();
  if (required && !trimmed) throw new Error(`${label}不能为空`);
  if (trimmed.length > max) throw new Error(`${label}长度不能超过 ${max} 字`);
  return trimmed;
}

function validateAndSanitizeSvg(raw: unknown): string {
  const trimmed = cleanText(raw, "SVG 源码", MAX_SVG_BYTES, true)
    .replace(/^\uFEFF/, "")
    .replace(/<\?xml[\s\S]*?\?>/gi, "")
    .replace(/<!--[\s\S]*?-->/g, "")
    .trim();
  if (Buffer.byteLength(trimmed, "utf8") > MAX_SVG_BYTES) {
    throw new Error(`SVG 源码大小不能超过 ${MAX_SVG_BYTES} 字节`);
  }
  if (!/^<svg\b[\s\S]*<\/svg>$/i.test(trimmed)) {
    throw new Error("SVG 源码必须包含完整的 <svg>...</svg> 标签");
  }
  if (
    /<(script|foreignObject|iframe|object|embed)\b/i.test(trimmed) ||
    /\bon[a-z]+\s*=/i.test(trimmed) ||
    /javascript:/i.test(trimmed) ||
    /\b(?:href|xlink:href|src)\s*=\s*["']\s*https?:/i.test(trimmed)
  ) {
    throw new Error("SVG 源码包含不安全的脚本、事件或外部资源引用");
  }
  return trimmed;
}

function validateImageUrl(raw: unknown): string {
  const value = cleanText(raw, "图片链接", 1000, true);
  let parsed: URL;
  try {
    parsed = new URL(value);
  } catch {
    throw new Error("图标图片链接必须是合法的 HTTPS URL");
  }
  if (parsed.protocol !== "https:" || parsed.username || parsed.password) {
    throw new Error("图标图片链接仅支持 HTTPS，且不能包含账号密码");
  }
  return parsed.toString();
}

async function normalizeIconConfig(
  rawIconType: string,
  rawIconFileId: unknown,
  rawIconValue: unknown,
  allowDefault: boolean,
): Promise<{ iconType: SidebarBuiltinIconType; iconFileId: string | null; iconValue: string }> {
  const validTypes = allowDefault
    ? ["default", "none", "image", "svg", "preset"]
    : ["none", "image", "svg", "preset"];
  if (!validTypes.includes(rawIconType)) {
    throw new Error("不支持的图标类型");
  }
  const iconType = rawIconType as SidebarBuiltinIconType;

  let iconFileId: string | null = null;
  let iconValue = "";
  if (iconType === "image") {
    const fileId =
      rawIconFileId === null || rawIconFileId === undefined
        ? ""
        : cleanText(rawIconFileId, "图标文件 ID", 120, false);
    if (fileId) {
      const file = await readFileRecordById(fileId);
      if (
        !file ||
        file.usageType !== "sidebar-menu-icon" ||
        file.status !== "uploaded" ||
        deletingSidebarMenuIcons.has(fileId)
      ) {
        throw new Error("所选图标文件无效或已删除");
      }
      iconFileId = fileId;
      iconValue = "";
    } else {
      iconValue = validateImageUrl(rawIconValue);
    }
  } else if (iconType === "svg") {
    iconValue = validateAndSanitizeSvg(rawIconValue);
  } else if (iconType === "preset") {
    iconValue = cleanText(rawIconValue, "预置图标标识", 64, true);
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(iconValue)) {
      throw new Error("预置图标标识仅允许字母、数字、下划线和短横线");
    }
  }
  return { iconType, iconFileId, iconValue };
}

// 写入校验：红点规则的分钟必须是 0..44640 的整数，越界或非整数直接抛错（读取时另做宽松归一化）。
function normalizeBadgeMinute(value: unknown, label: string): number {
  // 子字段缺省用默认值 0；显式传入时必须是范围内整数。
  if (value === undefined || value === null) return 0;
  if (
    typeof value !== "number" ||
    !Number.isSafeInteger(value) ||
    value < 0 ||
    value > SIDEBAR_BADGE_MAX_MINUTE
  ) {
    throw new Error(`${label}必须是 0 至 ${SIDEBAR_BADGE_MAX_MINUTE} 之间的整数`);
  }
  return value;
}

/** 校验 item 级定时红点规则；服务端只做存储校验与透传，不计算红点是否显示。 */
export function normalizeBadgeRule(raw: unknown): SidebarBadgeRule {
  // 旧 Admin 未提交 badgeRule（字段缺失）时回落缺省规则：关闭，回退旧 badgeType 判定。
  if (raw === undefined || raw === null) return { ...DEFAULT_SIDEBAR_BADGE_RULE };
  const rule = requireObject(raw, "红点规则");

  const rawMode = rule.mode === undefined ? DEFAULT_SIDEBAR_BADGE_RULE.mode : rule.mode;
  if (typeof rawMode !== "string" || !SIDEBAR_BADGE_MODES.includes(rawMode as SidebarBadgeMode)) {
    throw new Error("不支持的红点规则模式");
  }
  const mode = rawMode as SidebarBadgeMode;

  const rawPeriod = rule.period === undefined ? DEFAULT_SIDEBAR_BADGE_RULE.period : rule.period;
  if (typeof rawPeriod !== "string" || !SIDEBAR_BADGE_PERIODS.includes(rawPeriod as SidebarBadgePeriod)) {
    throw new Error("不支持的红点周期");
  }
  const period = rawPeriod as SidebarBadgePeriod;

  const startMinute = normalizeBadgeMinute(rule.startMinute, "红点显示开始时间");
  const endMinute = normalizeBadgeMinute(rule.endMinute, "红点显示结束时间");
  if (endMinute > 0 && endMinute <= startMinute) {
    throw new Error("红点显示结束时间必须晚于开始时间");
  }

  // mode !== "scheduled" 时时间窗口不参与判定：period 保留（客户端不读取），
  // startMinute/endMinute 统一归 0，保证下发值稳定且不含无意义窗口。
  if (mode !== "scheduled") {
    return { mode, period, startMinute: 0, endMinute: 0 };
  }
  return { mode, period, startMinute, endMinute };
}

async function normalizeMenuItem(
  raw: unknown,
  section: "list" | "grid",
  index: number,
  seenIds: Set<string>,
): Promise<SidebarMenuStoredItem> {
  const item = requireObject(raw, "菜单项");
  const rawId = cleanText(item.id, "菜单项 ID", 64, false) || randomUUID();
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(rawId)) {
    throw new Error("菜单项 ID 仅允许字母、数字、下划线和短横线");
  }
  if (seenIds.has(rawId)) {
    throw new Error(`菜单项 ID 重复：${rawId}`);
  }
  seenIds.add(rawId);

  const name = cleanText(item.name, "菜单名称", 30, true);
  const enabled = item.enabled === undefined ? true : Boolean(item.enabled);
  const sortOrder = Number.isFinite(Number(item.sortOrder)) ? Math.trunc(Number(item.sortOrder)) : index;

  const action = parseBinding(item.action);

  const rawIconType = cleanText(item.iconType, "图标类型", 20, false) || (section === "grid" ? "preset" : "none");
  if (section === "grid" && rawIconType === "none") {
    throw new Error("宫格入口必须配置图标");
  }
  const icon = await normalizeIconConfig(rawIconType, item.iconFileId, item.iconValue, false);

  const rawBadgeType = cleanText(item.badgeType, "角标类型", 20, false) || "none";
  if (!["none", "text", "dot_once", "dot_always"].includes(rawBadgeType)) {
    throw new Error("不支持的角标类型");
  }
  const badgeType = rawBadgeType as SidebarBadgeType;
  if (section === "grid" && badgeType === "text") {
    throw new Error("宫格入口不支持文字副标题");
  }
  const subtitleText = badgeType === "text" ? cleanText(item.subtitleText, "副标题文字", 20, true) : "";
  const rawBadgeVersion = Number(item.badgeVersion);
  const badgeVersion = Number.isSafeInteger(rawBadgeVersion) && rawBadgeVersion >= 1 ? rawBadgeVersion : 1;
  const badgeRule = normalizeBadgeRule(item.badgeRule);

  return {
    id: rawId,
    enabled,
    sortOrder,
    name,
    iconType: icon.iconType as SidebarIconType,
    iconFileId: icon.iconFileId,
    iconValue: icon.iconValue,
    iconColor: normalizeIconColor(item.iconColor),
    badgeType,
    subtitleText,
    badgeVersion,
    badgeRule,
    action,
  };
}

function normalizeIconColor(value: unknown): string {
  if (value == null || value === "") return "";
  if (typeof value !== "string" || !/^#[0-9a-f]{6}$/i.test(value.trim())) {
    throw new Error("图标颜色必须为 #RRGGBB 格式");
  }
  return value.trim().toUpperCase();
}

async function normalizeBuiltinItems(rawInput: unknown): Promise<SidebarBuiltinItemStored[]> {
  const byKey = new Map<SidebarBuiltinKey, Record<string, unknown>>();
  if (Array.isArray(rawInput)) {
    for (const entry of rawInput) {
      const obj = requireObject(entry, "内置菜单项");
      const key = cleanText(obj.key, "内置菜单项键", 40, true) as SidebarBuiltinKey;
      if (!SIDEBAR_BUILTIN_KEYS.includes(key)) {
        throw new Error(`不支持的内置菜单项：${key}`);
      }
      if (byKey.has(key)) {
        throw new Error(`内置菜单项重复：${key}`);
      }
      byKey.set(key, obj);
    }
  }

  const result: SidebarBuiltinItemStored[] = [];
  for (const key of SIDEBAR_BUILTIN_KEYS) {
    const raw = byKey.get(key);
    if (!raw) {
      result.push({
        key,
        enabled: sidebarBuiltinEnabled(key),
        name: "",
        iconType: "default",
        iconFileId: null,
        iconValue: "",
        iconColor: "",
      });
      continue;
    }
    const rawIconType = cleanText(raw.iconType, "内置图标类型", 20, false) || "default";
    const icon = await normalizeIconConfig(rawIconType, raw.iconFileId, raw.iconValue, true);
    result.push({
      key,
      enabled: sidebarBuiltinEnabled(key, raw.enabled),
      name: cleanText(raw.name, "内置菜单名称", 30, false),
      iconType: icon.iconType,
      iconFileId: icon.iconFileId,
      iconValue: icon.iconValue,
      iconColor: normalizeIconColor(raw.iconColor),
    });
  }
  return result;
}

export async function normalizeSidebarMenuConfig(body: unknown): Promise<Omit<SidebarMenuStoredConfig, "updatedAt">> {
  const root = requireObject(body, "侧栏菜单配置");
  const builtinItems = await normalizeBuiltinItems(root.builtinItems);

  const rawSectionsInput = Array.isArray(root.listSections)
    ? root.listSections
    : root.listSection
      ? [root.listSection]
      : [];
  if (rawSectionsInput.length > 20) {
    throw new Error("横栏区块数量不能超过 20 个");
  }

  const gridRaw = requireObject(root.gridSection ?? {}, "宫格入口配置");
  // 旧管理端提交三列时按四列保存。
  if (gridRaw.columns !== undefined && gridRaw.columns !== 3 && gridRaw.columns !== SIDEBAR_GRID_COLUMNS) {
    throw new Error("宫格固定为四列");
  }
  const gridItemsRaw = Array.isArray(gridRaw.items) ? gridRaw.items : [];
  if (gridItemsRaw.length > 50) {
    throw new Error("宫格菜单项不能超过 50 个");
  }

  const seenSectionIds = new Set<string>();
  const seenItemIds = new Set<string>();
  const listSections: SidebarListSectionStored[] = [];

  for (let sIdx = 0; sIdx < rawSectionsInput.length; sIdx++) {
    const secRaw = requireObject(rawSectionsInput[sIdx], "横栏区块");
    const secId = cleanText(secRaw.id, "横栏区块 ID", 64, false) || `section_${randomUUID().slice(0, 8)}`;
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(secId)) {
      throw new Error("横栏区块 ID 仅允许字母、数字、下划线和短横线");
    }
    if (seenSectionIds.has(secId)) {
      throw new Error(`横栏区块 ID 重复：${secId}`);
    }
    seenSectionIds.add(secId);

    const itemsRaw = Array.isArray(secRaw.items) ? secRaw.items : [];
    if (itemsRaw.length > 50) {
      throw new Error("单个区块菜单项不能超过 50 个");
    }
    const items: SidebarMenuStoredItem[] = [];
    for (let i = 0; i < itemsRaw.length; i++) {
      items.push(await normalizeMenuItem(itemsRaw[i], "list", i, seenItemIds));
    }

    listSections.push({
      id: secId,
      enabled: secRaw.enabled === undefined ? true : Boolean(secRaw.enabled),
      sortOrder: Number.isFinite(Number(secRaw.sortOrder)) ? Math.trunc(Number(secRaw.sortOrder)) : sIdx,
      title: cleanText(secRaw.title ?? "", "横栏区块标题", 20, false),
      items,
    });
  }

  const gridItems: SidebarMenuStoredItem[] = [];
  for (let i = 0; i < gridItemsRaw.length; i++) {
    gridItems.push(await normalizeMenuItem(gridItemsRaw[i], "grid", i, seenItemIds));
  }

  return {
    builtinItems,
    listSections: listSections.sort((a, b) => a.sortOrder - b.sortOrder),
    gridSection: {
      enabled: Boolean(gridRaw.enabled),
      position: gridRaw.position === "bottom" ? "bottom" : "top",
      columns: SIDEBAR_GRID_COLUMNS,
      items: gridItems,
    },
  };
}

async function resolveItemIconUrl(
  iconType: SidebarBuiltinIconType,
  iconFileId: string | null,
  iconValue: string,
  absolutizeUrl?: (url: string) => string,
): Promise<string> {
  if (iconType !== "image") return "";
  if (iconFileId) {
    const file = await readFileRecordById(iconFileId);
    if (!file || file.status !== "uploaded") return "";
    const rawUrl = publicStorageUrl(file);
    return absolutizeUrl ? absolutizeUrl(rawUrl) : rawUrl;
  }
  return iconValue;
}

export async function readAdminSidebarMenu(): Promise<AdminSidebarMenuConfig> {
  const cfg = await readSidebarMenuConfig();
  const hydrateItems = async (items: SidebarMenuStoredItem[]): Promise<AdminSidebarMenuItem[]> =>
    Promise.all(
      [...items]
        .sort((a, b) => a.sortOrder - b.sortOrder)
        .map(async (item) => ({
          ...item,
          iconUrl: await resolveItemIconUrl(item.iconType, item.iconFileId, item.iconValue),
        })),
    );

  const builtinItems = await Promise.all(
    cfg.builtinItems.map(async (item) => ({
      ...item,
      iconUrl: await resolveItemIconUrl(item.iconType, item.iconFileId, item.iconValue),
    })),
  );

  const listSections = await Promise.all(
    [...cfg.listSections]
      .sort((a, b) => a.sortOrder - b.sortOrder)
      .map(async (sec) => ({
        ...sec,
        items: await hydrateItems(sec.items),
      })),
  );

  return {
    builtinItems,
    listSections,
    gridSection: {
      ...cfg.gridSection,
      items: await hydrateItems(cfg.gridSection.items),
    },
    updatedAt: cfg.updatedAt,
  };
}

export async function saveManagedSidebarMenu(body: unknown): Promise<AdminSidebarMenuConfig> {
  const normalized = await normalizeSidebarMenuConfig(body);
  const saved = await saveSidebarMenuConfig(normalized);
  configManager.updateLegacyAccessModules(getLegacySidebarPermissions(saved.builtinItems));
  return readAdminSidebarMenu();
}

export function parseSidebarMenuSchemaVersion(raw: unknown): number {
  if (typeof raw === "number" && Number.isFinite(raw)) {
    return Math.trunc(raw);
  }
  if (typeof raw === "string" && /^\d+$/.test(raw.trim())) {
    return Number.parseInt(raw.trim(), 10);
  }
  return 1;
}

export async function readPublicSidebarMenu(
  absolutizeUrl: (url: string) => string,
  schemaVersion = 1,
): Promise<PublicSidebarMenuConfig> {
  // 旧版本客户端（未传 schemaVersion >= 3）返回空壳，防止新数据结构或 app_action 引发异常
  if (schemaVersion < CURRENT_SIDEBAR_MENU_SCHEMA_VERSION) {
    return {
      schemaVersion: 1,
      listSection: {
        enabled: false,
        title: "",
        items: [],
      },
      gridSection: {
        enabled: false,
        position: "top",
        columns: SIDEBAR_GRID_COLUMNS,
        items: [],
      },
      updatedAt: 0,
    };
  }

  const cfg = await readSidebarMenuConfig();

  const buildPublicItems = async (
    items: SidebarMenuStoredItem[],
    section: "list" | "grid",
  ): Promise<PublicSidebarMenuItem[]> => {
    const sorted = [...items].filter((i) => i.enabled).sort((a, b) => a.sortOrder - b.sortOrder);
    const result: PublicSidebarMenuItem[] = [];
    for (const item of sorted) {
      let iconType = item.iconType;
      let iconValue = item.iconValue;
      if (iconType === "image") {
        const resolvedUrl = await resolveItemIconUrl(item.iconType, item.iconFileId, item.iconValue, absolutizeUrl);
        if (!resolvedUrl) {
          if (section === "grid") continue;
          iconType = "none";
          iconValue = "";
        } else {
          iconValue = resolvedUrl;
        }
      }
      result.push({
        id: item.id,
        sortOrder: item.sortOrder,
        name: item.name,
        iconType,
        iconValue,
        iconColor: item.iconColor ?? "",
        badgeType: item.badgeType,
        subtitleText: item.badgeType === "text" ? item.subtitleText : "",
        badgeVersion: item.badgeVersion,
        badgeRule: item.badgeRule,
        action: item.action,
      });
    }
    return result;
  };

  const builtinItems: PublicSidebarBuiltinItem[] = await Promise.all(
    cfg.builtinItems.map(async (item) => {
      let iconType = item.iconType;
      let iconValue = item.iconValue;
      if (iconType === "image") {
        const resolvedUrl = await resolveItemIconUrl(item.iconType, item.iconFileId, item.iconValue, absolutizeUrl);
        if (!resolvedUrl) {
          iconType = "default";
          iconValue = "";
        } else {
          iconValue = resolvedUrl;
        }
      }
      return {
        key: item.key,
        enabled: item.enabled,
        name: item.name,
        iconType,
        iconValue,
        iconColor: item.iconColor ?? "",
      };
    }),
  );

  const listSections: PublicSidebarListSection[] = [];
  for (const sec of [...cfg.listSections].sort((a, b) => a.sortOrder - b.sortOrder)) {
    if (!sec.enabled) continue;
    const items = await buildPublicItems(sec.items, "list");
    if (!items.length) continue;
    listSections.push({
      id: sec.id,
      enabled: true,
      sortOrder: sec.sortOrder,
      title: sec.title,
      items,
    });
  }

  const gridItems = cfg.gridSection.enabled ? await buildPublicItems(cfg.gridSection.items, "grid") : [];
  const firstListSection = listSections[0];

  return {
    schemaVersion: CURRENT_SIDEBAR_MENU_SCHEMA_VERSION,
    builtinItems,
    listSections,
    listSection: firstListSection
      ? { enabled: true, title: firstListSection.title, items: firstListSection.items }
      : { enabled: false, title: "", items: [] },
    gridSection: {
      enabled: cfg.gridSection.enabled && gridItems.length > 0,
      position: cfg.gridSection.position,
      columns: cfg.gridSection.columns,
      items: gridItems,
    },
    updatedAt: cfg.updatedAt,
  };
}

export async function createSidebarMenuIconToken(body: unknown, owner = "admin:system") {
  const b = body as Record<string, unknown> | null;
  const fileName = cleanText(b?.fileName, "文件名", 255, true);
  const mimeType = cleanText(b?.mimeType, "图片类型", 80, true).toLowerCase();
  const fileSize = b?.fileSize;
  if (typeof fileSize !== "number" || !Number.isSafeInteger(fileSize) || fileSize <= 0 || fileSize > MAX_ICON_BYTES) {
    throw new Error("图标大小必须在 1B 至 2MiB 之间");
  }
  if (MIME_BY_EXT[path.extname(fileName).toLowerCase()] !== mimeType) {
    throw new Error("图标仅支持 JPG、PNG、WebP，扩展名与 MIME 必须一致");
  }
  const input = { fileName, fileSize, mimeType };
  const key = "pisamusic/sidebar-menu-icons/" + randomUUID() + path.extname(fileName).toLowerCase();
  const token = await preparePublicImageUpload(owner, "sidebar-menu-icon", key, fileSize, mimeType);
  await rememberSidebarMenuIconUpload(token.key, { ...input, bucket: token.bucket }, token.expiresAt);
  return token;
}

function iconDto(file: NonNullable<Awaited<ReturnType<typeof readFileRecordById>>>) {
  return {
    fileId: file.id,
    url: publicStorageUrl(file),
    fileName: file.fileName,
    fileSize: file.fileSize,
    mimeType: file.mimeType,
  };
}

export async function completeSidebarMenuIcon(body: unknown, owner = "admin:system") {
  const b = body as Record<string, unknown> | null;
  const key = cleanText(b?.key, "对象 Key", 500, true);
  const bucket = cleanText(b?.bucket, "空间", 255, true);
  const session = await readSidebarMenuIconUpload(key);
  if (!session) throw new Error("上传会话不存在");
  const input = JSON.parse(session.input_json) as {
    fileName: string;
    fileSize: number;
    mimeType: string;
    bucket: string;
  };
  if (input.bucket !== bucket) throw new Error("上传空间不匹配");
  if (session.file_id) {
    const existing = await readFileRecordById(session.file_id);
    if (!existing || existing.status !== "uploaded") throw new Error("图标已删除，请重新上传");
    return iconDto(existing);
  }
  if (session.expires_at < Date.now()) throw new Error("上传会话已过期，请重新上传");

  const { object, stat } = await verifyPublicImageUpload({ owner, context: "sidebar-menu-icon", bucket, key, fileSize: input.fileSize });
  if (stat.fileSize !== input.fileSize || stat.mimeType !== input.mimeType) {
    throw new Error("图片实际大小或类型与声明不一致");
  }
  const info = await readPublicImageInfo(object, stat.fileSize);
  const format = String(info.format ?? "").toLowerCase();
  const width = Number(info.width);
  const height = Number(info.height);
  if (
    !["jpeg", "jpg", "png", "webp"].includes(format) ||
    !Number.isSafeInteger(width) ||
    !Number.isSafeInteger(height) ||
    width <= 0 ||
    height <= 0 ||
    width > 2048 ||
    height > 2048
  ) {
    throw new Error("图标必须是宽高不超过 2048px 的 JPG、PNG 或 WebP 图片");
  }
  const detectedMime = format === "jpg" || format === "jpeg" ? "image/jpeg" : `image/${format}`;
  if (detectedMime !== input.mimeType) {
    throw new Error("图片实际格式与声明不一致");
  }
  const completed = await readSidebarMenuIconUpload(key);
  if (completed?.file_id) {
    const existing = await readFileRecordById(completed.file_id);
    if (!existing || existing.status !== "uploaded" || deletingSidebarMenuIcons.has(existing.id)) {
      throw new Error("图标已删除或正在删除，请重新上传");
    }
    return iconDto(existing);
  }
  const file = await createFileRecord({
    id: randomUUID(),
    usageType: "sidebar-menu-icon",
    platform: "",
    version: "",
    assetType: "image",
    provider: object.provider,
    bucket,
    objectKey: key,
    hash: stat.hash,
    fileName: input.fileName,
    mimeType: stat.mimeType,
    fileSize: stat.fileSize,
    downloadUrl: "",
  });
  await completeSidebarMenuIconUpload(key, file.id);
  return iconDto(file);
}
