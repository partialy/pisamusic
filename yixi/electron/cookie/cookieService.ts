import { parseVipTime } from "../conceptVip/api/response";
import { getPersonalKlAccountProfile, savePersonalKlAccountFromCookie } from "../conceptVip/personalAccountService";
import { createLocalKgLogin } from "../credentialContribution/localKgLogin";
import { bindKgPersonalCookie } from "../music/native/client";
import { createHash, randomUUID } from "node:crypto";
import { getQqWebLoginStatus, isQqWechatSession, readQqMusicSession, refreshQqWebLogin, saveQqWebLoginFromProxy } from "./qqWebLogin";
import { unifiedLoginManager, type PublicLoginSessionView, type UnifiedLoginMethod, type UnifiedLoginSource } from "../login/unifiedLoginService";
import { qqAccountBaseUrl } from "./qqAccountClient";
import { currentAuthAttempt, onAccountIdentityChanged } from "../account/accountIdentity";
import type { ContributorGrowth } from "../../src/types/account";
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
type PersonalKgLogin = { login:ReturnType<typeof createLocalKgLogin>; expectedCookie:string; attempt:ReturnType<typeof currentAuthAttempt>; expiresAt:number; mobile?:string; qrId?:string; busy:boolean; controller:AbortController };
let personalKgLogin:PersonalKgLogin|undefined;
let personalKgExpiry:ReturnType<typeof setTimeout>|undefined;
onAccountIdentityChanged(event=>{if(event.kind==="identity")kgCancelLocalLogin();});
export function kgCancelLocalLogin() {
  if(personalKgExpiry)clearTimeout(personalKgExpiry);personalKgExpiry=undefined;
  personalKgLogin?.controller.abort();
  personalKgLogin?.login.cancel();
  personalKgLogin=undefined;
}
function beginKgLogin():PersonalKgLogin {
  kgCancelLocalLogin();
  const s={login:createLocalKgLogin("kg"),expectedCookie:getUserCookie("kg"),attempt:currentAuthAttempt(),expiresAt:Date.now()+300000,busy:false,controller:new AbortController()};
  personalKgLogin=s;
  extendKgLogin(s,300000);
  return s;
}
function extendKgLogin(s:PersonalKgLogin,ttl:number){
  if(personalKgExpiry)clearTimeout(personalKgExpiry);
  s.expiresAt=Date.now()+ttl;
  personalKgExpiry=setTimeout(()=>{if(personalKgLogin===s)kgCancelLocalLogin();},ttl);
  personalKgExpiry.unref();
}
function checkKgLogin(s:PersonalKgLogin){
  if(personalKgLogin!==s||s.controller.signal.aborted||s.attempt!==currentAuthAttempt()||s.expectedCookie!==getUserCookie("kg")||Date.now()>=s.expiresAt){
    if(personalKgLogin===s)kgCancelLocalLogin();
    throw Error("登录会话已失效，请重新登录");
  }
}
async function saveKgLocalLogin(s:PersonalKgLogin){
  const result=await s.login.bind(()=>checkKgLogin(s),s.controller.signal);
  checkKgLogin(s);
  getStore("kg").replaceCookie(result.cookie);
  recordKgRefreshTime();
  kgCancelLocalLogin();
  return result.nickname;
}
const KG_REFRESH_SETTING_KEY = "cookie-kg-refresh-state";
const COOKIE_AUTO_REFRESH_SETTING_KEY = "cookie-auto-refresh-state";
const KG_REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000;
let refreshAllInFlight: Promise<CookieBatchRefreshResult> | null = null;

const WY_MOBILE_USER_AGENT =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
  "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

export function getUserCookie(source: CookieSource) {
  return getStore(source).getHeader();
}

export function clearUserCookie(source: CookieSource) {
  const cleared = getStore(source).clear();
  if (source === "kg") {kgCancelLocalLogin();clearKgRefreshState();}
  return cleared;
}

