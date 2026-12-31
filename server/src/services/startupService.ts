import {
  readAppConfig,
  shouldBlock,
  type Announcement,
  type AppConfig,
  type AppUpdate,
  type BootstrapConfig,
  type ReleaseInfo,
} from "../db/configStore";
import { verifyAccountSession } from "../middleware/requireUserJwt";
import { touchUserLastLoginAt } from "../db/userStore";
import { listUnreadFeedbackReplies, type UnreadFeedbackReplies } from "../db/feedbackStore";
import { readPublicAnnouncements } from "./announcementService";
import {
  reportAndroidDevice,
  associateReportedDevice,
  reportDesktopDevice,
  type AndroidDeviceReportResult,
  type DesktopDeviceReportResult,
  type DeviceReportResult,
} from "./deviceReportService";
import {
  listUnreadForIdentity,
  type DirectMessageUnreadPage,
} from "./directMessageService";
import {
  parseSidebarMenuSchemaVersion,
  readPublicSidebarMenu,
  type PublicSidebarMenuConfig,
} from "./sidebarMenuService";
import {
  issueUserAuthToken,
  type UserAuthTokenResult,
} from "./userTokenService";
import { resolveUserPermissions, type PublicUserPermissions } from "../db/userPermissionStore";
import { applyUserPermissionsToBootstrap } from "./userPermissionService";
import { buildStartupImSummary, type StartupImSummary } from "./im/imUnreadService";
import { buildStartupNotificationSummary, type StartupNotificationSummary } from "./notificationService";
import {
  decorateAppUpdateWithBackupProxy,
  decorateDesktopUpdaterConfigWithBackupProxy,
  decorateReleaseForBackupCheck,
} from "./storage/updateDownloadProxyService";

export class StartupServiceBlockedError extends Error {
  readonly code = -233;
}

export class StartupValidationError extends Error {}

/**
 * 旧版 V1 更新引导骨架使用的不可解析占位 HTTPS 地址（RFC 2606 保留域名，与客户端 UNAVAILABLE_MUSIC_BASE 一致）。
 * 既能通过旧版 Android 3.8 对 bootstrap.endpoints 的 URL 格式校验以确保冷启动正常弹出更新弹窗，
 * 又绝不泄露任何真实音乐服务或上游端点。
 */
export const LEGACY_UNAVAILABLE_ENDPOINT = "https://music-runtime.invalid/";

export const LEGACY_UPDATE_ONLY_ENDPOINTS = {
  kgBaseUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  wyBaseUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  proxyBaseUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  kwBaseUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  kgSongUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  wySongUrl: LEGACY_UNAVAILABLE_ENDPOINT,
  wySongUrlV1: LEGACY_UNAVAILABLE_ENDPOINT,
  msBaseUrl: "",
} as const;

export type StartupAgreementPayload = {
  version: number;
  acceptedUpToDate: boolean;
  title: string;
  content: string;
};

export type StartupAccountPayload = {
  status: "none" | "refreshed" | "expired";
  session: UserAuthTokenResult | null;
  restriction?: { reason: "ACCOUNT_BANNED"; banExpiresAt: number | null };
};

export type AndroidStartupResult = {
  bootstrap: BootstrapConfig;
  update: AppUpdate;
  agreement: StartupAgreementPayload;
  device: AndroidDeviceReportResult;
  announcements: Announcement[];
  account: StartupAccountPayload;
  unreadMessages: DirectMessageUnreadPage;
  unreadFeedbackReplies: UnreadFeedbackReplies;
  sidebarMenu: PublicSidebarMenuConfig;
  userPermissions: PublicUserPermissions;
  im: StartupImSummary;
  notifications: StartupNotificationSummary;
};

export type DesktopStartupResult = {
  serverTime: number;
  bootstrap: BootstrapConfig;
  update: ReleaseInfo;
  agreement: StartupAgreementPayload;
  device: DesktopDeviceReportResult;
  announcements: Announcement[];
  account: StartupAccountPayload;
  unreadMessages: DirectMessageUnreadPage;
  unreadFeedbackReplies: UnreadFeedbackReplies;
  sidebarMenu: PublicSidebarMenuConfig;
  userPermissions: PublicUserPermissions;
  im: StartupImSummary;
  notifications: StartupNotificationSummary;
};

export type ExecuteStartupInput = {
  rawBody: unknown;
  clientIp: string;
  bearerToken: string;
  absolutizeUrl: (url: string) => string;
};

export type ExecuteAndroidStartupInput = ExecuteStartupInput;
export type ExecuteDesktopStartupInput = ExecuteStartupInput;

