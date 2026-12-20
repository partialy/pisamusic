import {
  desktopIdentityFields,
  readPersistedDesktopClientId,
  savePersistedDesktopClientId,
  signDesktopIdentityChallenge,
} from "./deviceInstanceIdentity";
import { getDesktopMachineIdentity } from "./desktopMachineId";
import { pushWithSortParts } from "../sync/librarySortUpload";
import { beginDiagnostic, captureSearchHttp, isSearchDiagnosticRequest } from "../clientLogs/capture";
import { diagnosticErrorDetails, isExplicitSearchFailure } from "../clientLogs/searchDetails";
import { publicRequestCache } from "../requestCache/cacheManager";
import { randomUUID } from "node:crypto";
import type { StorageUploadTicket } from "../../src/types/storageUpload";
import { uploadStorageObject } from "./uploadStorageObject";
import { compressImage, readImageSource, imagePolicies } from "../images/imageCompression";
import fs from "node:fs";
import os from "node:os";
import { app, BrowserWindow, dialog } from "electron";
import {
  beginAuthAttempt,
  currentAuthAttempt,
  identityRevision,
  onAccountIdentityChanged,
  publishAccountIdentity,
  type AccountIdentityChangeKind,
} from "../account/accountIdentity";
import { getAppDatabase } from "../database";
import { logDebugRequest } from "../utils/requestDebug";
import { decrypt, encrypt, randomFullKey } from "./encryption";
import { signGatewayUrl } from "./gatewaySigner";
import { mergeRequestHeaders } from "./requestHeaders";
import { getServiceDiscoverySnapshot, refreshServiceDiscovery } from "./serviceDiscovery";
import { createStartupRefreshCoordinator } from "./startupRefreshCoordinator";
import type {
  Announcement,
  AnnouncementReadResult,
  AboutInfo,
  ApiResponse,
  BootstrapConfig,
  ClientFeedbackItem,
  ClientFeedbackListResult,
  DesktopDeviceReportRequest,
  DesktopDeviceReportResult,
  DesktopReleaseInfo,
  DesktopStartupResult,
  FeedbackFormConfig,
  FeedbackPayload,
  FeedbackRepliesMarkReadPayload,
  GatewaySignConfig,
  RuntimeEndpoints,
  StartupServiceState,
  UnreadFeedbackReplies,
  UserPermissionsRefreshData,
} from "./types";
import type { DirectMessageUnreadPage } from "../../src/types/directMessage";
import { createEmptySidebarMenuConfig, type PublicSidebarMenuConfig } from "../../src/types/sidebarMenu";
import { sanitizeBootstrapForRenderer } from "../../src/musicQuality/musicSourceRuntime";
import {
  registerTrustedH5OriginsFromAnnouncements,
  registerTrustedH5OriginsFromSidebarMenu,
} from "../webHost/webHostService";
import type { FaultReportRequest, FaultReportSubmitData } from "../faultReport/types";

const DEFAULT_GATEWAY_SIGN: GatewaySignConfig = {
  secret: "partialypartialypartialypartialy",
  as: "yixivip",
};

const BOOTSTRAP_CACHE_KEY = "desktop-bootstrap-cache";
const STARTUP_AGREEMENT_SETTING_KEY = "startup-user-agreement";
const STARTUP_SNAPSHOT_TTL_MS = 5 * 60_000;
const ANNOUNCEMENT_VERSION = 3;
const SIDEBAR_MENU_SCHEMA_VERSION = 3;

type RequestOptions = {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  token?: string | null;
  body?: unknown;
  encrypted?: boolean;
  headers?: Record<string, string>;
  recordFailure?: boolean;
  signal?: AbortSignal;
  maxResponseBytes?: number;
};

type DesktopStartupSnapshot = {
  receivedAt: number;
  bootstrap: BootstrapConfig;
  update: DesktopReleaseInfo | null;
  announcements: Announcement[];
  accountConsumed: boolean;
  unreadMessages: DirectMessageUnreadPage | null;
  unreadConsumed: boolean;
  unreadFeedbackReplies: UnreadFeedbackReplies | null;
  unreadFeedbackRepliesConsumed: boolean;
  notifications: { unreadCount: number; latestAt: number | null } | null;
  notificationsConsumed: boolean;
  sidebarMenu: PublicSidebarMenuConfig | null;
};

let cachedBootstrap: BootstrapConfig | null = null;
let bootstrapPromise: Promise<BootstrapConfig> | null = null;
let deviceMessageToken: string | undefined;
let startupSnapshot: DesktopStartupSnapshot | null = null;
let feedbackReadRevision = 0;
let startupGatePromise: Promise<void> | null = null;
let startupServiceState: StartupServiceState = {
  localMode: false,
  reason: "",
  deviceId: "",
};
let skipNextIdentityPermissionRevision = -1;
let userPermissionsInFlight: Promise<BootstrapConfig | null> | null = null;
let userPermissionsInFlightRevision = -1;
const coordinateStartupRefresh = createStartupRefreshCoordinator();
let announcementsInFlight: Promise<Announcement[]> | null = null;
let cachedAboutInfo: { data: AboutInfo; fetchedAt: number } | null = null;
let aboutInfoInFlight: Promise<AboutInfo> | null = null;
let accountRefreshInFlight: {
  attempt: number;
  userId: string;
  promise: Promise<AccountSession>;
} | null = null;
let runtimeHooksInitialized = false;
let onRuntimeServiceBlocked: ((message: string) => void) | null = null;

export function extendStartupSnapshotWindow() {
  if (startupSnapshot) {
    startupSnapshot.receivedAt = Date.now();
  }
}

function notifyRuntimeConfigChanged() {
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win.isDestroyed()) {
      win.webContents.send("system:runtime-config-changed");
    }
  }
}

export function initSystemRuntimeHooks(options: { onBlocked?: (message: string) => void } = {}) {
  if (options.onBlocked) {
    onRuntimeServiceBlocked = options.onBlocked;
  }
  if (runtimeHooksInitialized) return;
  runtimeHooksInitialized = true;
  onAccountIdentityChanged((event) => {
    if (event.kind === "token-refresh") {
      return;
    }
    const currentRevision = event.revision;
    if (currentRevision === skipNextIdentityPermissionRevision) {
      skipNextIdentityPermissionRevision = -1;
      return;
    }
    if (!startupServiceState.localMode) {
      void refreshUserPermissions();
    }
  });
}

export function getCachedBootstrapSync(): BootstrapConfig | null {
  return readBootstrapCacheFromDb();
}

export function isDownloadPermissionEnabled(): boolean {
  return readBootstrapCacheFromDb()?.userPermissions?.downloadEnabled !== false;
}

export async function refreshUserPermissions(): Promise<BootstrapConfig | null> {
  if (startupServiceState.localMode) {
    const cached = readBootstrapCacheFromDb();
    return cached ? sanitizeBootstrapForRenderer(cached) : null;
  }
  const requestedRevision = identityRevision();
  if (userPermissionsInFlight && userPermissionsInFlightRevision === requestedRevision) {
    return userPermissionsInFlight;
  }
  const session = getAccountSession();
  let task!: Promise<BootstrapConfig | null>;
  task = (async () => {
    try {
      const response = await requestSystem<UserPermissionsRefreshData>("/api/config/user-permissions", {
        method: "GET",
        token: session.loggedIn && session.token ? session.token : null,
        recordFailure: false,
      });
      const data = unwrapResponse(response);
      if (requestedRevision !== identityRevision()) {
        const cached = readBootstrapCacheFromDb();
        return cached ? sanitizeBootstrapForRenderer(cached) : null;
      }
      const current = readBootstrapCacheFromDb();
      if (!current) return null;
      const next: BootstrapConfig = {
        ...current,
        userPermissions: { downloadEnabled: data.downloadEnabled !== false },
        ...(data.musicSources ? { musicSources: {
          ...data.musicSources,
          apiRouteMode: current.musicSources?.apiRouteMode,
          apiRouteRevision: current.musicSources?.apiRouteRevision,
        } } : {}),
        ...(data.playbackQuality ? { playbackQuality: data.playbackQuality } : {}),
      };
      persistBootstrapCache(next);
      if (startupSnapshot) {
        startupSnapshot.bootstrap = next;
      }
      notifyRuntimeConfigChanged();
      return sanitizeBootstrapForRenderer(next);
    } catch (error) {
      if (error instanceof SystemServiceBlockedError) {
        onRuntimeServiceBlocked?.(error.message || "当前服务暂不可用");
      }
      const cached = readBootstrapCacheFromDb();
      return cached ? sanitizeBootstrapForRenderer(cached) : null;
    } finally {
      if (userPermissionsInFlight === task) {
        userPermissionsInFlight = null;
        userPermissionsInFlightRevision = -1;
      }
    }
  })();
  userPermissionsInFlight = task;
  userPermissionsInFlightRevision = requestedRevision;
  return task;
}

