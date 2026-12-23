import { createHash } from "node:crypto";
import { BrowserWindow } from "electron";
import { getAppDatabase } from "../database";
import { getUserCookie } from "../cookie/cookieService";
import { parseCookieHeader } from "../cookie/cookieStore";
import { getQqWebLoginStatus, readQqMusicSession } from "../cookie/qqWebLogin";
import { buildUrl, requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { getMusicServiceBaseUrl, normalizeMusicServiceBaseUrl } from "../../src/musicQuality/musicSourceRuntime";
import type { Song } from "../../src/types/song";
import {
  THIRD_PARTY_FAVORITE_SOURCES,
  type ThirdPartyFavoriteRefreshOutcome,
  type ThirdPartyFavoriteRefreshResult,
  type ThirdPartyFavoriteSnapshot,
  type ThirdPartyFavoriteSource,
  type ThirdPartyFavoriteSummary,
} from "../../src/types/thirdPartyFavorites";
import { mapDtoToSong, shouldAutoRefresh, type ThirdPartyFavoriteTrackDto } from "./mapper";
import { ThirdPartyFavoriteStore } from "./store";

const PAGE_LIMIT = 100;
const MAX_PAGES = 500;

type SessionTicket = {
  source: ThirdPartyFavoriteSource;
  cookie: string;
  accountId: string;
  cacheScope: string;
  expired: boolean;
};

type FavoriteSongsPageDto = {
  list?: ThirdPartyFavoriteTrackDto[] | null;
  total?: number | null;
  offset?: number | null;
  limit?: number | null;
  hasMore?: boolean | null;
};

type FavoriteSongsApiEnvelope = {
  code?: number;
  success?: boolean;
  msg?: string | null;
  data?: FavoriteSongsPageDto | null;
};

class ThirdPartyFavoriteAuthError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ThirdPartyFavoriteAuthError";
  }
}

const inFlight = new Map<ThirdPartyFavoriteSource, Promise<ThirdPartyFavoriteRefreshOutcome>>();
const authExpiredOverrides = new Set<ThirdPartyFavoriteSource>();

function getStore(): ThirdPartyFavoriteStore {
  return getAppDatabase().thirdPartyFavorites();
}

function hashScope(raw: string): string {
  return createHash("sha256").update(raw, "utf8").digest("hex").slice(0, 20);
}

function captureSession(source: ThirdPartyFavoriteSource): SessionTicket | null {
  if (source === "qq") {
    const qq = readQqMusicSession();
    if (!qq || !qq.cookie.trim() || !qq.userId.trim()) return null;
    const status = getQqWebLoginStatus();
    return {
      source,
      cookie: qq.cookie,
      accountId: qq.userId,
      cacheScope: `qq:${qq.userId}`,
      expired: status.validity === "expired" || authExpiredOverrides.has("qq"),
    };
  }

  const cookie = getUserCookie(source).trim();
  if (!cookie) return null;
  const pairs = parseCookieHeader(cookie);

  if (source === "wy") {
    const musicU = pairs.get("MUSIC_U")?.trim() || "";
    if (!musicU) return null;
    return {
      source,
      cookie,
      accountId: hashScope(musicU),
      cacheScope: `wy:${hashScope(musicU)}`,
      expired: authExpiredOverrides.has("wy"),
    };
  }

  // kg
  const token = pairs.get("token")?.trim() || pairs.get("t")?.trim() || "";
  const userId = pairs.get("userid")?.trim() || pairs.get("KugooID")?.trim() || "";
  if (!token && !userId) return null;
  const scopeKey = userId || hashScope(cookie);
  return {
    source,
    cookie,
    accountId: userId,
    cacheScope: `kg:${scopeKey}`,
    expired: authExpiredOverrides.has("kg"),
  };
}

function isSessionStillCurrent(ticket: SessionTicket): boolean {
  const current = captureSession(ticket.source);
  return Boolean(current && current.cacheScope === ticket.cacheScope && current.cookie === ticket.cookie);
}

