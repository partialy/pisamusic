import { randomUUID } from "node:crypto";
import { readFileRecordById } from "../db/configStore";
import {
  DISCOVER_BANNER_BG_TYPES,
  DISCOVER_MODULE_IDS,
  DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD,
  DISCOVER_NOTICE_TONES,
  DISCOVER_SEMANTIC_TONES,
  readDiscoverNativeRow,
  saveDiscoverNativeConfig,
  type DiscoverBannerBgType,
  type DiscoverBannerConfigStored,
  type DiscoverBannerItemStored,
  type DiscoverFaqItem,
  type DiscoverModuleId,
  type DiscoverNativeModuleConfig,
  type DiscoverNativeStoredConfig,
  type DiscoverNoticeItem,
  type DiscoverNoticeTone,
  type DiscoverSemanticTone,
  type DiscoverServiceEntryStored,
} from "../db/discoverNativeStore";
import { normalizeStoredBadgeRule } from "../db/sidebarMenuStore";
import { buildAction, parseBinding, ProtocolError, type ActionBinding } from "../shared/pmAction/protocol";
import { readBusinessDomain } from "./businessPagesService";
import { cleanupUnreferencedDiscoverImages, deletingDiscoverImages } from "./discoverImageService";
import { normalizeBadgeRule } from "./sidebarMenuService";
import { publicStorageUrl } from "./storage/objectStorage";

export class DiscoverNativeValidationError extends Error {}

const ID_PATTERN = /^[A-Za-z0-9_-]{1,64}$/;
const DEFAULT_BUSINESS_ORIGIN = "https://pisamusic.partialy.cn";

function requireObject(value: unknown, label: string): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new DiscoverNativeValidationError(`${label}格式不正确`);
  }
  return value as Record<string, unknown>;
}

function cleanText(value: unknown, label: string, max: number, required = false): string {
  if (value !== undefined && value !== null && typeof value !== "string") {
    throw new DiscoverNativeValidationError(`${label}必须是字符串`);
  }
  const trimmed = (value ?? "").trim();
  if (required && !trimmed) throw new DiscoverNativeValidationError(`${label}不能为空`);
  if (trimmed.length > max) throw new DiscoverNativeValidationError(`${label}长度不能超过 ${max} 字`);
  return trimmed;
}

function cleanId(raw: unknown, label: string, seen: Set<string>, fallbackPrefix: string): string {
  const id = cleanText(raw, `${label} ID`, 64, false) || `${fallbackPrefix}_${randomUUID().slice(0, 8)}`;
  if (!ID_PATTERN.test(id)) {
    throw new DiscoverNativeValidationError(`${label} ID 仅允许字母、数字、下划线和短横线`);
  }
  if (seen.has(id)) {
    throw new DiscoverNativeValidationError(`${label} ID 重复：${id}`);
  }
  seen.add(id);
  return id;
}

function parseActionBinding(raw: unknown, label: string): ActionBinding {
  try {
    return parseBinding(raw);
  } catch (error) {
    if (error instanceof ProtocolError) {
      throw new DiscoverNativeValidationError(`${label}动作配置无效：${error.message}`);
    }
    throw new DiscoverNativeValidationError(`${label}动作配置无效`);
  }
}

function validateHttpsUrl(raw: unknown, label: string): string {
  const value = cleanText(raw, label, 1000, true);
  let parsed: URL;
  try {
    parsed = new URL(value);
  } catch {
    throw new DiscoverNativeValidationError(`${label}必须是合法的 HTTPS URL`);
  }
  if (parsed.protocol !== "https:" || parsed.username || parsed.password) {
    throw new DiscoverNativeValidationError(`${label}仅支持 HTTPS，且不能包含账号密码`);
  }
  return parsed.toString();
}

async function resolveDiscoverImageFileId(rawFileId: unknown, label: string): Promise<string | null> {
  if (rawFileId === undefined || rawFileId === null || rawFileId === "") return null;
  const fileId = cleanText(rawFileId, `${label}文件 ID`, 128, false);
  if (!fileId) return null;
  const file = await readFileRecordById(fileId);
  if (
    !file ||
    file.usageType !== "discover-image" ||
    file.status !== "uploaded" ||
    deletingDiscoverImages.has(fileId)
  ) {
    throw new DiscoverNativeValidationError(`${label}图片文件无效或已删除`);
  }
  return fileId;
}