export function refreshDesktopStartupFromUi(reconnect = false) {
  return coordinateStartupRefresh({
    localMode: startupServiceState.localMode,
    reconnect,
    discover: () => refreshServiceDiscovery({ skipHealthProbe: false }),
    startup: async (recovering) => {
      await executeDesktopStartup(recovering
        ? { signal: AbortSignal.timeout(10_000), requireAcceptedAgreement: true }
        : {});
      return startupServiceState.accountBanMessage;
    },
    isBlocked: (error) => error instanceof DesktopDeviceLockedError || error instanceof SystemServiceBlockedError,
    onBlocked: (message) => onRuntimeServiceBlocked?.(message || "当前服务暂不可用"),
  });
}

export class SystemServiceBlockedError extends Error {
  readonly code = -233;
}

export class DesktopDeviceLockedError extends Error {
  readonly report: DesktopDeviceReportResult;

  constructor(report: DesktopDeviceReportResult) {
    super(desktopLockedMessage(report));
    this.report = report;
  }
}

function getApiBaseUrl() {
  return `${getServiceDiscoverySnapshot().apiBaseUrl}/`;
}

export function getAppVersion() {
  return app.getVersion();
}

function readBootstrapCacheFromDb(): BootstrapConfig | null {
  if (cachedBootstrap) return cachedBootstrap;
  try {
    const saved = getAppDatabase().getSetting<BootstrapConfig>(BOOTSTRAP_CACHE_KEY)?.value;
    if (saved && typeof saved === "object" && saved.endpoints) {
      cachedBootstrap = saved;
      publicRequestCache.configure(saved.clientRequestCache);
      return cachedBootstrap;
    }
  } catch {
    // 数据库异常时回退内存默认值。
  }
  return null;
}

function persistBootstrapCache(bootstrap: BootstrapConfig) {
  cachedBootstrap = bootstrap;
  publicRequestCache.configure(bootstrap.clientRequestCache);
  try {
    getAppDatabase().setSetting(BOOTSTRAP_CACHE_KEY, bootstrap, 1);
  } catch {
    // 持久化缓存失败不阻断启动主流程。
  }
}

function readLocalAgreementVersion(): number | undefined {
  try {
    const record = getAppDatabase().getSetting<{ accepted?: boolean; version?: number }>(
      STARTUP_AGREEMENT_SETTING_KEY,
    )?.value;
    if (record?.accepted && typeof record.version === "number" && Number.isFinite(record.version)) {
      return Math.trunc(record.version);
    }
  } catch {
    // 读取失败时视为无本地协议记录。
  }
  return undefined;
}

export function setStartupStateGate(promise: Promise<void> | null) {
  startupGatePromise = promise;
}

export async function refreshBootstrap() {
  const { bootstrapPath } = getServiceDiscoverySnapshot();
  const response = await requestSystem<BootstrapConfig>(bootstrapPath);
  const bootstrap = unwrapResponse(response);
  persistBootstrapCache(bootstrap);
  return bootstrap;
}

export async function getBootstrap() {
  return sanitizeBootstrapForRenderer(await ensureBootstrap());
}

/**
 * 桌面端冷启动单次聚合请求：一次完成设备上报、配置下发、协议版本比对、账号静默刷新、公告与未读消息拉取。
 */
export async function executeDesktopStartup(options: { signal?: AbortSignal; requireAcceptedAgreement?: boolean } = {}): Promise<DesktopStartupResult> {
  const revision = identityRevision();
  const attempt = currentAuthAttempt();
  const session = getAccountSession();
  const agreementVersion = readLocalAgreementVersion();
  const feedbackRevision = feedbackReadRevision;

  const deviceReport=await buildDesktopDeviceReport();
  const requestStartup=(device:DesktopDeviceReportRequest)=>requestSystem<DesktopStartupResult>("/api/config/desktop-startup", {
    method: "POST",
    token: session.loggedIn && session.token ? session.token : null,
    body: {
      device,
      announcementVersion: ANNOUNCEMENT_VERSION,
      sidebarMenuSchemaVersion: SIDEBAR_MENU_SCHEMA_VERSION,
      ...(agreementVersion !== undefined ? { agreementVersion } : {}),
      unreadMessageLimit: 20,
      unreadFeedbackReplyLimit: 20,
    },
    signal: options.signal,
    recordFailure: !options.signal?.aborted,
  });

  let result = unwrapResponse(await requestStartup(deviceReport));
  if(result.device.identityChallenge){
    result=unwrapResponse(await requestStartup({...deviceReport,...signDesktopIdentityChallenge(result.device.identityChallenge)}));
    if(!result.device.instanceId)throw Error("设备身份验证未完成");
  }
  if (isDesktopDeviceLocked(result.device)) {
    throw new DesktopDeviceLockedError(result.device);
  }

  if (options.signal?.aborted) throw options.signal.reason;
  if (options.requireAcceptedAgreement && !result.agreement.acceptedUpToDate) {
    throw new Error("用户协议已更新，请在方便时重新启动并确认协议；当前保持本地播放。");
  }

  const nextBootstrap: BootstrapConfig = result.userPermissions && !result.bootstrap.userPermissions
    ? { ...result.bootstrap, userPermissions: result.userPermissions }
    : result.bootstrap;
  persistBootstrapCache(nextBootstrap);
  deviceMessageToken = result.device.messageToken;

  let accountBanMessage: string | undefined;
  if (revision === identityRevision() && attempt === currentAuthAttempt()) {
    if (result.account.status === "refreshed" && result.account.session) {
      skipNextIdentityPermissionRevision = identityRevision() + 1;
      saveAccountSession(result.account.session, { kind: "token-refresh" });
    } else if (result.account.status === "expired" && session.loggedIn) {
      if (result.account.restriction?.reason === "ACCOUNT_BANNED") {
        accountBanMessage = formatAccountBanMessage(result.account.restriction.banExpiresAt);
      }
      skipNextIdentityPermissionRevision = identityRevision() + 1;
      clearAccountSession();
    }
  }

  startupSnapshot = {
    receivedAt: Date.now(),
    bootstrap: nextBootstrap,
    update: result.update ?? null,
    announcements: Array.isArray(result.announcements) ? result.announcements : [],
    accountConsumed: false,
    unreadMessages: result.unreadMessages ?? null,
    unreadConsumed: false,
    unreadFeedbackReplies: attempt === currentAuthAttempt() &&
      session.user.id === getAccountSession().user.id &&
      feedbackRevision === feedbackReadRevision ? result.unreadFeedbackReplies ?? null : null,
    unreadFeedbackRepliesConsumed: false,
    notifications: attempt === currentAuthAttempt() &&
      session.user.id === getAccountSession().user.id
      ? result.notifications ?? null : null,
    notificationsConsumed: false,
    sidebarMenu: result.sidebarMenu ?? null,
  };
    registerTrustedH5OriginsFromAnnouncements(startupSnapshot.announcements);
  registerTrustedH5OriginsFromSidebarMenu(startupSnapshot.sidebarMenu);

  startupServiceState = {
    localMode: false,
    reason: "",
    deviceId: result.device.id,
    accountBanMessage,
  };
  notifyRuntimeConfigChanged();

  return result;
}

export function activateLocalMode(reason: string): StartupServiceState {
  readBootstrapCacheFromDb();
  startupServiceState = {
    localMode: true,
    reason: reason.trim() || "服务不可用",
    deviceId: startupServiceState.deviceId,
  };
  return startupServiceState;
}

export async function waitForStartupServiceState(): Promise<StartupServiceState> {
  if (startupGatePromise) {
    try {
      await startupGatePromise;
    } catch {
      // 启动阶段异常由主流程负责降级或拦截，这里保证状态可读取。
    }
  }
  return startupServiceState;
}

export async function prepareStartupServiceState() {
  try {
    await executeDesktopStartup();
  } catch (error) {
    if (error instanceof DesktopDeviceLockedError || error instanceof SystemServiceBlockedError) {
      throw error;
    }
    activateLocalMode(toErrorMessage(error) || "服务不可用");
  }
  return startupServiceState;
}

export function getStartupServiceState() {
  return startupServiceState;
}

export function getDesktopReleaseFromStartupSnapshot(): DesktopReleaseInfo | null {
  if (!startupSnapshot) return null;
  if (Date.now() - startupSnapshot.receivedAt > STARTUP_SNAPSHOT_TTL_MS) return null;
  return startupSnapshot.update;
}

export function consumeStartupUnreadMessages(): DirectMessageUnreadPage | null {
  if (!startupSnapshot || startupSnapshot.unreadConsumed || !startupSnapshot.unreadMessages) {
    return null;
  }
  if (Date.now() - startupSnapshot.receivedAt > STARTUP_SNAPSHOT_TTL_MS) {
    return null;
  }
  startupSnapshot.unreadConsumed = true;
  return {
    items: [...startupSnapshot.unreadMessages.items],
    hasMore: startupSnapshot.unreadMessages.hasMore,
  };
}

