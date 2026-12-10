import { requestActionHost, hasActionHost } from "./actionHostBridge";
import { buildAction } from "../shared/pmAction/protocol";
import { useEffect, useState } from "react";
import { getAdminPreviewState, PREVIEW_CONTEXT_EVENT } from "./previewBridge";
import type { DownloadQuotaSnapshot, QuotaDimension } from "./quotaFormat";
import { createDiscoverHostBridge, type DiscoverHostChannel } from "./discoverHostBridge";

export type DesktopHostTheme = {
  isDark: boolean;
  surfaceScheme: "light" | "dark";
  colorScheme: "light" | "dark";
  backgroundMode: "color" | "image";
  imageTone: "light" | "dark";
  accentColor: string;
};

export type HostUserProfile = {
  isLoggedIn: boolean;
  userId: string;
  username: string;
  maskedEmail: string;
  maskedPhone: string;
  avatarUrl: string;
  vip?: boolean;
  vipExpiresAt?: number | null;
};

export type HostBridge = {
  isDarkMode?: () => boolean;
  getHostTheme?: () => DesktopHostTheme | string | null;
  hasHeaderBar?: () => boolean;
  setTitle?: (title: string) => void;
  close?: () => void;
  navigateBack?: () => void;
  getSafeAreaInsets?: () => string;
  verifyHostAccess?: (nonce: string) => string | Promise<string>;
  getUserProfile?: () => string | HostUserProfile | Promise<string | HostUserProfile>;
  fetchDownloadQuota?: (callbackId?: string) => void | string | unknown | Promise<unknown>;
  requestSystemApi?: (
    callbackId: string,
    method: string,
    path: string,
    bodyJson?: string,
  ) => void | string | unknown | Promise<unknown>;
};

declare global {
  interface Window {
    AndroidWebHost?: HostBridge;
    PisaDiscoverHost?: DiscoverHostChannel;
    PisaHostData?: DiscoverHostChannel;
    PisaDesktopHost?: HostBridge;
    NativeBridge?: HostBridge;
    AndroidBridge?: HostBridge;
    pmApplyAppTheme?: (isDark: boolean) => void;
    pmApplyDesktopTheme?: (theme: DesktopHostTheme) => void;
    __pisaDesktopHandleBack?: () => boolean;
    __pmBridgeCallback?: (callbackId: string, payload: string) => void;
  }
}

const HOST_CHALLENGE_SALT = "pisa-h5-host-guard-v1";
const HOST_SIG_PREFIX = "pmh5:";
let discoverHostBridge: HostBridge | undefined;
let secureDataBridge: HostBridge | undefined;

export function getHostBridge(): HostBridge | null {
  if (typeof window === "undefined") return null;
  if (!discoverHostBridge && window.PisaDiscoverHost) {
    discoverHostBridge = createDiscoverHostBridge(window.PisaDiscoverHost);
  }
  return (
    window.AndroidWebHost ||
    window.PisaDesktopHost ||
    discoverHostBridge ||
    window.NativeBridge ||
    window.AndroidBridge ||
    null
  );
}

/** Android 的 UI Bridge 与敏感数据消息通道分离。 */
function getDataHostBridge(): HostBridge | null {
  if (typeof window === "undefined") return null;
  if (window.PisaHostData) {
    secureDataBridge ??= createDiscoverHostBridge(window.PisaHostData);
    return secureDataBridge;
  }
  if (window.PisaDiscoverHost) {
    discoverHostBridge ??= createDiscoverHostBridge(window.PisaDiscoverHost);
    return discoverHostBridge;
  }
  return getHostBridge();
}

export function readUrlQueryParam(name: string): string | null {
  if (typeof window === "undefined") return null;
  try {
    const direct = new URLSearchParams(window.location.search).get(name);
    if (direct !== null) return direct;
    const hash = window.location.hash;
    const qIndex = hash.indexOf("?");
    if (qIndex >= 0) {
      return new URLSearchParams(hash.slice(qIndex + 1)).get(name);
    }
  } catch {
    // 忽略格式异常 URL
  }
  return null;
}

/** 是否为 Electron 桌面端内嵌宿主（存在 PisaDesktopHost）。 */
export function isElectronDesktopHost(): boolean {
  return typeof window !== "undefined" && Boolean(window.PisaDesktopHost);
}