export function createDefaultDiscoverNativeConfig(): DiscoverNativeStoredConfig {
  const origin = readBusinessDomain() || DEFAULT_BUSINESS_ORIGIN;
  const openH5 = (path: string, title: string): ActionBinding => ({
    default: buildAction("open_url", { mode: "no_header", url: `${origin}${path}`, title }),
  });

  return {
    schemaVersion: DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD,
    updatedAt: 0,
    modules: DISCOVER_MODULE_IDS.map((id, sortOrder) => ({ id, enabled: true, sortOrder })),
    notices: [
      {
        id: "notice_default_1",
        sourceAnnouncementId: null,
        badge: "公告",
        tone: "brand",
        title: "发现页原生升级完成，支持双端统一下发与快捷入口",
        action: { default: buildAction("open_page", { page: "announcements" }) },
      },
    ],
    banner: {
      autoPlay: true,
      intervalMs: 4000,
      items: [
        {
          id: "banner_default_1",
          capsule: "全新发现页",
          title: "多音源同步体验已升级",
          subtitle: "支持签到配额、听歌足迹、一起听与热门新歌速递",
          bgType: "gradient",
          bgGradient: "sky",
          bgImageUrl: "",
          bgImageFileId: null,
          thumbUrl: "",
          thumbFileId: null,
          sortOrder: 0,
          action: { default: buildAction("open_page", { page: "announcements" }) },
        },
      ],
    },
    serviceEntries: [
      {
        id: "entry_redeem",
        title: "兑换码中心",
        subtitle: "兑换 VIP 与下载次数",
        tone: "amber",
        icon: "ticket",
        badgeRule: normalizeStoredBadgeRule(null),
        badgeVersion: 1,
        action: openH5("/h5/redeem", "兑换码中心"),
      },
      {
        id: "entry_quality",
        title: "音质与音源说明",
        subtitle: "查看当前可用音源能力",
        tone: "sky",
        icon: "spark",
        badgeRule: normalizeStoredBadgeRule(null),
        badgeVersion: 1,
        action: openH5("/h5/quality", "音质与音源说明"),
      },
      {
        id: "entry_downloads",
        title: "下载管理",
        subtitle: "查看离线歌曲与进度",
        tone: "emerald",
        icon: "download",
        badgeRule: normalizeStoredBadgeRule(null),
        badgeVersion: 1,
        action: { default: buildAction("open_page", { page: "downloads" }) },
      },
      {
        id: "entry_feedback",
        title: "反馈与建议",
        subtitle: "问题排查与官方回复",
        tone: "violet",
        icon: "chat",
        badgeRule: normalizeStoredBadgeRule(null),
        badgeVersion: 1,
        action: { default: buildAction("open_dialog", { dialog: "feedback" }) },
      },
    ],
    faqs: [
      {
        id: "faq_default_1",
        sourceFaqId: null,
        question: "为什么部分音源偶尔播放失败或降档？",
        answer: "在线音源受上游波动与版权策略影响，建议优先选择稳定音源或重试切换。",
      },
      {
        id: "faq_default_2",
        sourceFaqId: null,
        question: "下载配额多久刷新？如何获取额外次数？",
        answer: "常规配额按北京时间自然周期自动复位，每日签到或兑换码可获得永久额外下载次数。",
      },
      {
        id: "faq_default_3",
        sourceFaqId: null,
        question: "一起听支持手机端与桌面端互通吗？",
        answer: "支持 Pisa Music手机端与 Pisa Music桌面端实时互通，创建房间后分享房号即可协同听歌。",
      },
    ],
    faqMoreAction: openH5("/h5/faq", "常见问题"),
  };
}

const DEPRECATED_DISCOVER_MODULE_IDS = new Set(["checkin_quota"]);

