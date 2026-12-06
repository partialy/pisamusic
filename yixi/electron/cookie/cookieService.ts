import { createHash, randomUUID } from "node:crypto";
import { copyFile, stat } from "node:fs/promises";
import path from "node:path";
import { BrowserWindow, app, dialog, type Cookie, type Session } from "electron";
import { getAppDatabase } from "../database";
import { getRuntimeEndpointsCached, requestSignedGateway, getAccountSession, requestSystem, refreshAccountSession } from "../system/systemClient";
import { logger } from "../utils/logger";
import { parseCookieHeader, UserCookieStore } from "./cookieStore";
import { buildUrl, requestSignedGatewayWithCookie } from "./cookieRequest";
import type {
  CookieAccountProfile,
  CookieAutoRefreshState,
  CookieBatchRefreshResult,
  CookieSource,
  CookieDebugApiResult,
  CookieFileExportResult,
  CookieLoginValidity,
  CookieRefreshResult,
  KgQrLoginSnapshot,
  KgQrLoginStatus,
  WyLoginWindowMode,
  WyLoginWindowResult,
} from "./types";

const stores: Partial<Record<CookieSource, UserCookieStore>> = {};
const kgQrSessions = new Map<string, { key: string; expiresAt: number }>();
const KG_REFRESH_SETTING_KEY = "cookie-kg-refresh-state";
const COOKIE_AUTO_REFRESH_SETTING_KEY = "cookie-auto-refresh-state";
const KG_REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000;
const AUTO_REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1000;
let refreshAllInFlight: Promise<CookieBatchRefreshResult> | null = null;

const WY_MOBILE_USER_AGENT =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
  "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

export function getUserCookie(source: CookieSource) {
  return getStore(source).getHeader();
}

export function clearUserCookie(source: CookieSource) {
  const cleared = getStore(source).clear();
  if (source === "kg") clearKgRefreshState();
  return cleared;
}

export async function kgSendCaptcha(payload: { mobile: string }) {
  const mobile = normalizeMobile(payload.mobile);
  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgEnvelope>(
    buildUrl(endpoints.kgServer, "/captcha/sent", { mobile })
  );
  assertKgSuccess(response);
  return response;
}

export async function kgLoginWithCode(payload: { mobile: string; code: string }) {
  const mobile = normalizeMobile(payload.mobile);
  const code = payload.code.trim();
  if (!code) throw new Error("code is required");
  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgEnvelope>(
    buildUrl(endpoints.kgServer, "/login/cellphone", { mobile, code })
  );
  assertKgSuccess(response, "login failed");
  const token = scalar(response.data?.token);
  const userid = scalar(response.data?.userid);
  if (!token || !userid) throw new Error("login response missing token or userid");
  await finalizeKgLoginSession(token, userid);
  return getCookieAccountProfile({ source: "kg" });
}

export async function kgStartQrLogin(): Promise<KgQrLoginSnapshot> {
  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgQrKeyEnvelope>(
    buildUrl(endpoints.kgServer, "/login/qr/key", { timestamp: Date.now() })
  );
  const envelope = requireKgQrKeyEnvelope(response);
  const key = envelope.data.qrcode;
  let qrcodeImg = normalizeQrImage(envelope.data.qrcode_img || "");

  if (!qrcodeImg) {
    const createResponse = await requestSignedGateway<KgQrCreateEnvelope>(
      buildUrl(endpoints.kgServer, "/login/qr/create", { key, timestamp: Date.now() })
    );
    qrcodeImg = normalizeQrImage(createResponse.data?.base64 || createResponse.data?.url || "");
  }

  if (!qrcodeImg) {
    throw new Error("qr image missing from kg login api");
  }

  const loginId = randomUUID();
  kgQrSessions.set(loginId, {
    key,
    expiresAt: Date.now() + 3 * 60 * 1000,
  });
  return { loginId, qrcodeImg };
}

