import type {
  ContributionLeaderboard,
  ContributionRankItem,
} from "../../src/types/credentialContribution";

export type RawLeaderboardItem = {
  rank?: unknown;
  displayName?: unknown;
  avatarUrl?: unknown;
  isContributor?: unknown;
  level?: unknown;
  levelName?: unknown;
  totalDownloadsEarned?: unknown;
  rewardDisplay?: unknown;
  isSelf?: unknown;
};

export type RawLeaderboardPayload = {
  list?: unknown;
  limit?: unknown;
  updatedAt?: unknown;
  enabled?: unknown;
  revision?: unknown;
  rankGap?: unknown;
  selfSummary?: unknown;
};

export type LeaderboardHttpResult = {
  httpStatus: number;
  body: {
    success?: boolean;
    msg?: string;
    data?: RawLeaderboardPayload | null;
  };
};

export type LeaderboardFetchDeps = {
  getSession: () => { loggedIn: boolean; token: string; user: { id: string } };
  getAuthAttempt: () => number;
  getApiBaseUrl: () => string;
  requestWithStatus: (path: string, token: string) => Promise<LeaderboardHttpResult>;
};

const LEADERBOARD_V2_PATH = "/api/music-credentials/v2/leaderboard";
const LEADERBOARD_V1_PATH = "/api/music-credentials/leaderboard";

/**
 * 将排行榜头像相对路径转为绝对地址；服务端脱敏返回 null 或空值时严格保持 null，
 * 绝不回退或尝试还原真实头像，交由 renderer 渲染本地默认匿名头像。
 */
