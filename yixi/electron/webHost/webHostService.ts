import { authorizeDynamicProxy, cachedProxyOriginAllowed, documentOrigin, ProxyPolicyError, readProxyPolicy, type ProxyAuth } from "./webHostApiPolicy";
import { ActionDocumentSession } from "../../src/action/hostSecurity";
import { isTrustedActionDocument, normalizeTrustedActionOrigins, TRUSTED_ACTION_ORIGINS_ID } from "../../src/action/trustedOrigins";
import { parseAction, parseBinding, selectAction } from "../../src/action/protocol";
import { createHash } from "node:crypto";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { app, BrowserWindow, session, shell, type IpcMainEvent, type IpcMainInvokeEvent, type WebContents } from "electron";
import { getAppDatabase } from "../database";
import { currentAuthAttempt, identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import {
  getAccountSession,
  getDesktopDeviceClientId,
  getDesktopDeviceMessageToken,
  refreshAccountSession,
  refreshDesktopDeviceMessageToken,
  requestSystem,
  requestSystemWithStatus,
  unwrapResponse,
} from "../system/systemClient";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import { EMBEDDED_DISCOVERY_DOCUMENT } from "../system/serviceDiscovery/config";
import type { DiscoveryDocumentV1 } from "../system/serviceDiscovery/types";
import type { WebHostPrepareResult, WebHostThemeState } from "../../src/types/sidebarMenu";
import type { PublicSidebarMenuConfig } from "../../src/types/sidebarMenu";
import type { Announcement } from "../../src/types/announcement";
import type { DiscoverNativeLayout } from "../../src/types/discoverNative";
import { normalizeLegacyBusinessPageUrl } from "./businessPageUrl";

export const WEB_HOST_PARTITION = "pisa-webhost";

const HOST_CHALLENGE_SALT = "pisa-h5-host-guard-v1";
const HOST_SIG_PREFIX = "pmh5:";
const DEFAULT_OFFICIAL_ORIGIN = "https://pisamusic.partialy.cn";


type ApprovedWebHostSource = {
  url: string;
  trustedHost: boolean;
  actionTrusted: boolean;
};

type SystemApiProxyResult = {
  ok: boolean;
  httpStatus: number;
  body: unknown;
  error: string | null;
  errorCode?: string;
};

const approvedSources = new WeakMap<WebContents, ApprovedWebHostSource>();
const pendingTrustedAttach = new WeakMap<WebContents, {legacy:boolean;action:boolean}>();
const actionGuests = new WeakMap<WebContents,{host:WebContents;document:ActionDocumentSession;window?:BrowserWindow}>();
const preparingActions = new WeakMap<WebContents,AbortController>();
const trustedGuests = new Set<WebContents>();
const proxyGuests = new WeakMap<WebContents, { host: WebContents; document: ActionDocumentSession }>();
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
  // Existing business-page navigation only; this is not action-bridge authorization.
  const visitItems = (items?: PublicSidebarMenuConfig["gridSection"]["items"]) => {
    for (const item of items ?? []) {
      try {
        const action = parseAction(selectAction(parseBinding(item.action), "desktop"));
        if (action.operation === "open_url") registerTrustedH5OriginFromUrl(action.params.url);
      } catch { /* Ignore invalid or obsolete cached bindings. */ }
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
  const visit = (binding: unknown) => {
    try {
      const action=parseAction(selectAction(parseBinding(binding),"desktop"));
      if(action.operation==="open_url")registerTrustedH5OriginFromUrl(action.params.url);
    }catch { /* Obsolete or malformed configuration is ignored. */ }
  };
  for(const notice of list){
    if(!notice)continue;
    visit(notice.gotoAction);
    for(const block of notice.content?.blocks??[]){
      if(block.type==="paragraph"){
        for(const inline of block.inlines){
          if(inline.type==="link"&&inline.target.kind==="action")visit(inline.target.binding);
        }
      }else if(block.type==="list"){
        for(const item of block.items){
          for(const inline of item){
            if(inline.type==="link"&&inline.target.kind==="action")visit(inline.target.binding);
          }
        }
      }else if(block.type==="callout"&&block.action){
        visit(block.action.binding);
      }else if(block.type==="action_bar"){
        for(const act of block.actions)visit(act.binding);
      }
    }
  }
}

/** 仅处理由服务端配置接口返回的原生发现页动作，不从 renderer 自报 URL 扩展可信源。 */
export function registerTrustedH5OriginsFromDiscoverLayout(layout: DiscoverNativeLayout) {
  const bindings = [
    ...layout.serviceEntries.map(item => item.action),
    ...layout.banner.items.map(item => item.action),
    ...layout.notices.map(item => item.action),
    layout.faqMoreAction,
  ];
  for (const binding of bindings) {
    try {
      const action = parseAction(selectAction(parseBinding(binding), "desktop"));
      if (action.operation === "open_url" && action.params.mode !== "browser") {
        registerTrustedH5OriginFromUrl(action.params.url);
      }
    } catch { /* 忽略无效或旧版动作。 */ }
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

const TRUSTED_ACTION_ORIGINS_SUCCESS_TTL_MS = 60_000;
const TRUSTED_ACTION_ORIGINS_FAILURE_COOLDOWN_MS = 5_000;
let trustedActionOriginsCache: string[] = [];
let trustedActionOriginsSuccessAt = 0;
let trustedActionOriginsFailureAt = 0;
let trustedActionOriginsInFlight: Promise<string[]> | null = null;

export async function readTrustedActionOrigins(signal?: AbortSignal): Promise<string[]> {
  const now = Date.now();
  if (trustedActionOriginsSuccessAt && now - trustedActionOriginsSuccessAt < TRUSTED_ACTION_ORIGINS_SUCCESS_TTL_MS) {
    return trustedActionOriginsCache;
  }
  if (trustedActionOriginsFailureAt && now - trustedActionOriginsFailureAt < TRUSTED_ACTION_ORIGINS_FAILURE_COOLDOWN_MS) {
    return trustedActionOriginsCache;
  }
  if (trustedActionOriginsInFlight) {
    return trustedActionOriginsInFlight;
  }
  let task!: Promise<string[]>;
  task = (async () => {
    try {
      const result = unwrapResponse(await requestSystem<{ id: string; type: string; content: string }>("/api/config/get?id=" + TRUSTED_ACTION_ORIGINS_ID, {
        token: null, encrypted: false, recordFailure: false, signal: AbortSignal.any([AbortSignal.timeout(2500), ...(signal ? [signal] : [])]),
      }));
      if (result.id !== TRUSTED_ACTION_ORIGINS_ID || result.type !== "string_array") {
        trustedActionOriginsFailureAt = Date.now();
        return trustedActionOriginsCache;
      }
      const normalized = normalizeTrustedActionOrigins(JSON.parse(result.content));
      trustedActionOriginsCache = normalized;
      trustedActionOriginsSuccessAt = Date.now();
      trustedActionOriginsFailureAt = 0;
      return normalized;
    } catch {
      trustedActionOriginsFailureAt = Date.now();
      return trustedActionOriginsCache;
    } finally {
      if (trustedActionOriginsInFlight === task) {
        trustedActionOriginsInFlight = null;
      }
    }
  })();
  trustedActionOriginsInFlight = task;
  return task;
}

export async function prepareWebHostUrl(host: WebContents, rawUrl: string): Promise<WebHostPrepareResult> {
  const parsed = normalizeHttpUrl(rawUrl);
  if (!parsed) {
    throw new Error("仅支持打开 http/https 链接");
  }
  const trustedHost = isTrustedPisaH5Url(parsed);
  if (trustedHost) normalizeLegacyBusinessPageUrl(parsed);
  parsed.searchParams.set("platform", "pc");
  const finalUrl = parsed.toString();
  preparingActions.get(host)?.abort();
  approvedSources.delete(host);
  const preparation=new AbortController();
  preparingActions.set(host,preparation);
  const [dynamicActionOrigins] = await Promise.all([readTrustedActionOrigins(preparation.signal), readProxyPolicy().catch(() => undefined)]);
  const actionTrusted = isTrustedActionDocument(finalUrl, dynamicActionOrigins);
  if(host.isDestroyed()||preparation.signal.aborted)throw new Error("宿主窗口不可用");
  preparingActions.delete(host);
  approvedSources.set(host, { url: finalUrl, trustedHost, actionTrusted });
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
  pendingTrustedAttach.set(host, {legacy:trusted,action:approved.actionTrusted});

  // 只暴露受控 IPC；实际数据访问分别由主进程的独立权限校验决定。
  preferences.preload = resolveWebHostPreloadPath();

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
  const approval = pendingTrustedAttach.get(host);
  pendingTrustedAttach.delete(host);
  if(!approval){guest.close({waitForBeforeUnload:false});return true;}
  const trusted = approval.legacy;
  registerProxyGuest(host, guest);
  if(approval.action) registerActionGuest(host,guest);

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

/** Only called by the native window factory after initial independent origin authorization. */
export function resolveActionOnlyPreloadPath():string {
  // Reuse a single sandbox-compatible preload bundle; main process selects the exposed bridge.
  return resolveWebHostPreloadPath();
}

export function registerStandaloneActionWindow(host:BrowserWindow,window:BrowserWindow){
  if(host.isDestroyed()||window.isDestroyed()||window.getParentWindow()!==host)throw new Error("宿主窗口无效");
  registerActionGuest(host.webContents,window.webContents,window);
}

function registerActionGuest(host:WebContents,guest:WebContents,window?:BrowserWindow){
    const state={host,document:new ActionDocumentSession(),window};
    actionGuests.set(guest,state);
    const invalidate=()=>state.document.startNavigation();
    guest.on("did-start-navigation",(details)=>{if(details.isMainFrame&&!details.isSameDocument)invalidate();});
    guest.on("did-navigate",()=>state.document.commit());
    guest.on("did-fail-load",(_e,_code,_description,_url,main)=>{if(main)invalidate();});
    guest.once("destroyed",()=>{state.document.destroy();actionGuests.delete(guest);});
    guest.on("render-process-gone",()=>invalidate());

}

export function captureActionGuest(event:IpcMainInvokeEvent,host:WebContents) {
  const guest=event.sender;
  const state=actionGuests.get(guest);
  if(!state||state.host!==host||guest.isDestroyed()||host.isDestroyed()||(!state.window&&guest.hostWebContents!==host))return null;
  const sourceWindow=state.window??BrowserWindow.fromWebContents(host);
  if(!sourceWindow||sourceWindow.isDestroyed()||!sourceWindow.isVisible()||(state.window&&(state.window.getParentWindow()?.webContents!==host||state.window.webContents!==guest)))return null;
  const frame=event.senderFrame;
  if(!frame||frame!==guest.mainFrame)return null;
  const document=state.document.capture();
  if(!document)return null;
  const signal=document.signal;
  const url=frame.url;
  const valid=()=>{try{return !signal.aborted&&!guest.isDestroyed()&&!host.isDestroyed()&&document.valid()&&!sourceWindow.isDestroyed()&&sourceWindow.isVisible()&&(!state.window||state.window.getParentWindow()?.webContents===host)&&guest.mainFrame===frame&&frame.url===url&&guest.getURL()===url;}catch{return false;}};
  return valid()?{guest,url,signal,valid,sourceWindow}:null;
}

export async function isAuthorizedActionGuest(context:NonNullable<ReturnType<typeof captureActionGuest>>):Promise<boolean>{
  if(!context.valid())return false;
  const allowed=isTrustedActionDocument(context.url)||isTrustedActionDocument(context.url,await readTrustedActionOrigins(context.signal));
  return allowed&&context.valid();
}

function registerProxyGuest(host: WebContents, guest: WebContents) {
  const document = new ActionDocumentSession();
  proxyGuests.set(guest, { host, document });
  guest.on("did-start-navigation", details => { if (details.isMainFrame && !details.isSameDocument) document.startNavigation(); });
  guest.on("did-navigate", () => document.commit());
  guest.on("did-fail-load", (_event, _code, _description, _url, main) => { if (main) document.startNavigation(); });
  guest.on("render-process-gone", () => document.startNavigation());
  guest.once("destroyed", () => { document.destroy(); proxyGuests.delete(guest); });
}
export function captureProxyGuest(event: IpcMainEvent | IpcMainInvokeEvent) {
  const guest = event.sender;
  const state = proxyGuests.get(guest);
  const frame = event.senderFrame;
  if (!state || !frame || guest.isDestroyed() || state.host.isDestroyed() ||
      guest.hostWebContents !== state.host || frame !== guest.mainFrame) return null;
  const document = state.document.capture();
  if (!document) return null;
  const origin = documentOrigin(frame.url, !app.isPackaged);
  if (!origin) return null;
  const attempt = currentAuthAttempt();
  const account = getAccountSession();
  const userId = account.loggedIn ? account.user.id : "";
  const valid = () => {
    try {
      return document.valid() && !guest.isDestroyed() && !state.host.isDestroyed() &&
        guest.hostWebContents === state.host && guest.mainFrame === frame &&
        documentOrigin(frame.url, !app.isPackaged) === origin && documentOrigin(guest.getURL(), !app.isPackaged) === origin && currentAuthAttempt() === attempt &&
        (getAccountSession().loggedIn ? getAccountSession().user.id : "") === userId;
    } catch { return false; }
  };
  return valid() ? { origin, signal: document.signal, valid } : null;
}
export function isCachedAuthorizedProxyGuest(event: IpcMainEvent | IpcMainInvokeEvent) {
  const ctx = captureProxyGuest(event);
  return !!ctx && cachedProxyOriginAllowed(ctx.origin);
}
type ProxyGuestContext = NonNullable<ReturnType<typeof captureProxyGuest>>;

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
    nickname: loggedIn ? (user.nickname?.trim() || user.username) : "",
    displayName: loggedIn ? (user.nickname?.trim() || user.username) : "",
    maskedEmail: loggedIn ? maskEmail(user.email) : "",
    maskedPhone: loggedIn ? maskPhone(phone) : "",
    avatarUrl: loggedIn ? (user.avatarUrl || user.avatar || "") : "",
    vip: vipActive,
    vipExpiresAt,
  };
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

async function ensureHostCredentials(expectedUserId: string, auth: ProxyAuth): Promise<{ deviceToken: string; token: string | null }> {
  const deviceId = getDesktopDeviceClientId();
  let deviceToken = getDesktopDeviceMessageToken()?.trim() ?? "";
  let sessionInfo = getAccountSession();

  if ((sessionInfo.loggedIn ? sessionInfo.user.id : "") !== expectedUserId) {
    throw new Error("账号状态已变更，请重试");
  }

  const needsAccountRefresh =
    (auth === "optional" || auth === "user") && Boolean(expectedUserId) &&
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
      if ((auth === "optional" || auth === "user") && expectedUserId && current.loggedIn && current.expiresAt <= Date.now() + 60_000) {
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
  if ((auth === "optional" || auth === "user") && expectedUserId && (!sessionInfo.loggedIn || !sessionInfo.token)) {
    throw new Error("登录已失效，请重新登录");
  }
  if (!deviceToken) {
    throw new Error("设备身份不可用，请联网后重试");
  }

  return {
    deviceToken,
    token: (auth === "optional" || auth === "user") && expectedUserId && sessionInfo.loggedIn ? sessionInfo.token : null,
  };
}

async function refreshHostCredentialsOn401(expectedUserId: string, auth: ProxyAuth): Promise<void> {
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
    if ((auth === "optional" || auth === "user") && expectedUserId) {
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

export async function executeHostSystemApi(context: ProxyGuestContext, input: {
  method: string; path: string; bodyJson?: string;
}): Promise<SystemApiProxyResult> {
  const failure = (errorCode: string, error: string, httpStatus = 403): SystemApiProxyResult =>
    ({ ok: false, httpStatus, body: null, error, errorCode });
  const signal = AbortSignal.any([context.signal, AbortSignal.timeout(15000)]);
  const valid = () => context.valid() && !signal.aborted;
  try {
    if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
    const initial = await authorizeDynamicProxy(context.origin, input.method, input.path);
    if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
    let parsedBody: unknown;
    if (initial.method === "POST") {
      const raw = input.bodyJson?.trim() || "{}";
      if (Buffer.byteLength(raw, "utf8") > 64 * 1024) return failure("INVALID_PARAMS", "请求体积超过限制", 400);
      try { parsedBody = JSON.parse(raw); } catch { return failure("INVALID_PARAMS", "请求体格式无效", 400); }
    } else if (input.bodyJson !== undefined) return failure("INVALID_PARAMS", "GET 不支持请求体", 400);
    const account = getAccountSession();
    const expectedUserId = account.loggedIn ? account.user.id : "";
    if (initial.auth === "user" && !expectedUserId) return failure("LOGIN_REQUIRED", "请先登录", 401);

    const runOnce = async (): Promise<SystemApiProxyResult> => {
      const authorized = await authorizeDynamicProxy(context.origin, initial.method, initial.path);
      if (!valid() || authorized.auth !== initial.auth) return failure("CONTEXT_CHANGED", "页面或请求权限已变更");
      const creds = initial.auth === "none" ? { token: null, deviceToken: "" } : await ensureHostCredentials(expectedUserId, initial.auth);
      if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
      const latest = await authorizeDynamicProxy(context.origin, initial.method, initial.path);
      if (!valid() || latest.auth !== initial.auth) return failure("CONTEXT_CHANGED", "页面或请求权限已变更");
      const { body, httpStatus } = await requestSystemWithStatus<unknown>(initial.path, {
        method: initial.method, token: creds.token,
        ...(creds.deviceToken ? { headers: { "x-pm-device-token": creds.deviceToken } } : {}),
        ...(initial.method === "POST" ? { body: parsedBody } : {}),
        signal, maxResponseBytes: 2 * 1024 * 1024, recordFailure: false,
      });
      if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
      const current = await authorizeDynamicProxy(context.origin, initial.method, initial.path);
      if (!valid() || current.auth !== initial.auth) return failure("CONTEXT_CHANGED", "页面或请求权限已变更");
      const ok = httpStatus >= 200 && httpStatus < 300 && body.success === true && body.code === 0;
      return { ok, httpStatus, body, error: ok ? null : body.msg || "请求失败" };
    };
    let result = await runOnce();
    // 非幂等业务写入不能自动重试；GET 凭证过期可以刷新后重试一次。
    if (initial.method === "GET" && initial.auth !== "none" && !result.errorCode &&
        (result.httpStatus === 401 || (result.body as { code?: number } | null)?.code === 401) && valid()) {
      await refreshHostCredentialsOn401(expectedUserId, initial.auth);
      if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
      result = await runOnce();
    }
    return result;
  } catch (error) {
    if (!context.valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更");
    if (signal.aborted) return failure("REQUEST_TIMEOUT", "请求超时，请稍后重试", 408);
    if (error instanceof ProxyPolicyError) return failure(error.code, error.message);
    return failure("NETWORK_ERROR", "网络请求失败", 0);
  }
}

export async function fetchHostDownloadQuota(context: ProxyGuestContext): Promise<{ ok: true; data: unknown } | { ok: false; error: string }> {
  const result = await executeHostSystemApi(context, { method: "GET", path: "/api/song-downloads/quota" });
  const body = result.body as { success?: boolean; code?: number; data?: unknown; msg?: string } | null;
  if (result.ok && body?.success && body.code === 0 && body.data) return { ok: true, data: body.data };
  return { ok: false, error: result.error || body?.msg || "查询下载配额失败" };
}
