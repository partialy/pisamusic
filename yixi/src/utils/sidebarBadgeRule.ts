// 侧栏红点「定时规则」唯一判定入口：只依据规则 + 当前周期 + 本周期点击状态，不感知入口承载的业务。
const BEIJING_OFFSET_MS = 8 * 3600_000;
const MINUTE_MS = 60_000;
const MAX_RULE_MINUTE = 44_640; // 31 天 × 1440

export type SidebarBadgeMode = "off" | "always" | "scheduled";
export type SidebarBadgePeriod = "hourly" | "daily" | "weekly" | "monthly";
export type SidebarBadgeRule = {
  mode: SidebarBadgeMode;
  period: SidebarBadgePeriod;
  startMinute: number; // 周期内起始分钟（含）
  endMinute: number; // 周期内结束分钟（不含），0 表示到周期结束
};

export const DEFAULT_SIDEBAR_BADGE_RULE: SidebarBadgeRule = {
  mode: "off",
  period: "daily",
  startMinute: 0,
  endMinute: 0,
};

// 承载规则与旧徽标字段的最小 item 结构，避免与 types/sidebarMenu 形成循环依赖
export type SidebarBadgeRuleItem = {
  id: string;
  badgeType?: string | null;
  badgeVersion?: number | null;
  badgeRule?: SidebarBadgeRule | null;
};

function isMode(value: unknown): value is SidebarBadgeMode {
  return value === "off" || value === "always" || value === "scheduled";
}
function isPeriod(value: unknown): value is SidebarBadgePeriod {
  return value === "hourly" || value === "daily" || value === "weekly" || value === "monthly";
}
function normalizeMinute(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return 0;
  return Math.min(MAX_RULE_MINUTE, Math.max(0, Math.trunc(value)));
}

// 非法/缺字段一律规范化为 off，保证后续计算不抛异常
function normalizeRule(input: unknown): SidebarBadgeRule {
  if (!input || typeof input !== "object") return { ...DEFAULT_SIDEBAR_BADGE_RULE };
  const raw = input as Record<string, unknown>;
  const mode = raw.mode;
  if (!isMode(mode)) return { ...DEFAULT_SIDEBAR_BADGE_RULE };
  const period = raw.period;
  if (mode === "scheduled" && !isPeriod(period)) return { ...DEFAULT_SIDEBAR_BADGE_RULE };
  return {
    mode,
    period: isPeriod(period) ? period : "daily",
    startMinute: normalizeMinute(raw.startMinute),
    endMinute: normalizeMinute(raw.endMinute),
  };
}

// 计算 UTC+8 当前周期起点与该周期总分钟数，供窗口判定与周期消除键共用
function getSidebarBadgePeriod(
  rule: SidebarBadgeRule,
  nowMs: number,
): { periodStartMs: number; totalMinutes: number } | null {
  const now = Number.isFinite(nowMs) ? nowMs : Date.now();
  const shifted = new Date(now + BEIJING_OFFSET_MS);
  const y = shifted.getUTCFullYear();
  const m = shifted.getUTCMonth(); // 0-based
  const d = shifted.getUTCDate();
  const h = shifted.getUTCHours();
  const dow = shifted.getUTCDay(); // 0 = 周日
  const mondayDiff = dow === 0 ? 6 : dow - 1;

  let periodStartUtcMs: number;
  let totalMinutes: number;
  switch (rule.period) {
    case "hourly":
      periodStartUtcMs = Date.UTC(y, m, d, h, 0, 0);
      totalMinutes = 60;
      break;
    case "daily":
      periodStartUtcMs = Date.UTC(y, m, d, 0, 0);
      totalMinutes = 1440;
      break;
    case "weekly":
      periodStartUtcMs = Date.UTC(y, m, d - mondayDiff, 0, 0);
      totalMinutes = 10_080;
      break;
    case "monthly":
      periodStartUtcMs = Date.UTC(y, m, 1, 0, 0);
      totalMinutes = new Date(Date.UTC(y, m + 1, 0)).getUTCDate() * 1440;
      break;
    default:
      return null;
  }
  return { periodStartMs: periodStartUtcMs - BEIJING_OFFSET_MS, totalMinutes };
}

export function sidebarBadgeKey(item: Pick<SidebarBadgeRuleItem, "id" | "badgeVersion">): string {
  const raw = item.badgeVersion;
  const version = typeof raw === "number" && Number.isFinite(raw) && raw >= 1 ? Math.trunc(raw) : 1;
  return `${item.id}:${version}`;
}

/**
 * 周期消除键：${id}:${badgeVersion}:${period}:${周期起点时间戳}。
 * 每个周期起点不同，跨周期后键自然失效，红点自动重现；always / off 返回 null。
 */
export function sidebarBadgeDismissKey(
  item: SidebarBadgeRuleItem,
  rule: SidebarBadgeRule | null | undefined,
  nowMs: number,
): string | null {
  const r = normalizeRule(rule);
  if (r.mode !== "scheduled") return null;
  const period = getSidebarBadgePeriod(r, nowMs);
  if (!period) return null;
  return `${sidebarBadgeKey(item)}:${r.period}:${period.periodStartMs}`;
}

// 按 UTC+8 周期窗口判断规则是否命中（always 恒命中）
export function isSidebarBadgeRuleVisible(
  rule: SidebarBadgeRule | null | undefined,
  nowMs: number = Date.now(),
): boolean {
  const r = normalizeRule(rule);
  if (r.mode === "off") return false;
  if (r.mode === "always") return true;
  if (r.mode !== "scheduled" || !isPeriod(r.period)) return false;

  const period = getSidebarBadgePeriod(r, nowMs);
  if (!period) return false;
  const now = Number.isFinite(nowMs) ? nowMs : Date.now();
  const offsetMinute = Math.floor((now - period.periodStartMs) / MINUTE_MS);
  const start = Math.min(period.totalMinutes, Math.max(0, r.startMinute));
  const end = r.endMinute > 0
    ? Math.min(period.totalMinutes, Math.max(0, r.endMinute))
    : period.totalMinutes;
  return end > start && offsetMinute >= start && offsetMinute < end;
}

// 旧模式兼容：dot_always 常显；dot_once 依消除键；其余隐藏
function resolveLegacyBadgeVisible(
  item: SidebarBadgeRuleItem,
  dismissedBadgeKeys: readonly string[],
): boolean {
  if (item.badgeType === "dot_always") return true;
  if (item.badgeType === "dot_once") return !dismissedBadgeKeys.includes(sidebarBadgeKey(item));
  return false;
}

// 红点显示/隐藏唯一入口：规则命中窗口且本周期未点击才显示
export function resolveSidebarBadgeVisible(
  item: SidebarBadgeRuleItem | null | undefined,
  nowMs: number,
  dismissedBadgeKeys: readonly string[] = [],
  localMode = false,
): boolean {
  if (localMode) return false;
  if (!item || typeof item !== "object") return false;
  const rule = normalizeRule(item.badgeRule);
  if (rule.mode === "always" || rule.mode === "scheduled") {
    if (!isSidebarBadgeRuleVisible(rule, nowMs)) return false;
    const dismissKey = sidebarBadgeDismissKey(item, rule, nowMs);
    // scheduled：点击后本周期隐藏，跨周期键失效自动重现；always：恒显示、不受点击影响
    return dismissKey === null || !dismissedBadgeKeys.includes(dismissKey);
  }
  return resolveLegacyBadgeVisible(item, dismissedBadgeKeys); // mode=off 或字段缺失/非法
}