export async function kgCheckQrLogin(payload: { loginId: string }): Promise<KgQrLoginStatus> {
  const state = kgQrSessions.get(payload.loginId);
  if (!state) return { status: "expired", saved: false, message: "二维码已过期" };
  if (state.expiresAt < Date.now()) {
    kgQrSessions.delete(payload.loginId);
    return { status: "expired", saved: false, message: "二维码已过期" };
  }

  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgEnvelope>(
    buildUrl(endpoints.kgServer, "/login/qr/check", { key: state.key, timestamp: Date.now() })
  );
  const data = response.data ?? {};
  const status = Number(data.status ?? 1);

  if (status === 0) {
    kgQrSessions.delete(payload.loginId);
    return { status: "expired", saved: false, message: "二维码已过期" };
  }
  if (status === 2) {
    return {
      status: "confirming",
      saved: false,
      nickname: scalar(data.nickname),
      avatar: scalar(data.pic),
      message: "请在手机上确认登录",
    };
  }
  if (status === 4) {
    const token = scalar(data.token);
    const userid = scalar(data.userid);
    if (!token || !userid) {
      return { status: "failed", saved: false, message: "登录响应缺少 token 或 userid" };
    }
    await finalizeKgLoginSession(token, userid);
    kgQrSessions.delete(payload.loginId);
    return {
      status: "success",
      saved: true,
      nickname: scalar(data.nickname),
      avatar: scalar(data.pic),
      message: "登录成功",
    };
  }
  return { status: "waiting", saved: false, message: response.message || response.msg || "等待扫码" };
}

export async function wyOpenLoginWindow(payload: { mode: WyLoginWindowMode }): Promise<WyLoginWindowResult> {
  const mode = payload.mode === "mobile" ? "mobile" : "pc";
  const loginUrl = mode === "mobile" ? "https://music.163.com/m/login" : "https://music.163.com/#/login";

  return new Promise((resolve) => {
    let settled = false;
    const loginWindow = new BrowserWindow({
      title: mode === "mobile" ? "网易云音乐手机网页登录" : "网易云音乐网页登录",
      width: mode === "mobile" ? 430 : 980,
      height: mode === "mobile" ? 760 : 720,
      minWidth: 380,
      minHeight: 560,
      autoHideMenuBar: true,
      webPreferences: {
        nodeIntegration: false,
        contextIsolation: true,
        sandbox: true,
        partition: `wy-login-${randomUUID()}`,
      },
    });

    if (mode === "mobile") {
      loginWindow.webContents.setUserAgent(WY_MOBILE_USER_AGENT);
    }

    const loginSession = loginWindow.webContents.session;
    const finish = async (saved: boolean) => {
      if (settled) return;
      settled = true;
      loginSession.cookies.removeListener("changed", onCookieChanged);
      const hasMusicU = saved || Boolean(await readWyMusicUCookies(loginSession));
      if (saved || hasMusicU) {
        await saveWyCookiesFromSession(loginSession);
      }
      resolve({ saved: saved || hasMusicU, hasMusicU });
      if (!loginWindow.isDestroyed()) loginWindow.close();
    };

    const onCookieChanged = (_event: Electron.Event, cookie: Cookie, _cause: string, removed: boolean) => {
      if (!removed && cookie.name === "MUSIC_U" && cookie.value) {
        void finish(true);
      }
    };

    loginSession.cookies.on("changed", onCookieChanged);
    loginWindow.on("closed", () => {
      void finish(false);
    });
    loginWindow.loadURL(
      loginUrl,
      mode === "mobile" ? { userAgent: WY_MOBILE_USER_AGENT } : undefined
    ).catch((error) => {
      logger.error("wy login window load failed", { message: error.message });
      void finish(false);
    });
  });
}

export async function getCookieAccountProfile(payload: { source: CookieSource }): Promise<CookieAccountProfile> {
  return payload.source === "kg" ? getKgAccountProfile() : getWyAccountProfile();
}

export async function refreshCookieAccount(payload: { source: CookieSource }): Promise<CookieRefreshResult> {
  if (payload.source === "wy") {
    return refreshWyCookie();
  }
  return refreshKgCookieForce();
}

async function refreshKgCookieForce(): Promise<CookieRefreshResult> {
  try {
    const cookie = getStore("kg").getHeader();
    if (!cookie) return kgRefreshResult(false, false, "酷狗账号暂未登录");
    const cookieMap = parseCookieHeader(cookie);
    const token = cookieMap.get("token") ?? "";
    const userid = cookieMap.get("userid") ?? "";
    if (!token || !userid) return kgRefreshResult(false, false, "酷狗 Cookie 缺少 userid 或 token");

    const lastRefreshAt = await finalizeKgLoginSession(token, userid);
    const profile = await getKgAccountProfile();
    if (!profile.loggedIn || profile.validity === "expired") {
      return {
        source: "kg",
        success: false,
        refreshed: true,
        profile,
        lastRefreshAt,
        message: "酷狗登录已过期，请重新登录",
      };
    }
    return {
      source: "kg",
      success: true,
      refreshed: true,
      profile,
      lastRefreshAt,
      message: "酷狗 Cookie 刷新成功",
    };
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    return kgRefreshResult(false, false, message || "酷狗 Cookie 刷新失败");
  }
}