export function getDesktopDeviceMessageToken(): string | undefined {
  return deviceMessageToken;
}

export async function refreshDesktopDeviceMessageToken(): Promise<string> {
  const report = await reportDesktopDevice();
  if (isDesktopDeviceLocked(report)) throw new DesktopDeviceLockedError(report);
  const token = report.messageToken?.trim();
  if (!token) throw new Error("设备身份不可用，请重新连接服务后重试");
  deviceMessageToken = token;
  return token;
}

export async function getGatewaySignConfigCached() {
  try {
    const bootstrap = await ensureBootstrap();
    return bootstrap.gatewaySign ?? DEFAULT_GATEWAY_SIGN;
  } catch {
    return readBootstrapCacheFromDb()?.gatewaySign ?? DEFAULT_GATEWAY_SIGN;
  }
}

export async function getAnnouncements(options: { forceRefresh?: boolean } = {}) {
  if (
    !options.forceRefresh &&
    startupSnapshot &&
    Date.now() - startupSnapshot.receivedAt <= STARTUP_SNAPSHOT_TTL_MS
  ) {
    return [...startupSnapshot.announcements];
  }
  if (!options.forceRefresh && announcementsInFlight) {
    return announcementsInFlight;
  }
  const query = new URLSearchParams({
    announcementVersion: String(ANNOUNCEMENT_VERSION),
    appVersion: getAppVersion(),
    type: "pc",
  });
  let task!: Promise<Announcement[]>;
  task = (async () => {
    const response = await requestSystem<Announcement[]>(`/api/config/announcements?${query}`);
    const list = unwrapResponse(response);
    registerTrustedH5OriginsFromAnnouncements(list);
    if (startupSnapshot) {
      startupSnapshot.announcements = list;
      startupSnapshot.receivedAt = Date.now();
    }
    return list;
  })();
  if (!options.forceRefresh) {
    announcementsInFlight = task;
  }
  try {
    return await task;
  } finally {
    if (announcementsInFlight === task) {
      announcementsInFlight = null;
    }
  }
}

export async function getSidebarMenu(
  options: { forceRefresh?: boolean } = {},
): Promise<PublicSidebarMenuConfig> {
  if (startupServiceState.localMode) {
    return createEmptySidebarMenuConfig();
  }
  if (
    !options.forceRefresh &&
    startupSnapshot?.sidebarMenu &&
    Date.now() - startupSnapshot.receivedAt <= STARTUP_SNAPSHOT_TTL_MS
  ) {
    registerTrustedH5OriginsFromSidebarMenu(startupSnapshot.sidebarMenu);
    return startupSnapshot.sidebarMenu;
  }
  const query = new URLSearchParams({
    schemaVersion: String(SIDEBAR_MENU_SCHEMA_VERSION),
  });
  const response = await requestSystem<PublicSidebarMenuConfig>(`/api/config/sidebar-menu?${query}`);
  const config = unwrapResponse(response);
  registerTrustedH5OriginsFromSidebarMenu(config);
  return config;
}

export async function markAnnouncementRead(id: string): Promise<AnnouncementReadResult> {
  const deviceToken = deviceMessageToken?.trim();
  if (!deviceToken) throw new Error("设备消息 token 不可用");
  const session = getAccountSession();
  const response = await requestSystem<AnnouncementReadResult>(
    `/api/announcements/${encodeURIComponent(id)}/read`,
    {
      method: "POST",
      token: session.loggedIn && session.token ? session.token : null,
      headers: {
        "x-pm-device-token": deviceToken,
      },
      body: { platform: "desktop" },
      recordFailure: false,
    },
  );
  return unwrapResponse(response);
}

export async function getAboutInfo(options: { forceRefresh?: boolean } = {}) {
  if (!options.forceRefresh && cachedAboutInfo && Date.now() - cachedAboutInfo.fetchedAt <= STARTUP_SNAPSHOT_TTL_MS) {
    return cachedAboutInfo.data;
  }
  if (!options.forceRefresh && aboutInfoInFlight) {
    return aboutInfoInFlight;
  }
  let task!: Promise<AboutInfo>;
  task = (async () => {
    const response = await requestSystem<AboutInfo>("/api/config/about");
    const data = unwrapResponse(response);
    cachedAboutInfo = { data, fetchedAt: Date.now() };
    return data;
  })();
  if (!options.forceRefresh) {
    aboutInfoInFlight = task;
  }
  try {
    return await task;
  } finally {
    if (aboutInfoInFlight === task) {
      aboutInfoInFlight = null;
    }
  }
}

/** 返回裸账号 token；requestSystem 会统一补 "Bearer " 前缀，这里不能重复拼接 */
function requireFeedbackToken(): string {
  const session = getAccountSession();
  if (!session.loggedIn || !session.token?.trim()) {
    throw new Error("请先登录后再使用意见反馈");
  }
  return session.token.trim();
}

function normalizeFeedbackItem(item: ClientFeedbackItem): ClientFeedbackItem {
  return {
    ...item,
    firstImageUrl: item.firstImageUrl ? resolveSystemAssetUrl(item.firstImageUrl) : null,
    images: Array.isArray(item.images)
      ? item.images.map((url) => resolveSystemAssetUrl(url)).filter(Boolean)
      : [],
    replyImages: Array.isArray(item.replyImages)
      ? item.replyImages.map((url) => resolveSystemAssetUrl(url)).filter(Boolean)
      : [],
  };
}

/** 记录查询与已读全部要求登录，401 时刷新一次账号 Token 后重试 */
async function requestFeedbackSystem<T>(path: string, options: { method?: "GET" | "POST"; body?: unknown } = {}): Promise<T> {
  const attempt = currentAuthAttempt();
  const userId = getAccountSession().user.id;
  const assertCurrent = () => {
    if (attempt !== currentAuthAttempt() || userId !== getAccountSession().user.id) {
      throw new Error("账号状态已变化，请重试");
    }
  };
  const call = () => {
    assertCurrent();
    return requestSystem<T>(path, {
      method: options.method ?? "GET",
      token: requireFeedbackToken(),
      body: options.body,
    });
  };
  const failedToken = requireFeedbackToken();
  let response = await call();
  assertCurrent();
  if (response.code === 401) {
    if (requireFeedbackToken() === failedToken) {
      await refreshAccountSession({ forceNetwork: true });
    }
    assertCurrent();
    response = await call();
  }
  assertCurrent();
  return unwrapResponse(response);
}

export async function listMyFeedback(options: { offset?: number; limit?: number } = {}): Promise<ClientFeedbackListResult> {
  const offset = Math.max(0, Math.trunc(options.offset ?? 0));
  const limit = Math.min(50, Math.max(1, Math.trunc(options.limit ?? 20)));
  const data = await requestFeedbackSystem<ClientFeedbackListResult>(
    `/api/feedback?offset=${offset}&limit=${limit}`,
  );
  return {
    ...data,
    list: Array.isArray(data.list) ? data.list.map(normalizeFeedbackItem) : [],
  };
}

export async function getMyFeedbackDetail(id: string): Promise<ClientFeedbackItem> {
  const cleanId = id.trim();
  if (!cleanId) throw new Error("无效的反馈 ID");
  const item = await requestFeedbackSystem<ClientFeedbackItem>(
    `/api/feedback/${encodeURIComponent(cleanId)}`,
  );
  return normalizeFeedbackItem(item);
}

export async function getFeedbackFormConfig(): Promise<FeedbackFormConfig> {
  const response = await requestSystem<FeedbackFormConfig>("/api/config/feedback-form");
  return unwrapResponse(response);
}

export async function markFeedbackRepliesRead(payload: FeedbackRepliesMarkReadPayload): Promise<number> {
  const data = await requestFeedbackSystem<{ marked: number }>("/api/feedback/replies/mark-read", {
    method: "POST",
    body: payload,
  });
  if (!Number.isSafeInteger(data?.marked) || data.marked < 0) throw new Error("反馈已读响应异常");
  // 写回后不可再重放写回前的启动摘要。
  feedbackReadRevision++;
  if (startupSnapshot) startupSnapshot.unreadFeedbackReplies = null;
  return data.marked;
}