/** 是否为 PC 桌面端（优先后台预览切换 -> URL 参数 platform=pc -> PisaDesktopHost）。 */
export function isPcPlatform(): boolean {
  if (typeof window === "undefined") return false;
  const preview = getAdminPreviewState();
  if (preview.authorized && preview.platform) {
    return preview.platform === "pc";
  }
  const platform = readUrlQueryParam("platform")?.trim().toLowerCase();
  if (platform === "pc" || platform === "desktop") return true;
  if (platform === "mobile") return false;
  return Boolean(window.PisaDesktopHost);
}

/** 响应式判断当前是否处于 PC 桌面端视图（响应 Admin 预览实时切换）。 */
export function useIsPcPlatform(): boolean {
  const [isPc, setIsPc] = useState<boolean>(() => isPcPlatform());

  useEffect(() => {
    const sync = () => setIsPc(isPcPlatform());
    sync();
    window.addEventListener(PREVIEW_CONTEXT_EVENT, sync);
    window.addEventListener("hashchange", sync);
    window.addEventListener("popstate", sync);
    return () => {
      window.removeEventListener(PREVIEW_CONTEXT_EVENT, sync);
      window.removeEventListener("hashchange", sync);
      window.removeEventListener("popstate", sync);
    };
  }, []);

  return isPc;
}

/** 向宿主同步当前页面标题（对齐 AndroidWebHost.setTitle 与 PisaDesktopHost.setTitle）。 */
export function requestHostSetTitle(title: string) {
  const clean = title.trim();
  if (!clean) return;
  if (typeof document !== "undefined") {
    document.title = clean;
  }
  try {
    const bridge = getHostBridge();
    if (bridge && typeof bridge.setTitle === "function") {
      bridge.setTitle(clean);
    }
  } catch {
    // 忽略宿主桥接异常
  }
}

/** 宿主是否已经渲染了原生顶栏。默认 false（即无原生顶栏，需展示 H5 自绘返回键）。 */
export function hasNativeHeaderBar(): boolean {
  try {
    const bridge = getHostBridge();
    if (bridge && typeof bridge.hasHeaderBar === "function") {
      return Boolean(bridge.hasHeaderBar());
    }
    const flag = readUrlQueryParam("nativeHeader");
    if (flag === "1" || flag === "true") return true;
    if (flag === "0" || flag === "false") return false;
  } catch {
    // 忽略异常
  }
  return false;
}

export function requestHostBackOrClose(canGoBackInRouter: boolean, onRouterBack: () => void) {
  if (canGoBackInRouter) {
    onRouterBack();
    return;
  }
  const bridge = getHostBridge();
  if (bridge && typeof bridge.navigateBack === "function") {
    bridge.navigateBack();
    return;
  }
  if (bridge && typeof bridge.close === "function") {
    bridge.close();
    return;
  }
  if (window.history.length > 1) {
    window.history.back();
  }
}

export function requestHostClose() {
  const bridge = getHostBridge();
  if (typeof bridge?.close === "function") {
    bridge.close();
    return;
  }
  window.close();
}

/** 若客户端已通过 getSafeAreaInsets 提供数值但尚未写入 CSS 变量，则兜底同步一次。 */
export function syncInitialSafeAreaFromBridge() {
  if (typeof document === "undefined") return;
  try {
    const bridge = getHostBridge();
    if (!bridge || typeof bridge.getSafeAreaInsets !== "function") return;
    const raw = bridge.getSafeAreaInsets();
    if (!raw) return;
    const parsed = JSON.parse(raw) as {
      statusBarHeight?: number;
      navigationBarHeight?: number;
    };
    const root = document.documentElement;
    if (typeof parsed.statusBarHeight === "number" && parsed.statusBarHeight > 0) {
      root.style.setProperty("--status-bar-height", `${parsed.statusBarHeight}px`);
    }
    if (typeof parsed.navigationBarHeight === "number" && parsed.navigationBarHeight > 0) {
      root.style.setProperty("--navigation-bar-height", `${parsed.navigationBarHeight}px`);
    }
  } catch {
    // 忽略非 JSON 或不支持环境
  }
}