function normalizeModulesInput(rawModules: unknown): DiscoverNativeModuleConfig[] {
  if (!Array.isArray(rawModules)) {
    throw new DiscoverNativeValidationError("模块列表格式不正确");
  }
  const seen = new Set<DiscoverModuleId>();
  const normalized: DiscoverNativeModuleConfig[] = [];
  rawModules.forEach((entry, index) => {
    const obj = requireObject(entry, "模块配置");
    const rawId = cleanText(obj.id, "模块 ID", 40, true);
    if (DEPRECATED_DISCOVER_MODULE_IDS.has(rawId)) return;
    const id = rawId as DiscoverModuleId;
    if (!DISCOVER_MODULE_IDS.includes(id)) {
      throw new DiscoverNativeValidationError(`不支持的模块 ID：${id}`);
    }
    if (seen.has(id)) {
      throw new DiscoverNativeValidationError(`模块 ID 重复：${id}`);
    }
    seen.add(id);
    const sortOrder = Number.isFinite(Number(obj.sortOrder)) ? Math.trunc(Number(obj.sortOrder)) : index;
    normalized.push({ id, enabled: Boolean(obj.enabled), sortOrder });
  });

  // 缺失的白名单模块自动补齐并置 enabled: false
  for (const id of DISCOVER_MODULE_IDS) {
    if (!seen.has(id)) {
      normalized.push({ id, enabled: false, sortOrder: normalized.length });
    }
  }
  return normalized
    .sort((a, b) => a.sortOrder - b.sortOrder)
    .map((mod, idx) => ({ ...mod, sortOrder: idx }));
}

function normalizeNoticesInput(rawNotices: unknown): DiscoverNoticeItem[] {
  if (rawNotices === undefined || rawNotices === null) return [];
  if (!Array.isArray(rawNotices)) {
    throw new DiscoverNativeValidationError("公告列表格式不正确");
  }
  if (rawNotices.length > 2) {
    throw new DiscoverNativeValidationError("发现页公告最多配置 2 条");
  }
  const seen = new Set<string>();
  return rawNotices.map((entry, idx) => {
    const obj = requireObject(entry, `第 ${idx + 1} 条公告`);
    const id = cleanId(obj.id, "公告", seen, "notice");
    const sourceAnnouncementId =
      obj.sourceAnnouncementId === undefined || obj.sourceAnnouncementId === null || obj.sourceAnnouncementId === ""
        ? null
        : cleanText(obj.sourceAnnouncementId, "来源公告 ID", 128, false);
    const badge = cleanText(obj.badge, "公告徽标", 12, true);
    const rawTone = cleanText(obj.tone, "公告色系", 20, false) || "brand";
    if (!DISCOVER_NOTICE_TONES.includes(rawTone as DiscoverNoticeTone)) {
      throw new DiscoverNativeValidationError(`不支持的公告色系：${rawTone}`);
    }
    const title = cleanText(obj.title, "公告标题", 120, true);
    const action = parseActionBinding(obj.action, `公告「${title}」`);
    return { id, sourceAnnouncementId, badge, tone: rawTone as DiscoverNoticeTone, title, action };
  });
}