async function refreshWyCookie(): Promise<CookieRefreshResult> {
  try {
    const currentCookie = getStore("wy").getHeader();
    if (!currentCookie || !parseCookieHeader(currentCookie).get("MUSIC_U")) {
      return {
        source: "wy",
        success: false,
        refreshed: false,
        message: "网易云账号暂未登录",
      };
    }
    const endpoints = await getRuntimeEndpointsCached();
    const response = await requestSignedGatewayWithCookie<{ code?: number; cookie?: string }>(
      buildUrl(endpoints.wyServer, "/login/refresh", { timestamp: Date.now() }),
      {
        cookie: currentCookie,
        bypassCache: true,
      },
    );
    const body = response.data;
    if (!response.ok || body?.code !== 200) {
      const profile = await getWyAccountProfile().catch(() => emptyProfile("wy", true, "expired"));
      return {
        source: "wy",
        success: false,
        refreshed: false,
        profile,
        message: "网易云登录已过期，请重新登录",
      };
    }
    const rawCookie = typeof body?.cookie === "string" ? body.cookie.replace(/;;/g, ";") : "";
    const refreshedMusicU = parseCookieHeader(rawCookie).get("MUSIC_U") ?? "";
    if (!refreshedMusicU || refreshedMusicU === "null" || refreshedMusicU === "undefined") {
      return {
        source: "wy",
        success: false,
        refreshed: false,
        message: "网易云刷新响应缺少 MUSIC_U，请重新登录",
      };
    }

    const mergedMap = parseCookieHeader(currentCookie);
    mergedMap.set("MUSIC_U", refreshedMusicU);
    const mergedHeader = [...mergedMap.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
    getStore("wy").replaceCookie(mergedHeader);

    const profile = await getWyAccountProfile();
    const lastRefreshAt = new Date().toISOString();
    if (profile.validity === "expired" || !profile.loggedIn) {
      return {
        source: "wy",
        success: false,
        refreshed: true,
        profile,
        lastRefreshAt,
        message: "网易云登录已过期，请重新登录",
      };
    }
    return {
      source: "wy",
      success: true,
      refreshed: true,
      profile,
      lastRefreshAt,
      message: "网易云 Cookie 刷新成功",
    };
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    return {
      source: "wy",
      success: false,
      refreshed: false,
      message: message || "网易云 Cookie 刷新失败",
    };
  }
}

export function getCookieRefreshState(): CookieAutoRefreshState {
  const saved = getAppDatabase().getSetting<Partial<CookieAutoRefreshState>>(COOKIE_AUTO_REFRESH_SETTING_KEY)?.value;
  return {
    autoRefresh: saved?.autoRefresh === true,
    refreshing: Boolean(refreshAllInFlight),
    lastAttemptAt: typeof saved?.lastAttemptAt === "number" && Number.isFinite(saved.lastAttemptAt) ? saved.lastAttemptAt : 0,
    lastSucceeded: typeof saved?.lastSucceeded === "boolean" ? saved.lastSucceeded : null,
    lastFailedSources: Array.isArray(saved?.lastFailedSources)
      ? saved.lastFailedSources.filter((s): s is CookieSource => s === "kg" || s === "wy")
      : [],
  };
}

function saveCookieRefreshState(patch: Partial<CookieAutoRefreshState>): CookieAutoRefreshState {
  const current = getCookieRefreshState();
  const next: CookieAutoRefreshState = {
    autoRefresh: patch.autoRefresh ?? current.autoRefresh,
    refreshing: Boolean(refreshAllInFlight),
    lastAttemptAt: patch.lastAttemptAt ?? current.lastAttemptAt,
    lastSucceeded: patch.lastSucceeded !== undefined ? patch.lastSucceeded : current.lastSucceeded,
    lastFailedSources: patch.lastFailedSources ?? current.lastFailedSources,
  };
  getAppDatabase().setSetting(
    COOKIE_AUTO_REFRESH_SETTING_KEY,
    {
      autoRefresh: next.autoRefresh,
      lastAttemptAt: next.lastAttemptAt,
      lastSucceeded: next.lastSucceeded,
      lastFailedSources: next.lastFailedSources,
    },
    1,
  );
  return next;
}

export function setCookieAutoRefresh(enabled: boolean): CookieAutoRefreshState {
  return saveCookieRefreshState({ autoRefresh: Boolean(enabled) });
}

export async function refreshAllCookieAccounts(
  options: { onlyIfDue?: boolean } = {},
): Promise<CookieBatchRefreshResult> {
  if (refreshAllInFlight) {
    return options.onlyIfDue
      ? {
          skipped: true,
          succeeded: getCookieRefreshState().lastSucceeded !== false,
          failedSources: [],
          results: [],
          state: getCookieRefreshState(),
        }
      : refreshAllInFlight;
  }

  const state = getCookieRefreshState();
  if (options.onlyIfDue) {
    const elapsed = Date.now() - state.lastAttemptAt;
    if (!state.autoRefresh || (state.lastAttemptAt > 0 && elapsed <= AUTO_REFRESH_INTERVAL_MS)) {
      return {
        skipped: true,
        succeeded: state.lastSucceeded !== false,
        failedSources: [],
        results: [],
        state,
      };
    }
  }

  const activeSources: CookieSource[] = [];
  if (hasValidKgCredentials(getStore("kg").getHeader())) activeSources.push("kg");
  if (hasValidWyMusicU(getStore("wy").getHeader())) {
    activeSources.push("wy");
  }
  if (!activeSources.length) {
    return {
      skipped: true,
      succeeded: true,
      failedSources: [],
      results: [],
      state,
    };
  }

  const task = (async (): Promise<CookieBatchRefreshResult> => {
    const settled = await Promise.all(
      activeSources.map((source) => refreshCookieAccount({ source })),
    );
    const failedSources = settled.filter((r) => !r.success).map((r) => r.source);
    const succeeded = failedSources.length === 0;
    const nextState = saveCookieRefreshState({
      lastAttemptAt: Date.now(),
      lastSucceeded: succeeded,
      lastFailedSources: failedSources,
    });
    return {
      skipped: false,
      succeeded,
      failedSources,
      results: settled,
      state: { ...nextState, refreshing: false },
    };
  })().finally(() => {
    if (refreshAllInFlight === task) {
      refreshAllInFlight = null;
    }
  });

  refreshAllInFlight = task;
  return task;
}

export async function refreshKgCookieIfNeeded(
  trigger: "startup" | "manual" = "manual"
): Promise<CookieRefreshResult> {
  try {
    const cookie = getStore("kg").getHeader();
    if (!cookie) return kgRefreshResult(false, false, "酷狗账号暂未登录");

    const cookieMap = parseCookieHeader(cookie);
    const token = cookieMap.get("token") ?? "";
    const userid = cookieMap.get("userid") ?? "";
    if (!token || !userid) return kgRefreshResult(false, false, "酷狗 Cookie 缺少 userid 或 token");

    const state = getKgRefreshState();
    const now = Date.now();
    if (trigger !== "manual" && !shouldRefreshKgCookie(state.lastRefreshAt, now)) {
      return kgRefreshResult(true, false, "酷狗 Cookie 刷新成功", state.lastRefreshAt);
    }

    const lastRefreshAt = await finalizeKgLoginSession(token, userid);
    return kgRefreshResult(true, true, "酷狗 Cookie 刷新成功", lastRefreshAt);
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    if (trigger === "startup") {
      logger.warn("kg cookie startup refresh skipped", { message });
      return kgRefreshResult(false, false, message);
    }
    throw error;
  }
}

export async function getCookieUserPlaylists(payload: {
  source: CookieSource;
  page?: number;
  pageSize?: number;
  uid?: string | number;
  offset?: number;
}) {
  const endpoints = await getRuntimeEndpointsCached();
  if (payload.source === "kg") {
    const kgCookie = getStore("kg").getHeader();
    if (!hasValidKgCredentials(kgCookie)) {
      throw new Error("酷狗账号未登录或凭证无效");
    }
    return requestSignedGatewayWithCookie(
      buildUrl(endpoints.kgServer, "/user/playlist", {
        page: payload.page,
        pagesize: payload.pageSize,
        timestamp: Date.now(),
      }),
      {
        store: getStore("kg"),
        bypassCache: true,
      }
    ).then((response) => response.data);
  }

  const wyCookie = getStore("wy").getHeader();
  if (!hasValidWyMusicU(wyCookie)) {
    throw new Error("网易云账号未登录或凭证无效");
  }
  const uid = payload.uid || (await getWyAccountProfile()).userId;
  if (!uid) throw new Error("网易账号信息缺少 uid");
  return requestSignedGatewayWithCookie(
    buildUrl(endpoints.wyServer, "/user/playlist", {
      uid,
      limit: payload.pageSize,
      offset: payload.offset ?? ((payload.page ?? 1) - 1) * (payload.pageSize ?? 30),
      timestamp: Date.now(),
    }),
    {
      store: getStore("wy"),
      bypassCache: true,
    }
  ).then((response) => response.data);
}

export async function getWyCloudSongs(payload: {
  page?: number;
  pageSize?: number;
  offset?: number;
}) {
  if (!hasValidWyMusicU(getStore("wy").getHeader())) {
    throw new Error("网易云账号未登录或凭证无效");
  }
  const endpoints = await getRuntimeEndpointsCached();
  return requestSignedGatewayWithCookie(
    buildUrl(endpoints.wyServer, "/user/cloud", {
      limit: payload.pageSize,
      offset: payload.offset ?? ((payload.page ?? 1) - 1) * (payload.pageSize ?? 200),
      timestamp: Date.now(),
    }),
    {
      store: getStore("wy"),
      bypassCache: true,
    }
  ).then((response) => response.data);
}

export async function getCookieDebugUserInfo(source: CookieSource): Promise<CookieDebugApiResult> {
  const endpoints = await getRuntimeEndpointsCached();
  const endpoint = source === "kg" ? "/user/detail" : "/user/account";
  const response = await requestSignedGatewayWithCookie(
    buildUrl(source === "kg" ? endpoints.kgServer : endpoints.wyServer, endpoint, {
      timestamp: Date.now(),
    }),
    {
      store: getStore(source),
      bypassCache: true,
    }
  );
  return {
    source,
    endpoint,
    httpStatus: response.code,
    ok: response.ok,
    cookieHeaderForNextRequest: response.cookieHeaderForNextRequest,
    body: response.data,
  };
}

export async function exportCookieJsonFiles(): Promise<CookieFileExportResult> {
  const result = await dialog.showOpenDialog({
    title: "选择 Cookie 导出文件夹",
    properties: ["openDirectory", "createDirectory"],
  });
  if (result.canceled || !result.filePaths.length) {
    return { exported: false, directory: null, exportedFiles: [], skippedFiles: [] };
  }

  const directory = result.filePaths[0];
  const exportedFiles: string[] = [];
  const skippedFiles: string[] = [];
  for (const source of ["kg", "wy"] as const) {
    const store = getStore(source);
    store.getHeader();
    const sourcePath = store.getPath();
    const fileName = path.basename(sourcePath);
    const fileStat = await stat(sourcePath).catch(() => null);
    if (!fileStat || fileStat.size <= 0) {
      skippedFiles.push(fileName);
      continue;
    }
    const targetPath = path.join(directory, fileName);
    await copyFile(sourcePath, targetPath);
    exportedFiles.push(fileName);
  }

  return {
    exported: exportedFiles.length > 0,
    directory,
    exportedFiles,
    skippedFiles,
  };
}

async function getKgAccountProfile(): Promise<CookieAccountProfile> {
  const cookie = getStore("kg").getHeader();
  if (!cookie) return emptyProfile("kg", false, "unchecked");
  const cookieMap = parseCookieHeader(cookie);
  const token = cookieMap.get("token") ?? "";
  const userid = cookieMap.get("userid") ?? "";
  if (!token || !userid) return emptyProfile("kg", true, "expired");

  try {
    const endpoints = await getRuntimeEndpointsCached();
    const response = await requestSignedGatewayWithCookie<Record<string, unknown>>(
      buildUrl(endpoints.kgServer, "/user/detail", { timestamp: Date.now() }),
      {
        store: getStore("kg"),
        bypassCache: true,
      }
    );
    const root = objectRecord(response.data) ?? {};
    const data = objectRecord(root.data) ?? root;
    const playlistFallback = await getKgProfileFallback(data);
    const vipType = scalar(data.vip_type) || cookieMap.get("vip_type") || "0";
    const userId = scalar(data.userid) || scalar(data.user_id) || scalar(data.id) || userid;
    const nickname = scalar(data.nickname) || scalar(data.username) || scalar(data.user_name) || playlistFallback.nickname;
    const avatar =
      scalar(data.arttoy_avatar) ||
      scalar(data.avatar) ||
      scalar(data.pic) ||
      scalar(data.img) ||
      playlistFallback.avatar;
    const loggedIn = isKgProfileLoggedIn(root, userId, nickname, avatar);

    return {
      source: "kg",
      loggedIn,
      hasCookie: true,
      validity: loggedIn ? "valid" : "expired",
      userId,
      nickname: nickname || "酷狗用户",
      avatar,
      isVip: Number(vipType) > 0,
      expiresAt: scalar(data.vip_end_time),
      raw: response.data,
    };
  } catch (error) {
    const status = (error as { status?: number } | null)?.status;
    if (status === 502 || status === 401) {
      return {
        ...emptyProfile("kg", true, "expired"),
        userId: userid,
      };
    }
    return {
      ...emptyProfile("kg", true, "unchecked"),
      userId: userid,
    };
  }
}

async function getWyAccountProfile(): Promise<CookieAccountProfile> {
  const cookie = getStore("wy").getHeader();
  if (!hasValidWyMusicU(cookie)) return emptyProfile("wy", false, "unchecked");
  try {
    const endpoints = await getRuntimeEndpointsCached();
    const response = await requestSignedGatewayWithCookie<WyAccountResponse>(
      buildUrl(endpoints.wyServer, "/user/account", { timestamp: Date.now() }),
      {
        store: getStore("wy"),
        bypassCache: true,
      }
    );
    const code = Number(response.data?.code ?? 0);
    const account = response.data?.account;
    const profile = response.data?.profile;
    const userId = profile?.userId ?? account?.id ?? "";
    if (code === 301 || code === 401 || (code === 200 && !userId)) {
      return emptyProfile("wy", true, "expired");
    }
    const loggedIn = code === 200 && Boolean(userId);
    return {
      source: "wy",
      loggedIn,
      hasCookie: true,
      validity: loggedIn ? "valid" : "unchecked",
      userId: String(userId || ""),
      nickname: profile?.nickname || account?.userName || "网易云用户",
      avatar: profile?.avatarUrl || "",
      isVip: Boolean(account?.vipType || profile?.vipType),
      expiresAt: profile?.viptypeVersion ? new Date(profile.viptypeVersion).toISOString() : "",
      raw: response.data,
    };
  } catch (error) {
    const status = (error as { status?: number } | null)?.status;
    if (status === 301 || status === 401) {
      return emptyProfile("wy", true, "expired");
    }
    return emptyProfile("wy", true, "unchecked");
  }
}

async function finalizeKgLoginSession(token: string, userid: string) {
  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgEnvelope>(
    buildUrl(endpoints.kgServer, "/login/token", { token, userid, timestamp: Date.now() }),
    { bypassCache: true }
  );
  assertKgSuccess(response, "failed to finalize kg login");
  const data = response.data ?? {};
  const vipType = scalar(data.vip_type) || "0";
  const vipToken = scalar(data.vip_token);
  const uid = scalar(data.userid);
  const nextToken = scalar(data.token);
  if (!vipToken || !uid || !nextToken) throw new Error("login/token missing vip_token/userid/token");

  getStore("kg").replaceCookie(
    `KUGOU_API_PLATFORM=undefined; token=${nextToken}; userid=${uid}; vip_type=${vipType}; vip_token=${vipToken}`
  );
  return recordKgRefreshTime();
}

async function getKgProfileFallback(data: Record<string, unknown>) {
  const hasNickname = Boolean(scalar(data.nickname) || scalar(data.username) || scalar(data.user_name));
  const hasAvatar = Boolean(
    scalar(data.arttoy_avatar) || scalar(data.avatar) || scalar(data.pic) || scalar(data.img)
  );
  if (hasNickname && hasAvatar) return { nickname: "", avatar: "" };

  try {
    const endpoints = await getRuntimeEndpointsCached();
    const response = await requestSignedGatewayWithCookie<Record<string, unknown>>(
      buildUrl(endpoints.kgServer, "/user/playlist", { page: 1, pagesize: 30, timestamp: Date.now() }),
      { store: getStore("kg"), bypassCache: true }
    );
    const root = objectRecord(response.data) ?? {};
    const payload = objectRecord(root.data) ?? root;
    const info = arrayValue(payload.info) || arrayValue(payload.list) || arrayValue(payload.playlists);
    const first = objectRecord(info?.[0]) ?? {};
    return {
      nickname:
        scalar(first.list_create_username) ||
        scalar(first.listCreateUsername) ||
        scalar(first.nickname),
      avatar:
        scalar(first.create_user_pic) ||
        scalar(first.createUserPic) ||
        scalar(first.avatar) ||
        scalar(first.pic),
    };
  } catch {
    return { nickname: "", avatar: "" };
  }
}

async function readWyMusicUCookies(loginSession: Session) {
  const cookies = await loginSession.cookies.get({ name: "MUSIC_U" });
  return cookies.find((cookie) => cookie.name === "MUSIC_U" && cookie.value);
}

async function saveWyCookiesFromSession(loginSession: Session) {
  const musicU = await readWyMusicUCookies(loginSession);
  if (musicU) {
    getStore("wy").replaceElectronCookies([musicU]);
  }
}

function hasValidWyMusicU(cookie: string): boolean {
  const musicU = parseCookieHeader(cookie).get("MUSIC_U")?.trim() ?? "";
  return Boolean(musicU) && !/^null$/i.test(musicU) && !/^undefined$/i.test(musicU);
}

function hasValidKgCredentials(cookie: string): boolean {
  const pairs = parseCookieHeader(cookie);
  const token = pairs.get("token")?.trim() ?? "";
  const userid = pairs.get("userid")?.trim() ?? "";
  return (
    Boolean(token) &&
    !/^null$/i.test(token) &&
    !/^undefined$/i.test(token) &&
    Boolean(userid) &&
    userid !== "0" &&
    !/^null$/i.test(userid) &&
    !/^undefined$/i.test(userid)
  );
}

function getStore(source: CookieSource) {
  stores[source] ??= new UserCookieStore(source);
  return stores[source];
}

function normalizeMobile(mobile: string) {
  const value = mobile.trim();
  if (!/^1\d{10}$/.test(value)) throw new Error("请输入正确的手机号");
  return value;
}

function assertKgSuccess(response: KgEnvelope | null, fallback?: string) {
  if (!response || response.status !== 1) {
    throw new Error(response?.msg?.trim() || response?.message?.trim() || fallback);
  }
}

function requireKgQrKeyEnvelope(response: KgQrKeyEnvelope | null) {
  if (!response || response.status !== 1 || !response.data?.qrcode) {
    throw new Error("kg qr key api returned empty response");
  }
  return response as KgQrKeyEnvelope & { data: { qrcode: string; qrcode_img?: string } };
}

function normalizeQrImage(value: string) {
  const trimmed = value.trim();
  if (!trimmed) return "";
  if (trimmed.startsWith("data:image") || trimmed.startsWith("http")) return trimmed;
  return `data:image/png;base64,${trimmed}`;
}

function scalar(value: unknown) {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  if (typeof value === "boolean") return String(value);
  return "";
}

function objectRecord(value: unknown): Record<string, unknown> | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  return value as Record<string, unknown>;
}

