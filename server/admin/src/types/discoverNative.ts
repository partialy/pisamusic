import type { ActionBinding } from "../shared/pmAction/protocol";
import type { Announcement } from "./config";
import type { SidebarBadgeRule } from "./sidebarMenu";

export const DISCOVER_MODULE_IDS = [
  "checkin_quota",
  "notice_strip",
  "admin_banner",
  "listening_digest",
  "listen_together",
  "service_grid",
  "hot_keywords",
  "new_songs",
  "faq_quick",
] as const;

export type DiscoverModuleId = (typeof DISCOVER_MODULE_IDS)[number];
export type DiscoverNoticeTone = "brand" | "amber" | "rose" | "sky" | "emerald" | "violet";
export type DiscoverSemanticTone = "sky" | "violet" | "rose" | "emerald" | "amber";
export type DiscoverBannerBgType = "gradient" | "image";
export type DiscoverImageSlot = "banner-bg" | "banner-thumb";

export type DiscoverNativeModuleConfig = {
  id: DiscoverModuleId;
  enabled: boolean;
  sortOrder: number;
};

export type DiscoverNoticeItem = {
  id: string;
  sourceAnnouncementId: string | null;
  badge: string;
  tone: DiscoverNoticeTone;
  title: string;
  action: ActionBinding;
};

export type DiscoverBannerItem = {
  id: string;
  capsule: string;
  title: string;
  subtitle: string;
  bgType: DiscoverBannerBgType;
  bgGradient: DiscoverSemanticTone;
  bgImageUrl: string;
  bgImageFileId: string | null;
  thumbUrl: string;
  thumbFileId: string | null;
  sortOrder: number;
  action: ActionBinding;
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
  tone: DiscoverSemanticTone;
  icon: string;
  badgeRule: SidebarBadgeRule;
  badgeVersion: number;
  action: ActionBinding;
};

export type DiscoverFaqItem = {
  id: string;
  sourceFaqId: string | null;
  question: string;
  answer: string;
};

export type DiscoverNativeLayout = {
  schemaVersion: 1;
  updatedAt: number;
  modules: DiscoverNativeModuleConfig[];
  notices: DiscoverNoticeItem[];
  banner: DiscoverBannerConfig;
  serviceEntries: DiscoverServiceEntry[];
  faqs: DiscoverFaqItem[];
  faqMoreAction: ActionBinding | null;
};

export type DiscoverModuleMeta = {
  id: DiscoverModuleId;
  name: string;
  kind: "native" | "upstream" | "admin";
  kindLabel: string;
  description: string;
};

export const DISCOVER_MODULE_META: Record<DiscoverModuleId, DiscoverModuleMeta> = {
  checkin_quota: {
    id: "checkin_quota",
    name: "顶部签到与配额",
    kind: "native",
    kindLabel: "原生组件",
    description: "游客态引导登录；未签展开大卡；已签自动收缩为 40dp 紧凑条",
  },
  notice_strip: {
    id: "notice_strip",
    name: "官方公告条",
    kind: "admin",
    kindLabel: "Admin 内容",
    description: "最多 2 条单行公告，支持从「公告管理」导入并二次编辑",
  },
  admin_banner: {
    id: "admin_banner",
    name: "运营轮播",
    kind: "admin",
    kindLabel: "Admin 内容",
    description: "支持胶囊、标题、副标题、语义渐变或图片背景、可选小图与自动轮播",
  },
  listening_digest: {
    id: "listening_digest",
    name: "我的听歌足迹",
    kind: "native",
    kindLabel: "原生组件",
    description: "客户端直连听歌统计展示本周时长、最常循环与音源占比",
  },
  listen_together: {
    id: "listen_together",
    name: "一起听快捷卡",
    kind: "native",
    kindLabel: "原生组件",
    description: "PM 提供创建/输房号/扫码；Yixi 提供创建/输房号/粘贴邀请链接",
  },
  service_grid: {
    id: "service_grid",
    name: "服务与常用入口",
    kind: "admin",
    kindLabel: "Admin 内容",
    description: "固定 4 个入口：PM 为 2×2 网格，Yixi 宽屏为 4 列单排，共用定时红点",
  },
  hot_keywords: {
    id: "hot_keywords",
    name: "大家正在搜",
    kind: "upstream",
    kindLabel: "上游趋势",
    description: "客户端直连热搜词流（Top 3 高亮），点击跳转站内搜索",
  },
  new_songs: {
    id: "new_songs",
    name: "跨源新歌速递",
    kind: "upstream",
    kindLabel: "上游趋势",
    description: "客户端按启用音源拉取新歌，支持按源筛选、播放全部与单曲播放",
  },
  faq_quick: {
    id: "faq_quick",
    name: "常见问题速览",
    kind: "admin",
    kindLabel: "Admin 内容",
    description: "1–3 条手风琴问答，支持从「FAQ 管理」导入纯文本摘要并独立修改",
  },
};

