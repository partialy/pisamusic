import type { Announcement } from "../../src/types/announcement";
import type { AccountAuthResult } from "../../src/types/account";
import type { DirectMessageUnreadPage } from "../../src/types/directMessage";
import type { PublicSidebarMenuConfig } from "../../src/types/sidebarMenu";

export type ApiResponse<T> = {
  msg: string;
  code: number;
  data: T | null;
  success: boolean;
};

export type GatewaySignConfig = {
  secret: string;
  as: string;
};

export type BootstrapBatchDownloadConfig = {
  standardMax: number;
  vipLevelMax: Record<string, number>;
};

export type BootstrapUserPermissions = {
  downloadEnabled: boolean;
};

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
  trialLabel?: string | null;
};

export type BootstrapKuwoRoutes = {
  legacySearch: boolean;
  musicServiceSearch: boolean;
  playbackRoute?: string | null;
};

export type BootstrapMusicSources = {
  sources?: Record<string, BootstrapMusicSource>;
  kuwo?: BootstrapKuwoRoutes | null;
  qualities?: Record<string, BootstrapMusicQuality[]>;
};

export type BootstrapMusicService = {
  enabledSources?: string[];
};

export type UserPermissionsRefreshData = {
  downloadEnabled: boolean;
  musicSources?: BootstrapMusicSources;
};

export type BootstrapConfig = {
  version: string;
  updatedAt: number;
  endpoints: Record<string, string>;
  musicService?: BootstrapMusicService;
  musicSources?: BootstrapMusicSources;
  musicLinkProxy?: { desktop?: string[] };
  musicLinkDownload?: { desktop?: string[] };
  batchDownload?: BootstrapBatchDownloadConfig;
  userPermissions?: BootstrapUserPermissions;
  gatewaySign?: GatewaySignConfig;
  updater?: {
    desktop?: {
      enabled: boolean;
      feedBaseUrl: string;
      checkOnStartup: boolean;
      startupDelayMs: number;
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

export type FeedbackType = "bug" | "suggestion" | "account" | "other";
export type FeedbackStatus = "pending" | "processed";

export type FeedbackPayload = {
  feedback_type: FeedbackType;
  description: string;
  contact?: string;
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
  imageCount: number;
  firstImageUrl: string | null;
  images: string[];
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
  locked: boolean;
  lockEndTime: number | null;
  lastActiveAt: number;
  firstSeenAt: number;
};

export type StartupServiceState = {
  localMode: boolean;
  reason: string;
  deviceId: string;
};

export type DesktopReleaseInfo = {
  latestVersion: string;
  updateTime: string;
  forceUpdate: boolean;
  downloadUrl: string;
  officialUrl: string;
  updateContent: string;
  platformLabel?: string;
  fileSizeText?: string;
  available?: boolean;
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
  };
  unreadMessages: DirectMessageUnreadPage;
  sidebarMenu?: PublicSidebarMenuConfig;
};