function asObject(value: unknown): Record<string, unknown> {
  if (value && typeof value === "object" && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return {};
}

function parseOptionalVersion(value: unknown): number | null {
  if (typeof value === "number" && Number.isFinite(value)) return Math.trunc(value);
  if (typeof value === "string" && /^-?\d+$/.test(value.trim())) {
    return Number.parseInt(value.trim(), 10);
  }
  return null;
}

const DEFAULT_UNREAD_FEEDBACK_REPLY_LIMIT = 20;
const MAX_UNREAD_FEEDBACK_REPLY_LIMIT = 50;

function parseUnreadFeedbackReplyLimit(value: unknown): number {
  const parsed = parseOptionalVersion(value);
  if (parsed === null) return DEFAULT_UNREAD_FEEDBACK_REPLY_LIMIT;
  return Math.min(Math.max(parsed, 1), MAX_UNREAD_FEEDBACK_REPLY_LIMIT);
}

function buildAgreementPayload(
  cfg: AppConfig,
  rawAgreementVersion: unknown,
): StartupAgreementPayload {
  const clientAgreementVersion = parseOptionalVersion(rawAgreementVersion);
  const acceptedUpToDate =
    clientAgreementVersion !== null && clientAgreementVersion === cfg.agreement.version;

  return acceptedUpToDate
    ? {
        version: cfg.agreement.version,
        acceptedUpToDate: true,
        title: "",
        content: "",
      }
    : {
        version: cfg.agreement.version,
        acceptedUpToDate: false,
        title: cfg.agreement.title,
        content: cfg.agreement.content,
      };
}

async function executeStartupCommon<TDevice extends DeviceReportResult>(params: {
  input: ExecuteStartupInput;
  deviceKind: "android" | "desktop";
  reportDevice: (rawDevice: unknown, ip: string) => Promise<TDevice>;
}) {
  const cfg = await readAppConfig();
  const blockState = shouldBlock(cfg);
  if (blockState.blocked) {
    throw new StartupServiceBlockedError(blockState.reason);
  }

  const body = asObject(params.input.rawBody);
  if (!body.device || typeof body.device !== "object" || Array.isArray(body.device)) {
    throw new StartupValidationError("缺少 device 上报参数");
  }

  const rawToken = params.input.bearerToken.trim();
  const [device, auth, announcements] = await Promise.all([
    params.reportDevice(body.device, params.input.clientIp),
    rawToken ? verifyAccountSession(rawToken) : Promise.resolve(null),
    readPublicAnnouncements({
      announcementVersion: body.announcementVersion,
      appVersion: asObject(body.device).appVersion,
      type: params.deviceKind === "android" ? "mobile" : "pc",
    }, true),
  ]);
  const authedUser = auth && !auth.ban ? auth.user : null;

  if (authedUser) await associateReportedDevice(device,authedUser.id,params.input.clientIp);
  const [account, unreadMessages, userPermissions, unreadFeedbackReplies, im, notifications] = await Promise.all([
    resolveAccountPayload(rawToken, auth),
    listUnreadForIdentity(
      {
        userId: authedUser?.id ?? null,
        device: { kind: params.deviceKind, id: device.id },
      },
      body.unreadMessageLimit ?? body.directMessageLimit,
    ),
    resolveUserPermissions(authedUser?.id ?? null),
    // 反馈未读只按当前登录账号下发，与设备无关；未登录返回空
    listUnreadFeedbackReplies(
      authedUser?.id ?? null,
      parseUnreadFeedbackReplyLimit(body.unreadFeedbackReplyLimit),
    ),
    // 私有 IM 摘要按登录账号实时读取，不建立 WS，异常不伪装为 0
    buildStartupImSummary(authedUser?.id ?? null, params.input.absolutizeUrl),
    // 站内通知中心未读摘要按登录账号实时读取
    buildStartupNotificationSummary(authedUser?.id ?? null),
  ]);

  const effectiveIm: StartupImSummary =
    !userPermissions.modules.contact_author && im.role !== "author"
      ? { ...im, available: false, enabled: false }
      : im;

  return {
    cfg,
    bootstrap: applyUserPermissionsToBootstrap(cfg.bootstrap, userPermissions),
    userPermissions,
    device,
    announcements,
    account,
    unreadMessages,
    unreadFeedbackReplies,
    im: effectiveIm,
    notifications,
    agreement: buildAgreementPayload(cfg, body.agreementVersion),
  };
}

function projectSidebarMenuWithPermissions(
  sidebarMenu: PublicSidebarMenuConfig,
  permissions: PublicUserPermissions,
): PublicSidebarMenuConfig {
  const modules = permissions.modules;
  if (!modules || !sidebarMenu.builtinItems) return sidebarMenu;
  return {
    ...sidebarMenu,
    builtinItems: sidebarMenu.builtinItems.map((item) => {
      if (item.key === "firefly") return { ...item, enabled: modules.firefly };
      if (item.key === "kl_auto") return { ...item, enabled: modules.kl_auto };
      if (item.key === "contact_author") return { ...item, enabled: modules.contact_author };
      return item;
    }),
  };
}

/**
 * Android 冷启动聚合服务：
 * 在单次请求内完成停服检查、设备上报、账号静默刷新、未读专属消息查询与核心配置组装。
 */
export async function executeAndroidStartup(
  input: ExecuteAndroidStartupInput,
): Promise<AndroidStartupResult> {
  const body = asObject(input.rawBody);
  const schemaVersion = parseSidebarMenuSchemaVersion(body.sidebarMenuSchemaVersion);
  const [common, rawSidebarMenu] = await Promise.all([
    executeStartupCommon({
      input,
      deviceKind: "android",
      reportDevice: reportAndroidDevice,
    }),
    readPublicSidebarMenu(input.absolutizeUrl, schemaVersion),
  ]);
  const sidebarMenu = projectSidebarMenuWithPermissions(rawSidebarMenu, common.userPermissions);

  const update: AppUpdate = await decorateAppUpdateWithBackupProxy(
    common.cfg.update,
    input.absolutizeUrl,
  );

  return {
    bootstrap: common.bootstrap,
    update,
    agreement: common.agreement,
    device: common.device,
    announcements: common.announcements,
    account: common.account,
    unreadMessages: common.unreadMessages,
    unreadFeedbackReplies: common.unreadFeedbackReplies,
    sidebarMenu,
    userPermissions: common.userPermissions,
    im: common.im,
    notifications: common.notifications,
  };
}

/**
 * 旧版 Android（V1 协议）启动更新引导最小骨架：
 * 仅返回停服状态与真实更新配置，绝不返回音乐端点、网关签名、账号会话或业务数据，
 * 确保老版本不会因 401 掉入本地模式而错过强制更新弹窗。
 */
export async function executeAndroidStartupLegacyUpdateOnly(
  input: ExecuteAndroidStartupInput,
): Promise<AndroidStartupResult> {
  const cfg = await readAppConfig();
  const blockState = shouldBlock(cfg);
  if (blockState.blocked) {
    throw new StartupServiceBlockedError(blockState.reason);
  }
  const update: AppUpdate = await decorateAppUpdateWithBackupProxy(
    cfg.update,
    input.absolutizeUrl,
  );
  const now = Date.now();
  return {
    bootstrap: {
      version: "legacy-update-only",
      updatedAt: now,
      endpoints: { ...LEGACY_UPDATE_ONLY_ENDPOINTS },
      musicService: { enabledSources: [] },
      gatewaySign: { secret: "", as: "" },
    },
    update,
    agreement: {
      version: cfg.agreement.version,
      acceptedUpToDate: true,
      title: "",
      content: "",
    },
    device: {
      id: "legacy-update-only",
      messageToken: "",
      locked: false,
      lockEndTime: null,
      lastActiveAt: now,
      firstSeenAt: now,
    },
    announcements: [],
    account: { status: "none", session: null },
    unreadMessages: { items: [], hasMore: false },
    unreadFeedbackReplies: { total: 0, limit: 20, items: [] },
    sidebarMenu: {
      schemaVersion: 3,
      listSection: { enabled: false, title: "", items: [] },
      gridSection: { enabled: false, position: "top", columns: 4, items: [] },
      updatedAt: 0,
    },
    userPermissions: { downloadEnabled: false },
    im: {
      available: false,
      enabled: false,
      role: "guest",
      author: null,
      authorEpoch: 0,
      configRevision: 0,
      autoReleaseEnabled: false,
      releaseDelaySeconds: 0,
      maxTextLength: 0,
      persistentWsEnabled: false,
      systemNotificationEnabled: false,
      systemNotificationStyle: "heads_up",
      systemNotificationBadgeEnabled: false,
      systemNotificationHideContent: true,
      attachmentPolicy: {
        imageMaxSizeBytes: 0,
        fileMaxSizeBytes: 0,
        filterMode: "blacklist",
        filterTypes: [],
      },
      unreadCount: 0,
      activeUnreadCount: 0,
      archivedUnreadCount: 0,
      unreadVersion: 0,
    },
    notifications: { unreadCount: 0, latestAt: null },
  };
}

/**
 * 旧版 PC 桌面端（V1 协议）启动更新引导最小骨架：
 * 仅返回停服状态与真实桌面端更新配置，绝不返回音乐端点、网关签名、账号会话或业务数据。
 */
export async function executeDesktopStartupLegacyUpdateOnly(
  input: ExecuteDesktopStartupInput,
): Promise<DesktopStartupResult> {
  const cfg = await readAppConfig();
  const blockState = shouldBlock(cfg);
  if (blockState.blocked) {
    throw new StartupServiceBlockedError(blockState.reason);
  }
  const [update, decoratedDesktopUpdater] = await Promise.all([
    decorateReleaseForBackupCheck(cfg.releases.desktop, input.absolutizeUrl),
    decorateDesktopUpdaterConfigWithBackupProxy(
      cfg.bootstrap.updater?.desktop,
      input.absolutizeUrl,
    ),
  ]);
  const now = Date.now();
  return {
    serverTime: now,
    bootstrap: {
      version: "legacy-update-only",
      updatedAt: now,
      endpoints: { ...LEGACY_UPDATE_ONLY_ENDPOINTS },
      musicService: { enabledSources: [] },
      gatewaySign: { secret: "", as: "" },
      ...(decoratedDesktopUpdater ? { updater: { desktop: decoratedDesktopUpdater } } : {}),
    },
    update,
    agreement: {
      version: cfg.agreement.version,
      acceptedUpToDate: true,
      title: "",
      content: "",
    },
    device: {
      id: "legacy-update-only",
      messageToken: "",
      locked: false,
      lockEndTime: null,
      lastActiveAt: now,
      firstSeenAt: now,
    },
    announcements: [],
    account: { status: "none", session: null },
    unreadMessages: { items: [], hasMore: false },
    unreadFeedbackReplies: { total: 0, limit: 20, items: [] },
    sidebarMenu: {
      schemaVersion: 3,
      listSection: { enabled: false, title: "", items: [] },
      gridSection: { enabled: false, position: "top", columns: 4, items: [] },
      updatedAt: 0,
    },
    userPermissions: { downloadEnabled: false },
    im: {
      available: false,
      enabled: false,
      role: "guest",
      author: null,
      authorEpoch: 0,
      configRevision: 0,
      autoReleaseEnabled: false,
      releaseDelaySeconds: 0,
      maxTextLength: 0,
      persistentWsEnabled: false,
      systemNotificationEnabled: false,
      systemNotificationStyle: "heads_up",
      systemNotificationBadgeEnabled: false,
      systemNotificationHideContent: true,
      attachmentPolicy: {
        imageMaxSizeBytes: 0,
        fileMaxSizeBytes: 0,
        filterMode: "blacklist",
        filterTypes: [],
      },
      unreadCount: 0,
      activeUnreadCount: 0,
      archivedUnreadCount: 0,
      unreadVersion: 0,
    },
    notifications: { unreadCount: 0, latestAt: null },
  };
}

/**
 * PC 桌面端冷启动聚合服务：
 * 复用统一初始化流程并返回桌面端发布配置（releases.desktop）。
 */
export async function executeDesktopStartup(
  input: ExecuteDesktopStartupInput,
): Promise<DesktopStartupResult> {
  const body = asObject(input.rawBody);
  const schemaVersion = parseSidebarMenuSchemaVersion(body.sidebarMenuSchemaVersion);
  const [common, rawSidebarMenu] = await Promise.all([
    executeStartupCommon({
      input,
      deviceKind: "desktop",
      reportDevice: reportDesktopDevice,
    }),
    readPublicSidebarMenu(input.absolutizeUrl, schemaVersion),
  ]);
  const sidebarMenu = projectSidebarMenuWithPermissions(rawSidebarMenu, common.userPermissions);

  const desktopRelease = common.cfg.releases.desktop;
  const [update, decoratedDesktopUpdater] = await Promise.all([
    decorateReleaseForBackupCheck(desktopRelease, input.absolutizeUrl),
    decorateDesktopUpdaterConfigWithBackupProxy(
      common.bootstrap.updater?.desktop,
      input.absolutizeUrl,
    ),
  ]);
  const bootstrap: BootstrapConfig = decoratedDesktopUpdater
    ? {
        ...common.bootstrap,
        updater: {
          ...common.bootstrap.updater,
          desktop: decoratedDesktopUpdater,
        },
      }
    : common.bootstrap;

  return {
    serverTime: Date.now(),
    bootstrap,
    update,
    agreement: common.agreement,
    device: common.device,
    announcements: common.announcements,
    account: common.account,
    unreadMessages: common.unreadMessages,
    unreadFeedbackReplies: common.unreadFeedbackReplies,
    sidebarMenu,
    userPermissions: common.userPermissions,
    im: common.im,
    notifications: common.notifications,
  };
}

async function resolveAccountPayload(
  rawToken: string,
  auth: Awaited<ReturnType<typeof verifyAccountSession>>,
): Promise<StartupAccountPayload> {
  if (!rawToken) {
    return { status: "none", session: null };
  }
  if (!auth) {
    return { status: "expired", session: null };
  }
  if (auth.ban) {
    return { status: "expired", session: null, restriction: { reason: "ACCOUNT_BANNED", banExpiresAt: auth.ban.banExpiresAt } };
  }
  const [, session] = await Promise.all([
    touchUserLastLoginAt(auth.user.id),
    issueUserAuthToken(auth.user),
  ]);
  return { status: "refreshed", session };
}