export async function kgSendCaptcha(payload: { mobile: string }) {
  const mobile = normalizeMobile(payload.mobile);
  const s = personalKgLogin?.mobile===mobile && !personalKgLogin.qrId && personalKgLogin.expiresAt>Date.now()
    ? personalKgLogin : beginKgLogin();
  checkKgLogin(s);
  if(s.busy)throw Error("登录请求处理中");
  s.busy=true;
  try {
    const result=await s.login.sms.send(mobile);
    checkKgLogin(s);
    if(result.state==="risk_control"){kgCancelLocalLogin();throw Error(result.message);}
    s.mobile=mobile;extendKgLogin(s,300000);
    return {state:"sent",cooldownUntil:result.cooldownUntil};
  } finally {s.busy=false;}
}

export async function kgLoginWithCode(payload: { mobile: string; code: string; selectedUserid?:string }) {
  const s=personalKgLogin;
  if(!s||s.mobile!==normalizeMobile(payload.mobile)||s.qrId)throw Error("请先获取短信验证码");
  checkKgLogin(s);
  if(s.busy)throw Error("登录请求处理中");
  s.busy=true;
  try {
    const result=await s.login.sms.verify(payload.code,payload.selectedUserid);
    checkKgLogin(s);
    if(result.state==="select_account")return result;
    if(result.state==="risk_control"){kgCancelLocalLogin();throw Error(result.message);}
    await saveKgLocalLogin(s);
    return getCookieAccountProfile({ source: "kg" });
  } finally {s.busy=false;}
}

export async function kgStartQrLogin(): Promise<KgQrLoginSnapshot> {
  const s=beginKgLogin();
  try{
    const result=await s.login.qr.start();
    checkKgLogin(s);
    s.qrId=result.id;extendKgLogin(s,Math.max(1,result.expiresAt-Date.now()));
    return {loginId:result.id,qrcodeImg:"",qrUrl:result.qrUrl};
  }catch {if(personalKgLogin===s)kgCancelLocalLogin();throw Error("获取本地登录二维码失败");}
}