function resolveServiceBaseUrl(source: ThirdPartyFavoriteSource): string {
  if (getStartupServiceState().localMode) {
    throw new Error("当前处于本地模式，无法拉取在线收藏");
  }
  const bootstrap = getCachedBootstrapSync();
  const base =
    getMusicServiceBaseUrl(source, bootstrap) ||
    normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.msBaseUrl);
  if (!base) {
    throw new Error("音乐网关暂不可用，请稍后重试");
  }
  return base;
}

export function broadcastThirdPartyFavoritesChanged(source?: ThirdPartyFavoriteSource) {
  BrowserWindow.getAllWindows().forEach((win) => {
    if (!win.isDestroyed()) {
      win.webContents.send("third-party-fav:changed", source ?? "all");
    }
  });
}

export function handleThirdPartyCredentialChanged(source: ThirdPartyFavoriteSource) {
  authExpiredOverrides.delete(source);
  const ticket = captureSession(source);
  try {
    const store = getStore();
    if (!ticket) {
      store.clearSource(source);
    } else {
      const meta = store.readMeta(ticket.cacheScope, source);
      if (!meta) {
        // 切换到了新账号，清理该平台历史旧账号缓存
        store.clearSource(source);
      }
    }
  } catch {
    // 忽略启动早期数据库未初始化
  }
  broadcastThirdPartyFavoritesChanged(source);
}

export function getThirdPartyFavoriteSummaries(): ThirdPartyFavoriteSummary[] {
  const store = getStore();
  return THIRD_PARTY_FAVORITE_SOURCES.map((source) => {
    const ticket = captureSession(source);
    if (!ticket) {
      return {
        source,
        loggedIn: false,
        expired: false,
        hasSynced: false,
        songCount: 0,
        lastRefreshedAt: 0,
      };
    }
    const meta = store.readMeta(ticket.cacheScope, source);
    return {
      source,
      loggedIn: true,
      expired: ticket.expired,
      hasSynced: Boolean(meta && meta.lastRefreshedAt > 0),
      songCount: meta?.songCount ?? 0,
      lastRefreshedAt: meta?.lastRefreshedAt ?? 0,
    };
  });
}

export function getThirdPartyFavoriteSnapshot(source: ThirdPartyFavoriteSource): ThirdPartyFavoriteSnapshot {
  const ticket = captureSession(source);
  if (!ticket) {
    return {
      source,
      loggedIn: false,
      expired: false,
      hasSynced: false,
      lastRefreshedAt: 0,
      songs: [],
    };
  }
  const stored = getStore().readSnapshot(ticket.cacheScope, source);
  return {
    source,
    loggedIn: true,
    expired: ticket.expired,
    hasSynced: stored.hasSynced,
    lastRefreshedAt: stored.lastRefreshedAt,
    songs: stored.songs,
  };
}

async function fetchAllFavoriteSongs(
  source: ThirdPartyFavoriteSource,
  baseUrl: string,
  ticket: SessionTicket,
): Promise<Song[]> {
  const dedup = new Map<string, Song>();
  const seenPages = new Set<string>();
  let offset = 0;
  let page = 0;

  while (page < MAX_PAGES) {
    if (!isSessionStillCurrent(ticket)) {
      throw new Error("账号已变更，本次同步已取消");
    }

    const url = buildUrl(baseUrl, `api/v1/${source}/user/favorite/songs`, {
      offset,
      limit: PAGE_LIMIT,
    });

    let envelope: FavoriteSongsApiEnvelope;
    try {
      const response = await requestSignedGatewayWithCookie<FavoriteSongsApiEnvelope>(url, {
        cookie: ticket.cookie,
        credentialHeader: "X-Music-Credential",
        privateRequest: true,
        bypassCache: true,
      });
      envelope = response.data;
    } catch (err: unknown) {
      const status = typeof err === "object" && err !== null && "status" in err ? Number((err as { status?: number }).status) : 0;
      if (status === 401) {
        throw new ThirdPartyFavoriteAuthError("登录凭证已过期，请重新登录对应平台账号");
      }
      throw err;
    }

    if (envelope?.code === 401) {
      throw new ThirdPartyFavoriteAuthError("登录凭证已过期，请重新登录对应平台账号");
    }
    if (envelope?.code !== 0 || envelope?.success !== true || !envelope?.data) {
      throw new Error(envelope?.msg?.trim() || "拉取红心收藏失败");
    }

    const data = envelope.data;
    const rawList = Array.isArray(data.list) ? data.list : [];
    if (rawList.length === 0) break;

    const pageIds = rawList
      .map((item) => (item?.id !== undefined && item?.id !== null ? String(item.id).trim() : ""))
      .filter(Boolean);
    const pageSignature = pageIds.join(",");
    if (pageSignature && seenPages.has(pageSignature)) {
      throw new Error("红心收藏分页响应异常（重复页）");
    }
    if (pageSignature) seenPages.add(pageSignature);

    for (const dto of rawList) {
      const song = mapDtoToSong(source, dto);
      if (song && !dedup.has(song.id)) {
        dedup.set(song.id, song);
      }
    }

    offset += rawList.length;
    const total = typeof data.total === "number" ? data.total : -1;
    if (data.hasMore !== true || (total > 0 && offset >= total)) {
      break;
    }
    page++;
  }

  if (page >= MAX_PAGES) {
    throw new Error("红心收藏数量超过分页上限");
  }

  return [...dedup.values()];
}

