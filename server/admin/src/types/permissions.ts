export type PermissionMode = "inherit" | "allow" | "deny";

export type PermissionPageKey =
  | "cloud_music"
  | "song_recognition"
  | "firefly"
  | "kl_auto"
  | "contact_author"
  | "custom_source"
  | "listen_together";

export type PermissionFeatureKey =
  | "checkin"
  | "redemption"
  | "feedback"
  | "qa_interaction"
  | "music_share"
  | "cloud_sync";

export type PermissionModuleKey = PermissionPageKey | PermissionFeatureKey;
export type UserPermissionTargetKey = "play" | "download" | PermissionModuleKey;

export type AccessPolicyDefaults = {
  schemaVersion: 1;
  revision: number;
  core: {
    play: boolean;
    download: boolean;
    nonVipFreePlaybackQuality: boolean;
  };
  modules: Record<PermissionModuleKey, boolean>;
};

export type VipAccessPolicy = {
  schemaVersion: 1;
  revision: number;
  allowUnrestrictedPlaybackQuality: boolean;
  allowBypassPlaybackFallback: boolean;
  allowBypassDownloadFallback: boolean;
  allowBypassDailyHardLimit: boolean;
  allowBypassDeviceQuota: boolean;
  allowOverrideUserPlaybackDownloadDeny: boolean;
};

export type PermissionStats = {
  totalUsers: number;
  overrideCount: number;
  allowCount: number;
  denyCount: number;
  bannedCount?: number;
};

export type AdminPermissionPoliciesPayload = {
  defaults: AccessPolicyDefaults;
  vip: VipAccessPolicy;
  stats: PermissionStats;
};

export type PermissionEffectiveSource = "banned" | "vip" | "allow" | "deny" | "default";

export type PermissionEffectiveState = {
  allowed: boolean;
  source: PermissionEffectiveSource;
};

export type AdminUserPermissionRow = {
  userId: string;
  username: string;
  nickname: string;
  email: string;
  phone: string | null;
  accountStatus: "active" | "banned";
  banExpiresAt: number | null;
  vipActive: boolean;
  vipLevel: number;
  playMode: PermissionMode;
  downloadMode: PermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  effectivePlay: PermissionEffectiveState;
  effectiveDownload: PermissionEffectiveState;
  effectiveDownloadEnabled: boolean;
  remark: string;
  updatedAt: number | null;
};

export type AdminUserPermissionDetail = AdminUserPermissionRow & {
  vipExpiresAt: number | null;
  effectiveModules: Record<PermissionModuleKey, PermissionEffectiveState>;
  imMuted: boolean;
  imMutedUntil: number | null;
  quotaOverrideEnabled: boolean;
};
