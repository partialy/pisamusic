export type SidebarIconType = "none" | "image" | "svg" | "preset";
export type SidebarBuiltinIconType = "default" | SidebarIconType;
export type SidebarBadgeType = "none" | "text" | "dot_once" | "dot_always";
export type SidebarBadgeMode = "off" | "always" | "scheduled";
export type SidebarBadgePeriod = "hourly" | "daily" | "weekly" | "monthly";
export type SidebarOpenType = "web" | "fullscreen_web" | "app_action";
export type SidebarGridPosition = "top" | "bottom";
export type SidebarGridColumns = 3 | 4;
export type SidebarSectionKind = "list" | "grid";
export type SidebarBuiltinKey = "import_playlists" | "link_import" | "sleep_timer" | "theme";

/** item 级定时红点规则：红点显隐只依据本规则 + 当前时间，与入口业务内容无关。 */
export type SidebarBadgeRule = {
  mode: SidebarBadgeMode;
  period: SidebarBadgePeriod;
  /** 周期内起始分钟（含），默认 0，范围 0..44640 */
  startMinute: number;
  /** 周期内结束分钟（不含），默认 0；0 表示「到周期结束」，范围 0..44640 */
  endMinute: number;
};

/** 缺省规则：关闭，回退旧 badgeType 判定。服务端总是下发，旧数据缺失时用此兜底。 */
export const DEFAULT_SIDEBAR_BADGE_RULE: SidebarBadgeRule = {
  mode: "off",
  period: "daily",
  startMinute: 0,
  endMinute: 0,
};

/** 四种周期，含「周期总分钟数」说明，供列表与表单复用。 */
export const SIDEBAR_BADGE_PERIOD_LABELS: Array<{
  value: SidebarBadgePeriod;
  label: string;
  totalMinutesHint: string;
}> = [
  {
    value: "hourly",
    label: "每小时",
    totalMinutesHint: "周期总分钟数 60 分钟（1 小时，从每个整点起算，分钟偏移 0–59）",
  },
  {
    value: "daily",
    label: "每天",
    totalMinutesHint: "周期总分钟数 1440 分钟（1 天，UTC+8 零点起算，分钟偏移 0–1439）",
  },
  {
    value: "weekly",
    label: "每周",
    totalMinutesHint: "周期总分钟数 10080 分钟（7 天，UTC+8 周一零点起算，分钟偏移 0–10079）",
  },
  {
    value: "monthly",
    label: "每月",
    totalMinutesHint:
      "周期总分钟数为当月天数 × 1440 分钟（UTC+8 每月 1 号零点起算，分钟偏移 0–44639，最多 44640）",
  },
];

export type SidebarBuiltinItem = {
  key: SidebarBuiltinKey;
  enabled: boolean;
  name: string;
  iconType: SidebarBuiltinIconType;
  iconFileId: string | null;
  iconValue: string;
  iconUrl: string;
};

export type SidebarMenuItem = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  name: string;
  iconType: SidebarIconType;
  iconFileId: string | null;
  iconValue: string;
  iconUrl: string;
  badgeType: SidebarBadgeType;
  badgeRule: SidebarBadgeRule;
  subtitleText: string;
  badgeVersion: number;
  openType: SidebarOpenType;
  url: string;
  actionKey: string;
};

export type SidebarListSection = {
  id: string;
  enabled: boolean;
  sortOrder: number;
  title: string;
  items: SidebarMenuItem[];
};

export type SidebarGridSection = {
  enabled: boolean;
  position: SidebarGridPosition;
  columns: SidebarGridColumns;
  items: SidebarMenuItem[];
};

export type SidebarMenuConfig = {
  builtinItems: SidebarBuiltinItem[];
  listSections: SidebarListSection[];
  gridSection: SidebarGridSection;
  updatedAt: number;
};

export type SidebarPresetIconOption = {
  key: string;
  label: string;
};