function arrayValue(value: unknown): unknown[] | null {
  return Array.isArray(value) ? value : null;
}

function isKgProfileLoggedIn(
  root: Record<string, unknown>,
  userId: string,
  nickname: string,
  avatar: string
) {
  const status = Number(root.status ?? root.code ?? 1);
  if (root.success === false || status === 0 || status >= 400) return false;
  return Boolean(userId || nickname || avatar);
}

export function shouldRefreshKgCookie(
  lastRefreshAt?: string | number | null,
  now = Date.now(),
  intervalMs = KG_REFRESH_INTERVAL_MS
) {
  const lastTime =
    typeof lastRefreshAt === "number"
      ? lastRefreshAt
      : typeof lastRefreshAt === "string"
        ? Date.parse(lastRefreshAt)
        : NaN;
  return !Number.isFinite(lastTime) || now - lastTime >= intervalMs;
}

function getKgRefreshState() {
  const record = getAppDatabase().getSetting<{ lastRefreshAt?: string }>(KG_REFRESH_SETTING_KEY);
  return record?.value ?? {};
}

function recordKgRefreshTime() {
  const lastRefreshAt = new Date().toISOString();
  getAppDatabase().setSetting(KG_REFRESH_SETTING_KEY, { lastRefreshAt }, 1);
  return lastRefreshAt;
}

