import { getSourceDisplayName, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";

import type {
  ContributionCapabilities,
  ContributionLeaderboard,
  ContributionRankItem,
  ContributionSource,
} from "@/types/credentialContribution";

export type FireflyTabKey = "leaderboard" | "mine" | "rewards";
export type RewardSourceFilter = "" | ContributionSource;

export type FireflySourceMeta = {
  id: ContributionSource;
  shortLabel: string;
  name: string;
  color: string;
  bgColor: string;
  borderColor: string;
};

export const FIREFLY_SOURCES: readonly FireflySourceMeta[] = [
  {
    id: "kg",
    shortLabel: getSourceTagLabel("kg"),
    name: getSourceDisplayName("kg"),
    color: "#2897ff",
    bgColor: "rgba(40, 151, 255, 0.14)",
    borderColor: "rgba(40, 151, 255, 0.34)",
  },
  {
    id: "kg-lite",
    shortLabel: getSourceTagLabel("kg-lite"),
    name: getSourceDisplayName("kg-lite"),
    color: "#a855f7",
    bgColor: "rgba(168, 85, 247, 0.14)",
    borderColor: "rgba(168, 85, 247, 0.34)",
  },
  {
    id: "wy",
    shortLabel: getSourceTagLabel("wy"),
    name: getSourceDisplayName("wy"),
    color: "#f56c6c",
    bgColor: "rgba(245, 108, 108, 0.14)",
    borderColor: "rgba(245, 108, 108, 0.34)",
  },
  {
    id: "qq",
    shortLabel: getSourceTagLabel("qq"),
    name: getSourceDisplayName("qq"),
    color: "#22a06b",
    bgColor: "rgba(34, 160, 107, 0.14)",
    borderColor: "rgba(34, 160, 107, 0.34)",
  },
] as const;

const SOURCE_META_MAP = new Map<string, FireflySourceMeta>(
  FIREFLY_SOURCES.map((item) => [item.id, item]),
);

export function getFireflySourceMeta(source: string): {
  shortLabel: string;
  name: string;
  color: string;
  bgColor: string;
  borderColor: string;
} {
  const key = (source || "").trim().toLowerCase();
  return (
    SOURCE_META_MAP.get(key) ?? {
      shortLabel: key ? key.toUpperCase().slice(0, 4) : "其他",
      name: "未知音源",
      color: "var(--text-secondary)",
      bgColor: "var(--surface-input)",
      borderColor: "var(--border-subtle)",
    }
  );
}

export function isContributionSource(value: string): value is ContributionSource {
  return value === "kg" || value === "kg-lite" || value === "wy" || value === "qq";
}

const TERMINAL_SESSION_STATES = new Set([
  "COMPLETED",
  "EXPIRED",
  "FAILED",
  "REJECTED",
  "ACTION_REQUIRED",
]);

export function isTerminalSessionState(state: string): boolean {
  return TERMINAL_SESSION_STATES.has(state);
}

export function isValidQrDataUrl(qrImage?: string): boolean {
  return (
    typeof qrImage === "string" &&
    /^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/.test(qrImage)
  );
}

export function formatSessionCountdown(
  expiresAt: number,
  nowMs = Date.now(),
): { remainingMs: number; expired: boolean; text: string } {
  if (!Number.isFinite(expiresAt) || expiresAt <= 0) {
    return { remainingMs: 0, expired: true, text: "00:00" };
  }
  const remainingMs = Math.max(0, expiresAt - nowMs);
  const totalSeconds = Math.ceil(remainingMs / 1000);
  if (totalSeconds <= 0) {
    return { remainingMs: 0, expired: true, text: "00:00" };
  }
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return {
    remainingMs,
    expired: false,
    text: `${String(minutes).padStart(2, "0")}:${String(seconds).padStart(2, "0")}`,
  };
}

export type ConsentValidationResult =
  | { ok: true; consentVersion: string }
  | { ok: false; reason: "missing_version" | "version_changed"; latestVersion: string };

/**
 * 提交授权前核对最新 consentVersion：
 * - 仅规则正文 rulesText 变化而 consentVersion 未变时，返回 ok=true，无需重新同意；
 * - consentVersion 变化时，返回 version_changed，强制撤销旧同意并要求重新确认。
 */
export function validateConsentBeforeStart(
  acceptedVersion: string | undefined,
  latest: Pick<ContributionCapabilities, "consentVersion" | "consentText" | "rulesText"> | null | undefined,
): ConsentValidationResult {
  const accepted = typeof acceptedVersion === "string" ? acceptedVersion.trim() : "";
  const latestVersion = typeof latest?.consentVersion === "string" ? latest.consentVersion.trim() : "";
  if (!accepted || !latestVersion) {
    return { ok: false, reason: "missing_version", latestVersion };
  }
  if (accepted !== latestVersion) {
    return { ok: false, reason: "version_changed", latestVersion };
  }
  return { ok: true, consentVersion: latestVersion };
}

export function resolveVisibleFireflyTabs(
  leaderboard: ContributionLeaderboard | null | undefined,
  leaderboardUnavailable: boolean,
): { showLeaderboard: boolean; defaultTab: FireflyTabKey } {
  const disabled = leaderboardUnavailable || leaderboard?.enabled === false;
  return {
    showLeaderboard: !disabled,
    defaultTab: disabled ? "mine" : "leaderboard",
  };
}

export function normalizeLeaderboardRows(
  leaderboard: ContributionLeaderboard | null | undefined,
): ContributionRankItem[] {
  if (!leaderboard || !Array.isArray(leaderboard.list)) return [];
  const limit = Math.max(1, Math.min(100, Math.floor(leaderboard.limit || 10)));
  const seen = new Set<number>();
  const rows: ContributionRankItem[] = [];
  for (const item of leaderboard.list) {
    if (!item || !Number.isInteger(item.rank) || item.rank < 1 || item.rank > limit) continue;
    if (seen.has(item.rank)) continue;
    seen.add(item.rank);
    rows.push(item);
  }
  return rows.sort((a, b) => a.rank - b.rank);
}

export function formatNumber(value: number): string {
  return new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 4 }).format(value);
}

