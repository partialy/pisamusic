import { objectValue } from "../musicLinks/adapter";
import type { VipDetailItem, VipDetailStatus } from "./diagnosticTypes";

const dateTimePattern = /^(\d{4}-\d{2}-\d{2})[ T](\d{2}:\d{2}:\d{2})$/;
const datePattern = /^(\d{4}-\d{2}-\d{2})$/;

function parseBeijingBoundary(date: string, time: string): number | undefined {
  const parsed = Date.parse(`${date}T${time}+08:00`);
  return Number.isFinite(parsed) && new Date(parsed + 8 * 3600000).toISOString().slice(0, 19) === `${date}T${time}` ? parsed : undefined;
}

/** 解析毫秒时间戳、秒时间戳或北京时间 YYYY-MM-DD HH:mm:ss，用于会员判定与明细展示。 */
export function parseBeijingDateTime(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isFinite(value)) {
    if (value >= 1e12) return Math.floor(value);
    if (value >= 1e9) return Math.floor(value * 1000);
    return undefined;
  }
  if (typeof value !== "string") return undefined;
  const trimmed = value.trim();
  if (!trimmed) return undefined;
  if (/^\d{10,13}$/.test(trimmed)) {
    const num = Number(trimmed);
    return num >= 1e12 ? num : num >= 1e9 ? num * 1000 : undefined;
  }
  const match = dateTimePattern.exec(trimmed);
  if (!match) return undefined;
  return parseBeijingBoundary(match[1], match[2]);
}

/** 解析北京时间的纯日期 YYYY-MM-DD；endOfDay 用于到期日按当天 23:59:59 计入。 */
function parseBeijingDate(value: unknown, endOfDay: boolean): number | undefined {
  if (typeof value !== "string") return undefined;
  const match = datePattern.exec(value.trim());
  if (!match) return undefined;
  return parseBeijingBoundary(match[1], endOfDay ? "23:59:59" : "00:00:00");
}

function flag(value: unknown): boolean | null {
  if (value === true || value === 1 || value === "1") return true;
  if (value === false || value === 0 || value === "0") return false;
  return null;
}

function hasValue(value: unknown): boolean {
  return value !== undefined && value !== null && value !== "" && value !== 0 && value !== "0";
}

type RawItem = {
  label: string;
  enabled?: unknown;
  start?: unknown;
  expire?: unknown;
  dateOnly?: boolean;
  note?: string;
};

function buildItem(input: RawItem, now: number): VipDetailItem | null {
  const startAt = parseBeijingDateTime(input.start) ?? parseBeijingDate(input.start, false);
  const expireRaw = hasValue(input.expire) ? input.expire : null;
  const expiresAt = expireRaw === null ? null : parseBeijingDateTime(expireRaw) ?? parseBeijingDate(expireRaw, input.dateOnly ?? true) ?? null;
  const enabled = flag(input.enabled);
  if (enabled !== true && expiresAt === null && startAt === undefined) return null;
  const expiredAt = expiresAt !== null && expiresAt <= now;
  const conflict = expiresAt !== null && ((!expiredAt && enabled === false) || (expiredAt && enabled === true));
  let status: VipDetailStatus;
  if (expiresAt !== null) status = expiredAt ? "expired" : "active";
  else if (enabled === true) status = "active";
  else if (enabled === false) status = "inactive";
  else status = "unknown";
  const notes = [input.note];
  if (expireRaw !== null && expiresAt === null) notes.push("到期时间无法解析");
  if (conflict) notes.push("上游开通标记与到期时间不一致");
  if (status === "active" && expiresAt === null) notes.push("上游未提供到期时间");
  const note = notes.filter(Boolean).join("；") || undefined;
  return {
    label: input.label,
    status,
    ...(startAt !== undefined ? { startAt } : {}),
    expiresAt,
    ...(expireRaw !== null ? { rawExpire: expireRaw as string | number } : {}),
    ...(note ? { note } : {}),
  };
}

const wyProducts: Array<[string, string]> = [
  ["associator", "黑胶 VIP"],
  ["musicPackage", "音乐包"],
  ["redplus", "红钻会员"],
  ["voiceBookVip", "有声书会员"],
];

export function buildWyVipDetails(data: Record<string, unknown>, now: number): VipDetailItem[] {
  const items: VipDetailItem[] = [];
  const level = typeof data.redVipLevel === "number" && data.redVipLevel > 0 ? `黑胶等级 Lv.${data.redVipLevel}` : null;
  const annual = typeof data.redVipAnnualCount === "number" && data.redVipAnnualCount > 0 ? `年卡计数 ${data.redVipAnnualCount}` : null;
  const levelNote = [level, annual].filter(Boolean).join("；") || undefined;
  for (const [key, label] of wyProducts) {
    if (!Object.hasOwn(data, key)) continue;
    const product = data[key];
    const item = buildItem({
      label,
      enabled: product === null ? false : null,
      expire: product === null ? null : objectValue(product).expireTime,
      note: key === "associator" ? levelNote : undefined,
    }, now);
    if (item) items.push(item);
  }
  if (levelNote && !items.some(item => item.note?.includes("黑胶等级"))) {
    items.push({ label: "黑胶等级", status: "unknown", expiresAt: null, note: levelNote });
  }
  const relationType = Number(data.relationType ?? 0);
  const relationExpire = Number(data.relationOtherUserRedVipExpireTime ?? 0);
  if (relationType !== 0 || relationExpire > 0) {
    const item = buildItem({
      label: "关联账号会员",
      enabled: relationExpire > 0 ? relationExpire > now : null,
      expire: relationExpire > 0 ? relationExpire : null,
      note: `关系类型 ${relationType}${data.relationOtherUserId ? ` · 关联用户 ${data.relationOtherUserId}` : ""}`,
    }, now);
    if (item) items.push(item);
  }
  return items;
}

