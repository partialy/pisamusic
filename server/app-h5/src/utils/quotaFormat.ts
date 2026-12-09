export type QuotaDimension = {
  limit: number | null;
  used: number;
  remaining: number | null;
};

export type DownloadQuotaSnapshot = {
  subjectType: "user" | "device";
  subjectKey: string;
  isGuest: boolean;
  overrideEnabled: boolean;
  extraRemaining: number;
  dailyHardLimit?: QuotaDimension;
  deviceQuota?: Record<QuotaPeriodKey | "dailyHardLimit",QuotaDimension>;
  daily: QuotaDimension;
  weekly: QuotaDimension;
  monthly: QuotaDimension;
  total: QuotaDimension;
};

export type QuotaPeriodKey = "daily" | "weekly" | "monthly" | "total";

const BEIJING_OFFSET_MS = 8 * 3600_000;

export function getQuotaMeterColor(percent: number, blue = "var(--accent)"): string {
  if (percent <= 20) return "var(--danger)";
  if (percent <= 50) return "var(--warning)";
  if (percent <= 80) return blue;
  return "var(--success)";
}

export function maskEmail(raw?: string | null): string {
  const clean = (raw ?? "").trim();
  if (!clean) return "";
  if (clean.includes("*")) return clean;
  const atIdx = clean.indexOf("@");
  if (atIdx <= 0 || atIdx >= clean.length - 1) return clean;
  const local = clean.slice(0, atIdx);
  const domain = clean.slice(atIdx);
  const prefix = local.length <= 2 ? local.slice(0, 1) : local.slice(0, 2);
  return `${prefix}***${domain}`;
}

export function maskPhone(raw?: string | null): string {
  const clean = (raw ?? "").trim();
  if (!clean) return "";
  if (clean.includes("*")) return clean;
  if (clean.length >= 7) {
    return `${clean.slice(0, 3)}****${clean.slice(-4)}`;
  }
  if (clean.length >= 3) {
    return `${clean[0]}***${clean[clean.length - 1]}`;
  }
  return "***";
}

export function formatMaskedContact(maskedEmail?: string | null, maskedPhone?: string | null): string {
  const phone = maskPhone(maskedPhone);
  const email = maskEmail(maskedEmail);
  if (phone && email) return `${phone} · ${email}`;
  return phone || email || "";
}

/**
 * 基于北京时间（UTC+8）计算各周期下次重置时间说明。
 */
export function formatNextResetLabel(period: QuotaPeriodKey, nowMs = Date.now()): string {
  if (period === "total") return "累计上限，不重置";
  const shifted = new Date(nowMs + BEIJING_OFFSET_MS);
  const year = shifted.getUTCFullYear();
  const month = shifted.getUTCMonth() + 1;
  const date = shifted.getUTCDate();

  if (period === "daily") {
    const tomorrow = new Date(Date.UTC(year, month - 1, date + 1));
    return `明天 00:00（${tomorrow.getUTCMonth() + 1}/${tomorrow.getUTCDate()}）重置`;
  }
  if (period === "weekly") {
    const dayOfWeek = shifted.getUTCDay(); // 0=周日, 1=周一...
    const daysUntilMonday = dayOfWeek === 0 ? 1 : 8 - dayOfWeek;
    const nextMonday = new Date(Date.UTC(year, month - 1, date + daysUntilMonday));
    return `下周一 00:00（${nextMonday.getUTCMonth() + 1}/${nextMonday.getUTCDate()}）重置`;
  }

  const nextMonth = new Date(Date.UTC(year, month, 1));
  return `${nextMonth.getUTCMonth() + 1}月1日 00:00 重置`;
}