export async function kgCheckQrLogin(payload: { loginId: string }): Promise<KgQrLoginStatus> {
  const s=personalKgLogin;
  if(!s||s.qrId!==payload.loginId||Date.now()>=s.expiresAt){
    if(s?.qrId===payload.loginId)kgCancelLocalLogin();
    return {status:"expired",saved:false,message:"二维码已过期"};
  }
  checkKgLogin(s);
  if(s.busy)return {status:"confirming",saved:false,message:"等待确认"};
  s.busy=true;
  try{
    const result=await s.login.qr.poll(payload.loginId);
    checkKgLogin(s);
    if(result.state==="completed"){
      // The upstream QR has been consumed. Keep the authorized account only until binding completes.
      extendKgLogin(s,300000);
      const nickname=await saveKgLocalLogin(s);
      return {status:"success",saved:true,nickname,message:"登录成功"};
    }
    if(result.state==="expired"||result.state==="cancelled"){
      kgCancelLocalLogin();return {status:"expired",saved:false,message:"二维码已过期"};
    }
    return {status:result.state==="confirming"?"confirming":"waiting",saved:false,message:result.state==="confirming"?"请在手机上确认登录":"等待扫码"};
  } catch {if(personalKgLogin===s)kgCancelLocalLogin();throw Error("本地登录或设备绑定未确认，请重新登录");}
  finally{s.busy=false;}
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
      buildUrl(endpoints.wyServer, "/login/refresh", { timestamp: Date.now(), pisa_login_nonce: randomUUID() }),
      {
        cookie: currentCookie,
        bypassCache: true,
        privateRequest: true,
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
      ? saved.lastFailedSources.filter((s): s is CookieSource | "qq" => s === "kg" || s === "wy" || s === "qq")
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

const PER_SOURCE_REFRESH_SETTING_KEY = "cookie-per-source-refresh-state";
const HOUR_MS = 3_600_000;
const TRANSIENT_BACKOFF_MS = 6 * HOUR_MS;

type RefreshablePlatform = "kg" | "wy" | "qq";
type PerSourceRefreshRecord = {
  lastAttemptAt: number;
  lastSucceededAt?: number;
  lastSucceeded: boolean | null;
  nextRefreshAt: number;
  sessionFingerprint: string;
};
type PerSourceRefreshMap = Partial<Record<RefreshablePlatform, PerSourceRefreshRecord>>;

function fingerprintCookie(value: string): string {
  return value ? createHash("sha256").update(value).digest("hex").slice(0, 16) : "";
}

function randomMsBetween(minHours: number, maxHours: number): number {
  return Math.round((minHours + Math.random() * (maxHours - minHours)) * HOUR_MS);
}

function computeNextRefreshAt(source: RefreshablePlatform, cookie: string, now = Date.now()): number {
  if (source === "kg") return now + randomMsBetween(480, 600); // 20~25 天
  if (source === "wy") return now + randomMsBetween(720, 4080); // 30~170 天
  // QQ：48~68 小时，含 musickeyCreateTime/keyExpiresIn 时不超过 end - 2h
  let next = now + randomMsBetween(48, 68);
  const pairs = parseCookieHeader(cookie);
  const createRaw = Number(pairs.get("musickey_create_time") || pairs.get("musickeyCreateTime") || "");
  const expiresSec = Number(pairs.get("key_expires_in") || pairs.get("keyExpiresIn") || "");
  if (Number.isFinite(createRaw) && createRaw > 0 && Number.isFinite(expiresSec) && expiresSec > 0) {
    const createMs = createRaw < 1e12 ? createRaw * 1000 : createRaw;
    const safeEnd = createMs + expiresSec * 1000 - 2 * HOUR_MS;
    if (safeEnd > now) next = Math.min(next, safeEnd);
  }
  return next;
}

function readPerSourceRefreshMap(): PerSourceRefreshMap {
  const saved = getAppDatabase().getSetting<PerSourceRefreshMap>(PER_SOURCE_REFRESH_SETTING_KEY)?.value;
  return saved && typeof saved === "object" ? saved : {};
}

function writePerSourceRefreshMap(map: PerSourceRefreshMap): void {
  getAppDatabase().setSetting(PER_SOURCE_REFRESH_SETTING_KEY, map, 1);
}

function recordPlatformRefreshSuccess(source: RefreshablePlatform, cookie: string, now = Date.now()): void {
  const map = readPerSourceRefreshMap();
  map[source] = {
    lastAttemptAt: now,
    lastSucceededAt: now,
    lastSucceeded: true,
    nextRefreshAt: computeNextRefreshAt(source, cookie, now),
    sessionFingerprint: fingerprintCookie(cookie),
  };
  writePerSourceRefreshMap(map);
}

function recordPlatformRefreshFailure(source: RefreshablePlatform, cookie: string, expired: boolean, now = Date.now()): void {
  const map = readPerSourceRefreshMap();
  const prev = map[source];
  map[source] = {
    lastAttemptAt: now,
    lastSucceededAt: prev?.lastSucceededAt,
    lastSucceeded: false,
    nextRefreshAt: expired ? Number.MAX_SAFE_INTEGER : now + TRANSIENT_BACKOFF_MS,
    sessionFingerprint: fingerprintCookie(cookie),
  };
  writePerSourceRefreshMap(map);
}

function isPlatformDueForAutoRefresh(source: RefreshablePlatform, cookie: string, now = Date.now()): boolean {
  const fp = fingerprintCookie(cookie);
  if (!fp) return false;
  const map = readPerSourceRefreshMap();
  const rec = map[source];
  if (!rec || rec.sessionFingerprint !== fp) {
    map[source] = {
      lastAttemptAt: 0,
      lastSucceeded: null,
      nextRefreshAt: computeNextRefreshAt(source, cookie, now),
      sessionFingerprint: fp,
    };
    writePerSourceRefreshMap(map);
    return false;
  }
  return now >= rec.nextRefreshAt;
}

function getPlatformCookieForRefresh(source: RefreshablePlatform): string {
  if (source === "qq") return readQqMusicSession()?.cookie ?? "";
  return getStore(source).getHeader();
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
  if (options.onlyIfDue && !state.autoRefresh) {
    return {
      skipped: true,
      succeeded: state.lastSucceeded !== false,
      failedSources: [],
      results: [],
      state,
    };
  }

  const now = Date.now();
  const candidateSources: RefreshablePlatform[] = [];
  if (qqAccountBaseUrl() && getQqWebLoginStatus().hasCookie) candidateSources.push("qq");
  if (hasValidKgCredentials(getStore("kg").getHeader())) candidateSources.push("kg");
  if (hasValidWyMusicU(getStore("wy").getHeader())) candidateSources.push("wy");

  const activeSources = options.onlyIfDue
    ? candidateSources.filter((src) => isPlatformDueForAutoRefresh(src, getPlatformCookieForRefresh(src), now))
    : candidateSources;

  const shouldCheckKl = !options.onlyIfDue;
  if (!activeSources.length && !shouldCheckKl) {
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
      activeSources.map(async (source) => {
        const cookieBefore = getPlatformCookieForRefresh(source);
        if (source === "qq") {
          const skipRenew = isQqWechatSession();
          const res = await refreshQqWebLogin(!skipRenew);
          const cookieAfter = getPlatformCookieForRefresh("qq") || cookieBefore;
          if (res.success) {
            recordPlatformRefreshSuccess("qq", cookieAfter);
          } else {
            recordPlatformRefreshFailure("qq", cookieAfter, res.status?.validity === "expired");
          }
          return res;
        }
        const res = await refreshCookieAccount({ source });
        const cookieAfter = getPlatformCookieForRefresh(source) || cookieBefore;
        if (res.success) {
          recordPlatformRefreshSuccess(source, cookieAfter);
        } else {
          recordPlatformRefreshFailure(source, cookieAfter, res.profile?.validity === "expired");
        }
        return res;
      }),
    );
    if (shouldCheckKl) {
      await getPersonalKlAccountProfile().catch(() => null);
    }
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

async function persistAuthorizedThirdPartySession(view: PublicLoginSessionView): Promise<PublicLoginSessionView> {
  if (view.state !== "AUTHORIZED") return view;
  const cred = unifiedLoginManager.consumeAuthorized(view.sessionId);
  if (cred.source === "kg") {
    getStore("kg").replaceCookie(cred.cookie);
    recordPlatformRefreshSuccess("kg", cred.cookie);
  } else if (cred.source === "wy") {
    getStore("wy").replaceCookie(cred.cookie);
    recordPlatformRefreshSuccess("wy", cred.cookie);
  } else if (cred.source === "qq") {
    await saveQqWebLoginFromProxy(cred.accountId, cred.cookie);
    recordPlatformRefreshSuccess("qq", getPlatformCookieForRefresh("qq") || cred.cookie);
  } else if (cred.source === "kg-lite") {
    await savePersonalKlAccountFromCookie(cred.cookie, cred.nickname || cred.accountId);
  }
  return view;
}

export async function thirdPartyLoginStart(payload: {
  source: UnifiedLoginSource;
  method: UnifiedLoginMethod;
}): Promise<PublicLoginSessionView> {
  const view = await unifiedLoginManager.start({
    purpose: "third_party",
    source: payload.source,
    method: payload.method,
  });
  return persistAuthorizedThirdPartySession(view);
}

export async function thirdPartyLoginPoll(sessionId: string): Promise<PublicLoginSessionView> {
  const view = await unifiedLoginManager.poll(sessionId);
  return persistAuthorizedThirdPartySession(view);
}

export async function thirdPartyLoginSendSms(sessionId: string, phone: string): Promise<PublicLoginSessionView> {
  return unifiedLoginManager.sendSms(sessionId, phone);
}

export async function thirdPartyLoginVerifySms(
  sessionId: string,
  code: string,
  selectedUserid?: string,
): Promise<PublicLoginSessionView> {
  const view = await unifiedLoginManager.verifySms(sessionId, code, selectedUserid);
  return persistAuthorizedThirdPartySession(view);
}

export function thirdPartyLoginCancel(sessionId: string): { canceled: true } {
  return unifiedLoginManager.cancel(sessionId);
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
      privateRequest:true,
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
    // 会员检测先于资料读取；仅该接口的真实 502 判定 Cookie 失效。
    let vipReply: Record<string, unknown> | null = null;
    try {
      const reply = await requestSignedGatewayWithCookie<Record<string,unknown>>(buildUrl(endpoints.kgServer,"/user/vip/detail",{timestamp:Date.now()}),{store:getStore("kg"),bypassCache:true,privateRequest:true});
      vipReply = objectRecord(reply.data);
      if (Number(vipReply?.error_code) === 20017) {
        return {...emptyProfile("kg",true,getStore("kg").getHeader()===cookie?"expired":"unchecked"),userId:userid};
      }
    } catch (error) {
      if ((error as {status?:number} | null)?.status === 502) {
        return {...emptyProfile("kg",true,getStore("kg").getHeader()===cookie?"expired":"unchecked"),userId:userid};
      }
    }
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

    const userId = scalar(data.userid) || scalar(data.user_id) || scalar(data.id) || userid;
    const nickname = scalar(data.nickname) || scalar(data.username) || scalar(data.user_name) || playlistFallback.nickname;
    const avatar =
      scalar(data.arttoy_avatar) ||
      scalar(data.avatar) ||
      scalar(data.pic) ||
      scalar(data.img) ||
      playlistFallback.avatar;
    const loggedIn = isKgProfileLoggedIn(root, userId, nickname, avatar) && userId === userid;
    let membership: {isVip:boolean|null;expiresAt:string} = {isVip:null,expiresAt:""};
    if (loggedIn) {
      try {
        const b=vipReply ?? {}, v=objectRecord(b.data);
        if (Number(b.status)===1 && Number(b.error_code??0)===0 && v && scalar(v.userid)===userid) {
          const flag=v.is_vip===1||v.is_vip==="1"||v.is_vip===true?true:v.is_vip===0||v.is_vip==="0"||v.is_vip===false?false:null;
          const end=parseVipTime(v.vip_end_time);
          const invalidEnd=v.vip_end_time!=null && v.vip_end_time!=="" && v.vip_end_time!==0 && v.vip_end_time!=="0" && end===null;
          const isVip=invalidEnd|| (end!==null && flag!==null && flag!==(end>Date.now()))?null:flag;
          membership={isVip,expiresAt:isVip===true&&end!==null?new Date(end).toISOString():""};
        }
      } catch { /* 网络或结构异常不推断为非会员 */ }
    }
    if (getStore("kg").getHeader()!==cookie) return emptyProfile("kg",true,"unchecked");

    return {
      source: "kg",
      loggedIn,
      hasCookie: true,
      validity: loggedIn ? "valid" : "expired",
      userId,
      nickname: nickname || "酷狗用户",
      avatar,
      ...membership,
      raw: response.data,
    };
  } catch (error) {
    const status = (error as { status?: number } | null)?.status;
    if (status === 401) {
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
    const loggedIn = code === 200 && Boolean(userId) && (!account?.id || !profile?.userId || String(account.id)===String(profile.userId));
    let membership: {isVip:boolean|null;expiresAt:string}={isVip:null,expiresAt:""};
    if(loggedIn){
      try {
        const reply=await requestSignedGatewayWithCookie<Record<string,unknown>>(buildUrl(endpoints.wyServer,"/vip/info/v2",{uid:String(userId),timestamp:Date.now()}),{store:getStore("wy"),bypassCache:true});
        const b=objectRecord(reply.data)??{}, v=objectRecord(b.data);
        if(Number(b.code)===200 && v && (v.userId==null||String(v.userId)===String(userId))){
          const now=typeof v.now==="number"&&Number.isFinite(v.now)&&v.now>=1e12?v.now:Date.now();
          const products=["associator","musicPackage","redplus"].map(k=>{if(!Object.hasOwn(v,k))return null;if(v[k]===null)return 0;const end=objectRecord(v[k])?.expireTime;return typeof end==="number"&&Number.isFinite(end)&&end>=0?end:null;});
          const ends=products.filter((n):n is number=>n!==null&&n>now);
          membership={isVip:ends.length?true:products.every(n=>n!==null)?false:null,expiresAt:ends.length?new Date(Math.max(...ends)).toISOString():""};
        }
      }catch{ /* 未知状态 */ }
    }
    if(getStore("wy").getHeader()!==cookie)return emptyProfile("wy",true,"unchecked");
    return {
      source: "wy",
      loggedIn,
      hasCookie: true,
      validity: loggedIn ? "valid" : "unchecked",
      userId: String(userId || ""),
      nickname: profile?.nickname || account?.userName || "网易云用户",
      avatar: profile?.avatarUrl || "",
      ...membership,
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
  const attempt=currentAuthAttempt(), previousCookie=getUserCookie("kg");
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

  const loginCookie=`KUGOU_API_PLATFORM=undefined; token=${nextToken}; userid=${uid}; vip_type=${vipType}; vip_token=${vipToken}`;
  if(uid!==userid)throw Error("Music source account changed");
  let boundCookie=loginCookie;
  try { boundCookie=await bindKgPersonalCookie("kg",loginCookie); }
  catch { /* Login remains usable; the next native read retries account-local binding. */ }
  if(attempt!==currentAuthAttempt() || getUserCookie("kg")!==previousCookie)throw Error("Current account changed");
  getStore("kg").replaceCookie(boundCookie);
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

export function hasValidWyMusicU(cookie: string): boolean {
  const musicU = parseCookieHeader(cookie).get("MUSIC_U")?.trim() ?? "";
  return Boolean(musicU) && !/^null$/i.test(musicU) && !/^undefined$/i.test(musicU);
}

export function hasValidKgCredentials(cookie: string): boolean {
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
    isVip: null,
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
  kgCancelLocalLogin();
});

type ContributionAccount = {id:string;source:string;enabled:number;next_check_at?:number|null;withdrawn_at:number|null;todayCount:number};
type ContributionSubmission = {submissionId:string;source:string;decision:string;reason?:string};
type ContributionReward = {credential_id:string;source:string;day_key:string;eligible_count:number;ratio_bps:number;amount:number;status:string};
type ContributionPage = {list:ContributionAccount[];submissions:ContributionSubmission[];rewards:ContributionReward[];hasMore:boolean;submissionsHasMore?:boolean;summary:{isContributor:boolean;activeAccountCount:number;totalDownloadsEarned:number;contributorGrowth?:ContributorGrowth|null;todayContributionCount?:number;recheckHour?:number}};
export async function listMyCookieContributions(offset=0) {
  const session=getAccountSession(), attempt=currentAuthAttempt();
  if(!session.loggedIn || !session.token) throw new Error("请先登录 Pisa Music");
  const result=await requestSystem<ContributionPage>("/api/music-credentials/mine?offset="+Math.max(0,Math.floor(offset))+"&limit=100",{token:session.token,recordFailure:false});
  if(!result.success || !result.data)throw new Error(result.msg||"查询投稿记录失败");
  if(currentAuthAttempt()!==attempt || getAccountSession().user.id!==session.user.id)throw new Error("当前账号已变更");
  return {...result.data,hasMore:result.data.hasMore||result.data.submissionsHasMore===true,userId:session.user.id};
}
export async function withdrawCookieContribution(id:string,userId:string) {
  const session=getAccountSession(), attempt=currentAuthAttempt();
  if(!session.loggedIn || !session.token || session.user.id!==userId)throw new Error("当前账号已变更");
  if(typeof id!=="string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(id))throw new Error("投稿编号无效");
  const result=await requestSystem<{withdrawn:boolean}>("/api/music-credentials/"+encodeURIComponent(id)+"/withdraw",{method:"POST",token:session.token,recordFailure:false});
  if(!result.success || !result.data?.withdrawn)throw new Error(result.msg||"撤回投稿失败");
  if(currentAuthAttempt()!==attempt || getAccountSession().user.id!==userId)throw new Error("当前账号已变更");
  await refreshAccountSession().catch(()=>null);
  if(currentAuthAttempt()!==attempt || getAccountSession().user.id!==userId)throw new Error("当前账号已变更");
  return {withdrawn:true};
}