function clearKgRefreshState() {
  getAppDatabase().deleteSetting(KG_REFRESH_SETTING_KEY);
}

function kgRefreshResult(
  success: boolean,
  refreshed: boolean,
  message: string,
  lastRefreshAt?: string
): CookieRefreshResult {
  return {
    source: "kg",
    success,
    refreshed,
    message,
    lastRefreshAt,
  };
}

function emptyProfile(
  source: CookieSource,
  hasCookie = false,
  validity: CookieLoginValidity = "unchecked",
): CookieAccountProfile {
  return {
    source,
    loggedIn: false,
    hasCookie,
    validity,
    userId: "",
    nickname: "",
    avatar: "",
    isVip: false,
    expiresAt: "",
  };
}

type KgEnvelope = {
  status: number;
  error_code?: number;
  data?: Record<string, unknown>;
  msg?: string;
  message?: string;
};

type KgQrKeyEnvelope = {
  status: number;
  data?: {
    qrcode: string;
    qrcode_img?: string;
  };
};

type KgQrCreateEnvelope = {
  code?: number;
  status?: number;
  data?: {
    url?: string;
    base64?: string;
  };
};

type WyAccountResponse = {
  code: number;
  account?: {
    id?: number | string;
    userName?: string;
    vipType?: number;
  };
  profile?: {
    userId?: number | string;
    nickname?: string;
    avatarUrl?: string;
    vipType?: number;
    viptypeVersion?: number;
  };
};