/** 启动摘要可消费一次；显式查询及缓存失效时通过现有分页接口获取当前账号真实未读数。 */
export async function takeStartupUnreadFeedbackReplies(consume = false, fresh = false): Promise<UnreadFeedbackReplies | null> {
  if (!getAccountSession().loggedIn || startupServiceState.localMode) return null;
  if (!fresh && startupSnapshot?.unreadFeedbackReplies &&
      Date.now() - startupSnapshot.receivedAt <= STARTUP_SNAPSHOT_TTL_MS &&
      (!consume || !startupSnapshot.unreadFeedbackRepliesConsumed)) {
    const data = startupSnapshot.unreadFeedbackReplies;
    if (consume) startupSnapshot.unreadFeedbackRepliesConsumed = true;
    return { total: Number(data.total) || 0, limit: Number(data.limit) || 20,
      items: Array.isArray(data.items) ? [...data.items] : [] };
  }
  const attempt = currentAuthAttempt();
  const userId = getAccountSession().user.id;
  const items: UnreadFeedbackReplies["items"] = [];
  const seen = new Set<string>();
  let offset = 0;
  while (true) {
    const page = await listMyFeedback({ offset, limit: 50 });
    if (attempt !== currentAuthAttempt() || userId !== getAccountSession().user.id) return null;
    for (const item of page.list) {
      if (item.status !== "replied" || item.replyRead || seen.has(item.id)) continue;
      seen.add(item.id);
      items.push({ id: item.id, feedbackType: item.feedbackType,
        replyPreview: item.replyContent ?? "", repliedAt: item.repliedAt ?? "" });
    }
    if (!page.hasMore || !page.list.length) break;
    offset = page.offset + page.list.length;
  }
  return { total: items.length, limit: items.length, items };
}

export function takeStartupNotificationSummary(): { unreadCount: number; latestAt: number | null } | null {
  if (!getAccountSession().loggedIn || startupServiceState.localMode) return null;
  if (
    startupSnapshot?.notifications &&
    !startupSnapshot.notificationsConsumed &&
    Date.now() - startupSnapshot.receivedAt <= STARTUP_SNAPSHOT_TTL_MS
  ) {
    startupSnapshot.notificationsConsumed = true;
    return {
      unreadCount: Number(startupSnapshot.notifications.unreadCount) || 0,
      latestAt: startupSnapshot.notifications.latestAt ?? null,
    };
  }
  return null;
}

export async function submitFeedback(payload: FeedbackPayload) {
  const revision = identityRevision();
  requireFeedbackToken();
  const config = await getFeedbackFormConfig().catch(() => null);
  const imageSessionIds: string[] = [];
  for (const image of await normalizeFeedbackImages(payload.images, config)) {
    if (identityRevision() !== revision) throw new Error("账号操作已过期");
    const response = await requestSystem<StorageUploadTicket>("/api/feedback/uploads", {
      method: "POST", encrypted: false, token: requireFeedbackToken(),
      body: { fileSize: image.data.byteLength, mimeType: image.type }, recordFailure: false,
    });
    const ticket = unwrapResponse(response);
    if (!ticket.sessionId) throw new Error("反馈图片上传会话缺失");
    await uploadStorageObject(ticket, image.data, image.name, image.type);
    imageSessionIds.push(ticket.sessionId);
  }
  if (identityRevision() !== revision) throw new Error("账号操作已过期");
  const response = await requestSystem<{ id: string; createdAt: string }>("/api/feedback/v3", {
    method: "POST", encrypted: false, token: requireFeedbackToken(), recordFailure: false,
    body: {
      feedback_type: payload.feedback_type, description: payload.description, remark: payload.remark,
      device: JSON.stringify(payload.device ?? {}), imageSessionIds,
    },
  });
  return unwrapResponse(response);
}

export async function submitDesktopFaultReport(body: FaultReportRequest) {
  const session = getAccountSession();
  const response = await requestSystem<FaultReportSubmitData>("/api/fault-reports", {
    method: "POST",
    token: session.loggedIn ? session.token : undefined,
    body,
    recordFailure: false,
  });
  return unwrapResponse(response);
}

export type PlaybackSourceTraceUploadRequest = {
  environment: {
    platform: "desktop";
    deviceId?: string | null;
    appVersion: string;
    appVersionCode: number;
    osVersion: string;
    deviceModel: string;
    networkType: string;
  };
  traces: Array<{
    traceId: string;
    occurredAt: number;
    triggerReason: string;
    policyRevision: number;
    policyMode: string;
    enteredFallback: boolean;
    skipReason: string | null;
    tryOrder: string;
    originSource: string;
    originSongId: string;
    originTitle: string;
    originArtist: string;
    originDurationSec: number | null;
    originInfoJson: string;
    kwInfoJson: string | null;
    wyInfoJson: string | null;
    qqInfoJson: string | null;
    kgInfoJson: string | null;
    extraSourcesJson: string | null;
    finalOutcome: string;
    actualSource: string | null;
    actualSongId: string | null;
    actualQualityKey: string | null;
    isSwitched: boolean;
    fromMatchCache: boolean;
    fromPhysicalCache: boolean;
    failedStage: string | null;
    errorSummary: string | null;
    totalDurationMs: number;
    timelineJson: string;
  }>;
};

export type PlaybackSourceTraceUploadResult = {
  receivedCount: number;
  acceptedCount: number;
  duplicateCount: number;
  acceptedTraceIds: string[];
};

export async function submitPlaybackSourceTraces(
  body: PlaybackSourceTraceUploadRequest,
  deviceId?: string | null,
) {
  const session = getAccountSession();
  const resolvedDeviceId = deviceId?.trim() || getDesktopDeviceClientId();
  const response = await requestSystem<PlaybackSourceTraceUploadResult>("/api/playback-source-traces", {
    method: "POST",
    token: session.loggedIn ? session.token : undefined,
    headers: resolvedDeviceId ? { "x-pm-device-id": resolvedDeviceId } : undefined,
    body,
    recordFailure: false,
  });
  return unwrapResponse(response);
}

const FEEDBACK_ALLOWED_MIMES = new Set(["image/jpeg", "image/png", "image/webp"]);
const DEFAULT_FEEDBACK_MAX_IMAGE_BYTES = 5 * 1024 * 1024;
const DEFAULT_FEEDBACK_MAX_IMAGES = 3;

async function normalizeFeedbackImages(
  images: FeedbackPayload["images"],
  config: FeedbackFormConfig | null,
) {
  const maxBytes = config?.maxImageBytes && config.maxImageBytes > 0
    ? config.maxImageBytes
    : DEFAULT_FEEDBACK_MAX_IMAGE_BYTES;
  const maxCount = config?.maxImages && config.maxImages > 0
    ? config.maxImages
    : DEFAULT_FEEDBACK_MAX_IMAGES;
  const selected = images ?? [];
  if (selected.length > maxCount) throw new Error("反馈图片数量超过限制");
  const prepared = [];
  for (const [index, image] of selected.entries()) {
    if (!image?.data || !image.name || !FEEDBACK_ALLOWED_MIMES.has(image.type)
        || image.size !== image.data.byteLength) throw new Error("反馈图片无效");
    const bytes = await compressImage(Buffer.from(image.data), { ...imagePolicies.feedback, maxBytes: Math.min(maxBytes, imagePolicies.feedback.maxBytes) });
    prepared.push({ name: "image_" + (index + 1) + ".webp", type: "image/webp", size: bytes.length, data: new Uint8Array(bytes).buffer });
  }
  return prepared;
}

async function reportDesktopDevice() {
  const body=await buildDesktopDeviceReport();
  const session=getAccountSession();
  const send=(data:DesktopDeviceReportRequest)=>requestSystem<DesktopDeviceReportResult>("/api/device/desktop/report",{method:"POST",body:data,token:session.loggedIn?session.token:null});
  let result=unwrapResponse(await send(body));
  if(result.identityChallenge){
    result=unwrapResponse(await send({...body,...signDesktopIdentityChallenge(result.identityChallenge)}));
    if(!result.instanceId)throw Error("设备身份验证未完成");
  }
  return result;
}

import type {
  AccountUser,
  AccountAuthResult,
  AccountSession,
  AccountPasswordResetPayload,
} from "../../src/types/account";
export type { AccountUser, AccountAuthResult, AccountSession };

export type ShareType = "song" | "playlist";

export type ShareCreateResult = {
  uuid: string;
  shareUrl: string;
  appUrl: string;
  share: PublicShareRecord;
};

export type PublicShareRecord = {
  uuid: string;
  type: ShareType;
  source: string;
  sourceId: string;
  title: string;
  description: string;
  coverUrl: string;
  rawJson: Record<string, unknown>;
  sharer: {
    id: string;
    username: string;
    nickname?: string;
    avatarUrl: string;
  };
  createdAt: number;
  updatedAt: number;
  accessCount: number;
  valid: boolean;
};

const ACCOUNT_SESSION_KEY = "account-session";

type AccountAvatarUploadToken = StorageUploadTicket;

export type AccountAvatarUploadResult = {
  canceled: boolean;
  session: AccountSession;
};

export function getAccountSession(): AccountSession {
  const saved = getAppDatabase().getSetting<AccountAuthResult>(ACCOUNT_SESSION_KEY)?.value;
  if (!saved?.token || !saved.user?.id) return emptyAccountSession();
  return { ...normalizeAccountAuthResult(saved), loggedIn: true };
}

function invalidateStartupSnapshotSessionCaches() {
  if (!startupSnapshot) return;
  startupSnapshot.accountConsumed = true;
  startupSnapshot.unreadConsumed = true;
  startupSnapshot.unreadFeedbackRepliesConsumed = true;
  startupSnapshot.unreadFeedbackReplies = null;
  startupSnapshot.notificationsConsumed = true;
  startupSnapshot.notifications = null;
}