const busiNames: Record<string, string> = { concept: "概念版", svip: "SVIP", tvip: "TVIP" };
const busiLabel = (value: unknown) => {
  const key = typeof value === "string" ? value : "";
  return busiNames[key] ?? key;
};

export function buildKgVipDetails(data: Record<string, unknown>, now: number): VipDetailItem[] {
  const items: VipDetailItem[] = [];
  const svipNote = [
    typeof data.svip_level === "number" && data.svip_level > 0 ? `SVIP 等级 ${data.svip_level}` : null,
    typeof data.svip_score === "number" && data.svip_score > 0 ? `成长积分 ${data.svip_score}` : null,
  ].filter(Boolean).join("；") || undefined;
  const topRows: RawItem[] = [
    { label: "基础会员", enabled: data.is_vip, start: data.vip_begin_time, expire: data.vip_end_time ?? data.vip_expire_time, note: svipNote },
    { label: "移动端会员", start: data.m_begin_time, expire: data.m_end_time },
    { label: "年费会员", expire: data.vip_y_endtime },
    { label: "移动端年费", expire: data.m_y_endtime },
    { label: "SU 会员", start: data.su_vip_begin_time, expire: data.su_vip_end_time },
    { label: "SU 年费", expire: data.su_vip_y_endtime },
    { label: "漫游会员", start: data.roam_begin_time, expire: data.roam_end_time },
  ];
  for (const row of topRows) {
    const item = buildItem(row, now);
    if (item) items.push(item);
  }
  for (const entry of Array.isArray(data.busi_vip) ? data.busi_vip : []) {
    const row = objectValue(entry);
    const label = [busiLabel(row.busi_type), busiLabel(row.product_type)].filter(Boolean).join(" · ") || "业务会员";
    const quota = objectValue(row.vip_limit_quota);
    const note = [
      hasValue(row.paid_vip_expire_time) ? `付费到期 ${row.paid_vip_expire_time}` : null,
      hasValue(quota.total) ? `配额 ${quota.total}` : null,
    ].filter(Boolean).join("；") || undefined;
    const item = buildItem({ label, enabled: row.is_vip, start: row.vip_begin_time, expire: row.vip_end_time, note }, now);
    if (item) items.push(item);
  }
  return items;
}

export function buildQqVipDetails(data: Record<string, unknown>, now: number): VipDetailItem[] {
  const identity = objectValue(data.identity);
  const userinfo = objectValue(data.userinfo);
  const items: VipDetailItem[] = [];
  const push = (input: RawItem) => {
    const item = buildItem(input, now);
    if (item) items.push(item);
  };
  push({ label: "绿钻 SVIP", enabled: data.svip });
  push({ label: "QQ 会员", enabled: identity.vip });
  push({ label: "豪华绿钻", enabled: identity.huge_vip, expire: identity.huge_vip_end });
  push({ label: "8 天会员", enabled: identity.eight, start: identity.eight_start, expire: identity.eight_end, dateOnly: true });
  push({ label: "12 天会员", enabled: identity.twelve, start: identity.twelve_start, expire: identity.twelve_end, dateOnly: true });
  push({ label: "星钻", enabled: identity.star, start: identity.star_start, expire: identity.star_end });
  push({ label: "豪华星钻", enabled: identity.ystar, start: identity.ystar_start, expire: identity.ystar_end });
  push({ label: "广告会员", enabled: identity.ad_vip_flag });
  push({ label: "组团会员", enabled: identity.group_vip_flag, start: identity.group_vip_start, expire: identity.group_vip_end });
  push({ label: "情侣会员", enabled: identity.cp_lover_flag, start: identity.cp_lover_start, expire: identity.cp_lover_end });
  push({ label: "儿童会员", enabled: identity.child_vip });
  push({ label: "体验会员", enabled: identity.exp_vip });
  const levelNote = [
    typeof identity.level === "number" && identity.level > 0 ? `会员等级 Lv.${identity.level}` : null,
    typeof userinfo.music_level === "number" && userinfo.music_level > 0 ? `音乐等级 Lv.${userinfo.music_level}` : null,
    typeof userinfo.score === "number" && userinfo.score > 0 ? `积分 ${userinfo.score}` : null,
  ].filter(Boolean).join("；");
  if (levelNote) items.push({ label: "等级与积分", status: "unknown", expiresAt: null, note: levelNote });
  return items;
}
