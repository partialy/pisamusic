export type DownloadPermissionMode = "inherit" | "allow" | "deny";

export type UserPermissionStats = {
  totalUsers: number;
  overrideCount: number;
  allowCount: number;
  denyCount: number;
};

export type UserPermissionGlobalSummary = {
  downloadDefaultEnabled: boolean;
  stats: UserPermissionStats;
};

export type AdminUserPermissionItem = {
  userId: string;
  username: string;
  email: string;
  phone: string | null;
  vipActive: boolean;
  vipLevel: number;
  downloadMode: DownloadPermissionMode;
  effectiveDownloadEnabled: boolean;
  remark: string;
  updatedAt: number | null;
};

export type BatchUpdateUserPermissionsResult = {
  updatedCount: number;
  skippedIds: string[];
  global: UserPermissionGlobalSummary;
};