export function saveAccountSession(
  result: AccountAuthResult,
  options: { kind?: AccountIdentityChangeKind } = {},
): AccountSession {
  const previous = getAccountSession();
  const normalized = normalizeAccountAuthResult(result);
  getAppDatabase().setSetting(ACCOUNT_SESSION_KEY, normalized, 1);
  invalidateStartupSnapshotSessionCaches();
  const identityOrVipChanged =
    !previous.loggedIn ||
    previous.user.id !== normalized.user.id ||
    previous.user.vip !== normalized.user.vip ||
    previous.user.vipExpiresAt !== normalized.user.vipExpiresAt ||
    previous.user.vipLevel !== normalized.user.vipLevel;
  const kind: AccountIdentityChangeKind =
    !identityOrVipChanged && options.kind === "token-refresh" ? "token-refresh" : "identity";
  publishAccountIdentity(kind);
  return { ...normalized, loggedIn: true };
}

export function clearAccountSession(): AccountSession {
  beginAuthAttempt();
  getAppDatabase().deleteSetting(ACCOUNT_SESSION_KEY);
  invalidateStartupSnapshotSessionCaches();
  publishAccountIdentity();
  return emptyAccountSession();
}

function unwrapVerificationSend(response: ApiResponse<{expiresAt:number;nextSendAt:number}>) {
  if (!response.success && response.errorKey==="VERIFICATION_RATE_LIMITED" && (response.retryAfterSeconds??0)>0) {
    return {expiresAt:0,nextSendAt:Date.now()+response.retryAfterSeconds!*1000,rateLimited:true,message:response.msg};
  }
  return {...unwrapResponse(response),rateLimited:false,message:""};
}

export async function sendAccountEmailCode(payload: { email: string; purpose: "register" | "login" | "reset_password" }) {
  const response = await requestSystem<{ expiresAt: number; nextSendAt: number }>("/api/auth/email-code", {
    method: "POST",
    body: payload,
  });
  return unwrapVerificationSend(response);
}

export async function sendAccountPhoneResetCode(phone: string) {
  const response = await requestSystem<{ expiresAt: number; nextSendAt: number }>("/api/auth/phone-code", {
    method: "POST",
    body: { phone, purpose: "reset_password" },
  });
  return unwrapVerificationSend(response);
}

export async function registerAccount(payload: { email: string; username: string; password: string; code: string }) {
  const attempt = beginAuthAttempt();
  const response = await requestSystem<AccountAuthResult>("/api/auth/register", {
    method: "POST",
    body: payload,
  });
  if (attempt !== currentAuthAttempt()) throw new Error("账号操作已过期");
  return saveAccountSession(unwrapResponse(response));
}

export async function loginAccountByPassword(payload: { identifier: string; password: string }) {
  const attempt = beginAuthAttempt();
  const response = await requestSystem<AccountAuthResult>("/api/auth/login/password", {
    method: "POST",
    body: payload,
  });
  if (attempt !== currentAuthAttempt()) throw new Error("账号操作已过期");
  return saveAccountSession(unwrapResponse(response));
}

export async function loginAccountByCode(payload: { email: string; code: string }) {
  const attempt = beginAuthAttempt();
  const response = await requestSystem<AccountAuthResult>("/api/auth/login/code", {
    method: "POST",
    body: payload,
  });
  if (attempt !== currentAuthAttempt()) throw new Error("账号操作已过期");
  return saveAccountSession(unwrapResponse(response));
}

export async function refreshAccountSession(options: { forceNetwork?: boolean } = {}) {
  const attempt = currentAuthAttempt();
  const session = getAccountSession();

  if (!options.forceNetwork) {
    if (
      startupSnapshot &&
      !startupSnapshot.accountConsumed &&
      Date.now() - startupSnapshot.receivedAt <= STARTUP_SNAPSHOT_TTL_MS
    ) {
      startupSnapshot.accountConsumed = true;
      return session;
    }
    if (startupServiceState.localMode) {
      return session;
    }
  }

  if (!session.loggedIn) return session;
  if (
    accountRefreshInFlight &&
    accountRefreshInFlight.attempt === attempt &&
    accountRefreshInFlight.userId === session.user.id
  ) {
    return accountRefreshInFlight.promise;
  }

  let task!: Promise<AccountSession>;
  task = (async () => {
    try {
      const response = await requestSystem<AccountAuthResult>("/api/auth/refresh", {
        method: "POST",
        token: session.token,
      });
      if (attempt !== currentAuthAttempt() || getAccountSession().user.id !== session.user.id) {
        throw new Error("账号操作已过期");
      }
      return saveAccountSession(unwrapResponse(response), { kind: "token-refresh" });
    } catch (error) {
      if (attempt === currentAuthAttempt() && getAccountSession().token === session.token) {
        clearAccountSession();
      }
      throw error;
    } finally {
      if (accountRefreshInFlight?.promise === task) {
        accountRefreshInFlight = null;
      }
    }
  })();

  accountRefreshInFlight = {
    attempt,
    userId: session.user.id,
    promise: task,
  };
  return task;
}

export async function sendProfileContactCode(channel: "email" | "phone", contact: string) {
  const session = getAccountSession();
  if (!session.loggedIn) throw new Error("请先登录账号");
  const attempt = currentAuthAttempt();
  const response = await requestSystem<{ expiresAt: number; nextSendAt: number }>(`/api/auth/profile/${channel}-code`, {
    method: "POST",
    token: session.token,
    body: { [channel]: contact },
  });
  if (attempt !== currentAuthAttempt()) throw new Error("账号操作已过期");
  return unwrapVerificationSend(response);
}

export async function updateAccountProfile(payload: import("../../src/types/account").AccountProfileUpdatePayload & { avatarSessionId?: string }) {
  const revision = identityRevision();
  const attempt = currentAuthAttempt();
  const session = getAccountSession();
  if (!session.loggedIn) throw new Error("请先登录账号");
  const response = await requestSystem<AccountAuthResult>("/api/auth/profile", {
    method: "PATCH",
    token: session.token,
    body: payload,
  });
  if (revision !== identityRevision() || attempt !== currentAuthAttempt()) throw new Error("账号操作已过期");
  return saveAccountSession(unwrapResponse(response));
}

export async function uploadAccountAvatar(rawData?: ArrayBuffer): Promise<AccountAvatarUploadResult> {
  const session = getAccountSession();
  if (!session.loggedIn) throw new Error("请先登录账号");
  let sourceBuffer: Buffer;
  if (rawData instanceof ArrayBuffer && rawData.byteLength > 0) {
    sourceBuffer = Buffer.from(rawData);
  } else {
    const selected = await dialog.showOpenDialog({
      title: "选择账号头像",
      properties: ["openFile"],
      filters: [
        {
          name: "Images",
          extensions: ["jpg", "jpeg", "png", "webp"],
        },
      ],
    });
    if (selected.canceled || !selected.filePaths.length) {
      return { canceled: true, session };
    }
    sourceBuffer = await readImageSource(selected.filePaths[0]);
  }

  const buffer = await compressImage(sourceBuffer, imagePolicies.avatar);
  const fileName = "avatar.webp";
  const mimeType = "image/webp";
  if (session.token !== getAccountSession().token) throw new Error("账号操作已过期");
  const tokenResponse = await requestSystem<AccountAvatarUploadToken>("/api/auth/avatar/upload-token", {
    method: "POST",
    token: session.token,
    body: {
      fileName,
      fileSize: buffer.byteLength,
      mimeType,
      uploadProtocol: 2,
    },
  });
  const uploadToken = unwrapResponse(tokenResponse);
  await uploadStorageObject(uploadToken, new Uint8Array(buffer).buffer, fileName, mimeType);
  if (session.token !== getAccountSession().token) throw new Error("账号操作已过期");
  const nextSession = await updateAccountProfile({ avatarKey: uploadToken.key, avatarSessionId: uploadToken.sessionId });
  return { canceled: false, session: nextSession };
}

export async function changeAccountPassword(payload: { currentPassword: string; newPassword: string }) {
  const session = getAccountSession();
  if (!session.loggedIn) throw new Error("请先登录账号");
  const response = await requestSystem<{ updated: boolean }>("/api/auth/password/change", {
    method: "POST",
    token: session.token,
    body: payload,
  });
  return unwrapResponse(response);
}

export async function resetAccountPassword(payload: AccountPasswordResetPayload) {
  const response = await requestSystem<{ updated: boolean }>("/api/auth/password/reset", {
    method: "POST",
    body: payload,
  });
  return unwrapResponse(response);
}

export async function createShare(type: ShareType, rawJson: unknown) {
  const session = getAccountSession();
  if (!session.loggedIn || !session.token) throw new Error("请先登录账号");
  const response = await requestSystem<ShareCreateResult>("/api/shares", {
    method: "POST",
    token: session.token,
    body: { type, rawJson },
  });
  return unwrapResponse(response);
}

