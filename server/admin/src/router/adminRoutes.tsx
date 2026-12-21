import { LEGACY_ADMIN_PAGE_TABS, legacyRuntimeConfigTarget } from "./adminPageTabs";

export type AdminRouteKey =
  | "dashboard"
  | "interfaceManagement"
  | "apiDocs"
  | "tasks"
  | "users"
  | "benefitGrants"
  | "verificationCodes"
  | "listeningLevels"
  | "downloadPermissions"
  | "downloadQuota"
  | "devices"
  | "imInbox"
  | "musicSources"
  | "musicCredentials"
  | "musicCredentialPool"
  | "musicCache"
  | "musicLinkLogs"
  | "playbackSourceTraces"
  | "cloudMusic"
  | "files"
  | "qualityCatalog"
  | "shares"
  | "listenTogether"
  | "update"
  | "announcements"
  | "notifications"
  | "faqs"
  | "content"
  | "appShare"
  | "sidebarMenus"
  | "playerThemes"
  | "lyricFonts"
  | "businessPages"
  | "redemptionCodes"
  | "checkin"
  | "websiteRecords"
  | "appShareRecords"
  | "songDownloads"
  | "extraQuotaLedger"
  | "feedback"
  | "faultReports"
  | "systemBasics"
  | "systemAvailability"
  | "systemEmail"
  | "systemBootstrap"
  | "h5ApiProxy"
  | "systemFeedbackForm"
  | "systemDiscover"
  | "systemGateway"
  | "encryption"
  | "decryptTool"
  | "scheduledTasks"
  | "dynamicConfig"
  | "runtimeConfig"
  | "systemLogs"
  | "authConfig"
  | "websiteRateLimit"
  | "systemSync"
  | "systemIm"
  | "systemRequestCache"
  | "systemNodes"
  | "systemStorage"
  | "databaseMigration"
  | "clientLogOverview"
  | "clientDiagnosticLogs"
  | "clientFaultDiagnostics"
  | "clientLogBatches"
  | "clientLogConfig";

export type AdminRouteGroupKey =
  | "account_group"
  | "content_group"
  | "operation_group"
  | "analytics_group"
  | "client_logs_group"
  | "system_group";

export type AdminSubGroupKey =
  | "account_identity"
  | "account_permission"
  | "content_assets"
  | "content_interaction"
  | "operation_publish"
  | "operation_display"
  | "operation_growth"
  | "analytics_traffic"
  | "analytics_download"
  | "analytics_feedback"
  | "client_logs_manage"
  | "system_app"
  | "system_gateway";

export type AdminRouteItem = {
  key: AdminRouteKey;
  path: string;
  title: string;
  groupKey?: AdminRouteGroupKey;
  subGroupKey?: AdminSubGroupKey;
  groupTitle?: string;
  subGroupTitle?: string;
  hideGlobalActions?: boolean;
};

export const GROUP_TITLE_MAP: Record<AdminRouteGroupKey, string> = {
  account_group: "用户与账号",
  content_group: "内容与资源",
  operation_group: "运营与增长",
  analytics_group: "数据与监测",
  client_logs_group: "客户端日志",
  system_group: "系统与安全",
};

export const SUBGROUP_TITLE_MAP: Record<AdminSubGroupKey, string> = {
  account_identity: "账号治理",
  account_permission: "权限与配额",
  content_assets: "资源与文件",
  content_interaction: "互动与治理",
  operation_publish: "发布与内容",
  operation_display: "客户端展示",
  operation_growth: "增长活动",
  analytics_traffic: "访问与推广",
  analytics_download: "下载与使用",
  analytics_feedback: "反馈与故障",
  client_logs_manage: "日志与诊断",
  system_app: "应用基础",
  system_gateway: "安全配置",
};

export const ADMIN_GROUP_KEYS: AdminRouteGroupKey[] = [
  "account_group",
  "content_group",
  "operation_group",
  "analytics_group",
  "client_logs_group",
  "system_group",
];

export const ADMIN_SUBGROUP_KEYS: AdminSubGroupKey[] = [
  "account_identity",
  "account_permission",
  "content_assets",
  "content_interaction",
  "operation_publish",
  "operation_display",
  "operation_growth",
  "analytics_traffic",
  "analytics_download",
  "analytics_feedback",
  "client_logs_manage",
  "system_app",
  "system_gateway",
];