/** 纯 JS SHA-256，用于兼容非安全上下文/离线本地校验客户端应答签名。 */
function sha256Hex(ascii: string): string {
  const rightRotate = (value: number, amount: number) => (value >>> amount) | (value << (32 - amount));
  const mathPow = Math.pow;
  const maxWord = mathPow(2, 32);
  let result = "";
  const words: number[] = [];
  const asciiBitLength = ascii.length * 8;
  const hash: number[] = [];
  const k: number[] = [];
  let primeCounter = 0;

  const isComposite: Record<number, boolean> = {};
  for (let candidate = 2; primeCounter < 64; candidate++) {
    if (!isComposite[candidate]) {
      for (let i = 0; i < 313; i += candidate) {
        isComposite[i] = true;
      }
      hash[primeCounter] = (mathPow(candidate, 0.5) * maxWord) | 0;
      k[primeCounter++] = (mathPow(candidate, 1 / 3) * maxWord) | 0;
    }
  }

  let padded = ascii + "\x80";
  while ((padded.length % 64) - 56) padded += "\x00";
  for (let i = 0; i < padded.length; i++) {
    const j = padded.charCodeAt(i);
    if (j >> 8) return "";
    words[i >> 2] = (words[i >> 2] || 0) | (j << (((3 - i) % 4) * 8));
  }
  words[words.length] = (asciiBitLength / maxWord) | 0;
  words[words.length] = asciiBitLength;

  for (let j = 0; j < words.length; ) {
    const w = words.slice(j, (j += 16));
    const oldHash = hash.slice(0);
    for (let i = 0; i < 64; i++) {
      const w15 = w[i - 15] || 0;
      const w2 = w[i - 2] || 0;
      const a = hash[0]!;
      const e = hash[4]!;
      const temp1 =
        hash[7]! +
        (rightRotate(e, 6) ^ rightRotate(e, 11) ^ rightRotate(e, 25)) +
        ((e & hash[5]!) ^ (~e & hash[6]!)) +
        k[i]! +
        (w[i] =
          i < 16
            ? w[i] || 0
            : (w[i - 16]! +
                (rightRotate(w15, 7) ^ rightRotate(w15, 18) ^ (w15 >>> 3)) +
                w[i - 7]! +
                (rightRotate(w2, 17) ^ rightRotate(w2, 19) ^ (w2 >>> 10))) |
              0);
      const temp2 =
        (rightRotate(a, 2) ^ rightRotate(a, 13) ^ rightRotate(a, 22)) +
        ((a & hash[1]!) ^ (a & hash[2]!) ^ (hash[1]! & hash[2]!));
      hash[7] = hash[6]!;
      hash[6] = hash[5]!;
      hash[5] = hash[4]!;
      hash[4] = (hash[3]! + temp1) | 0;
      hash[3] = hash[2]!;
      hash[2] = hash[1]!;
      hash[1] = hash[0]!;
      hash[0] = (temp1 + temp2) | 0;
    }
    for (let i = 0; i < 8; i++) {
      hash[i] = (hash[i]! + oldHash[i]!) | 0;
    }
  }

  for (let i = 0; i < 8; i++) {
    for (let j = 3; j + 1; j--) {
      const b = (hash[i]! >> (j * 8)) & 255;
      result += (b < 16 ? "0" : "") + b.toString(16);
    }
  }
  return result;
}

export function computeExpectedHostSignature(nonce: string): string {
  const digest = sha256Hex(`${nonce}:${HOST_CHALLENGE_SALT}`);
  return `${HOST_SIG_PREFIX}${digest.slice(0, 32)}`;
}

function generateNonce(): string {
  if (typeof window !== "undefined" && window.crypto && typeof window.crypto.getRandomValues === "function") {
    const bytes = new Uint8Array(12);
    window.crypto.getRandomValues(bytes);
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
    return `${Date.now()}_${hex}`;
  }
  return `${Date.now()}_${Math.random().toString(36).slice(2, 14)}`;
}

export type HostVerificationResult = {
  allowed: boolean;
  reason: "dev" | "verified" | "missing_bridge" | "missing_verifier" | "signature_mismatch";
};