export async function getPublicShare(uuid: string) {
  const response = await requestSystem<PublicShareRecord>(
    `/api/shares/public/${encodeURIComponent(uuid)}`,
    { encrypted: false },
  );
  return unwrapResponse(response);
}

export type SyncChange = {
  version: number;
  opId: string;
  deviceId: string;
  itemType: string;
  itemKey: string;
  action: "upsert" | "delete";
  payload: unknown;
  clientUpdatedAt: string;
  serverUpdatedAt: number;
};

export type SyncChangeInput = {
  opId: string;
  itemType: string;
  itemKey: string;
  action: "upsert" | "delete";
  payload: unknown;
  clientUpdatedAt: string;
  baseVersion?: number | null;
};

export type SyncPullResult = {
  librarySort?: boolean;
  mode?: "snapshot" | "delta";
  version: number;
  changes: SyncChange[];
  items?: SyncChange[];
  snapshotVersion?: number;
  cursor?: string | null;
  hasMore?: boolean;
  serverTime?: number;
  logFloor?: number;
};

export type SyncAppliedItem = {
  opId: string;
  itemType: string;
  itemKey: string;
  version: number;
  noop?: boolean;
};

export type SyncRejectedItem = {
  opId: string;
  itemType: string;
  itemKey: string;
  reason: string;
  serverVersion: number;
};

export type SyncPushResult = {
  version: number;
  accepted: number;
  skipped: number;
  serverTime?: number;
  conflicts?: number;
  appliedItems?: SyncAppliedItem[];
  rejectedItems?: SyncRejectedItem[];
};

export async function getSyncChanges(token: string, since: number, page?: { snapshotVersion: number; cursor: string }) {
  const query = new URLSearchParams({ since: String(since), limit: "1000", protocol: "2", librarySort: "1" });
  if (page) {
    query.set("snapshotVersion", String(page.snapshotVersion));
    query.set("cursor", page.cursor);
  }
  const response = await requestSystem<SyncPullResult>(
    `/api/sync/changes?${query}`,
    {
      token,
      headers: {
        "x-pm-device-id": getDesktopDeviceClientId(),
      },
    }
  );
  if (!response.success || response.code !== 0 || response.data === null) {
    throw Object.assign(new Error(response.msg || "同步拉取失败"), { code: response.code });
  }
  return response.data;
}

export async function pushSyncChanges(token: string, changes: SyncChangeInput[]) {
  return pushWithSortParts(changes, batch => pushSyncBatch(token, batch));
}

async function pushSyncBatch(token: string, changes: SyncChangeInput[]) {
  const response = await requestSystem<SyncPushResult>(
    "/api/sync/changes",
    {
      method: "POST",
      token,
      body: { changes },
      headers: {
        "x-pm-device-id": getDesktopDeviceClientId(),
      },
    }
  );
  if (!response.success || response.code !== 0 || response.data === null) throw Object.assign(new Error(response.msg || "同步推送失败"), { code: response.code });
  return response.data;
}

export async function requestSignedGateway<T>(
  rawUrl: string,
  options: Omit<RequestOptions, "encrypted"> & { bypassCache?: boolean } = {}
) {
  const bootstrap = cachedBootstrap ?? (await ensureBootstrap());
  const signConfig = bootstrap.gatewaySign ?? DEFAULT_GATEWAY_SIGN;
  const method = options.method ?? "GET";
  const body = options.body === undefined ? "" : JSON.stringify(options.body);
  const signed = signGatewayUrl(method, rawUrl, body, signConfig);
  const requestUrl = new URL(rawUrl);
  let recorded = false;
  let gatewayHeaders: Record<string,string> | undefined;
  let httpStatus: number | undefined;
  let diagnosticResponse: unknown;
  let diagnosticHeaders: Headers | undefined;
  const finishDiagnostic=beginDiagnostic("network_gateway");
  let legacyLogId:string|undefined;
  try {
    const requestHeaders = {
      ...signed.headers,
      ...(body ? { "content-type": "application/json" } : {}),
      ...(options.bypassCache ? { "x-apicache-bypass": "1" } : {}),
    };
    gatewayHeaders = requestHeaders;
    logDebugRequest({
      scope: "gateway",
      method,
      url: rawUrl,
      headers: requestHeaders,
      body: options.body,
    });
    const response = await fetch(signed.url, {
      method,
      headers: requestHeaders,
      body: body || undefined,
    });
    httpStatus = response.status;
    diagnosticHeaders = response.headers;
    const raw = await response.text();
    diagnosticResponse = raw || null;
    if (!response.ok) {
      let message = "";
      try {
        diagnosticResponse = parseGatewayResponseRaw(response, raw);
        message = getGatewayErrorMessage(diagnosticResponse);
      } catch {
        // 网关可能返回 HTML 或无效响应，HTTP 状态和原始响应留在日志。
      }
      recorded = true;
      legacyLogId=recordNetworkError({
        requestScope: "gateway",
        method,
        requestUrl: rawUrl,
        requestPath: requestUrl.pathname,
        requestParams: options.body ?? Object.fromEntries(requestUrl.searchParams.entries()),
        httpStatus: response.status,
        response: safeParseRaw(raw, raw || null),
        errorMessage: message || response.statusText || `gateway request failed: ${response.status}`,
      });
      throw Object.assign(new Error(message || response.statusText || `HTTP ${response.status}`), { status: response.status });
    }
    const parsed = parseGatewayResponseRaw<T>(response, raw);
    diagnosticResponse = parsed;
    const businessError = getExplicitGatewayBusinessError(parsed);
    if (!response.ok || businessError) {
      recorded = true;
      legacyLogId=recordNetworkError({
        requestScope: "gateway",
        method,
        requestUrl: rawUrl,
        requestPath: requestUrl.pathname,
        requestParams: options.body ?? Object.fromEntries(requestUrl.searchParams.entries()),
        httpStatus: response.status,
        businessCode: businessError?.code ?? null,
        response: safeParseRaw(raw, parsed),
        errorMessage: businessError?.message || response.statusText || "gateway request failed",
      });
    }
    const searchFailed = isSearchDiagnosticRequest(requestUrl.pathname) && isExplicitSearchFailure(parsed);
    finishDiagnostic(businessError||searchFailed?"failed":"ok",{status:response.status,legacyLogId,...captureSearchHttp(method,requestUrl.pathname,response.status,parsed),httpFailure:{url:rawUrl,method,headers:requestHeaders,body:options.body,responseHeaders:response.headers,response:parsed}});
    return parsed;
  } catch (error) {
    if (!recorded) {
      legacyLogId=recordNetworkError({
        requestScope: "gateway",
        method,
        requestUrl: rawUrl,
        requestPath: requestUrl.pathname,
        requestParams: options.body ?? Object.fromEntries(requestUrl.searchParams.entries()),
        response: null,
        errorMessage: toErrorMessage(error),
      });
    }
    finishDiagnostic("failed",{...diagnosticErrorDetails(error),status:httpStatus,legacyLogId,...captureSearchHttp(method,requestUrl.pathname,httpStatus,diagnosticResponse,error),httpFailure:{url:rawUrl,method,headers:gatewayHeaders,body:options.body,responseHeaders:diagnosticHeaders,response:diagnosticResponse}});
    throw error;
  }
}

export function getRuntimeEndpoints(): RuntimeEndpoints {
  return toRuntimeEndpoints(readBootstrapCacheFromDb()?.endpoints ?? {});
}

export async function getRuntimeEndpointsCached() {
  const cached = readBootstrapCacheFromDb();
  if (cached) {
    return toRuntimeEndpoints(cached.endpoints);
  }
  if (startupServiceState.localMode) {
    return toRuntimeEndpoints({});
  }
  try {
    const bootstrap = await ensureBootstrap();
    return toRuntimeEndpoints(bootstrap.endpoints);
  } catch {
    return toRuntimeEndpoints(readBootstrapCacheFromDb()?.endpoints ?? {});
  }
}

export async function getRuntimeEndpointsFresh() {
  try {
    const bootstrap = await refreshBootstrap();
    return toRuntimeEndpoints(bootstrap.endpoints);
  } catch {
    return toRuntimeEndpoints(readBootstrapCacheFromDb()?.endpoints ?? {});
  }
}

async function ensureBootstrap() {
  const existing = readBootstrapCacheFromDb();
  if (existing) return existing;
  if (!bootstrapPromise) {
    bootstrapPromise = refreshBootstrap().finally(() => {
      bootstrapPromise = null;
    });
  }
  return bootstrapPromise;
}

