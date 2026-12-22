import type { ActionBinding } from "../shared/pmAction/protocol";
import type { PmDoc } from "../shared/pmDoc/protocol";
export type AppUpdatePayload = {
  platform?: ReleasePlatform;
  latestVersion: string;
  updateTime: string;
  forceUpdate: boolean;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[];
  platformLabel?: string;
  fileSizeText?: string;
  available?: boolean;
  releaseFileId?: string;
};

export type ReleasePlatform = "android" | "desktop";

export type DynamicConfigType = "html" | "string" | "number" | "url" | "object_array" | "string_array";

export type DynamicConfigItem = {
  id: string;
  type: DynamicConfigType;
  content: string;
  createdAt: number;
  updatedAt: number;
};

export type DynamicConfigPayload = {
  id: string;
  type: DynamicConfigType;
  content: string;
};

export type ReleaseInfo = {
  latestVersion: string;
  updateTime: string;
  forceUpdate: boolean;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[];
  platformLabel: string;
  fileSizeText: string;
  available: boolean;
};

export type ReleaseConfig = Record<ReleasePlatform, ReleaseInfo>;

export type ReleaseFileInfo = {
  id: string;
  fileRecordId?: string | null;
  historyId: string | null;
  platform: ReleasePlatform;
  provider: "qiniu" | "r2";
  bucket: string;
  objectKey: string;
  hash: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  downloadUrl: string;
  status: "uploaded" | "deleted";
  createdAt: number;
  deletedAt: number | null;
  desktopUpdateAsset?: DesktopUpdateAssetInfo;
};

export type DesktopUpdateAssetType = "latest-yml" | "installer" | "blockmap";

export type DesktopUpdateAssetInfo = {
  id: string;
  fileRecordId?: string | null;
  version: string;
  platform: "win32";
  arch: "x64";
  fileType: DesktopUpdateAssetType;
  provider: "qiniu" | "r2";
  bucket: string;
  objectKey: string;
  hash: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  status: "uploaded" | "deleted";
  active: boolean;
  createdAt: number;
  deletedAt: number | null;
  releaseFile?: ReleaseFileInfo | null;
};

export type FileRecordUsageType =
  | "release-package"
  | "desktop-update"
  | "cloud-music"
  | "announcement-image"
  | "app-share-icon"
  | "sidebar-menu-icon"
  | "discover-image"
  | "playlist-cover"
  | "feedback-reply-image"
  | "faq-image"
  | "feedback-image"
  | "account-avatar"
  | "player-theme"
  | "lyric-font"
  | "im-attachment"
  | "update-icon"
  | "update-preview";

export type FileRecordUsageFilter = FileRecordUsageType | "im-image" | "im-file" | "all";

export type FileRecordInfo = {
  id: string;
  usageType: FileRecordUsageType;
  ownerType?: "system" | "user";
  ownerUserId?: string | null;
  ownerSnapshot?: Record<string, unknown>;
  avatarOwner?: { id: string; name: string; current: boolean } | null;
  fileOwner?: { id: string; name: string } | null;
  defaultAvatar?: boolean;
  platform: string;
  version: string;
  assetType: string;
  provider: "qiniu" | "r2";
  bucket: string;
  objectKey: string;
  hash: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  downloadUrl: string;
  status: "uploaded" | "deleted" | "pending";
  referencedBy: string[];
  createdAt: number;
  deletedAt: number | null;
};