export function resolveLeaderboardAvatarUrl(
  value: unknown,
  apiBaseUrl: string,
): string | null {
  if (typeof value !== "string") return null;
  const raw = value.trim();
  if (!raw) return null;
  if (/^https?:\/\//i.test(raw)) return raw;
  // 拒绝 javascript:/data: 等非 http(s) 协议的绝对方案
  if (/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(raw)) return null;
  const base = apiBaseUrl.trim();
  if (!base) return null;
  try {
    const normalizedBase = base.endsWith("/") ? base : `${base}/`;
    const resolved = new URL(raw, normalizedBase);
    if (resolved.protocol !== "https:" && resolved.protocol !== "http:") return null;
    return resolved.toString();
  } catch {
    return null;
  }
}

export function normalizeLeaderboardItem(
  raw: RawLeaderboardItem,
  apiBaseUrl: string,
): ContributionRankItem | null {
  const rank = typeof raw.rank === "number" && Number.isInteger(raw.rank) && raw.rank > 0 ? raw.rank : 0;
  if (!rank) return null;
  const displayName =
    typeof raw.displayName === "string" && raw.displayName.trim()
      ? raw.displayName.trim()
      : "***";
  const isContributor = raw.isContributor === true;
  const level =
    isContributor && typeof raw.level === "number" && Number.isFinite(raw.level)
      ? raw.level
      : null;
  const levelName =
    isContributor && typeof raw.levelName === "string" && raw.levelName.trim()
      ? raw.levelName.trim()
      : null;
  const totalDownloadsEarned =
    typeof raw.totalDownloadsEarned === "number" && Number.isFinite(raw.totalDownloadsEarned)
      ? raw.totalDownloadsEarned
      : null;
  const rewardDisplay =
    typeof raw.rewardDisplay === "string" && raw.rewardDisplay.trim()
      ? raw.rewardDisplay.trim()
      : totalDownloadsEarned !== null
        ? String(totalDownloadsEarned)
        : "****";

  return {
    rank,
    displayName,
    avatarUrl: resolveLeaderboardAvatarUrl(raw.avatarUrl, apiBaseUrl),
    isContributor,
    level,
    levelName,
    totalDownloadsEarned,
    rewardDisplay,
    isSelf: raw.isSelf === true,
  };
}


function normalizeSelf(value: unknown): ContributionLeaderboard["selfSummary"] {
  if (!value || typeof value !== "object") return null;
  const raw = value as Record<string, unknown>;
  const number = (v: unknown) => typeof v === "number" && Number.isFinite(v) && v >= 0 ? v : null;
  const earned = number(raw.totalDownloadsEarned);
  if (earned === null) return null;
  return {
    isContributor: raw.isContributor === true,
    rank: number(raw.rank),
    level: number(raw.level),
    levelName: typeof raw.levelName === "string" ? raw.levelName : null,
    totalDownloadsEarned: earned,
    gapToTop3: number(raw.gapToTop3),
  };
}

export function normalizeLeaderboardPayload(
  raw: RawLeaderboardPayload,
  apiBaseUrl: string,
): ContributionLeaderboard {
  const limitRaw = typeof raw.limit === "number" && Number.isFinite(raw.limit) ? Math.floor(raw.limit) : 10;
  const limit = Math.max(1, Math.min(100, limitRaw));
  const updatedAt =
    typeof raw.updatedAt === "number" && Number.isFinite(raw.updatedAt)
      ? raw.updatedAt
      : Date.now();
  const enabled = typeof raw.enabled === "boolean" ? raw.enabled : true;
  const revision =
    typeof raw.revision === "number" && Number.isFinite(raw.revision)
      ? raw.revision
      : 0;
  const rankGap =
    typeof raw.rankGap === "number" && Number.isFinite(raw.rankGap)
      ? raw.rankGap
      : null;
  const rawList = Array.isArray(raw.list) ? (raw.list as RawLeaderboardItem[]) : [];
  const list = rawList
    .map((item) => normalizeLeaderboardItem(item, apiBaseUrl))
    .filter((item): item is ContributionRankItem => item !== null && item.rank <= limit)
    .sort((a, b) => a.rank - b.rank);

  return {
    list,
    limit,
    updatedAt,
    enabled,
    revision,
    rankGap,
    selfSummary: normalizeSelf(raw.selfSummary),
  };
}

/**
 * 优先请求 V2 贡献榜，仅当 HTTP 404 时回退 V1；若 V1 亦返回 404 则返回 null（旧版 Server 降级）。
 * 非 404 错误直接抛出，不触发回退；每次响应前后严格校验账号与代次。
 */
export async function fetchContributionLeaderboard(
  deps: LeaderboardFetchDeps,
  allowGuest = false,
): Promise<ContributionLeaderboard | null> {
  const session = deps.getSession();
  const guest = !session.loggedIn || !session.token;
  if (guest && !allowGuest) {
    throw new Error("请先登录 Pisa Music");
  }
  const attempt = deps.getAuthAttempt();
  const assertSameAccount = () => {
    const current = deps.getSession();
    if (attempt !== deps.getAuthAttempt() || current.loggedIn !== session.loggedIn || current.user.id !== session.user.id) {
      throw new Error("当前账号已变更，请重新操作");
    }
  };

  let response = await deps.requestWithStatus(LEADERBOARD_V2_PATH, guest ? "" : session.token);
  assertSameAccount();

  if (guest && [401, 403, 404].includes(response.httpStatus)) return null;
  if (response.httpStatus === 404) {
    response = await deps.requestWithStatus(LEADERBOARD_V1_PATH, session.token);
    assertSameAccount();
    if (guest && [401, 403, 404].includes(response.httpStatus)) return null;
  if (response.httpStatus === 404) {
      return null;
    }
  }

  if (response.httpStatus < 200 || response.httpStatus >= 300 || !response.body?.success || response.body.data == null) {
    throw new Error(response.body?.msg || "查询贡献榜失败，请稍后重试");
  }

  const result = normalizeLeaderboardPayload(response.body.data, deps.getApiBaseUrl());
  return guest ? { ...result, selfSummary: null, rankGap: null, list: result.list.map(row => ({...row, isSelf: false})) } : result;
}
