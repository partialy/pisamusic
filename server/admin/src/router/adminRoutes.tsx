export type AdminRouteKey =
  | "dashboard"
  | "apiDocs"
  | "tasks"
  | "users"
  | "userAssets"
  | "vipOperations"
  | "verificationCodes"
  | "listeningLevels"
  | "downloadPermissions"
  | "downloadQuota"
  | "devices"
  | "messages"
  | "musicSources"
  | "musicCredentials"
  | "musicCache"
  | "musicLinkLogs"
  | "cloudMusic"
  | "files"
  | "shares"
  | "listenTogether"
  | "update"
  | "announcements"
  | "faqs"
  | "content"
  | "appShare"
  | "sidebarMenus"
  | "businessPages"
  | "redemptionCodes"
  | "checkin"
  | "websiteRecords"
  | "appShareRecords"
  | "songDownloads"
  | "feedback"
  | "faultReports"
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
  | "databaseMigration";

export type AdminRouteGroupKey =
  | "account_group"
  | "content_group"
  | "operation_group"
  | "analytics_group"
  | "system_group";

export type AdminSubGroupKey =
  | "account_identity"
  | "account_permission"
  | "account_device"
  | "content_assets"
  | "content_interaction"
  | "operation_publish"
  | "operation_display"
  | "operation_growth"
  | "analytics_traffic"
  | "analytics_download"
  | "analytics_feedback"
  | "system_app"
  | "system_gateway"
  | "system_runtime";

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
  system_group: "系统与安全",
};

export const SUBGROUP_TITLE_MAP: Record<AdminSubGroupKey, string> = {
  account_identity: "账号治理",
  account_permission: "权限与配额",
  account_device: "设备与消息",
  content_assets: "资源与文件",
  content_interaction: "互动与治理",
  operation_publish: "发布与内容",
  operation_display: "客户端展示",
  operation_growth: "增长活动",
  analytics_traffic: "访问与推广",
  analytics_download: "下载与使用",
  analytics_feedback: "反馈与故障",
  system_app: "应用基础",
  system_gateway: "网关与安全",
  system_runtime: "运行与数据",
};

export const ADMIN_GROUP_KEYS: AdminRouteGroupKey[] = [
  "account_group",
  "content_group",
  "operation_group",
  "analytics_group",
  "system_group",
];

export const ADMIN_SUBGROUP_KEYS: AdminSubGroupKey[] = [
  "account_identity",
  "account_permission",
  "account_device",
  "content_assets",
  "content_interaction",
  "operation_publish",
  "operation_display",
  "operation_growth",
  "analytics_traffic",
  "analytics_download",
  "analytics_feedback",
  "system_app",
  "system_gateway",
  "system_runtime",
];

