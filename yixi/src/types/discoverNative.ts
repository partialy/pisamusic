import type { ActionBinding } from "@/action/protocol";
import type { SidebarBadgeRule } from "@/utils/sidebarBadgeRule";

export const DISCOVER_MODULE_IDS = [
  "notice_strip",
  "admin_banner",
  "listening_digest",
  "firefly_top3",
  "listen_together",
  "service_grid",
  "hot_keywords",
  "new_songs",
  "faq_quick",
] as const;

export type DiscoverModuleId = (typeof DISCOVER_MODULE_IDS)[number];

export type DiscoverTone = "sky" | "violet" | "emerald" | "amber" | "rose";

export type DiscoverNativeModule = {
  id: DiscoverModuleId;
  enabled: boolean;
  sortOrder: number;
};

export type DiscoverNotice = {
  id: string;
  sourceAnnouncementId?: string | null;
  badge: string;
  tone: string;
  title: string;
  action?: ActionBinding | null;
};

export type DiscoverBannerItem = {
  id: string;
  capsule: string;
  title: string;
  subtitle: string;
  bgType: "gradient" | "image";
  bgGradient: DiscoverTone;
  bgImageUrl: string;
  bgImageFileId?: string | null;
  thumbUrl: string;
  thumbFileId?: string | null;
  sortOrder: number;
  action?: ActionBinding | null;
};

export type DiscoverBannerConfig = {
  autoPlay: boolean;
  intervalMs: number;
  items: DiscoverBannerItem[];
};

export type DiscoverServiceEntry = {
  id: string;
  title: string;
  subtitle: string;
  tone: DiscoverTone;
  icon: string;
  badgeRule: SidebarBadgeRule;
  badgeVersion: number;
  action?: ActionBinding | null;
};

export type DiscoverFaq = {
  id: string;
  sourceFaqId?: string | null;
  question: string;
  answer: string;
};

export type DiscoverNativeLayout = {
  schemaVersion: number;
  updatedAt: number;
  modules: DiscoverNativeModule[];
  notices: DiscoverNotice[];
  banner: DiscoverBannerConfig;
  serviceEntries: DiscoverServiceEntry[];
  faqs: DiscoverFaq[];
  faqMoreAction?: ActionBinding | null;
};

export type CheckinRewardItem = {
  day: number;
  rewardType: string;
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  label: string;
};

export type CheckinLogItem = {
  id: string;
  checkinDay: string;
  streakDays: number;
  cycleDay: number;
  rewardType: string;
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  extraQuotaGranted?: number;
  vipDaysGranted?: number;
  rewardLabel: string;
  createdAt: number;
};

export type CheckinStatus = {
  enabled: boolean;
  serverDay: string;
  monthKey: string;
  rulesNote: string;
  rewards: CheckinRewardItem[];
  isLoggedIn: boolean;
  checkedInToday: boolean;
  currentStreak: number;
  completedCycleDays: number;
  nextCycleDay: number;
  totalDays: number;
  extraRemaining: number;
  todayReward?: CheckinRewardItem | null;
  monthLogs?: CheckinLogItem[];
  recentLogs: CheckinLogItem[];
};

export type CheckinSubmitResult = {
  checkedInToday: boolean;
  currentStreak: number;
  totalDays: number;
  extraRemaining: number;
  reward?: CheckinRewardItem | null;
  todayReward?: CheckinRewardItem | null;
};