export const SIDEBAR_BUILTIN_META: Array<{
  key: SidebarBuiltinKey;
  defaultName: string;
  defaultIconKey: string;
  description: string;
}> = [
  { key: "import_playlists", defaultName: "导入歌单", defaultIconKey: "login", description: "进入三方账号管理与导入歌单" },
  { key: "link_import", defaultName: "链接导入", defaultIconKey: "link", description: "弹窗粘贴网易云/酷狗歌单链接" },
  { key: "sleep_timer", defaultName: "定时关闭", defaultIconKey: "alarm", description: "设置/查看睡眠定时倒计时" },
  { key: "theme", defaultName: "主题外观", defaultIconKey: "theme", description: "切换浅色/深色/跟随系统主题" },
];

export const SIDEBAR_APP_ACTION_OPTIONS: Array<{ key: string; label: string }> = [
  { key: "discover", label: "发现页" },
  { key: "announcements", label: "系统公告" },
  { key: "check_update", label: "检查更新" },
  { key: "feedback", label: "意见反馈" },
  { key: "scan", label: "扫码" },
  { key: "settings", label: "设置" },
  { key: "login", label: "登录页" },
  { key: "profile", label: "资料页（未登录进入登录页）" },
  { key: "about", label: "关于页面" },
  { key: "share_app", label: "分享App" },
  { key: "data_management", label: "数据管理" },
  { key: "download_settings", label: "下载设置" },
  { key: "playback_settings", label: "播放设置" },
];

export function getSidebarAppActionLabel(actionKey: string): string {
  return SIDEBAR_APP_ACTION_OPTIONS.find((item) => item.key === actionKey)?.label ?? actionKey;
}

export const SIDEBAR_PRESET_ICON_OPTIONS: SidebarPresetIconOption[] = [
  { key: "link", label: "link（链接）" },
  { key: "login", label: "login（导入/登录）" },
  { key: "alarm", label: "alarm（定时/闹钟）" },
  { key: "theme", label: "theme（主题外观）" },
  { key: "feedback", label: "feedback（意见反馈）" },
  { key: "announcement", label: "announcement（系统公告）" },
  { key: "update", label: "update（检查更新/火箭）" },
  { key: "settings", label: "settings（设置）" },
  { key: "scan", label: "scan（扫一扫）" },
  { key: "about", label: "about（关于/信息）" },
  { key: "share", label: "share（分享）" },
  { key: "download", label: "download（下载）" },
  { key: "audio_quality", label: "audio_quality（音质/播放）" },
  { key: "play", label: "play（播放）" },
  { key: "library", label: "library（资料库/数据）" },
  { key: "history", label: "history（历史/最近）" },
];

function pad2(value: number): string {
  return value.toString().padStart(2, "0");
}

/** 把「周期内分钟偏移」转成可读时间点；每小时周期直接展示分钟偏移。 */
function formatBadgeRuleMinute(period: SidebarBadgePeriod, minute: number): string {
  const clamped = Math.max(0, Math.round(minute));
  if (period === "hourly") return `第 ${clamped} 分钟`;
  const dayOffset = Math.floor(clamped / 1440);
  const time = `${pad2(Math.floor((clamped % 1440) / 60))}:${pad2(clamped % 60)}`;
  if (period === "daily") return time;
  if (period === "weekly") {
    const names = ["一", "二", "三", "四", "五", "六", "日"];
    return `周${names[dayOffset] ?? dayOffset + 1} ${time}`;
  }
  return `第 ${dayOffset + 1} 天 ${time}`;
}

/** 返回中文规则摘要，供列表 Tag 与表单复用，如「每天 08:00–10:00 显示」。 */
export function describeSidebarBadgeRule(rule?: SidebarBadgeRule | null): string {
  const r = rule ?? DEFAULT_SIDEBAR_BADGE_RULE;
  if (r.mode === "always") return "常驻显示";
  if (r.mode === "off") return "关闭";
  const start = formatBadgeRuleMinute(r.period, r.startMinute);
  const tail =
    r.endMinute > 0
      ? `${start}–${formatBadgeRuleMinute(r.period, r.endMinute)} 显示`
      : `${start} 起显示`;
  const prefix =
    r.period === "weekly"
      ? "每"
      : `${SIDEBAR_BADGE_PERIOD_LABELS.find((p) => p.value === r.period)?.label ?? r.period} `;
  return `${prefix}${tail}`;
}