export const DISCOVER_NOTICE_TONE_OPTIONS: Array<{
  value: DiscoverNoticeTone;
  label: string;
  tagColor: string;
}> = [
  { value: "brand", label: "品牌蓝", tagColor: "blue" },
  { value: "amber", label: "琥珀金", tagColor: "gold" },
  { value: "rose", label: "珊瑚红", tagColor: "magenta" },
  { value: "sky", label: "晴空蓝", tagColor: "cyan" },
  { value: "emerald", label: "翡翠绿", tagColor: "green" },
  { value: "violet", label: "丁香紫", tagColor: "purple" },
];

export const DISCOVER_SEMANTIC_TONE_OPTIONS: Array<{
  value: DiscoverSemanticTone;
  label: string;
  gradient: string;
  accent: string;
  stroke: string;
  tagColor: string;
}> = [
  {
    value: "sky",
    label: "晴空蓝",
    gradient: "linear-gradient(135deg, #f2f9ff 0%, #e1f1ff 55%, #cfe8ff 100%)",
    accent: "#0369a1",
    stroke: "rgba(14, 165, 233, 0.28)",
    tagColor: "cyan",
  },
  {
    value: "violet",
    label: "丁香紫",
    gradient: "linear-gradient(135deg, #f7f4ff 0%, #ede6ff 55%, #e2d8ff 100%)",
    accent: "#6d28d9",
    stroke: "rgba(139, 92, 246, 0.28)",
    tagColor: "purple",
  },
  {
    value: "rose",
    label: "珊瑚红",
    gradient: "linear-gradient(135deg, #fff5f7 0%, #ffe8ee 52%, #ffdce6 100%)",
    accent: "#e11d48",
    stroke: "rgba(244, 63, 94, 0.26)",
    tagColor: "magenta",
  },
  {
    value: "emerald",
    label: "翡翠绿",
    gradient: "linear-gradient(135deg, #f0fdf7 0%, #dcfce9 55%, #c7f6dc 100%)",
    accent: "#047857",
    stroke: "rgba(16, 185, 129, 0.26)",
    tagColor: "green",
  },
  {
    value: "amber",
    label: "琥珀金",
    gradient: "linear-gradient(135deg, #fffbf0 0%, #fff2d6 55%, #ffe8ba 100%)",
    accent: "#b45309",
    stroke: "rgba(245, 158, 11, 0.28)",
    tagColor: "gold",
  },
];

export const DISCOVER_SERVICE_ICON_OPTIONS: Array<{ value: string; label: string }> = [
  { value: "ticket", label: "兑换码 / 券 (ticket)" },
  { value: "spark", label: "音质 / 亮点 (spark)" },
  { value: "download", label: "下载管理 (download)" },
  { value: "upload", label: "歌曲投稿 (upload)" },
  { value: "chat", label: "反馈 / 对话 (chat)" },
  { value: "gift", label: "福利活动 (gift)" },
  { value: "compass", label: "发现探索 (compass)" },
  { value: "headphones", label: "听歌 / 音频 (headphones)" },
  { value: "star", label: "精选收藏 (star)" },
  { value: "shield", label: "安全保障 (shield)" },
];

export function createDiscoverItemId(prefix: string): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `${prefix}_${crypto.randomUUID().replace(/-/g, "").slice(0, 12)}`;
  }
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 6)}`;
}

export function extractAnnouncementPlainSummary(ann: Announcement, maxLen = 120): string {
  const parts: string[] = [];
  for (const block of ann.content?.blocks ?? []) {
    if (block.type === "text" || block.type === "highlight") {
      const cleaned = block.text.replace(/\s+/g, " ").trim();
      if (cleaned) parts.push(cleaned);
    }
  }
  const joined = parts.join(" ").trim() || ann.publisher || "系统公告";
  return joined.length <= maxLen ? joined : `${joined.slice(0, maxLen - 1)}…`;
}