/**
 * 严格遵循服务端 rewardDisplay：脱敏时返回 ****，客户端绝不反推隐藏次数。
 */
export function formatRankRewardDisplay(
  item: Pick<ContributionRankItem, "rewardDisplay" | "totalDownloadsEarned">,
): string {
  if (typeof item.rewardDisplay === "string" && item.rewardDisplay.trim()) {
    const raw = item.rewardDisplay.trim();
    if (/^\d+$/.test(raw)) {
      return formatNumber(Number(raw));
    }
    return raw;
  }
  if (typeof item.totalDownloadsEarned === "number" && Number.isFinite(item.totalDownloadsEarned)) {
    return formatNumber(item.totalDownloadsEarned);
  }
  return "****";
}

/**
 * 严格遵循服务端 rankGap：仅当服务端返回正整数差值时展示提示，客户端绝不反推。
 */
export function formatRankGapText(
  rankGap: number | null | undefined,
  limit: number,
): string | null {
  if (typeof rankGap !== "number" || !Number.isFinite(rankGap) || rankGap <= 0) {
    return null;
  }
  const safeLimit = Math.max(1, Math.min(100, Math.floor(limit || 10)));
  return `距第 ${safeLimit} 名还差 ${formatNumber(Math.floor(rankGap))} 次`;
}

export function formatRankLevelLabel(
  item: Pick<ContributionRankItem, "isContributor" | "level" | "levelName">,
): string {
  if (!item.isContributor || item.level == null) return "";
  const name = item.levelName?.trim() || "萤火";
  return `${name} Lv.${item.level}`;
}

export function formatSessionStateLabel(state: string): string {
  return (
    (
      {
        READY: "准备授权",
        WAIT_SCAN: "等待扫码",
        WAIT_CONFIRM: "已扫码，请在音乐 App 中确认",
        SMS_SENT: "验证码已发送",
        AUTHORIZED: "授权成功，正在校验",
        VALIDATING: "正在校验会员资格",
        SELECT_ACCOUNT: "请选择授权账号",
        SUBMIT_UNCERTAIN: "投稿结果未确认",
        COMPLETED: "授权流程完成",
        EXPIRED: "授权已过期",
        FAILED: "授权未完成",
        REJECTED: "授权被拒绝",
        ACTION_REQUIRED: "需要官方额外验证，请改用扫码",
      } as Record<string, string>
    )[state] || "正在授权"
  );
}

export function formatDecisionLabel(decision?: string, enabled?: boolean): string {
  if (decision === "approved") {
    return enabled === false ? "审核通过，账号暂未启用" : "审核通过";
  }
  return (
    (
      {
        pending: "等待审核",
        no_vip: "账号未开通 VIP",
        expired: "账号已失效",
        rejected: "审核未通过",
        failed: "审核失败",
        granted: "已发放",
      } as Record<string, string>
    )[decision || ""] || "等待审核结果"
  );
}

export function formatDateTime(ts?: number | null): string {
  if (!ts || !Number.isFinite(ts) || ts <= 0) return "";
  const d = new Date(ts);
  if (Number.isNaN(d.getTime())) return "";
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  return `${y}-${m}-${day} ${hh}:${mm}`;
}