export type PaginatedListData<T> = {
  list: T[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type FileRecordListResponse = PaginatedListData<FileRecordInfo>;

export type UpdateHistoryItem = {
  id: string;
  platform: ReleasePlatform;
  version: string;
  updateTime: string;
  forceUpdate: boolean;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[];
  releaseFileId?: string | null;
  releaseFile?: ReleaseFileInfo | null;
  createdAt?: number;
  isCurrent?: boolean;
};

export type UpdateHistoryDeletionPreview = {
  history: UpdateHistoryItem;
  files: FileRecordInfo[];
};

export type UpdateDownloadProxyConfig = {
  enabled: boolean;
  baseUrl: string;
  hasSecret: boolean;
  secretPreview: string;
  ttlSeconds: number;
  ready: boolean;
};

export type SaveUpdateDownloadProxyPayload = {
  enabled: boolean;
  baseUrl: string;
  secret?: string;
  clearSecret?: boolean;
  ttlSeconds: number;
};

export type GatewaySignConfig = {
  secret: string;
  as: string;
};

export type MusicServiceSource = "kw" | "qq" | "soda" | "migu";

export type DesktopUpdaterConfig = {
  enabled: boolean;
  feedBaseUrl: string;
  checkOnStartup: boolean;
  startupDelayMs: number;
};

export type EmailConfig = {
  serviceUrl: string;
  provider: string;
  providers: EmailProviderConfig[];
};

export type EmailProviderConfig = {
  code: string;
  name: string;
};

export type AppConfigJson = {
  availability: {
    appAvailable: boolean;
    unavailableReason: string;
  };
  email: EmailConfig;
  bootstrap: {
    version: string;
    updatedAt: number;
    endpoints: Record<string, string>;
    musicService?: { enabledSources: MusicServiceSource[] };
    gatewaySign?: GatewaySignConfig;
    updater?: {
      desktop?: DesktopUpdaterConfig;
    };
  };
  update: AppUpdatePayload;
  releases: ReleaseConfig;
  agreement: {
    title: string;
    content: string;
    version: number;
  };
  privacy: {
    title: string;
    content: string;
    version: number;
  };
  about: {
    appName: string;
    websiteLabel: string;
    websiteUrl: string;
    description: string;
    team: string;
    copyright: string;
  };
  contact: AnnouncementContent;
  discover: {
    url: string;
    updatedAt: number;
  };
  encryption?: {
    plaintextPaths: string[];
  };
};

export type AppConfigSectionsPayload = Partial<
  Pick<AppConfigJson, "availability" | "email" | "releases" | "agreement" | "privacy" | "about" | "contact" | "discover">
> & { bootstrap?: Partial<AppConfigJson["bootstrap"]> };

export const DEFAULT_PLAINTEXT_PATHS: readonly string[] = [
  "/api/health",
  "/api/config/bootstrap",
  "/api/config/check-update",
  "/api/config/get",
  "/api/config/releases",
  "/api/config/releases/*",
  "/api/config/release-files/*",
  "/api/config/desktop-updates/*",
  "/api/config/download/*",
  "/api/config/discover",
  "/api/config/agreement",
  "/api/config/service-agreement",
  "/api/config/privacy-policy",
  "/api/config/about",
  "/api/config/announcements",
  "/api/analytics/site-visit",
  "/api/feedback",
  "/api/feedback/v2",
  "/discover/*",
  "/uploads/*",
];

export type AnnouncementColorPreset = "neutral" | "primary" | "info" | "success" | "warning" | "danger";
export type AnnouncementColor = AnnouncementColorPreset | (string & {});
export type AnnouncementUrlOpenMode = "browser" | "app";
export type AnnouncementPlatform = "all" | "mobile" | "pc";
export type AnnouncementVersionRule =
  | { mode: "all" }
  | { mode: "current"; versions?: Partial<Record<Exclude<AnnouncementPlatform, "all">, string>> }
  | { mode: "specified"; versions: string[] }
  | { mode: "gte" | "lte"; version: string };

export type AnnouncementGotoAction = ActionBinding;
export type AnnouncementAction = ActionBinding | null;
export type AnnouncementContent = PmDoc;

export type Announcement = {
  id: string;
  content: PmDoc;
  time: string;
  publisher: string;
  confirmText: string;
  showEveryTime?: boolean;
  showGotoButton: boolean;
  enabled: boolean;
  announcementVersion?: number;
  platform?: AnnouncementPlatform;
  versionRule?: AnnouncementVersionRule;
  waitSeconds?: number;
  gotoAction?: AnnouncementGotoAction | null;
};

export type AnnouncementReadUser = {
  id?: string;
  username?: string;
  nickname?: string;
  email?: string;
  phone?: string | null;
  avatarKey?: string;
  avatarUrl?: string;
  vip?: boolean;
  vipExpiresAt?: number | null;
  createdAt?: number;
};

export type AnnouncementReadDevice = {
  id: string;
  platform: "android" | "desktop";
  deviceName?: string;
  brand?: string;
  model?: string;
  hostname?: string;
  osName?: string;
  osVersion?: string;
  sdkVersion?: number;
  appVersion?: string;
  appVersionCode?: number;
  arch?: string;
  firstSeenAt?: number;
  lastActiveAt?: number;
};

export type AnnouncementReadItem = {
  id: string;
  announcementId: string;
  readAt: number;
  createdAt: number;
  user: AnnouncementReadUser | null;
  device: AnnouncementReadDevice;
};

export type AnnouncementReadPage = PaginatedListData<AnnouncementReadItem>;

export type UpdateFormDraft = {
  platform: ReleasePlatform;
  version: string;
  updateTime: string;
  forceUpdate: boolean;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  appName: string;
  appIconUrl: string;
  previewImages: string[];
  platformLabel: string;
  fileSizeText: string;
  available: boolean;
  releaseFileId?: string;
};

export type DeviceInfo = {
  id: string;
  fingerprint: string;
  deviceKind?: "android";
  deviceName: string;
  brand: string;
  model: string;
  osVersion: string;
  sdkVersion: number;
  appVersion: string;
  appVersionCode: number;
  locked: boolean;
  lockEndTime: number | null;
  firstSeenAt: number;
  lastActiveAt: number;
  firstSeenIp: string | null;
  lastSeenIp: string | null;
  lastCountryCode: string | null;
  lastTimezone: string | null;
  lastLocale: string | null;
  extraInfo: Record<string, unknown>;
};

export type DesktopDeviceInfo = {
  id: string;
  fingerprint: string;
  deviceKind?: "desktop";
  deviceName: string;
  hostname: string;
  osName: string;
  osVersion: string;
  platform: string;
  arch: string;
  appVersion: string;
  locked: boolean;
  lockEndTime: number | null;
  firstSeenAt: number;
  lastActiveAt: number;
  firstSeenIp: string | null;
  lastSeenIp: string | null;
  extraInfo: Record<string, unknown>;
};

export type DeviceListResponse = PaginatedListData<DeviceInfo>;

export type DesktopDeviceListResponse = PaginatedListData<DesktopDeviceInfo>;

export type DirectMessageTargetKind = "user" | "android_device" | "desktop_device";

export type AdminDirectMessageItem = {
  id: string;
  targetKind: DirectMessageTargetKind;
  targetId: string;
  content: string;
  createdByAdmin: string;
  createdAt: number;
  read: boolean;
  readAt: number | null;
  readPlatform: "android" | "desktop" | null;
  readDeviceId: string | null;
};

export type AdminDirectMessagePage = PaginatedListData<AdminDirectMessageItem>;

export type DeviceFilter = {
  search?: string;
  locked?: boolean;
  brand?: string;
  platform?: string;
  offset?: number;
  limit?: number;
};

export type AdminUserStats = {
  favoriteSongs: number;
  favoritePlaylists: number;
  userPlaylists: number;
  listeningTracks?: number;
  listeningTotalMs?: number;
};

export type AdminUserRestriction = { accountStatus: "active" | "banned"; banExpiresAt: number | null };

export type AdminUserListItem = AdminUserRestriction & {
  id: string;
  email: string;
  username: string;
  nickname?: string;
  avatar: string;
  avatarKey: string;
  avatarUrl: string;
  vipEnabled: boolean;
  vip: boolean;
  vipExpiresAt: number | null;
  vipLevel?: number;
  isContributor?: boolean;
  contributorSummary?: { activeAccountCount: number; accountCount: number; totalDownloadsEarned: number; level?:number|null; growthValue?:number|null; totalRequestCount?:number|null };
  syncVersion: number;
  syncLogFloor?: number;
  createdAt: number;
  updatedAt: number;
  lastLoginAt: number | null;
  stats: AdminUserStats;
};

export type AdminUserLibraryItem = {
  itemKey: string;
  itemId: string;
  source: string;
  name: string;
  subtitle: string;
  cover: string;
  serverUpdatedAt: number;
  clientUpdatedAt: string;
  deleted?: boolean;
  serverVersion?: number;
  lastDeviceId?: string;
  lastOpId?: string;
  playlistId?: string;
  sortOrder?: number | null;
  durationMs?: number | null;
  listenedMs?: number;
  playCount?: number;
  completedCount?: number;
  firstListenedAt?: number;
  lastListenedAt?: number;
};

export type AdminUserDetail = AdminUserListItem & {
  lastInteractiveLoginAt?: number | null;
  library?: never;
};

export type AdminUserListResponse = PaginatedListData<AdminUserListItem>;

export type AdminUserFilter = {
  keyword?: string;
  offset?: number;
  limit?: number;
};

export type AdminUserLibraryKind = "favoriteSongs" | "favoritePlaylists" | "userPlaylists" | "playlistTracks" | "listeningHistory";
export type AdminUserLibraryStatus = "active" | "deleted" | "all";

export type AdminUserDetailTab = AdminUserLibraryKind | "syncLogs" | "messages";

export type AdminUserLibraryPage = PaginatedListData<AdminUserLibraryItem>;

export type AdminUserSyncLogItem = {
  version: number;
  opId: string;
  deviceId: string;
  itemType: string;
  itemKey: string;
  action: string;
  summary: string;
  payloadJson: string;
  clientUpdatedAt: string;
  serverUpdatedAt: number;
};

export type AdminUserSyncLogsPage = PaginatedListData<AdminUserSyncLogItem> & {
  syncVersion: number;
  syncLogFloor: number;
};

export type AdminUserSyncLogFilter = {
  itemType?: string;
  action?: string;
  deviceId?: string;
  keyword?: string;
  offset?: number;
  limit?: number;
};

export type AdminUserUpdatePayload = {
  username: string;
  nickname?: string;
  email: string;
  vipEnabled: boolean;
  vipExpiresAt: number | null;
  vipLevel?: number;
};

export type BatchVipAssignPayload = {
  userIds: string[];
  action: "grant" | "revoke";
  vipLevel?: number;
  mode?: "duration_days" | "expires_at";
  durationDays?: number;
  expiresAt?: number;
};

export type ShareType = "song" | "playlist";

export type AdminShareSharer = {
  id: string;
  username: string;
  nickname?: string;
  avatarUrl: string;
};

export type AdminShareListItem = {
  uuid: string;
  type: ShareType;
  source: string;
  sourceId: string;
  title: string;
  description: string;
  coverUrl: string;
  sharer: AdminShareSharer;
  createdAt: number;
  updatedAt: number;
  accessCount: number;
  valid: boolean;
  invalidatedAt: number | null;
};

export type AdminShareListResponse = PaginatedListData<AdminShareListItem>;

export type AdminShareFilter = {
  type?: ShareType;
  sharer?: string;
  valid?: "true" | "false" | "all";
  offset?: number;
  limit?: number;
};

/** 反馈类型由后端配置下发，历史记录可能保留已移除的类型值 */
export type FeedbackType = string;

/** `processed` 文案为「已关闭」，历史数据不迁移 */
export type FeedbackStatus = "pending" | "replied" | "processed";

export type FeedbackFormTypeOption = {
  value: string;
  label: string;
  hint: string;
};

export type FeedbackFormConfig = {
  types: FeedbackFormTypeOption[];
  maxDescriptionLength: number;
  maxImageBytes: number;
  maxImages: number;
};

export type AdminFeedbackListItem = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processedAt: string | null;
  remark: string | null;
  hasReply: boolean;
  replyRead: boolean;
  repliedAt: string | null;
  imageCount: number;
  firstImageUrl: string | null;
};

export type AdminFeedbackDetail = AdminFeedbackListItem & {
  device: Record<string, unknown>;
  images: string[];
  replyContent: string | null;
  replyImages: string[];
};

export type AdminFeedbackListResponse = PaginatedListData<AdminFeedbackListItem>;

export type AdminFeedbackFilter = {
  status?: FeedbackStatus;
  type?: FeedbackType;
  hasReply?: boolean;
  keyword?: string;
  offset?: number;
  limit?: number;
};

export type FeedbackReplyPayload = {
  content: string;
  imageFileIds: string[];
};

export type WebsiteRecordType = "visit" | "download";

export type AdminWebsiteVisitListItem = {
  id: string;
  domain: string;
  visitDay: string;
  path: string;
  referrer: string;
  ipAddress: string;
  language: string;
  screenWidth: number;
  screenHeight: number;
  createdAt: number;
};

export type AdminWebsiteVisitDetail = AdminWebsiteVisitListItem & {
  visitorHash: string;
  userAgent: string;
  timezone: string;
};

export type AdminWebsiteDownloadListItem = {
  id: string;
  domain: string;
  downloadDay: string;
  platform: "android" | "desktop";
  version: string;
  fileRecordId: string | null;
  ipAddress: string;
  createdAt: number;
};

export type AdminWebsiteDownloadDetail = AdminWebsiteDownloadListItem & {
  referrer: string;
  userAgent: string;
};

export type AdminWebsiteVisitListResponse = PaginatedListData<AdminWebsiteVisitListItem>;

export type AdminWebsiteDownloadListResponse = PaginatedListData<AdminWebsiteDownloadListItem>;

export type FaultReportStatus = "pending" | "processed";
export type FaultReportScene = "play_url" | "desktop_network" | "app_crash";
export type FaultReportPlatform = "android" | "desktop";

export type FaultReportLog = {
  clientLogId: string;
  occurredAt: number;
  scene: FaultReportScene;
  failureType: string;
  methodName: string;
  requestMethod: string;
  requestUrl: string;
  requestParamsJson: string;
  nonceId: string;
  responseCode: number | null;
  responseBody: string;
  resolvedUrl: string;
  errorType: string;
  errorMessage: string;
  stackTrace: string;
  songSource: string;
  songId: string;
  quality: string;
};

export type AdminFaultReportListItem = {
  id: string;
  userId: string | null;
  scene: FaultReportScene;
  platform: FaultReportPlatform;
  arch: string;
  appVersion: string;
  appVersionCode: number;
  osVersion: string;
  sdkInt: number;
  brand: string;
  model: string;
  networkType: string;
  logCount: number;
  status: FaultReportStatus;
  createdAt: number;
  processedAt: number | null;
};

export type AdminFaultReportDetail = AdminFaultReportListItem & { logs: FaultReportLog[] };
export type AdminFaultReportListResponse = PaginatedListData<AdminFaultReportListItem>;
export type AdminFaultReportFilter = {
  status?: FaultReportStatus;
  scene?: FaultReportScene;
  keyword?: string;
  offset?: number;
  limit?: number;
};

export type PisaAdminExport = AppConfigJson & {
  announcements: Announcement[];
};

export type VerificationCodeChannel = "email" | "phone";
export type VerificationCodePurpose = "register" | "login" | "profile_email" | "profile_phone" | "reset_password";
export type VerificationCodeStatus = "sent" | "verified" | "expired" | "failed";

export type VerificationCodeRecord = {
  id: string;
  channel: VerificationCodeChannel;
  target: string;
  purpose: VerificationCodePurpose;
  code: string;
  userId: string | null;
  user: {
    id: string;
    username: string;
    nickname?: string;
    email: string;
    avatarUrl?: string;
  } | null;
  deviceId: string;
  clientIp: string;
  userAgent: string;
  status: VerificationCodeStatus;
  errorMessage: string;
  createdAt: number;
  expiresAt: number;
  verifiedAt: number | null;
};

export type VerificationCodeListResponse = PaginatedListData<VerificationCodeRecord>;

export type VerificationCodeFilter = {
  channel?: string;
  purpose?: string;
  status?: string;
  keyword?: string;
  offset?: number;
  limit?: number;
};