async function normalizeBannerInput(rawBanner: unknown): Promise<DiscoverBannerConfigStored> {
  const obj = requireObject(rawBanner ?? {}, "运营轮播配置");
  const autoPlay = obj.autoPlay === undefined ? true : Boolean(obj.autoPlay);
  const rawInterval = obj.intervalMs === undefined || obj.intervalMs === null ? 4000 : Number(obj.intervalMs);
  if (!Number.isSafeInteger(rawInterval) || rawInterval < 2000 || rawInterval > 15000) {
    throw new DiscoverNativeValidationError("轮播间隔必须在 2000 至 15000 毫秒之间");
  }
  const rawItems = obj.items === undefined || obj.items === null ? [] : obj.items;
  if (!Array.isArray(rawItems)) {
    throw new DiscoverNativeValidationError("轮播项列表格式不正确");
  }
  if (rawItems.length > 8) {
    throw new DiscoverNativeValidationError("运营轮播最多配置 8 项");
  }

  const seen = new Set<string>();
  const items: DiscoverBannerItemStored[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const entry = requireObject(rawItems[i], `第 ${i + 1} 条轮播`);
    const id = cleanId(entry.id, "轮播", seen, "banner");
    const capsule = cleanText(entry.capsule, "轮播胶囊文案", 24, false);
    const title = cleanText(entry.title, "轮播标题", 60, true);
    const subtitle = cleanText(entry.subtitle, "轮播副标题", 120, false);
    const rawBgType = cleanText(entry.bgType, "轮播背景类型", 20, false) || "gradient";
    if (!DISCOVER_BANNER_BG_TYPES.includes(rawBgType as DiscoverBannerBgType)) {
      throw new DiscoverNativeValidationError(`不支持的轮播背景类型：${rawBgType}`);
    }
    const bgType = rawBgType as DiscoverBannerBgType;
    const rawGradient = cleanText(entry.bgGradient, "轮播渐变色", 20, false) || "sky";
    if (!DISCOVER_SEMANTIC_TONES.includes(rawGradient as DiscoverSemanticTone)) {
      throw new DiscoverNativeValidationError(`不支持的轮播渐变色：${rawGradient}`);
    }
    const bgGradient = rawGradient as DiscoverSemanticTone;

    const bgImageFileId = await resolveDiscoverImageFileId(entry.bgImageFileId, `轮播「${title}」背景`);
    let bgImageUrl = "";
    if (bgImageFileId) {
      bgImageUrl = "";
    } else if (bgType === "image") {
      bgImageUrl = validateHttpsUrl(entry.bgImageUrl, `轮播「${title}」背景图地址`);
    } else if (typeof entry.bgImageUrl === "string" && entry.bgImageUrl.trim()) {
      bgImageUrl = validateHttpsUrl(entry.bgImageUrl, `轮播「${title}」背景图地址`);
    }

    const thumbFileId = await resolveDiscoverImageFileId(entry.thumbFileId, `轮播「${title}」小图`);
    let thumbUrl = "";
    if (!thumbFileId && typeof entry.thumbUrl === "string" && entry.thumbUrl.trim()) {
      thumbUrl = validateHttpsUrl(entry.thumbUrl, `轮播「${title}」小图地址`);
    }

    const sortOrder = Number.isFinite(Number(entry.sortOrder)) ? Math.trunc(Number(entry.sortOrder)) : i;
    const action = parseActionBinding(entry.action, `轮播「${title}」`);
    items.push({
      id,
      capsule,
      title,
      subtitle,
      bgType,
      bgGradient,
      bgImageUrl,
      bgImageFileId,
      thumbUrl,
      thumbFileId,
      sortOrder,
      action,
    });
  }

  return {
    autoPlay,
    intervalMs: rawInterval,
    items: items.sort((a, b) => a.sortOrder - b.sortOrder).map((it, idx) => ({ ...it, sortOrder: idx })),
  };
}

function normalizeServiceEntriesInput(
  rawEntries: unknown,
  gridEnabled: boolean,
): DiscoverServiceEntryStored[] {
  const list = rawEntries === undefined || rawEntries === null ? [] : rawEntries;
  if (!Array.isArray(list)) {
    throw new DiscoverNativeValidationError("服务入口列表格式不正确");
  }
  if (gridEnabled && list.length !== 4) {
    throw new DiscoverNativeValidationError("开启「服务与常用入口」模块时必须配置固定 4 个入口");
  }
  if (list.length > 4) {
    throw new DiscoverNativeValidationError("服务与常用入口最多配置 4 个");
  }

  const seen = new Set<string>();
  return list.map((entry, idx) => {
    const obj = requireObject(entry, `第 ${idx + 1} 个服务入口`);
    const id = cleanId(obj.id, "服务入口", seen, "entry");
    const title = cleanText(obj.title, "服务入口标题", 24, true);
    const subtitle = cleanText(obj.subtitle, "服务入口副标题", 40, false);
    const rawTone = cleanText(obj.tone, "服务入口色系", 20, false) || "sky";
    if (!DISCOVER_SEMANTIC_TONES.includes(rawTone as DiscoverSemanticTone)) {
      throw new DiscoverNativeValidationError(`不支持的服务入口色系：${rawTone}`);
    }
    const icon = cleanText(obj.icon, "服务入口图标", 64, true);
    if (!ID_PATTERN.test(icon)) {
      throw new DiscoverNativeValidationError("服务入口图标标识仅允许字母、数字、下划线和短横线");
    }
    let badgeRule;
    try {
      badgeRule = normalizeBadgeRule(obj.badgeRule);
    } catch (error) {
      throw new DiscoverNativeValidationError(error instanceof Error ? error.message : "红点规则无效");
    }
    const rawBadgeVersion = Number(obj.badgeVersion);
    const badgeVersion =
      Number.isSafeInteger(rawBadgeVersion) && rawBadgeVersion >= 1 ? rawBadgeVersion : 1;
    const action = parseActionBinding(obj.action, `服务入口「${title}」`);
    return {
      id,
      title,
      subtitle,
      tone: rawTone as DiscoverSemanticTone,
      icon,
      badgeRule,
      badgeVersion,
      action,
    };
  });
}