async function executeRefresh(source: ThirdPartyFavoriteSource): Promise<ThirdPartyFavoriteRefreshOutcome> {
  const ticket = captureSession(source);
  if (!ticket) {
    return {
      ok: false,
      authExpired: true,
      error: "请先登录对应平台账号",
      snapshot: getThirdPartyFavoriteSnapshot(source),
    };
  }

  try {
    const baseUrl = resolveServiceBaseUrl(source);
    const songs = await fetchAllFavoriteSongs(source, baseUrl, ticket);
    if (!isSessionStillCurrent(ticket)) {
      return {
        ok: false,
        error: "账号已变更，本次同步已取消",
        snapshot: getThirdPartyFavoriteSnapshot(source),
      };
    }

    const result: ThirdPartyFavoriteRefreshResult = getStore().applyIncrementalUpdate({
      cacheScope: ticket.cacheScope,
      source,
      accountId: ticket.accountId,
      newSongs: songs,
      refreshedAt: Date.now(),
    });
    authExpiredOverrides.delete(source);
    broadcastThirdPartyFavoritesChanged(source);
    return {
      ok: true,
      result,
      snapshot: getThirdPartyFavoriteSnapshot(source),
    };
  } catch (err) {
    const authExpired = err instanceof ThirdPartyFavoriteAuthError;
    if (authExpired) {
      authExpiredOverrides.add(source);
      broadcastThirdPartyFavoritesChanged(source);
    }
    return {
      ok: false,
      authExpired,
      error: err instanceof Error ? err.message : "拉取红心收藏失败",
      snapshot: getThirdPartyFavoriteSnapshot(source),
    };
  }
}

export async function refreshThirdPartyFavoritesNow(
  source: ThirdPartyFavoriteSource,
): Promise<ThirdPartyFavoriteRefreshOutcome> {
  const existing = inFlight.get(source);
  if (existing) return existing;

  const task = executeRefresh(source).finally(() => {
    if (inFlight.get(source) === task) {
      inFlight.delete(source);
    }
  });
  inFlight.set(source, task);
  return task;
}

export async function refreshThirdPartyFavoritesIfDue(
  source: ThirdPartyFavoriteSource,
): Promise<ThirdPartyFavoriteRefreshOutcome> {
  const ticket = captureSession(source);
  if (!ticket) {
    return {
      ok: false,
      authExpired: true,
      error: "请先登录对应平台账号",
      snapshot: getThirdPartyFavoriteSnapshot(source),
    };
  }
  const meta = getStore().readMeta(ticket.cacheScope, source);
  const lastRefreshedAt = meta?.lastRefreshedAt ?? 0;
  if (!shouldAutoRefresh(lastRefreshedAt, Date.now())) {
    return {
      ok: true,
      skipped: true,
      snapshot: getThirdPartyFavoriteSnapshot(source),
    };
  }
  return refreshThirdPartyFavoritesNow(source);
}
