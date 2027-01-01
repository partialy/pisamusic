import type { Announcement, AnnouncementContent } from "../../src/types/announcement";
import type { AccountAuthResult } from "../../src/types/account";
import type { DirectMessageUnreadPage } from "../../src/types/directMessage";
import type { PublicSidebarMenuConfig } from "../../src/types/sidebarMenu";

export type ApiResponse<T> = {
  msg: string;
  code: number;
  data: T | null;
  success: boolean;
  errorKey?: string;
  retryAfterSeconds?: number;
};

export type GatewaySignConfig = {
  secret: string;
  as: string;
};

export type BootstrapBatchDownloadConfig = {
  standardMax: number;
  vipLevelMax: Record<string, number>;
};

import type {
  BootstrapUserPermissions as RuntimeBootstrapUserPermissions,
  BootstrapVipPrivileges,
  PermissionModuleKey,
} from "../../src/musicQuality/musicSourceRuntime";

export type BootstrapUserPermissions = RuntimeBootstrapUserPermissions;

export type BootstrapMusicQuality = {
  key: string;
  value: string;
  label: string;
  rank: number;
  downloadable: boolean;
};

export type BootstrapMusicSource = {
  enabled: boolean;
  trial: boolean;
  capabilities?: string[];
  serviceBaseUrl?: string | null;
  endpointConfigured?: boolean;
  trialLabel?: string | null;
};

export type BootstrapKuwoRoutes = {
  legacySearch: boolean;
  musicServiceSearch: boolean;
  playbackRoute?: string | null;
};

export type BootstrapMusicSources = {
  apiRouteMode?: "direct" | "proxy";
  apiRouteRevision?: number;
  sources?: Record<string, BootstrapMusicSource>;
  kuwo?: BootstrapKuwoRoutes | null;
  qualities?: Record<string, BootstrapMusicQuality[]>;
};

export type BootstrapMusicService = {
  enabledSources?: string[];
};

export type BootstrapPlaybackQuality = {
  nonVipQualityCount?: number;
  lowestQualityRouteEnabled?: boolean;
  wyRealIp?: string;
};

export type BootstrapPlaybackSourceFallbackRule = {
  enabled: boolean;
  mode: "prefer" | "failure";
  sources: string[];
  sourcesWithKgLite?: string[];
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

export type BootstrapPlaybackSourceFallback = {
  schemaVersion: number;
  revision: number;
  rules?: Record<string, BootstrapPlaybackSourceFallbackRule>;
};

export type UserPermissionsRefreshData = {
  policyRevision?: number;
  playEnabled?: boolean;
  playbackQuality?: BootstrapPlaybackQuality;
  playbackSourceFallback?: BootstrapPlaybackSourceFallback;
  downloadEnabled: boolean;
  modules?: Partial<Record<PermissionModuleKey, boolean>>;
  vipPrivileges?: BootstrapVipPrivileges;
  musicSources?: BootstrapMusicSources;
};

export type ClientRequestCachePolicy = {
  enabled?: boolean;
  yixiEnabled?: boolean;
  dailyEnabled?: boolean;
  staleOnError?: boolean;
  epoch?: number;
  yixiDiskMb?: number;
  cleanupIntervalMin?: number;
  tierTtlSec?: Record<string, number>;
  ttlSec?: Record<string, number>;
  sourceTtlSec?: Record<string, number>;
};

export type BootstrapConfig = {
  loggingPolicy?: unknown;
  clientRequestCache?: ClientRequestCachePolicy;
  playbackQuality?: BootstrapPlaybackQuality;
  playbackSourceFallback?: BootstrapPlaybackSourceFallback;
  downloadProtocolVersion?: number;
  version: string;
  updatedAt: number;
  endpoints: Record<string, string>;
  musicService?: BootstrapMusicService;
  musicSources?: BootstrapMusicSources;
  batchDownload?: BootstrapBatchDownloadConfig;
  userPermissions?: BootstrapUserPermissions;
  gatewaySign?: GatewaySignConfig;
  updater?: {
    desktop?: {
      enabled: boolean;
      feedBaseUrl: string;
      checkOnStartup: boolean;
      startupDelayMs: number;
      backupDownloadAvailable?: boolean;
      backupFeedBaseUrl?: string;
    };
  };
};

export type { Announcement };

export type AnnouncementReadResult = {
  announcementId: string;
  readAt: number;
  recorded: boolean;
};

export type AboutInfo = {
  appName: string;
  websiteLabel: string;
  websiteUrl: string;
  description: string;
  team: string;
  copyright: string;
  contact?: AnnouncementContent;
  agreement?: TextContentConfig;
  privacy?: TextContentConfig;
};

export type TextContentConfig = {
  title: string;
  content: string;
  version: number;
};

export type FeedbackImagePayload = {
  name: string;
  type: string;
  size: number;
  data: ArrayBuffer;
};

/** 反馈类型由后端配置下发，历史记录可能保留已移除的类型值 */
export type FeedbackType = string;
/** `processed` 文案为「已关闭」 */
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

export type FeedbackPayload = {
  includeDiagnosticLogs?: boolean;
  feedback_type: FeedbackType;
  description: string;
  remark?: string;
  device?: Record<string, unknown>;
  images?: FeedbackImagePayload[];
};

export type ClientFeedbackItem = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processedAt: string | null;
  remark: string | null;
  replyContent: string | null;
  replyImages: string[];
  repliedAt: string | null;
  replyRead: boolean;
  imageCount: number;
  firstImageUrl: string | null;
  images: string[];
};