const DEVICE_AUTH_PATHS = new Set(["/api/auth/email-code","/api/auth/phone-code","/api/auth/register","/api/auth/login/password","/api/auth/login/code","/api/auth/password/reset","/api/auth/profile/email-code","/api/auth/profile/phone-code"]);
let authDeviceRefresh: Promise<string> | undefined;
function ensureAuthDeviceToken(force = false): Promise<string> {
  if (!force && deviceMessageToken?.trim()) return Promise.resolve(deviceMessageToken);
  if (!authDeviceRefresh) authDeviceRefresh = refreshDesktopDeviceMessageToken().finally(() => { authDeviceRefresh = undefined; });
  return authDeviceRefresh;
}
export async function requestSystem<T>(path: string, options: RequestOptions = {}): Promise<ApiResponse<T>> {
  const needsDevice = DEVICE_AUTH_PATHS.has(path);
  const call = (deviceToken?: string) => requestSystemEnvelope<T>(path, deviceToken ? {...options,headers:{...options.headers,"x-pm-device-token":deviceToken}} : options);
  const result = await call(needsDevice ? await ensureAuthDeviceToken() : undefined);
  if (needsDevice && (result as ApiResponse<T> & {errorKey?:string}).errorKey === "DEVICE_IDENTITY_INVALID") return call(await ensureAuthDeviceToken(true));
  return result;
}
function requestSystemEnvelope<T>(path: string, options: RequestOptions) {
  return requestSystemResponse(path, options, (response, raw) => {
    const body = parseResponseRaw<T>(response, raw);
    return { body, failed: !isSystemEnvelopeSuccess(body), code: body.code, message: body.msg };
  });
}

/** H5 代理保留真实 HTTP 状态，与业务错误码分别处理。 */
export function requestSystemWithStatus<T>(path: string, options: RequestOptions = {}) {
  return requestSystemResponse(path, options, (response, raw) => {
    const body = parseResponseRaw<T>(response, raw);
    return { body: { httpStatus: response.status, body }, failed: !isSystemEnvelopeSuccess(body), code: body.code, message: body.msg };
  });
}

async function readSystemResponseText(response: Response, maxBytes?: number): Promise<string> {
  if (maxBytes === undefined) return response.text();
  if (Number(response.headers.get("content-length")) > maxBytes) {
    await response.body?.cancel();
    throw new Error("响应体积超过限制");
  }
  if (!response.body) return "";
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let size = 0, result = "";
  try {
    for (;;) {
      const chunk = await reader.read();
      if (chunk.done) return result + decoder.decode();
      size += chunk.value.byteLength;
      if (size > maxBytes) { await reader.cancel(); throw new Error("响应体积超过限制"); }
      result += decoder.decode(chunk.value, { stream: true });
    }
  } finally { reader.releaseLock(); }
}

export class SystemPayloadError extends Error {
  readonly status: number;

  readonly data?: unknown;
  constructor(status: number, message: string, data?: unknown) {
    super(message);
    this.status = status;
    this.data = data;
  }
}

export function requestSystemPayload<T>(path: string, options: RequestOptions = {}) {
  return requestSystemPayloadWithHeaders<T>(path, options).then(result => result.payload);
}

export function requestSystemPayloadWithHeaders<T>(path: string, options: RequestOptions = {}) {
  return requestSystemResponse(path, { ...options, recordFailure: false }, (response, raw) => {
    if (!response.ok) {
      const failure = parseResponseRaw<unknown>(response, raw);
      throw new SystemPayloadError(response.status, failure?.msg || `系统请求失败（HTTP ${response.status}）`, failure?.data);
    }
    return { body: { payload: parseGatewayResponseRaw<T>(response, raw), headers: response.headers }, failed: false };
  });
}

async function requestSystemResponse<T>(
  path: string,
  options: RequestOptions,
  parse: (response: Response, raw: string) => { body: T; failed: boolean; code?: number; message?: string },
) {
  const url = new URL(path, getApiBaseUrl());
  const method = options.method ?? "GET";
  const headers: Record<string, string> = {};
  const currentToken = options.token === undefined ? getAccountSession().token : options.token;
  if (currentToken) {
    headers.authorization = `Bearer ${currentToken.trim()}`;
  }
  let body: string | undefined;
  const useEncryption = options.encrypted !== false;

  if (useEncryption) {
    const reqKey = applyEncryptionHeaders(headers);
    if (options.body !== undefined) {
      headers["content-type"] = "application/json";
      body = JSON.stringify({
        isEnc: true,
        encData: encrypt(
          reqKey,
          JSON.stringify({
            ts: Date.now(),
            nonce: randomUUID(),
            p: options.body,
          })
        ),
      });
    }
  } else if (options.body !== undefined) {
    headers["content-type"] = "application/json";
    body = JSON.stringify(options.body);
  }

  const sensitiveDeviceBody = ["/api/config/desktop-startup","/api/device/desktop/report"].includes(url.pathname);
  const sensitiveAccountBody = sensitiveDeviceBody || url.pathname === "/api/auth/profile" || url.pathname === "/api/auth/password/change";
  const finishDiagnostic=url.pathname.startsWith("/api/client-logs/")?undefined:beginDiagnostic("network_system");
  const privateBody = sensitiveAccountBody || /^\/api\/(auth|music-credentials|device|sync|fault-reports)(\/|$)/.test(url.pathname);
  let diagnosticHeaders: Headers | undefined;
  let diagnosticRequestHeaders: ReturnType<typeof mergeRequestHeaders> | undefined;
  let httpStatus: number | undefined;
  let diagnosticResponse: unknown;
  let legacyLogId:string|undefined;
  try {
    const requestHeaders = mergeRequestHeaders(headers, options.headers);
    diagnosticRequestHeaders = requestHeaders;
    if (!url.pathname.startsWith("/api/music-credentials/") && !url.pathname.startsWith("/api/client-logs/")) logDebugRequest({
      scope: "system",
      method,
      url: url.toString(),
      headers: requestHeaders,
      body: sensitiveAccountBody ? undefined : options.body,
    });
    const response = await fetch(url, {
      method,
      headers: requestHeaders,
      body,
      redirect: "error",
      signal: options.signal,
    });
    httpStatus = response.status;
    diagnosticHeaders = response.headers;
    const raw = await readSystemResponseText(response, options.maxResponseBytes);
    diagnosticResponse = raw || null;
    const parsed = parse(response, raw);
    if ((!response.ok || parsed.failed) && options.recordFailure !== false) {
      legacyLogId=recordNetworkError({
        requestScope: "system",
        method,
        requestUrl: url.toString(),
        requestPath: url.pathname,
        requestParams: sensitiveAccountBody ? undefined : options.body ?? Object.fromEntries(url.searchParams.entries()),
        httpStatus: response.status,
        businessCode: parsed.code,
        response: sensitiveDeviceBody ? undefined : safeParseRaw(raw, parsed.body),
        errorMessage: parsed.message || response.statusText || "system request failed",
      });
    }
    finishDiagnostic?.(!response.ok||parsed.failed?"failed":"ok",{status:response.status,legacyLogId,...captureSearchHttp(method,url.pathname,response.status,parsed.body),httpFailure:{url:url.toString(),method,headers:requestHeaders,body:options.body,responseHeaders:response.headers,response:parsed.body,privateBody}});
    return parsed.body;
  } catch (error) {
    if (options.recordFailure !== false && !options.signal?.aborted) {
      legacyLogId=recordNetworkError({
        requestScope: "system",
        method,
        requestUrl: url.toString(),
        requestPath: url.pathname,
        requestParams: sensitiveAccountBody ? undefined : options.body ?? Object.fromEntries(url.searchParams.entries()),
        response: null,
        errorMessage: toErrorMessage(error),
      });
    }
    finishDiagnostic?.(options.signal?.aborted&&options.signal.reason?.name!=="TimeoutError"?"cancelled":"failed",{...diagnosticErrorDetails(error),status:httpStatus,legacyLogId,...captureSearchHttp(method,url.pathname,httpStatus,diagnosticResponse,error),httpFailure:{url:url.toString(),method,headers:diagnosticRequestHeaders,body:options.body,responseHeaders:diagnosticHeaders,response:diagnosticResponse,privateBody}});
    throw error;
  }
}

function applyEncryptionHeaders(headers: Record<string, string>) {
  const reqKey = randomFullKey();
  headers["x-pm-random"] = reqKey;
  headers["x-pm-enc-ver"] = "1";
  return reqKey;
}

function parseResponseRaw<T>(response: Response, raw: string): ApiResponse<T> {
  if (!raw) {
    return { success: response.ok, code: response.status, msg: "", data: null };
  }

  const parsed = JSON.parse(raw) as ApiResponse<T> | { isEnc?: boolean; encData?: string };
  if ("isEnc" in parsed && parsed.isEnc && typeof parsed.encData === "string") {
    const respKey = response.headers.get("x-pm-random");
    if (!respKey) throw new Error("encrypted response missing x-pm-random");
    return JSON.parse(decrypt(respKey, parsed.encData)) as ApiResponse<T>;
  }
  return parsed as ApiResponse<T>;
}