function normalizeFaqsInput(rawFaqs: unknown, faqEnabled: boolean): DiscoverFaqItem[] {
  const list = rawFaqs === undefined || rawFaqs === null ? [] : rawFaqs;
  if (!Array.isArray(list)) {
    throw new DiscoverNativeValidationError("常见问题列表格式不正确");
  }
  if (faqEnabled && (list.length < 1 || list.length > 3)) {
    throw new DiscoverNativeValidationError("开启「常见问题」模块时需配置 1 至 3 条问答");
  }
  if (list.length > 3) {
    throw new DiscoverNativeValidationError("常见问题最多配置 3 条");
  }
  const seen = new Set<string>();
  return list.map((entry, idx) => {
    const obj = requireObject(entry, `第 ${idx + 1} 条常见问题`);
    const id = cleanId(obj.id, "常见问题", seen, "faq");
    const sourceFaqId =
      obj.sourceFaqId === undefined || obj.sourceFaqId === null || obj.sourceFaqId === ""
        ? null
        : cleanText(obj.sourceFaqId, "来源 FAQ ID", 128, false);
    const question = cleanText(obj.question, "问题标题", 120, true);
    const answer = cleanText(obj.answer, "问题回答", 600, true);
    return { id, sourceFaqId, question, answer };
  });
}

export async function normalizeDiscoverNativeConfig(
  body: unknown,
): Promise<Omit<DiscoverNativeStoredConfig, "updatedAt">> {
  const root = requireObject(body, "发现页原生配置");
  const modules = normalizeModulesInput(root.modules);
  const enabledMap = new Map(modules.map((m) => [m.id, m.enabled]));
  const notices = normalizeNoticesInput(root.notices);
  const banner = await normalizeBannerInput(root.banner);
  const serviceEntries = normalizeServiceEntriesInput(
    root.serviceEntries,
    Boolean(enabledMap.get("service_grid")),
  );
  const faqs = normalizeFaqsInput(root.faqs, Boolean(enabledMap.get("faq_quick")));
  const faqMoreAction =
    root.faqMoreAction === undefined || root.faqMoreAction === null
      ? null
      : parseActionBinding(root.faqMoreAction, "常见问题全部入口");

  return {
    schemaVersion: DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD,
    modules,
    notices,
    banner,
    serviceEntries,
    faqs,
    faqMoreAction,
  };
}

async function resolveStoredImageUrl(
  fileId: string | null,
  fallbackUrl: string,
  absolutizeUrl?: (url: string) => string,
): Promise<string> {
  if (fileId) {
    const file = await readFileRecordById(fileId);
    if (!file || file.status !== "uploaded") return "";
    const url = publicStorageUrl(file);
    return absolutizeUrl ? absolutizeUrl(url) : url;
  }
  return fallbackUrl;
}

function hydrateModules(rawModules: unknown): DiscoverNativeModuleConfig[] {
  const byId = new Map<DiscoverModuleId, DiscoverNativeModuleConfig>();
  let hadLegacyCheckin = false;
  if (Array.isArray(rawModules)) {
    rawModules.forEach((entry, idx) => {
      if (!entry || typeof entry !== "object") return;
      const obj = entry as Partial<DiscoverNativeModuleConfig> & { id?: string };
      if (obj.id && DEPRECATED_DISCOVER_MODULE_IDS.has(obj.id)) {
        hadLegacyCheckin = true;
        return;
      }
      if (obj.id && DISCOVER_MODULE_IDS.includes(obj.id as DiscoverModuleId) && !byId.has(obj.id as DiscoverModuleId)) {
        const modId = obj.id as DiscoverModuleId;
        byId.set(modId, {
          id: modId,
          enabled: Boolean(obj.enabled),
          sortOrder: typeof obj.sortOrder === "number" && Number.isFinite(obj.sortOrder)
            ? Math.trunc(obj.sortOrder)
            : idx,
        });
      }
    });
  }
  const ordered = [...byId.values()].sort((a, b) => a.sortOrder - b.sortOrder);
  for (const id of DISCOVER_MODULE_IDS) {
    if (!byId.has(id)) {
      if (id === "firefly_top3" && hadLegacyCheckin) {
        const bannerIdx = ordered.findIndex((m) => m.id === "admin_banner");
        const insertAt = bannerIdx >= 0 ? bannerIdx + 1 : 0;
        ordered.splice(insertAt, 0, { id, enabled: true, sortOrder: insertAt });
      } else {
        ordered.push({ id, enabled: false, sortOrder: ordered.length });
      }
    }
  }
  return ordered.map((m, idx) => ({ ...m, sortOrder: idx }));
}