/**
 * 防止普通浏览器直接打开 H5 页面：
 * - DEV 环境直接放行以便调试；
 * - 生产环境下校验 AndroidWebHost / PisaDesktopHost 是否存在且能正确响应动态挑战签名。
 */
export async function verifyEmbeddedHostAccess(): Promise<HostVerificationResult> {
  if (import.meta.env.DEV) {
    return { allowed: true, reason: "dev" };
  }
  const bridge = getHostBridge();
  if (!bridge) {
    return { allowed: false, reason: "missing_bridge" };
  }
  if (typeof bridge.verifyHostAccess !== "function") {
    return { allowed: false, reason: "missing_verifier" };
  }
  try {
    const nonce = generateNonce();
    const expected = computeExpectedHostSignature(nonce);
    const actual = String(await bridge.verifyHostAccess(nonce) ?? "").trim();
    if (actual === expected) {
      return { allowed: true, reason: "verified" };
    }
  } catch {
    // 异常视为验证失败
  }
  return { allowed: false, reason: "signature_mismatch" };
}

type PendingBridgeCallback = {
  resolve: (raw: string) => void;
  reject: (err: Error) => void;
  timerId: number;
};

const pendingBridgeCallbacks = new Map<string, PendingBridgeCallback>();
let callbackSeq = 0;

if (typeof window !== "undefined") {
  window.__pmBridgeCallback = (callbackId: string, payload: string) => {
    const entry = pendingBridgeCallbacks.get(callbackId);
    if (!entry) return;
    pendingBridgeCallbacks.delete(callbackId);
    window.clearTimeout(entry.timerId);
    entry.resolve(payload);
  };
}

function parseJsonOrValue(raw: unknown): unknown {
  if (typeof raw !== "string") return raw;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  try {
    return JSON.parse(trimmed);
  } catch {
    return null;
  }
}

function normalizeUserProfile(raw: unknown): HostUserProfile | null {
  const parsed = parseJsonOrValue(raw);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
  const record = parsed as Record<string, unknown>;
  // 宿主未放行或未就绪时可能返回空对象 "{}"，不得误当成有效游客态永久缓存。
  if (!("isLoggedIn" in record)) return null;
  const isLoggedIn = Boolean(record.isLoggedIn);
  return {
    isLoggedIn,
    userId: typeof record.userId === "string" ? record.userId : "",
    username: typeof record.username === "string" ? record.username : "",
    maskedEmail: typeof record.maskedEmail === "string" ? record.maskedEmail : "",
    maskedPhone: typeof record.maskedPhone === "string" ? record.maskedPhone : "",
    avatarUrl: typeof record.avatarUrl === "string" ? record.avatarUrl : "",
    vip: typeof record.vip === "boolean" ? record.vip : undefined,
    vipExpiresAt: typeof record.vipExpiresAt === "number" ? record.vipExpiresAt : null,
  };
}

function normalizeQuotaDimension(raw: unknown): QuotaDimension {
  const record = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const limit = typeof record.limit === "number" && Number.isFinite(record.limit) ? record.limit : null;
  const used = typeof record.used === "number" && Number.isFinite(record.used) ? record.used : 0;
  const remaining =
    typeof record.remaining === "number" && Number.isFinite(record.remaining)
      ? record.remaining
      : limit !== null
        ? Math.max(0, limit - used)
        : null;
  return { limit, used, remaining };
}

function normalizeQuotaSnapshot(raw: unknown): DownloadQuotaSnapshot {
  const parsed = parseJsonOrValue(raw);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("配额响应格式无效");
  }
  const obj = parsed as Record<string, unknown>;
  if ("ok" in obj) {
    if (obj.ok !== true) {
      throw new Error(typeof obj.error === "string" && obj.error ? obj.error : "查询下载配额失败");
    }
    return normalizeQuotaSnapshot(obj.data);
  }
  return {
    subjectType: obj.subjectType === "user" ? "user" : "device",
    subjectKey: typeof obj.subjectKey === "string" ? obj.subjectKey : "",
    isGuest: Boolean(obj.isGuest),
    overrideEnabled: Boolean(obj.overrideEnabled),
    extraRemaining: typeof obj.extraRemaining === "number" && Number.isFinite(obj.extraRemaining) ? obj.extraRemaining : 0,
    ...(obj.dailyHardLimit ? {dailyHardLimit:normalizeQuotaDimension(obj.dailyHardLimit)} : {}),
    ...(obj.deviceQuota && typeof obj.deviceQuota==="object" && !Array.isArray(obj.deviceQuota) ? {deviceQuota:Object.fromEntries(["daily","weekly","monthly","total","dailyHardLimit"].map(k=>[k,normalizeQuotaDimension((obj.deviceQuota as Record<string,unknown>)[k])])) as NonNullable<DownloadQuotaSnapshot["deviceQuota"]>} : {}),
    daily: normalizeQuotaDimension(obj.daily),
    weekly: normalizeQuotaDimension(obj.weekly),
    monthly: normalizeQuotaDimension(obj.monthly),
    total: normalizeQuotaDimension(obj.total),
  };
}