export type CheckinHistoryPage = {
  list: CheckinLogItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type DiscoverHotKeyword = {
  keyword: string;
  reason?: string;
};

export function createDefaultDiscoverNativeLayout(): DiscoverNativeLayout {
  return {
    schemaVersion: 1,
    updatedAt: 0,
    modules: DISCOVER_MODULE_IDS.map((id, index) => ({
      id,
      enabled: id !== "firefly_top3",
      sortOrder: index,
    })),
    notices: [],
    banner: {
      autoPlay: true,
      intervalMs: 4500,
      items: [],
    },
    serviceEntries: [],
    faqs: [],
    faqMoreAction: null,
  };
}

function isModuleId(value: unknown): value is DiscoverModuleId {
  return typeof value === "string" && (DISCOVER_MODULE_IDS as readonly string[]).includes(value);
}

function normalizeTone(value: unknown, fallback: DiscoverTone = "sky"): DiscoverTone {
  return value === "sky" || value === "violet" || value === "emerald" || value === "amber" || value === "rose"
    ? value
    : fallback;
}

export function normalizeDiscoverNativeLayout(input: unknown): DiscoverNativeLayout {
  const fallback = createDefaultDiscoverNativeLayout();
  if (!input || typeof input !== "object") return fallback;
  const raw = input as Record<string, unknown>;

  const seen = new Set<DiscoverModuleId>();
  const modules: DiscoverNativeModule[] = [];
  if (Array.isArray(raw.modules)) {
    for (const entry of raw.modules) {
      if (!entry || typeof entry !== "object") continue;
      const item = entry as Record<string, unknown>;
      if (!isModuleId(item.id) || seen.has(item.id)) continue;
      seen.add(item.id);
      modules.push({
        id: item.id,
        enabled: item.enabled !== false,
        sortOrder: typeof item.sortOrder === "number" && Number.isFinite(item.sortOrder) ? item.sortOrder : modules.length,
      });
    }
  }
  for (const id of DISCOVER_MODULE_IDS) {
    if (!seen.has(id)) {
      modules.push({ id, enabled: false, sortOrder: modules.length + 100 });
    }
  }
  modules.sort((a, b) => a.sortOrder - b.sortOrder);

  const notices: DiscoverNotice[] = Array.isArray(raw.notices)
    ? raw.notices
        .filter((n): n is Record<string, unknown> => Boolean(n && typeof n === "object"))
        .map((n, idx) => ({
          id: typeof n.id === "string" && n.id ? n.id : `notice_${idx}`,
          sourceAnnouncementId: typeof n.sourceAnnouncementId === "string" ? n.sourceAnnouncementId : null,
          badge: typeof n.badge === "string" && n.badge ? n.badge : "公告",
          tone: typeof n.tone === "string" && n.tone ? n.tone : "sky",
          title: typeof n.title === "string" ? n.title : "",
          action: (n.action as ActionBinding | null | undefined) ?? null,
        }))
        .filter((n) => n.title.trim().length > 0)
        .slice(0, 2)
    : [];

  const rawBanner = raw.banner && typeof raw.banner === "object" ? (raw.banner as Record<string, unknown>) : {};
  const bannerItems: DiscoverBannerItem[] = Array.isArray(rawBanner.items)
    ? rawBanner.items
        .filter((b): b is Record<string, unknown> => Boolean(b && typeof b === "object"))
        .map((b, idx) => ({
          id: typeof b.id === "string" && b.id ? b.id : `banner_${idx}`,
          capsule: typeof b.capsule === "string" ? b.capsule : "",
          title: typeof b.title === "string" ? b.title : "",
          subtitle: typeof b.subtitle === "string" ? b.subtitle : "",
          bgType: b.bgType === "image" ? ("image" as const) : ("gradient" as const),
          bgGradient: normalizeTone(b.bgGradient, "sky"),
          bgImageUrl: typeof b.bgImageUrl === "string" ? b.bgImageUrl : "",
          bgImageFileId: typeof b.bgImageFileId === "string" ? b.bgImageFileId : null,
          thumbUrl: typeof b.thumbUrl === "string" ? b.thumbUrl : "",
          thumbFileId: typeof b.thumbFileId === "string" ? b.thumbFileId : null,
          sortOrder: typeof b.sortOrder === "number" && Number.isFinite(b.sortOrder) ? b.sortOrder : idx,
          action: (b.action as ActionBinding | null | undefined) ?? null,
        }))
        .filter((b) => b.title.trim().length > 0)
        .sort((a, b) => a.sortOrder - b.sortOrder)
    : [];

  const serviceEntries: DiscoverServiceEntry[] = Array.isArray(raw.serviceEntries)
    ? raw.serviceEntries
        .filter((s): s is Record<string, unknown> => Boolean(s && typeof s === "object"))
        .map((s, idx) => ({
          id: typeof s.id === "string" && s.id ? s.id : `service_${idx}`,
          title: typeof s.title === "string" ? s.title : "",
          subtitle: typeof s.subtitle === "string" ? s.subtitle : "",
          tone: normalizeTone(s.tone, "sky"),
          icon: typeof s.icon === "string" && s.icon ? s.icon : "spark",
          badgeRule:
            s.badgeRule && typeof s.badgeRule === "object"
              ? (s.badgeRule as SidebarBadgeRule)
              : ({ mode: "off", period: "daily", startMinute: 0, endMinute: 0 } as SidebarBadgeRule),
          badgeVersion: typeof s.badgeVersion === "number" && Number.isFinite(s.badgeVersion) ? s.badgeVersion : 1,
          action: (s.action as ActionBinding | null | undefined) ?? null,
        }))
        .filter((s) => s.title.trim().length > 0)
        .slice(0, 4)
    : [];

  const faqs: DiscoverFaq[] = Array.isArray(raw.faqs)
    ? raw.faqs
        .filter((f): f is Record<string, unknown> => Boolean(f && typeof f === "object"))
        .map((f, idx) => ({
          id: typeof f.id === "string" && f.id ? f.id : `faq_${idx}`,
          sourceFaqId: typeof f.sourceFaqId === "string" ? f.sourceFaqId : null,
          question: typeof f.question === "string" ? f.question : "",
          answer: typeof f.answer === "string" ? f.answer : "",
        }))
        .filter((f) => f.question.trim().length > 0 && f.answer.trim().length > 0)
        .slice(0, 3)
    : [];

  return {
    schemaVersion: typeof raw.schemaVersion === "number" ? raw.schemaVersion : 1,
    updatedAt: typeof raw.updatedAt === "number" ? raw.updatedAt : 0,
    modules,
    notices,
    banner: {
      autoPlay: rawBanner.autoPlay !== false,
      intervalMs:
        typeof rawBanner.intervalMs === "number" && Number.isFinite(rawBanner.intervalMs)
          ? Math.min(15_000, Math.max(2_000, rawBanner.intervalMs))
          : 4500,
      items: bannerItems,
    },
    serviceEntries,
    faqs,
    faqMoreAction: (raw.faqMoreAction as ActionBinding | null | undefined) ?? null,
  };
}

export type ExtraQuotaLog = {
  id: string;
  delta: number;
  balanceBefore: number;
  balanceAfter: number;
  sourceType: string;
  createdAt: number;
};
export type ExtraQuotaHistoryPage = {
  list: ExtraQuotaLog[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export function extraQuotaSourceLabel(source: string): string {
  return ({
    register_gift: "注册赠送", redeem_code: "兑换码", daily_checkin: "每日签到",
    credential_contribution: "萤火计划", admin_adjust: "管理员调整",
    download_charge: "播放与下载扣次", subject_closed: "账号注销",
    correction: "余额修正", benefit_grant: "权益发放",
  } as Record<string, string>)[source] ?? "其他来源";
}