export const ADMIN_ROUTES: AdminRouteItem[] = [
  { key: "dashboard", path: "/dashboard", title: "仪表盘", hideGlobalActions: true },
  { key: "apiDocs", path: "/api-docs", title: "接口文档", hideGlobalActions: true },
  { key: "tasks", path: "/tasks", title: "任务中心", hideGlobalActions: true },

  {
    key: "users",
    path: "/users",
    title: "用户管理",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
  },
  {
    key: "userAssets",
    path: "/user-assets",
    title: "用户资产与同步",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
    hideGlobalActions: true,
  },
  {
    key: "vipOperations",
    path: "/vip-operations",
    title: "VIP 批量运营",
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
  },
  {
    key: "listeningLevels",
    path: "/listening-levels",
    title: "听歌等级",
    groupKey: "account_group",
    subGroupKey: "account_identity",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_identity,
  },
  {
    key: "downloadPermissions",
    path: "/download-permissions",
    title: "下载权限",
    groupKey: "account_group",
    subGroupKey: "account_permission",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_permission,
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
    key: "devices",
    path: "/devices",
    title: "设备管理",
    groupKey: "account_group",
    subGroupKey: "account_device",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_device,
  },
  {
    key: "messages",
    path: "/messages",
    title: "私信中心",
    groupKey: "account_group",
    subGroupKey: "account_device",
    groupTitle: GROUP_TITLE_MAP.account_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.account_device,
    hideGlobalActions: true,
  },

  {
    key: "musicSources",
    path: "/music-sources",
    title: "音源配置",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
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
    key: "cloudMusic",
    path: "/cloud-music",
    title: "网盘音乐",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
  },
  {
    key: "files",
    path: "/files",
    title: "文件管理",
    groupKey: "content_group",
    subGroupKey: "content_assets",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_assets,
  },
  {
    key: "shares",
    path: "/shares",
    title: "分享管理",
    groupKey: "content_group",
    subGroupKey: "content_interaction",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_interaction,
  },
  {
    key: "listenTogether",
    path: "/listen-together",
    title: "一起听管理",
    groupKey: "content_group",
    subGroupKey: "content_interaction",
    groupTitle: GROUP_TITLE_MAP.content_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.content_interaction,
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
  },
  {
    key: "appShare",
    path: "/app-share",
    title: "App分享",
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
  {
    key: "businessPages",
    path: "/business-pages",
    title: "业务页面",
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
    key: "songDownloads",
    path: "/song-downloads",
    title: "歌曲下载",
    groupKey: "analytics_group",
    subGroupKey: "analytics_download",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_download,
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
  },
  {
    key: "faultReports",
    path: "/fault-reports",
    title: "故障管理",
    groupKey: "analytics_group",
    subGroupKey: "analytics_feedback",
    groupTitle: GROUP_TITLE_MAP.analytics_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.analytics_feedback,
  },

  {
    key: "systemAvailability",
    path: "/system/availability",
    title: "应用可用性",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemEmail",
    path: "/system/email",
    title: "邮件服务",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemBootstrap",
    path: "/system/bootstrap",
    title: "启动与更新",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "h5ApiProxy",
    path: "/system/h5-api-proxy",
    title: "H5 请求代理",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemFeedbackForm",
    path: "/system/feedback-form",
    title: "反馈表单配置",
    groupKey: "system_group",
    subGroupKey: "system_app",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_app,
    hideGlobalActions: true,
  },
  {
    key: "systemDiscover",
    path: "/system/discover",
    title: "发现页配置",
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
    key: "encryption",
    path: "/encryption",
    title: "加密白名单",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
  },
  {
    key: "decryptTool",
    path: "/decrypt-tool",
    title: "加密解密工具",
    groupKey: "system_group",
    subGroupKey: "system_gateway",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_gateway,
    hideGlobalActions: true,
  },
  {
    key: "scheduledTasks",
    path: "/scheduled-tasks",
    title: "定时任务",
    groupKey: "system_group",
    subGroupKey: "system_runtime",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_runtime,
  },
  {
    key: "dynamicConfig",
    path: "/dynamic-configs",
    title: "动态配置",
    groupKey: "system_group",
    subGroupKey: "system_runtime",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_runtime,
  },
  {
    key: "runtimeConfig",
    path: "/runtime-config",
    title: "运行策略",
    groupKey: "system_group",
    subGroupKey: "system_runtime",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_runtime,
  },
  {
    key: "databaseMigration",
    path: "/database-migration",
    title: "数据迁移",
    groupKey: "system_group",
    subGroupKey: "system_runtime",
    groupTitle: GROUP_TITLE_MAP.system_group,
    subGroupTitle: SUBGROUP_TITLE_MAP.system_runtime,
    hideGlobalActions: true,
  },
];

export function findAdminRouteByPath(pathname: string): AdminRouteItem | undefined {
  const cleanPath = pathname.split("?")[0].replace(/\/$/, "");
  return ADMIN_ROUTES.find((r) => r.path === cleanPath || (cleanPath === "" && r.path === "/dashboard"));
}

export function findAdminRouteByKey(key: string): AdminRouteItem | undefined {
  return ADMIN_ROUTES.find((r) => r.key === key);
}