let profileGeneration = 0;
let profileCacheInitialized = false;
let cachedUserProfile: { generation: number; value: HostUserProfile | null } | null = null;
let inflightUserProfile: { generation: number; promise: Promise<HostUserProfile | null> } | null = null;

function ensureProfileCacheListener() {
  if (profileCacheInitialized || typeof window === "undefined") return;
  profileCacheInitialized = true;
  window.addEventListener("pmAuthChanged", () => {
    profileGeneration++;
    cachedUserProfile = null;
    inflightUserProfile = null;
  });
}

/** 读取宿主提供的脱敏用户摘要（兼容 Android 同步串与 Pisa Music桌面端 Promise）。 */
export async function getHostUserProfile(forceRefresh = false): Promise<HostUserProfile | null> {
  ensureProfileCacheListener();
  const bridge = getDataHostBridge();
  if (!bridge || typeof bridge.getUserProfile !== "function") return null;

  if (forceRefresh) {
    profileGeneration++;
    cachedUserProfile = null;
    inflightUserProfile = null;
  }

  const gen = profileGeneration;
  if (cachedUserProfile && cachedUserProfile.generation === gen) {
    return cachedUserProfile.value;
  }
  if (inflightUserProfile && inflightUserProfile.generation === gen) {
    return inflightUserProfile.promise;
  }

  let task!: Promise<HostUserProfile | null>;
  task = (async () => {
    try {
      const result = await bridge.getUserProfile!();
      const normalized = normalizeUserProfile(result);
      if (normalized && profileGeneration === gen) {
        cachedUserProfile = { generation: gen, value: normalized };
      }
      return normalized;
    } catch {
      return null;
    } finally {
      if (inflightUserProfile?.promise === task) {
        inflightUserProfile = null;
      }
    }
  })();

  inflightUserProfile = { generation: gen, promise: task };
  return task;
}

/** 统一调度宿主异步回调或 Promise 直返，并管理超时清理。 */
async function invokeBridgeCallback(
  prefix: string,
  timeoutMs: number,
  timeoutMessage: string,
  invoker: (callbackId: string) => unknown,
): Promise<unknown> {
  const callbackId = `${prefix}_${Date.now()}_${++callbackSeq}`;
  let timerId = 0;

  const callbackPromise = new Promise<string>((resolve, reject) => {
    timerId = window.setTimeout(() => {
      pendingBridgeCallbacks.delete(callbackId);
      reject(new Error(timeoutMessage));
    }, timeoutMs);
    pendingBridgeCallbacks.set(callbackId, { resolve, reject, timerId });
  });

  try {
    const directReturn = invoker(callbackId);
    if (directReturn !== undefined && directReturn !== null) {
      return await Promise.race([Promise.resolve(directReturn), callbackPromise]);
    }
    return await callbackPromise;
  } finally {
    pendingBridgeCallbacks.delete(callbackId);
    window.clearTimeout(timerId);
  }
}

/** 通过宿主安全代理拉取当前下载配额（兼容 Android 异步回调与 Pisa Music桌面端 Promise）。 */
export async function fetchHostDownloadQuota(timeoutMs = 15_000): Promise<DownloadQuotaSnapshot> {
  return normalizeQuotaSnapshot(await requestHostSystemApi({
    method: "GET", path: "/api/song-downloads/quota", timeoutMs,
  }));
}