function parseGatewayResponseRaw<T>(response: Response, raw: string): T {
  if (!raw) {
    return null as T;
  }

  const parsed = JSON.parse(raw) as T | { isEnc?: boolean; encData?: string };
  if (
    typeof parsed === "object" &&
    parsed !== null &&
    "isEnc" in parsed &&
    parsed.isEnc &&
    typeof parsed.encData === "string"
  ) {
    const respKey = response.headers.get("x-pm-random");
    if (!respKey) throw new Error("encrypted gateway response missing x-pm-random");
    return JSON.parse(decrypt(respKey, parsed.encData)) as T;
  }
  return parsed as T;
}

function isSystemEnvelopeSuccess(response: ApiResponse<unknown>) {
  return response.success === true && response.code === 0 && response.data !== null;
}

function getGatewayErrorMessage(response: unknown): string {
  if (!response || typeof response !== "object") return "";
  const { msg, message, error } = response as Record<string, unknown>;
  return [msg, message, error].find((value): value is string =>
    typeof value === "string" && Boolean(value.trim())
  )?.trim() ?? "";
}

function getExplicitGatewayBusinessError(response: unknown) {
  if (!response || typeof response !== "object") return null;
  const value = response as Record<string, unknown>;
  const code = typeof value.code === "number" || typeof value.code === "string" ? value.code : null;
  const status = typeof value.status === "number" || typeof value.status === "string" ? value.status : null;
  const message = getGatewayErrorMessage(value);

  if (value.success === false) {
    return { code, message: message || "gateway success=false" };
  }
  if (typeof code === "number" && code >= 400) {
    return { code, message: message || `gateway business code ${code}` };
  }
  if (typeof status === "number" && status >= 400) {
    return { code: status, message: message || `gateway business status ${status}` };
  }
  if (message && (message.toLowerCase().includes("error") || message.includes("失败"))) {
    return { code, message };
  }
  return null;
}

function recordNetworkError(input: {
  requestScope: "system" | "gateway";
  method: string;
  requestUrl: string;
  requestPath: string;
  requestParams?: unknown;
  httpStatus?: number | null;
  businessCode?: number | string | null;
  response?: unknown;
  errorMessage: string;
}) {
  try {
    return getAppDatabase().addNetworkErrorRecord(input);
  } catch {
    // 记录失败不应反过来影响业务请求。
  }
}

function safeParseRaw(raw: string, fallback: unknown) {
  if (!raw) return fallback ?? null;
  try {
    return JSON.parse(raw);
  } catch {
    return raw;
  }
}

function toErrorMessage(error: unknown) {
  return error instanceof Error ? error.message : String(error);
}

async function buildDesktopDeviceReport(): Promise<DesktopDeviceReportRequest> {
  let totalStorageMB: number | undefined;
  try {
    const stat = fs.statfsSync(app.getPath("userData"));
    totalStorageMB = Math.round((Number(stat.bsize) * Number(stat.blocks)) / (1024 * 1024));
  } catch {
    totalStorageMB = undefined;
  }
  const machine = await getDesktopMachineIdentity();
  return {
    clientId: getDesktopDeviceClientId(),
    ...(machine.hardwareId ? { hardwareId: machine.hardwareId } : {}),
    ...(machine.osMachineId ? { osMachineId: machine.osMachineId } : {}),
    ...desktopIdentityFields(),
    deviceName: os.hostname() || `${process.platform}-${process.arch}`,
    hostname: os.hostname() || "",
    osName: os.type() || process.platform,
    osVersion: os.release() || "",
    platform: process.platform,
    arch: process.arch,
    appVersion: app.getVersion(),
    extras: {
      homedir: os.homedir(),
      totalMemory: os.totalmem(),
      totalMemoryMB: Math.round(os.totalmem() / (1024 * 1024)),
      ...(totalStorageMB !== undefined ? { totalStorageMB } : {}),
      cpus: os.cpus().length,
    },
  };
}

export function getDesktopDeviceClientId() {
  const key = "desktop-device-client-id";
  const existing = getAppDatabase().getSetting<string>(key)?.value;
  if (typeof existing === "string" && existing.trim()) {
    const normalized = existing.trim();
    savePersistedDesktopClientId(normalized);
    return normalized;
  }
  const persisted = readPersistedDesktopClientId();
  if (persisted) {
    getAppDatabase().setSetting(key, persisted, 1);
    return persisted;
  }
  const id = randomUUID();
  getAppDatabase().setSetting(key, id, 1);
  savePersistedDesktopClientId(id);
  return id;
}

function isDesktopDeviceLocked(report: DesktopDeviceReportResult) {
  if (!report.locked) return false;
  return report.lockEndTime === null || report.lockEndTime > Date.now();
}

function desktopLockedMessage(report: DesktopDeviceReportResult) {
  if (!report.lockEndTime) return "当前 PC 设备已被封禁，App 服务不可用";
  return `当前 PC 设备已被封禁，解封时间：${new Date(report.lockEndTime).toLocaleString()}`;
}

function formatAccountBanMessage(expiresAt: number | null): string {
  return expiresAt === null ? "该账号已被永久封禁" : `该账号已被封禁，解封时间：${new Date(expiresAt).toLocaleString()}`;
}

export function unwrapResponse<T>(response: ApiResponse<T>): T {
  if (response.code === -233 && !response.success) {
    throw new SystemServiceBlockedError(response.msg || "当前服务暂不可用");
  }
  if (!response.success || response.code !== 0 || response.data === null) {
    const details = response.data as { reason?: string; banExpiresAt?: number | null } | null;
    if (response.code === 403 && details?.reason === "ACCOUNT_BANNED" && details.banExpiresAt !== undefined) {
      throw new Error(formatAccountBanMessage(details.banExpiresAt));
    }
    throw new Error(response.msg || "server request failed");
  }
  return response.data;
}

function emptyAccountSession(): AccountSession {
  return {
    token: "",
    expiresAt: 0,
    loggedIn: false,
    user: {
      id: "",
      username: "",
      nickname: "",
      email: "",
      avatar: "",
      avatarKey: "default",
      avatarUrl: "",
      createdAt: 0,
      vip: false,
      vipExpiresAt: null,
      vipLevel: 1,
      usernameChangesRemainingToday: 5,
    },
  };
}

function normalizeAccountAuthResult(result: AccountAuthResult): AccountAuthResult {
  const user = result.user || ({} as Partial<AccountUser>);
  const avatarUrl = user.avatarUrl || user.avatar || "";
  const normalizedAvatarUrl = absoluteSystemUrl(avatarUrl);
  const isVip = user.vip === true;
  const vipExpiresAt =
    typeof user.vipExpiresAt === "number" && Number.isFinite(user.vipExpiresAt) && user.vipExpiresAt > 0
      ? user.vipExpiresAt
      : null;
  const rawVipLevel = Number(user.vipLevel);
  const vipLevel = Number.isInteger(rawVipLevel) && rawVipLevel >= 1 ? rawVipLevel : 1;
  const rawRemaining = Number(user.usernameChangesRemainingToday);
  const usernameChangesRemainingToday =
    Number.isInteger(rawRemaining) && rawRemaining >= 0 && rawRemaining <= 5 ? rawRemaining : 5;
  const username = user.username || "";
  const nickname = (typeof user.nickname === "string" ? user.nickname.trim() : "") || username;

  return {
    ...result,
    user: {
      ...user,
      id: user.id || "",
      username,
      nickname,
      email: user.email || "",
      avatarKey: user.avatarKey || "default",
      avatarUrl: normalizedAvatarUrl,
      avatar: normalizedAvatarUrl || user.avatar || "",
      createdAt: Number(user.createdAt || 0),
      vip: isVip,
      vipExpiresAt,
      vipLevel,
      usernameChangesRemainingToday,
    },
  };
}

export function resolveSystemAssetUrl(value: string) {
  return absoluteSystemUrl(value);
}

export function absoluteSystemUrl(value: string) {
  const raw = value.trim();
  if (!raw) return "";
  if (/^https?:\/\//i.test(raw) || raw.startsWith("data:")) return raw;
  return new URL(raw, getApiBaseUrl()).toString();
}

function endpoint(endpoints: Record<string, string>, key: string, fallback: string) {
  const value = endpoints[key]?.trim();
  if (!value) return fallback;
  return value.endsWith("/") ? value.slice(0, -1) : value;
}

function toRuntimeEndpoints(endpoints: Record<string, string>): RuntimeEndpoints {
  const proxyBase = endpoint(endpoints, "proxyBaseUrl", "http://127.0.0.1:38888");
  return {
    kgServer: endpoint(endpoints, "kgBaseUrl", "http://127.0.0.1:31000"),
    wyServer: endpoint(endpoints, "wyBaseUrl", "http://127.0.0.1:31001"),
    kwServer: endpoint(endpoints, "kwBaseUrl", "http://127.0.0.1:31002"),
    kgProxy: endpoint(endpoints, "kgProxyUrl", `${proxyBase}/proxy/kg`),
    wyProxy: endpoint(endpoints, "wyProxyUrl", `${proxyBase}/proxy/wy`),
    kwProxy: endpoint(endpoints, "kwProxyUrl", `${proxyBase}/proxy/kw`),
  };
}