app.on("before-quit", () => {
  kgQrSessions.clear();
});

type ContributionDecision = { status?: string; decision?: string; reason?: string; enabled?: boolean; credentialId?: string; submissionId?: string };
const contributionKeys = new Map<string,{digest:string;key:string}>();
export async function contributeCookieAccount(source: CookieSource) {
  if (source !== "kg" && source !== "wy") throw new Error("不支持该音源投稿");
  const session = getAccountSession();
  if (!session.loggedIn || !session.token) throw new Error("请先登录 Pisa Music");
  const cookie = getUserCookie(source);
  if (!cookie) throw new Error("请先登录三方账号");
  const scope = session.user.id + ":" + source;
  const previous = contributionKeys.get(scope);
  const digest = createHash("sha256").update(cookie).digest("hex");
  const key = previous?.digest === digest ? previous.key : randomUUID();
  contributionKeys.set(scope, {digest,key});
  const body = {source,cookie,idempotencyKey:key};
  const precheck = await requestSystem<ContributionDecision>("/api/music-credentials/precheck", {method:"POST",token:session.token,body,recordFailure:false}).catch(()=>null);
  if(precheck?.data?.status==="no_vip") throw new Error("检查到该账号未开通VIP，请更换，如有问题请反馈或联系作者。");
  if(precheck?.data?.status==="expired") throw new Error("当前账号登录已失效，请重新登录后再投稿");
  if(getAccountSession().user.id!==session.user.id || getAccountSession().token!==session.token || getUserCookie(source)!==cookie) throw new Error("当前账号已变更，请重新投稿");
  const result = await requestSystem<ContributionDecision>("/api/music-credentials/contribute",{method:"POST",token:session.token,body,recordFailure:false});
  if(!result.success) throw new Error(result.msg || "投稿失败，请稍后重试");
  contributionKeys.delete(scope);
  await refreshAccountSession().catch(()=>null);
  return {decision:result.data?.decision, credentialId:result.data?.credentialId, submissionId:result.data?.submissionId,
    message:result.data?.decision==="approved" ? result.data.enabled ? "校验通过，投稿人身份已生效。" : result.data.reason || "校验通过，账号仍处于停用状态。" : "投稿成功，等待审核。"};
}

