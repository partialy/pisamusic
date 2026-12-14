export type DashboardDailyPoint = {
  date: string;
  newUsers: number;
  totalUsers: number;
  newAndroidDevices: number;
  newDesktopDevices: number;
  totalDevices: number;
  activeAndroidDevices: number;
  activeDesktopDevices: number;
  activeUsers: number;
  siteVisits: number;
  sitePageViews: number;
  androidDownloads: number;
  desktopDownloads: number;
  songDownloads: number;
};

export type DashboardNamedValue = {
  name: string;
  value: number;
};

export type DashboardCredentialPoolItem = {
  source: string;
  healthy: number;
  enabled: number;
  invalid: number;
  total: number;
};

export type DashboardMusicLinkSourceItem = {
  source: string;
  requests: number;
  hits: number;
  hitRate: number | null;
};

export type DashboardRangeDays = 7 | 30 | 90;
export const DASHBOARD_RANGE_DAYS: readonly DashboardRangeDays[] = [7, 30, 90];

export type AdminDashboardSummary = {
  // 注册与累计
  totalUsers: number;
  newUsersToday: number;
  newUsersYesterday: number;
  newUsers7d: number;
  loggedInUsers7d: number;
  totalDevices: number;
  androidDevices: number;
  desktopDevices: number;
  newAndroidDevicesToday: number;
  newDesktopDevicesToday: number;
  newDevicesToday: number;
  newAndroidDevicesYesterday: number;
  newDesktopDevicesYesterday: number;
  newDevicesYesterday: number;

  // 活跃
  activeAndroidDevicesToday: number;
  activeDesktopDevicesToday: number;
  activeDevicesToday: number;
  activeUsersToday: number;
  activeAndroidDevicesYesterday: number;
  activeDesktopDevicesYesterday: number;
  activeDevicesYesterday: number;
  activeUsersYesterday: number;
  activeDevices7d: number;
  activeDevicesRange: number;
  activeUsersRange: number;

  // 官网访客与安装包下载
  siteVisitsToday: number;
  siteVisitsYesterday: number;
  siteVisits7d: number;
  siteVisitsRange: number;
  sitePageViewsToday: number;
  sitePageViewsYesterday: number;
  sitePageViewsRange: number;
  androidDownloadsToday: number;
  desktopDownloadsToday: number;
  downloadsToday: number;
  androidDownloadsYesterday: number;
  desktopDownloadsYesterday: number;
  downloadsYesterday: number;
  downloads7d: number;
  downloadsRange: number;
  downloadConversion7d: number;
  downloadConversionRange: number;

  // 待办与运维健康
  pendingFeedback: number;
  pendingFaultReports: number;
  pendingCloudMusic: number;
  pendingQaQuestions: number;
  pendingCredentialSubmissions: number;
  crashes24h: number;
  failedScheduledTasks: number;
  totalScheduledTasks: number;
  todayCheckins: number;
  onlineListenRooms: number;
  onlineListenPeople: number;
  activeVipUsers: number;
  contributorCount: number;
  validShares: number;
  shareAccesses: number;
  syncedLibraryItems: number;
  uploadedFiles: number;
  uploadedFileBytes: number;

  // 音乐业务
  songDownloadsToday: number;
  songDownloadsYesterday: number;
  songDownloadsRange: number;
  musicLinkRequestsToday: number;
  musicLinkHitsToday: number;
  musicLinkHitRateToday: number | null;
};

export type AdminDashboardDistributions = {
  devicePlatforms: DashboardNamedValue[];
  androidVersions: DashboardNamedValue[];
  desktopVersions: DashboardNamedValue[];
  downloadsByPlatform: DashboardNamedValue[];
};

export type AdminDashboardData = {
  rangeDays: DashboardRangeDays;
  timezone: "Asia/Shanghai";
  generatedAt: number;
  summary: AdminDashboardSummary;
  daily: DashboardDailyPoint[];
  distributions: AdminDashboardDistributions;
  credentialPool: DashboardCredentialPoolItem[];
  musicLinkBySource: DashboardMusicLinkSourceItem[];
};
