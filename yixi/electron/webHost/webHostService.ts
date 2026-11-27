import { createHash } from "node:crypto";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { app, session, shell, type IpcMainEvent, type IpcMainInvokeEvent, type WebContents } from "electron";
import { getAppDatabase } from "../database";
import { identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import {
  getAccountSession,
  getDesktopDeviceClientId,
  getDesktopDeviceMessageToken,
  refreshAccountSession,
  refreshDesktopDeviceMessageToken,
  requestSystem,
} from "../system/systemClient";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import { EMBEDDED_DISCOVERY_DOCUMENT } from "../system/serviceDiscovery/config";
import type { DiscoveryDocumentV1 } from "../system/serviceDiscovery/types";
import type { WebHostPrepareResult, WebHostThemeState } from "../../src/types/sidebarMenu";
import type { PublicSidebarMenuConfig } from "../../src/types/sidebarMenu";
import type { Announcement } from "../../src/types/announcement";

export const WEB_HOST_PARTITION = "pisa-webhost";

const HOST_CHALLENGE_SALT = "pisa-h5-host-guard-v1";
const HOST_SIG_PREFIX = "pmh5:";
const DEFAULT_OFFICIAL_ORIGIN = "https://pisamusic.partialy.cn";
const ALLOWED_SYSTEM_API_METHODS = new Set(["GET", "POST"]);
const ALLOWED_SYSTEM_API_PREFIXES = [
  "/api/checkin",
  "/api/redemption-codes",
  "/api/song-downloads",
];

type ApprovedWebHostSource = {
  url: string;
  trustedHost: boolean;
};

type SystemApiProxyResult = {
  ok: boolean;
  httpStatus: number;
  body: unknown;
  error: string | null;
};

const approvedSources = new WeakMap<WebContents, ApprovedWebHostSource>();
const pendingTrustedAttach = new WeakMap<WebContents, boolean>();
const trustedGuests = new Set<WebContents>();
const serverTrustedH5Origins = new Set<string>();

let preferredServerH5Origin = "";
let currentHostTheme: WebHostThemeState = {
  isDark: false,
  surfaceScheme: "light",
  colorScheme: "light",
  backgroundMode: "color",
  imageTone: "light",
  accentColor: "#2897ff",
};
let identityBridgeInitialized = false;
let credentialRefreshLock: Promise<void> | null = null;

function resolveWebHostPreloadPath(): string {
  const currentDir = dirname(fileURLToPath(import.meta.url));
  return join(currentDir, "../preload", "web-host.cjs");
}

function normalizeHttpUrl(raw: string): URL | null {
  try {
    const parsed = new URL(raw.trim());
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
    if (parsed.username || parsed.password) return null;
    return parsed;
  } catch {
    return null;
  }
}

function getTrustedOrigins(): Set<string> {
  const origins = new Set<string>([DEFAULT_OFFICIAL_ORIGIN]);
  for (const item of EMBEDDED_DISCOVERY_DOCUMENT.desktop.serviceOrigins) {
    origins.add(item.apiBaseUrl);
  }
  try {
    const snapshot = getServiceDiscoverySnapshot();
    if (snapshot.apiBaseUrl) {
      origins.add(new URL(snapshot.apiBaseUrl).origin);
    }
  } catch {
    // 服务发现尚未初始化时忽略
  }
  try {
    const cached = getAppDatabase().getServiceDiscoveryCache<DiscoveryDocumentV1>()?.document;
    const cachedOrigins = cached?.desktop?.serviceOrigins;
    if (Array.isArray(cachedOrigins)) {
      for (const item of cachedOrigins) {
        if (item?.apiBaseUrl) {
          origins.add(new URL(item.apiBaseUrl).origin);
        }
      }
    }
  } catch {
    // 缓存不可用时忽略
  }
  for (const origin of serverTrustedH5Origins) {
    origins.add(origin);
  }
  return origins;
}

export function registerTrustedH5OriginFromUrl(rawUrl?: string) {
  if (!rawUrl) return;
  const parsed = normalizeHttpUrl(rawUrl);
  if (!parsed) return;
  if (app.isPackaged && parsed.protocol !== "https:") return;
  if (parsed.pathname !== "/h5" && !parsed.pathname.startsWith("/h5/")) return;
  serverTrustedH5Origins.add(parsed.origin);
  preferredServerH5Origin = parsed.origin;
}

export function registerTrustedH5OriginsFromSidebarMenu(config?: PublicSidebarMenuConfig | null) {
  if (!config) return;
  const visitItems = (items?: Array<{ openType?: string; url?: string }>) => {
    if (!Array.isArray(items)) return;
    for (const item of items) {
      if (item?.openType !== "app_action" && item?.url) {
        registerTrustedH5OriginFromUrl(item.url);
      }
    }
  };
  visitItems(config.listSection?.items);
  visitItems(config.gridSection?.items);
  if (Array.isArray(config.listSections)) {
    for (const section of config.listSections) {
      visitItems(section?.items);
    }
  }
}

export function registerTrustedH5OriginsFromAnnouncements(list?: Announcement[] | null) {
  if (!Array.isArray(list)) return;
  for (const notice of list) {
    if (!notice) continue;
    if (notice.gotoUrl) registerTrustedH5OriginFromUrl(notice.gotoUrl);
    if (notice.gotoAction?.type === "url") {
      registerTrustedH5OriginFromUrl(notice.gotoAction.url);
    }
    const blocks = notice.content?.blocks;
    if (!Array.isArray(blocks)) continue;
    for (const block of blocks) {
      if (block?.type === "highlight" && block.action?.type === "url") {
        registerTrustedH5OriginFromUrl(block.action.url);
      }
    }
  }
}

export function resolveTrustedH5PageUrl(routePath: string): string {
  const cleanRoute = routePath.trim().startsWith("/") ? routePath.trim() : `/${routePath.trim()}`;
  let baseOrigin = preferredServerH5Origin;
  if (!baseOrigin) {
    try {
      const snapshot = getServiceDiscoverySnapshot();
      if (snapshot.apiBaseUrl) {
        baseOrigin = new URL(snapshot.apiBaseUrl).origin;
      }
    } catch {
      // 忽略服务发现尚未初始化
    }
  }
  if (!baseOrigin) {
    baseOrigin = DEFAULT_OFFICIAL_ORIGIN;
  }
  return `${baseOrigin.replace(/\/+$/, "")}/h5/#${cleanRoute}`;
}

export function isTrustedPisaH5Url(url: URL): boolean {
  if (url.username || url.password) return false;
  const trustedOrigins = getTrustedOrigins();
  if (app.isPackaged) {
    if (url.protocol !== "https:") return false;
  } else if (url.protocol !== "https:" && !(url.protocol === "http:" && trustedOrigins.has(url.origin))) {
    return false;
  }
  if (!trustedOrigins.has(url.origin)) return false;
  return url.pathname === "/h5" || url.pathname.startsWith("/h5/");
}

export function isTrustedPisaH5UrlString(rawUrl: string): boolean {
  const parsed = normalizeHttpUrl(rawUrl);
  return parsed ? isTrustedPisaH5Url(parsed) : false;
}

export function prepareWebHostUrl(host: WebContents, rawUrl: string): WebHostPrepareResult {
  const parsed = normalizeHttpUrl(rawUrl);
  if (!parsed) {
    throw new Error("仅支持打开 http/https 链接");
  }
  parsed.searchParams.set("platform", "pc");
  const finalUrl = parsed.toString();
  const trustedHost = isTrustedPisaH5Url(parsed);
  approvedSources.set(host, { url: finalUrl, trustedHost });
  return { url: finalUrl, trustedHost };
}

export function initWebHostGuestSession() {
  const guestSession = session.fromPartition(WEB_HOST_PARTITION);
  guestSession.setPermissionCheckHandler(() => false);
  guestSession.setPermissionRequestHandler((_contents, _permission, resolve) => resolve(false));
  initWebHostIdentityBridge();
}

function initWebHostIdentityBridge() {
  if (identityBridgeInitialized) return;
  identityBridgeInitialized = true;
  onAccountIdentityChanged(() => {
    broadcastAuthChangedToTrustedGuests();
  });
}

export function tryAttachWebHostWebview(
  host: WebContents,
  event: Electron.Event,
  preferences: Electron.WebPreferences,
  params: Record<string, string>,
): boolean {
  if (params.partition !== WEB_HOST_PARTITION) return false;
  const approved = approvedSources.get(host);
  if (!approved || approved.url !== params.src) {
    event.preventDefault();
    return true;
  }
  approvedSources.delete(host);

  const parsedSrc = normalizeHttpUrl(params.src);
  const trusted = Boolean(approved.trustedHost && parsedSrc && isTrustedPisaH5Url(parsedSrc));
  pendingTrustedAttach.set(host, trusted);

  if (trusted) {
    preferences.preload = resolveWebHostPreloadPath();
  } else {
    delete preferences.preload;
  }

  Object.assign(preferences, {
    nodeIntegration: false,
    nodeIntegrationInWorker: false,
    nodeIntegrationInSubFrames: false,
    contextIsolation: true,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    devTools: !app.isPackaged,
  });
  return true;
}

export function tryHandleWebHostDidAttach(host: WebContents, guest: WebContents): boolean {
  if (guest.session !== session.fromPartition(WEB_HOST_PARTITION)) return false;
  const trusted = Boolean(pendingTrustedAttach.get(host));
  pendingTrustedAttach.delete(host);

  if (trusted) {
    trustedGuests.add(guest);
    guest.once("destroyed", () => {
      trustedGuests.delete(guest);
    });
    const syncCurrentTheme = () => {
      if (!guest.isDestroyed() && isTrustedPisaH5UrlString(guest.getURL())) {
        syncThemeToGuest(guest, currentHostTheme);
      }
    };
    guest.on("dom-ready", syncCurrentTheme);
    guest.on("did-finish-load", syncCurrentTheme);
  }

  guest.setWindowOpenHandler(({ url: targetUrl }) => {
    const safeUrl = normalizeHttpUrl(targetUrl);
    if (safeUrl && safeUrl.protocol === "https:") {
      void shell.openExternal(safeUrl.toString()).catch(() => undefined);
    }
    return { action: "deny" };
  });

  guest.on("will-navigate", (event) => {
    if (!normalizeHttpUrl(event.url)) {
      event.preventDefault();
      return;
    }
    if (trustedGuests.has(guest) && !isTrustedPisaH5UrlString(event.url)) {
      trustedGuests.delete(guest);
    }
  });

  guest.on("will-redirect", (event) => {
    if (!normalizeHttpUrl(event.url)) {
      event.preventDefault();
      return;
    }
    if (trustedGuests.has(guest) && !isTrustedPisaH5UrlString(event.url)) {
      trustedGuests.delete(guest);
    }
  });

  return true;
}

export function isActiveTrustedGuest(event: IpcMainEvent | IpcMainInvokeEvent): boolean {
  const sender = event.sender;
  if (!sender || sender.isDestroyed()) return false;
  if (!trustedGuests.has(sender)) return false;
  if (sender.mainFrame !== event.senderFrame) return false;
  return isTrustedPisaH5UrlString(sender.getURL());
}

export function verifyHostAccessSignature(nonce: string): string {
  const digest = createHash("sha256")
    .update(`${nonce}:${HOST_CHALLENGE_SALT}`)
    .digest("hex");
  return `${HOST_SIG_PREFIX}${digest.slice(0, 32)}`;
}

function normalizeAccentColor(raw?: string): string {
  const clean = typeof raw === "string" ? raw.trim() : "";
  return /^#[0-9a-fA-F]{6}$/.test(clean) ? clean : currentHostTheme.accentColor;
}

export function getWebHostTheme(): WebHostThemeState {
  return { ...currentHostTheme };
}

export function getWebHostDarkMode(): boolean {
  return currentHostTheme.surfaceScheme === "dark";
}

export function setWebHostTheme(input: boolean | Partial<WebHostThemeState>) {
  if (typeof input === "boolean") {
    const scheme = input ? "dark" : "light";
    currentHostTheme = {
      ...currentHostTheme,
      isDark: input,
      surfaceScheme: scheme,
      colorScheme: scheme,
    };
  } else {
    const surfaceScheme = input.surfaceScheme === "dark" || (input.surfaceScheme !== "light" && input.isDark)
      ? "dark"
      : "light";
    const colorScheme = input.colorScheme === "dark" ? "dark" : "light";
    const backgroundMode = input.backgroundMode === "image" ? "image" : "color";
    const imageTone = input.imageTone === "dark" ? "dark" : "light";
    currentHostTheme = {
      isDark: surfaceScheme === "dark",
      surfaceScheme,
      colorScheme,
      backgroundMode,
      imageTone,
      accentColor: normalizeAccentColor(input.accentColor),
    };
  }
  for (const guest of trustedGuests) {
    if (guest.isDestroyed()) {
      trustedGuests.delete(guest);
      continue;
    }
    if (isTrustedPisaH5UrlString(guest.getURL())) {
      syncThemeToGuest(guest, currentHostTheme);
    }
  }
}

export function setWebHostDarkMode(isDark: boolean) {
  setWebHostTheme(Boolean(isDark));
}

function syncThemeToGuest(guest: WebContents, theme: WebHostThemeState) {
  const flag = theme.surfaceScheme === "dark" ? "true" : "false";
  const themeJson = JSON.stringify(theme);
  const js = [
    `try {`,
    `  if (typeof window.pmApplyAppTheme === "function") { window.pmApplyAppTheme(${flag}); }`,
    `  if (typeof window.pmApplyDesktopTheme === "function") { window.pmApplyDesktopTheme(${themeJson}); }`,
    `  window.dispatchEvent(new CustomEvent("pmThemeChanged", { detail: ${themeJson} }));`,
    `} catch {}`,
  ].join("\n");
  void guest.executeJavaScript(js).catch(() => undefined);
}

function broadcastAuthChangedToTrustedGuests() {
  const sessionInfo = getAccountSession();
  const loggedIn = Boolean(sessionInfo.loggedIn && sessionInfo.user?.id);
  const userId = loggedIn ? sessionInfo.user.id : "";
  const detailJson = JSON.stringify({ isLoggedIn: loggedIn, userId });
  const js = `try { window.dispatchEvent(new CustomEvent("pmAuthChanged", { detail: ${detailJson} })); } catch {}`;
  for (const guest of trustedGuests) {
    if (guest.isDestroyed()) {
      trustedGuests.delete(guest);
      continue;
    }
    if (isTrustedPisaH5UrlString(guest.getURL())) {
      void guest.executeJavaScript(js).catch(() => undefined);
    }
  }
}

function maskEmail(raw?: string): string {
  const clean = (raw ?? "").trim();
  if (!clean) return "";
  const atIdx = clean.indexOf("@");
  if (atIdx <= 0 || atIdx >= clean.length - 1) return clean;
  const local = clean.slice(0, atIdx);
  const domain = clean.slice(atIdx);
  const prefix = local.length <= 2 ? local.slice(0, 1) : local.slice(0, 2);
  return `${prefix}***${domain}`;
}

function maskPhone(raw?: string): string {
  const clean = (raw ?? "").trim();
  if (!clean) return "";
  if (clean.length >= 7) {
    return `${clean.slice(0, 3)}****${clean.slice(clean.length - 4)}`;
  }
  if (clean.length >= 3) {
    return `${clean[0]}***${clean[clean.length - 1]}`;
  }
  return "***";
}

export function getMaskedHostUserProfile() {
  const sessionInfo = getAccountSession();
  const loggedIn = Boolean(sessionInfo.loggedIn && sessionInfo.user?.id);
  const user = sessionInfo.user;
  const phone = (user as { phone?: string }).phone;
  const vipExpiresAt =
    loggedIn && typeof user.vipExpiresAt === "number" && Number.isFinite(user.vipExpiresAt)
      ? user.vipExpiresAt
      : null;
  const vipActive = Boolean(loggedIn && user.vip === true && vipExpiresAt !== null && vipExpiresAt > Date.now());

  return {
    isLoggedIn: loggedIn,
    userId: loggedIn ? user.id : "",
    username: loggedIn ? user.username : "",
    maskedEmail: loggedIn ? maskEmail(user.email) : "",
    maskedPhone: loggedIn ? maskPhone(phone) : "",
    avatarUrl: loggedIn ? (user.avatarUrl || user.avatar || "") : "",
    vip: vipActive,
    vipExpiresAt,
  };
}

function sanitizeAllowedSystemPath(rawPath: string): string | null {
  const clean = rawPath.trim();
  if (!clean.startsWith("/") || clean.startsWith("//")) return null;
  if (clean.includes("..") || clean.includes("\r") || clean.includes("\n")) return null;
  const lower = clean.toLowerCase();
  if (lower.includes("http:") || lower.includes("https:")) return null;
  const pathOnly = clean.split("?")[0]?.split("#")[0] ?? "";
  const matched = ALLOWED_SYSTEM_API_PREFIXES.some(
    (prefix) => pathOnly === prefix || pathOnly.startsWith(`${prefix}/`),
  );
  return matched ? clean : null;
}

async function runWithCredentialRefreshLock(task: () => Promise<void>): Promise<void> {
  while (credentialRefreshLock) {
    await credentialRefreshLock.catch(() => undefined);
  }
  const run = task();
  credentialRefreshLock = run;
  try {
    await run;
  } finally {
    if (credentialRefreshLock === run) {
      credentialRefreshLock = null;
    }
  }
}

async function ensureHostCredentials(expectedUserId: string): Promise<{ deviceToken: string; token: string | null }> {
  const deviceId = getDesktopDeviceClientId();
  let deviceToken = getDesktopDeviceMessageToken()?.trim() ?? "";
  let sessionInfo = getAccountSession();

  if ((sessionInfo.loggedIn ? sessionInfo.user.id : "") !== expectedUserId) {
    throw new Error("账号状态已变更，请重试");
  }

  const needsAccountRefresh =
    Boolean(expectedUserId) &&
    sessionInfo.loggedIn &&
    sessionInfo.expiresAt <= Date.now() + 60_000;

  if (!deviceToken || needsAccountRefresh) {
    await runWithCredentialRefreshLock(async () => {
      if (!getDesktopDeviceMessageToken()?.trim()) {
        await refreshDesktopDeviceMessageToken();
      }
      const current = getAccountSession();
      if ((current.loggedIn ? current.user.id : "") !== expectedUserId) {
        throw new Error("账号状态已变更，请重试");
      }
      if (expectedUserId && current.loggedIn && current.expiresAt <= Date.now() + 60_000) {
        await refreshAccountSession({ forceNetwork: true });
      }
    });
    deviceToken = getDesktopDeviceMessageToken()?.trim() ?? "";
    sessionInfo = getAccountSession();
  }

  if (deviceId !== getDesktopDeviceClientId()) {
    throw new Error("设备身份已变化，请重试");
  }
  if ((sessionInfo.loggedIn ? sessionInfo.user.id : "") !== expectedUserId) {
    throw new Error("账号状态已变更，请重试");
  }
  if (expectedUserId && (!sessionInfo.loggedIn || !sessionInfo.token)) {
    throw new Error("登录已失效，请重新登录");
  }
  if (!deviceToken) {
    throw new Error("设备身份不可用，请联网后重试");
  }

  return {
    deviceToken,
    token: expectedUserId && sessionInfo.loggedIn ? sessionInfo.token : null,
  };
}

async function refreshHostCredentialsOn401(expectedUserId: string): Promise<void> {
  await runWithCredentialRefreshLock(async () => {
    const rev = identityRevision();
    await refreshDesktopDeviceMessageToken();
    if (rev !== identityRevision()) {
      throw new Error("账号状态已变更，请重试");
    }
    const current = getAccountSession();
    if ((current.loggedIn ? current.user.id : "") !== expectedUserId) {
      throw new Error("账号状态已变更，请重试");
    }
    if (expectedUserId) {
      if (!current.loggedIn) {
        throw new Error("登录已失效，请重新登录");
      }
      const refreshed = await refreshAccountSession({ forceNetwork: true });
      if (!refreshed.loggedIn || refreshed.user.id !== expectedUserId) {
        throw new Error("登录已失效，请重新登录");
      }
    }
  });
}

export async function executeHostSystemApi(input: {
  method: string;
  path: string;
  bodyJson?: string;
}): Promise<SystemApiProxyResult> {
  const cleanMethod = String(input.method ?? "").trim().toUpperCase();
  if (!ALLOWED_SYSTEM_API_METHODS.has(cleanMethod)) {
    return { ok: false, httpStatus: 400, body: null, error: "不支持的请求方法" };
  }

  const cleanPath = sanitizeAllowedSystemPath(String(input.path ?? ""));
  if (!cleanPath) {
    return { ok: false, httpStatus: 400, body: null, error: "接口路径不在允许范围内" };
  }

  let parsedBody: unknown;
  if (cleanMethod === "POST") {
    const trimmed = typeof input.bodyJson === "string" ? input.bodyJson.trim() : "";
    if (trimmed) {
      try {
        parsedBody = JSON.parse(trimmed);
      } catch {
        return { ok: false, httpStatus: 400, body: null, error: "请求体格式无效" };
      }
    } else {
      parsedBody = {};
    }
  }

  const initialSession = getAccountSession();
  const expectedUserId = initialSession.loggedIn ? initialSession.user.id : "";

  const runRequestOnce = async (): Promise<SystemApiProxyResult> => {
    const creds = await ensureHostCredentials(expectedUserId);
    const response = await requestSystem<unknown>(cleanPath, {
      method: cleanMethod as "GET" | "POST",
      token: creds.token,
      headers: {
        "x-pm-device-token": creds.deviceToken,
      },
      ...(cleanMethod === "POST" ? { body: parsedBody } : {}),
      recordFailure: false,
    });
    const ok = Boolean(response.success && response.code === 0);
    const httpStatus = ok ? 200 : response.code === 401 ? 401 : 400;
    return {
      ok,
      httpStatus,
      body: response,
      error: ok ? null : response.msg || "请求失败",
    };
  };

  try {
    let result = await runRequestOnce();
    if (result.httpStatus === 401) {
      await refreshHostCredentialsOn401(expectedUserId);
      result = await runRequestOnce();
    }
    return result;
  } catch (error) {
    return {
      ok: false,
      httpStatus: 0,
      body: null,
      error: error instanceof Error && error.message ? error.message : "网络请求失败",
    };
  }
}

export async function fetchHostDownloadQuota(): Promise<{ ok: true; data: unknown } | { ok: false; error: string }> {
  const result = await executeHostSystemApi({
    method: "GET",
    path: "/api/song-downloads/quota",
  });
  const body = result.body as { success?: boolean; code?: number; data?: unknown; msg?: string } | null;
  if (result.ok && body?.success && body.code === 0 && body.data) {
    return { ok: true, data: body.data };
  }
  return {
    ok: false,
    error: result.error || body?.msg || "查询下载配额失败",
  };
}