type ContributionAccount = {id:string;source:string;enabled:number;next_check_at?:number|null;withdrawn_at:number|null;todayCount:number};
type ContributionSubmission = {submissionId:string;source:string;decision:string;reason?:string};
type ContributionReward = {credential_id:string;source:string;day_key:string;eligible_count:number;ratio_bps:number;amount:number;status:string};
type ContributionPage = {list:ContributionAccount[];submissions:ContributionSubmission[];rewards:ContributionReward[];hasMore:boolean;summary:{isContributor:boolean;activeAccountCount:number;totalDownloadsEarned:number}};
export async function listMyCookieContributions(offset=0) {
  const session=getAccountSession();
  if(!session.loggedIn || !session.token) throw new Error("请先登录 Pisa Music");
  const result=await requestSystem<ContributionPage>("/api/music-credentials/mine?offset="+Math.max(0,Math.floor(offset))+"&limit=100",{token:session.token,recordFailure:false});
  if(!result.success || !result.data)throw new Error(result.msg||"查询投稿记录失败");
  if(getAccountSession().user.id!==session.user.id)throw new Error("当前账号已变更");
  return {...result.data,userId:session.user.id};
}
export async function withdrawCookieContribution(id:string,userId:string) {
  const session=getAccountSession();
  if(!session.loggedIn || !session.token || session.user.id!==userId)throw new Error("当前账号已变更");
  if(typeof id!=="string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(id))throw new Error("投稿编号无效");
  const result=await requestSystem<{withdrawn:boolean}>("/api/music-credentials/"+encodeURIComponent(id)+"/withdraw",{method:"POST",token:session.token,recordFailure:false});
  if(!result.success || !result.data?.withdrawn)throw new Error(result.msg||"撤回投稿失败");
  await refreshAccountSession().catch(()=>null);
  return {withdrawn:true};
}
