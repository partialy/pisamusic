import type { AdminRouteKey } from "./adminRoutes";

type InnerTab = { key: AdminRouteKey; value: string; label: string; sections: readonly string[] };
export const ADMIN_PAGE_TABS: Partial<Record<AdminRouteKey, readonly InnerTab[]>> = {
  users: [
    {key:"users",value:"users",label:"用户列表",sections:[]},
    {key:"benefitGrants",value:"benefitGrants",label:"权益发放记录",sections:["benefit-grants"]},
  ],
  appShareRecords: [
    { key: "appShareRecords", value: "records", label: "分享记录", sections: [] },
    { key: "appShare", value: "config", label: "App分享", sections: ["app-share-config"] },
  ],
  permissions: [
    { key: "permissions", value: "defaults", label: "基础默认", sections: ["permission-defaults"] },
    { key: "permissions", value: "vip", label: "VIP 特权", sections: ["permission-vip"] },
    { key: "permissions", value: "users", label: "用户权限", sections: ["download-permissions", "permission-users"] },
  ],
  downloadQuota: [
    { key: "downloadQuota", value: "policy", label: "播放与下载配置", sections: ["guest-playback", "playback-quality", "source-fallback", "download-source-fallback", "download-quality-mapping", "download-tiers"] },
    { key: "songDownloads", value: "overview", label: "概览与排行", sections: ["song-download-overview"] },
    { key: "songDownloads", value: "leaderboard", label: "下载排行榜", sections: ["song-download-leaderboard"] },
    { key: "songDownloads", value: "records", label: "下载流水", sections: ["song-download-records"] },
    { key: "songDownloads", value: "quota", label: "配额用量明细", sections: ["song-download-quota"] },
    { key: "extraQuotaLedger", value: "extraLedger", label: "永久次数流水", sections: ["extra-quota-ledger"] },
  ],
  businessPages: [
    { key: "businessPages", value: "pages", label: "业务页面", sections: ["business-domain", "business-nav"] },
    { key: "h5ApiProxy", value: "proxy", label: "H5 请求代理", sections: ["proxy-status", "proxy-rules"] },
  ],
  feedback: [
    { key: "feedback", value: "records", label: "反馈记录", sections: [] },
    { key: "systemFeedbackForm", value: "config", label: "反馈表单配置", sections: ["feedback-types", "feedback-limits"] },
  ],
  imInbox: [
    { key: "imInbox", value: "inbox", label: "消息会话", sections: [] },
    { key: "imInbox", value: "mutes", label: "IM 禁言名单", sections: ["im-mutes"] },
    { key: "systemIm", value: "config", label: "联系作者配置", sections: ["im-config"] },
  ],
  systemBasics: [
    { key: "systemAvailability", value: "availability", label: "应用可用性", sections: ["service-status"] },
    { key: "systemEmail", value: "email", label: "邮件服务", sections: ["email-gateway", "email-providers"] },
    { key: "systemBootstrap", value: "bootstrap", label: "启动与更新", sections: ["bootstrap-version", "desktop-updater"] },
    { key: "systemRequestCache", value: "requestCache", label: "\u8bf7\u6c42\u7f13\u5b58", sections: ["client_request_cache"] },
    { key: "systemSync", value: "sync", label: "数据同步", sections: ["sync"] },
  ],
  systemLogs: [{key:"systemLogs",value:"login",label:"登录日志",sections:["login-logs"]}],
  systemGateway: [
    { key: "systemGateway", value: "gateway", label: "网关与端点", sections: ["gateway-sign", "gateway-endpoints"] },
    { key: "decryptTool", value: "decrypt", label: "加解密工具", sections: ["decrypt-tool"] },
  ],
  clientDiagnosticLogs: [
    { key: "clientDiagnosticLogs", value: "all", label: "全部日志", sections: [] },
    { key: "clientDiagnosticLogs", value: "network", label: "网络请求", sections: [] },
    { key: "clientDiagnosticLogs", value: "crash", label: "代码报错", sections: [] },
    { key: "clientDiagnosticLogs", value: "playback", label: "播放错误", sections: [] },
    { key: "clientDiagnosticLogs", value: "download", label: "下载错误", sections: [] },
    { key: "clientDiagnosticLogs", value: "batches", label: "上报记录", sections: [] },
  ],
  clientLogConfig: [
    { key: "clientLogConfig", value: "basic", label: "基础配置", sections: [] },
    { key: "clientLogConfig", value: "modules", label: "模块策略", sections: [] },
    { key: "clientLogConfig", value: "cleanup", label: "清理策略", sections: [] },
  ],
};