export const ADMIN_ROUTES: AdminRouteItem[] = [
  { key: "dashboard", path: "/dashboard", title: "仪表盘", hideGlobalActions: true },
  { key: "interfaceManagement", path: "/interface-management", title: "接口管理", hideGlobalActions: true },
  { key: "apiDocs", path: "/api-docs", title: "接口文档", hideGlobalActions: true },
  { key: "tasks", path: "/tasks", title: "任务中心", hideGlobalActions: true },
  { key: "scheduledTasks", path: "/scheduled-tasks", title: "定时任务" },
  { key: "files", path: "/files", title: "文件管理", hideGlobalActions: true },
  { key: "imInbox", path: "/im-inbox", title: "联系作者", hideGlobalActions: true },
  { key: "qualityCatalog", path: "/quality-catalog", title: "音质目录", hideGlobalActions: true },

  {
    key: "users",
    path: "/users",
    title: "用户管理",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
    hideGlobalActions: true,
  },
  {
    key: "devices",
    path: "/devices",
    title: "设备管理",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
    hideGlobalActions: true,
  },
  {
    key: "verificationCodes",
    path: "/verification-codes",
    title: "验证码记录",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
    hideGlobalActions: true,
  },
  {
    key: "listeningLevels",
    path: "/listening-levels",
    title: "听歌等级",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
    hideGlobalActions: true,
  },
  {
    key: "downloadQuota",
    path: "/download-quota",
    title: "播放与下载",
    groupKey: "account_group",
    subGroupKey: "account_permission",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_permission,
    hideGlobalActions: true,
  },
  {
    key: "musicSources",
    path: "/music-sources",
    title: "音源配置",
    groupKey: "account_group",
    subGroupKey: "account_permission",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_permission,
    hideGlobalActions: true,
  },

  {
    key: "musicCredentials",
    path: "/music-credentials",
    title: "音源凭据",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "musicCredentialPool",
    path: "/music-credential-pool",
    title: "萤火计划",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "musicCache",
    path: "/music-cache",
    title: "缓存管理",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "musicLinkLogs",
    path: "/music-link-logs",
    title: "取链日志",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "playbackSourceTraces",
    path: "/playback-source-traces",
    title: "换源日志",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "cloudMusic",
    path: "/cloud-music",
    title: "网盘音乐",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
    hideGlobalActions: true,
  },
  {
    key: "shares",
    path: "/shares",
    title: "分享管理",
    groupKey: "content_group",
    subGroupKey: "content_interaction",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_interaction,
    hideGlobalActions: true,
  },
  {
    key: "listenTogether",
    path: "/listen-together",
    title: "一起听管理",
    groupKey: "content_group",
    subGroupKey: "content_interaction",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_interaction,
    hideGlobalActions: true,
  },

  {
    key: "update",
    path: "/updates",
    title: "版本发布",
    groupKey: "operation_group",
    subGroupKey: "operation_publish",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_publish,
  },
  {
    key: "announcements",
    path: "/announcements",
    title: "公告管理",
    groupKey: "operation_group",
    subGroupKey: "operation_publish",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_publish,
    hideGlobalActions: true,
  },
  {
    key: "notifications",
    path: "/notifications",
    title: "通知中心",
    groupKey: "operation_group",
    subGroupKey: "operation_publish",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_publish,
    hideGlobalActions: true,
  },
  {
    key: "faqs", path: "/faqs", title: "常见问题", groupKey: "operation_group", subGroupKey: "operation_publish",
    groupTitle: GROUP_TITLE_MAP.operation_group, subGroupTitle: SUBGROUP_TITLE_MAP.operation_publish, hideGlobalActions: true,
  },
  {
    key: "content",
    path: "/content",
    title: "内容与协议",
    groupKey: "operation_group",
    subGroupKey: "operation_publish",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_publish,
    hideGlobalActions: true,
  },
  {
    key: "sidebarMenus",
    path: "/sidebar-menus",
    title: "侧栏菜单",
    groupKey: "operation_group",
    subGroupKey: "operation_display",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_display,
    hideGlobalActions: true,
  },
  { key: "playerThemes", path: "/player-themes", title: "播放器主题", groupKey: "operation_group", subGroupKey: "operation_display", groupTitle: GROUP_TITLE_MAP.operation_group, subGroupTitle: SUBGROUP_TITLE_MAP.operation_display, hideGlobalActions: true },
  { key: "lyricFonts", path: "/lyric-fonts", title: "歌词字体", groupKey: "operation_group", subGroupKey: "operation_display", groupTitle: GROUP_TITLE_MAP.operation_group, subGroupTitle: SUBGROUP_TITLE_MAP.operation_display, hideGlobalActions: true },
  {
    key: "businessPages",
    path: "/business-pages",
    title: "H5配置",
    groupKey: "operation_group",
    subGroupKey: "operation_display",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_display,
    hideGlobalActions: true,
  },
  {
    key: "systemDiscover",
    path: "/discover-config",
    title: "发现页配置",
    groupKey: "operation_group",
    subGroupKey: "operation_display",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_display,
    hideGlobalActions: true,
  },
  {
    key: "redemptionCodes",
    path: "/redemption-codes",
    title: "兑换码管理",
    groupKey: "operation_group",
    subGroupKey: "operation_growth",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_growth,
    hideGlobalActions: true,
  },
  {
    key: "checkin",
    path: "/checkin",
    title: "签到管理",
    groupKey: "operation_group",
    subGroupKey: "operation_growth",
    groupTitle: GROUP_TITLE_MAP.operation_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.operation_growth,
    hideGlobalActions: true,
  },

  {
    key: "websiteRecords",
    path: "/website-records",
    title: "官网记录",
    groupKey: "analytics_group",
    subGroupKey: "analytics_traffic",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_traffic,
    hideGlobalActions: true,
  },
  {
    key: "appShareRecords",
    path: "/app-share-records",
    title: "分享记录",
    groupKey: "analytics_group",
    subGroupKey: "analytics_traffic",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_traffic,
    hideGlobalActions: true,
  },
  {
    key: "feedback",
    path: "/feedback",
    title: "反馈管理",
    groupKey: "analytics_group",
    subGroupKey: "analytics_feedback",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_feedback,
    hideGlobalActions: true,
  },
  {
    key: "faultReports",
    path: "/fault-reports",
    title: "故障管理",
    groupKey: "analytics_group",
    subGroupKey: "analytics_feedback",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_feedback,
    hideGlobalActions: true,
  },

  {
    key: "clientLogOverview",
    path: "/client-logs/overview",
    title: "日志概览",
    groupKey: "client_logs_group",
    subGroupKey: "client_logs_manage",
    groupTitle: GROUP_TITLE_MAP.client_logs_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.client_logs_manage,
    hideGlobalActions: true,
  },
  {
    key: "clientDiagnosticLogs",
    path: "/client-logs/diagnostics",
    title: "诊断日志",
    groupKey: "client_logs_group",
    subGroupKey: "client_logs_manage",
    groupTitle: GROUP_TITLE_MAP.client_logs_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.client_logs_manage,
    hideGlobalActions: true,
  },
  {
    key: "clientFaultDiagnostics",
    path: "/client-logs/faults",
    title: "故障诊断",
    groupKey: "client_logs_group",
    subGroupKey: "client_logs_manage",
    groupTitle: GROUP_TITLE_MAP.client_logs_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.client_logs_manage,
    hideGlobalActions: true,
  },
  {
    key: "clientLogBatches",
    path: "/client-logs/batches",
    title: "上报记录",
    groupKey: "client_logs_group",
    subGroupKey: "client_logs_manage",
    groupTitle: GROUP_TITLE_MAP.client_logs_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.client_logs_manage,
    hideGlobalActions: true,
  },
  {
    key: "clientLogConfig",
    path: "/client-logs/config",
    title: "日志配置",
    groupKey: "client_logs_group",
    subGroupKey: "client_logs_manage",
    groupTitle: GROUP_TITLE_MAP.client_logs_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.client_logs_manage,
    hideGlobalActions: true,
  },

  {
    key: "systemBasics",
    path: "/system/basic",
    title: "基础配置",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemStorage",
    path: "/system/storage",
    title: "对象存储",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemNodes",
    path: "/system/nodes",
    title: "节点管理",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "databaseMigration",
    path: "/database-migration",
    title: "数据库管理",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "dynamicConfig",
    path: "/dynamic-configs",
    title: "动态配置",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemGateway",
    path: "/system/gateway",
    title: "网关与端点",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
  {
    key: "systemLogs",
    path: "/system/logs",
    title: "系统日志",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
  {
    key: "authConfig",
    path: "/system/auth",
    title: "认证配置",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
  {
    key: "websiteRateLimit",
    path: "/system/website-rate-limit",
    title: "官网限流",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
  {
    key: "encryption",
    path: "/encryption",
    title: "加密白名单",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
];

export function findAdminRouteByPath(pathname: string, search = pathname.includes("?") ? pathname.slice(pathname.indexOf("?")) : ""): AdminRouteItem | undefined {
  const cleanPath = pathname.split("?")[0].replace(/\/$/, "");
  if (cleanPath === "/runtime-config") return findAdminRouteByKey(legacyRuntimeConfigTarget(search).key);
  const legacy = LEGACY_ADMIN_PAGE_TABS.find(item => item.path === cleanPath);
  return ADMIN_ROUTES.find((r) => r.path === cleanPath || r.key === legacy?.parent || (cleanPath === "" && r.path === "/dashboard"));
}

export function findAdminRouteByKey(key: string): AdminRouteItem | undefined {
  return ADMIN_ROUTES.find((r) => r.key === key);
}