export type UnreadFeedbackReplyItem = {
  id: string;
  feedbackType: FeedbackType;
  replyPreview: string;
  repliedAt: string;
};

export type UnreadFeedbackReplies = {
  total: number;
  limit: number;
  items: UnreadFeedbackReplyItem[];
};

export type FeedbackRepliesMarkReadPayload = {
  all?: boolean;
  ids?: string[];
};

export type ClientFeedbackListResult = {
  list: ClientFeedbackItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type RuntimeEndpoints = {
  kgServer: string;
  wyServer: string;
  kwServer: string;
  kgProxy: string;
  wyProxy: string;
  kwProxy: string;
};

export type DesktopDeviceReportRequest = {
  clientId: string;
  hardwareId?: string;
  osMachineId?: string;
  installationId?: string;
  identityPublicKey?: string;
  identityChallenge?: string;
  identitySignature?: string;
  deviceName: string;
  hostname: string;
  osName: string;
  osVersion: string;
  platform: string;
  arch: string;
  appVersion: string;
  extras?: Record<string, unknown>;
};

export type DesktopDeviceReportResult = {
  id: string;
  messageToken: string;
  identityChallenge?: string;
  instanceId?: string;
  locked: boolean;
  lockEndTime: number | null;
  lastActiveAt: number;
  firstSeenAt: number;
};

export type StartupServiceState = {
  localMode: boolean;
  reason: string;
  deviceId: string;
  accountBanMessage?: string;
};

export type DesktopReleaseInfo = {
  latestVersion: string;
  updateTime: string;
  forceUpdate: boolean;
  minSupportedVersion?: string | null;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[] | null;
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
  platformLabel?: string;
  fileSizeText?: string;
  available?: boolean;
  backupDownloadAvailable?: boolean;
  backupDownloadUrl?: string;
  backupDownloadResolveUrl?: string;
};

export type DesktopStartupAgreement = {
  version: number;
  acceptedUpToDate: boolean;
  title: string;
  content: string;
};

export type DesktopStartupResult = {
  serverTime?: number;
  bootstrap: BootstrapConfig;
  userPermissions?: BootstrapUserPermissions;
  update: DesktopReleaseInfo | null;
  agreement: DesktopStartupAgreement;
  device: DesktopDeviceReportResult;
  announcements: Announcement[];
  account: {
    status: "none" | "refreshed" | "expired";
    session: AccountAuthResult | null;
    restriction?: { reason: "ACCOUNT_BANNED"; banExpiresAt: number | null };
  };
  unreadMessages: DirectMessageUnreadPage;
  unreadFeedbackReplies?: UnreadFeedbackReplies;
  notifications?: { unreadCount: number; latestAt: number | null };
  sidebarMenu?: PublicSidebarMenuConfig;
};