export function resolveAdminPageTab(route: AdminRouteKey, search: string | URLSearchParams) {
  const tabs = ADMIN_PAGE_TABS[route];
  if (!tabs?.length) return undefined;
  const params = typeof search === "string" ? new URLSearchParams(search) : search;
  const section = params.get("section");
  return tabs.find(tab => section && tab.sections.includes(section))
    ?? tabs.find(tab => tab.value === params.get("tab"))
    ?? tabs[0];
}

export function getAdminPageStateKeys(route: AdminRouteKey): AdminRouteKey[] {
  return [...new Set([route, ...(ADMIN_PAGE_TABS[route] ?? []).map(tab => tab.key)])];
}

export const LEGACY_ADMIN_PAGE_TABS = [
  { key: "appShare", path: "/app-share", parent: "appShareRecords", parentPath: "/app-share-records", tab: "config" },
  { key: "downloadPermissions", path: "/download-permissions", parent: "permissions", parentPath: "/permissions", tab: "users" },
  { key: "songDownloads", path: "/song-downloads", parent: "downloadQuota", parentPath: "/download-quota", tab: "overview" },
  { key: "h5ApiProxy", path: "/system/h5-api-proxy", parent: "businessPages", parentPath: "/business-pages", tab: "proxy" },
  { key: "systemAvailability", path: "/system/availability", parent: "systemBasics", parentPath: "/system/basic", tab: "availability" },
  { key: "systemEmail", path: "/system/email", parent: "systemBasics", parentPath: "/system/basic", tab: "email" },
  { key: "systemBootstrap", path: "/system/bootstrap", parent: "systemBasics", parentPath: "/system/basic", tab: "bootstrap" },
  { key: "systemFeedbackForm", path: "/system/feedback-form", parent: "feedback", parentPath: "/feedback", tab: "config" },
  { key: "decryptTool", path: "/decrypt-tool", parent: "systemGateway", parentPath: "/system/gateway", tab: "decrypt" },
  { key: "clientLogBatches", path: "/client-logs/batches", parent: "clientDiagnosticLogs", parentPath: "/client-logs/diagnostics", tab: "batches" },
  { key: "clientFaultDiagnostics", path: "/client-logs/faults", parent: "clientDiagnosticLogs", parentPath: "/client-logs/diagnostics", tab: "all" },
  { key: "faultReports", path: "/fault-reports", parent: "clientDiagnosticLogs", parentPath: "/client-logs/diagnostics", tab: "playback" },
  { key: "playbackSourceTraces", path: "/playback-source-traces", parent: "clientDiagnosticLogs", parentPath: "/client-logs/diagnostics", tab: "playback" },
] as const;

// 旧运行策略入口按原分组分流；未指定分组时默认打开认证配置。
export function legacyRuntimeConfigTarget(search: string): { key: AdminRouteKey; path: string; search: string } {
  const params = new URLSearchParams(search);
  const section = params.get("section");
  if (section === "sync") return { key: "systemBasics", path: "/system/basic", search: "?tab=sync&section=sync" };
  if (section === "storage") return { key: "systemStorage", path: "/system/storage", search: "?section=provider" };
  if (section === "song_download") return { key: "downloadQuota", path: "/download-quota", search: "?tab=policy&section=download-tiers" };
  if (section === "download_rate_limit" || section === "web_music_rate_limit" || section === "bot_blocking") {
    return { key: "websiteRateLimit", path: "/system/website-rate-limit", search: "?section=" + section };
  }
  return { key: "authConfig", path: "/system/auth", search: section === "auth" || section === "verification" ? "?section=" + section : "" };
}

export function legacyAdminPageSearch(legacy: typeof LEGACY_ADMIN_PAGE_TABS[number], search: string) {
  const params = new URLSearchParams(search);
  params.set("tab", legacy.tab);
  const section = params.get("section");
  const valid = ADMIN_PAGE_TABS[legacy.parent]?.find(tab => tab.value === legacy.tab)?.sections;
  if (section && !valid?.includes(section)) params.delete("section");
  return "?" + params.toString();
}