async function hydrateConfig(
  mode: "admin" | "public",
  absolutizeUrl?: (url: string) => string,
): Promise<DiscoverNativeStoredConfig> {
  const row = await readDiscoverNativeRow();
  if (!row) {
    return createDefaultDiscoverNativeConfig();
  }
  const parsed = JSON.parse(row.config_json) as Partial<DiscoverNativeStoredConfig>;
  const modules = hydrateModules(parsed.modules);
  const notices = Array.isArray(parsed.notices) ? parsed.notices : [];
  const rawBanner = parsed.banner ?? { autoPlay: true, intervalMs: 4000, items: [] };
  const rawItems = Array.isArray(rawBanner.items) ? [...rawBanner.items] : [];
  rawItems.sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));

  const items: DiscoverBannerItemStored[] = await Promise.all(
    rawItems.map(async (item, idx) => {
      const bgImageUrl = await resolveStoredImageUrl(
        item.bgImageFileId ?? null,
        item.bgImageUrl ?? "",
        absolutizeUrl,
      );
      const thumbUrl = await resolveStoredImageUrl(
        item.thumbFileId ?? null,
        item.thumbUrl ?? "",
        absolutizeUrl,
      );
      const bgType: DiscoverBannerBgType =
        mode === "public" && item.bgType === "image" && !bgImageUrl
          ? "gradient"
          : item.bgType === "image"
            ? "image"
            : "gradient";
      return {
        ...item,
        bgType,
        bgGradient: DISCOVER_SEMANTIC_TONES.includes(item.bgGradient) ? item.bgGradient : "sky",
        bgImageUrl,
        bgImageFileId: item.bgImageFileId ?? null,
        thumbUrl,
        thumbFileId: item.thumbFileId ?? null,
        sortOrder: idx,
      };
    }),
  );

  const serviceEntries: DiscoverServiceEntryStored[] = Array.isArray(parsed.serviceEntries)
    ? parsed.serviceEntries.map((entry) => ({
        ...entry,
        badgeRule: normalizeStoredBadgeRule(entry.badgeRule),
        badgeVersion:
          typeof entry.badgeVersion === "number" && Number.isSafeInteger(entry.badgeVersion) && entry.badgeVersion >= 1
            ? entry.badgeVersion
            : 1,
      }))
    : [];

  return {
    schemaVersion: DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD,
    updatedAt: Number(row.updated_at) || 0,
    modules,
    notices,
    banner: {
      autoPlay: rawBanner.autoPlay !== false,
      intervalMs:
        typeof rawBanner.intervalMs === "number" && Number.isSafeInteger(rawBanner.intervalMs)
          ? Math.min(15000, Math.max(2000, rawBanner.intervalMs))
          : 4000,
      items,
    },
    serviceEntries,
    faqs: Array.isArray(parsed.faqs) ? parsed.faqs : [],
    faqMoreAction: parsed.faqMoreAction ?? null,
  };
}

export async function hasStoredDiscoverNativeLayout(): Promise<boolean> {
  return Boolean(await readDiscoverNativeRow());
}

export async function readAdminDiscoverNativeLayout(): Promise<DiscoverNativeStoredConfig> {
  return hydrateConfig("admin");
}

export async function readPublicDiscoverNativeLayout(
  absolutizeUrl?: (url: string) => string,
): Promise<DiscoverNativeStoredConfig> {
  return hydrateConfig("public", absolutizeUrl);
}

export async function saveManagedDiscoverNativeLayout(
  body: unknown,
): Promise<DiscoverNativeStoredConfig> {
  const normalized = await normalizeDiscoverNativeConfig(body);
  const { removedFileIds } = await saveDiscoverNativeConfig(normalized);
  await cleanupUnreferencedDiscoverImages(removedFileIds);
  return readAdminDiscoverNativeLayout();
}