export class HostProxyError extends Error {
  readonly code: string;
  readonly httpStatus: number;
  constructor(message: string, code = "REQUEST_FAILED", httpStatus = 0) {
    super(message);
    this.code = code;
    this.httpStatus = httpStatus;
  }
}

/** 通过宿主通用加密代理请求受控系统 API（兼容 Android 异步回调与 Pisa Music桌面端 Promise）。 */
export async function requestHostSystemApi<T = unknown>(options: {
  method: "GET" | "POST";
  path: string;
  body?: unknown;
  timeoutMs?: number;
}): Promise<T> {
  if (getAdminPreviewState().authorized) throw new HostProxyError("后台预览不允许真实业务请求", "PREVIEW_ONLY");
  const bridge = getDataHostBridge();
  if (!bridge || typeof bridge.requestSystemApi !== "function") {
    throw new Error("当前宿主暂不支持系统接口代理");
  }

  const bodyJson = options.body !== undefined ? JSON.stringify(options.body) : undefined;
  const resolved = await invokeBridgeCallback(
    "sysapi",
    options.timeoutMs ?? 15_000,
    "请求超时，请稍后重试",
    (callbackId) => bridge.requestSystemApi!(callbackId, options.method, options.path, bodyJson),
  );

  const parsed = parseJsonOrValue(resolved);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("接口响应格式无效");
  }
  const envelope = parsed as Record<string, unknown>;
  if ("ok" in envelope) {
    const body = parseJsonOrValue(envelope.body);
    if (envelope.ok !== true) {
      const message = typeof envelope.error === "string" && envelope.error ? envelope.error : "请求失败";
      throw new HostProxyError(message, typeof envelope.errorCode === "string" ? envelope.errorCode : "REQUEST_FAILED",
        typeof envelope.httpStatus === "number" ? envelope.httpStatus : 0);
    }
    if (body && typeof body === "object" && !Array.isArray(body)) {
      const apiRes = body as Record<string, unknown>;
      if ("success" in apiRes) {
        if (apiRes.success === true) {
          return apiRes.data as T;
        }
        throw new Error(typeof apiRes.msg === "string" && apiRes.msg ? apiRes.msg : "请求失败");
      }
      return body as T;
    }
    return body as T;
  }

  if ("success" in envelope) {
    if (envelope.success === true) {
      return envelope.data as T;
    }
    throw new Error(typeof envelope.msg === "string" && envelope.msg ? envelope.msg : "请求失败");
  }

  return parsed as T;
}

/** 仅以下三个已公开的配置接口允许 Admin 预览或独立 DEV 模式直接读取。 */
export async function requestHostPublicApi<T>(path: string, signal?: AbortSignal): Promise<T> {
  const publicPaths = new Set(["/api/config/get", "/api/config/h5-music-sources", "/api/config/h5-nav"]);
  const pathname = path.split("?")[0];
  if (!publicPaths.has(pathname)) throw new HostProxyError("不是公开配置接口", "PATH_NOT_ALLOWED");
  signal?.throwIfAborted();
  if (getAdminPreviewState().authorized || (import.meta.env.DEV && !getDataHostBridge())) {
    if (pathname === "/api/config/get") {
      const id = new URLSearchParams(path.split("?")[1] ?? "").get("id");
      if (id !== "gain_method" && id !== "redeem_rule") throw new HostProxyError("配置项未授权", "PATH_NOT_ALLOWED");
    }
    const response = await fetch(path, { headers: { Accept: "application/json" }, credentials: "omit", cache: "no-store", signal });
    const body = await response.json() as { success?: boolean; data?: T; msg?: string };
    if (!response.ok || body.success !== true) throw new HostProxyError(body.msg || "读取公开配置失败", "REQUEST_FAILED", response.status);
    return body.data as T;
  }
  const data = await requestHostSystemApi<T>({ method: "GET", path });
  signal?.throwIfAborted();
  return data;
}

/** Opens the native login only through the independently authorized action channel. */
export async function requestHostLogin():Promise<boolean>{
  if(!hasActionHost())return false;
  try{
    const result=await requestActionHost(buildAction("open_login",{}));
    return !!(result&&typeof result==="object"&&(result as {success?:unknown}).success===true);
  }catch{return false;}
}

export async function requestHostAction(protocol:string):Promise<unknown>{
  return requestActionHost(protocol);
}
