import { defaults as nodeDefaults,parseSettings as parseNodeSettings } from "../services/nodes/config";
import { AUTH_ANTI_ABUSE_CONFIG_DEFINITIONS } from "./authAntiAbuseConfigDefinitions";
import { REQUEST_CACHE_DEFINITIONS } from "./clientRequestCachePolicy";
import type { ConfigDefinition, ConfigJsonValue } from "./configTypes";
import {
  createDefaultClientLoggingPolicy,
  parseStoredClientLoggingPolicy,
  parseStoredClientLoggingPolicyHistory,
  validateStoredClientLoggingPolicy,
  validateStoredClientLoggingPolicyHistory,
} from "./clientLoggingPolicy";
import {
  createDefaultPlaybackSourceFallbackPolicy,
  parseStoredPlaybackSourceFallbackPolicy,
  validateStoredPlaybackSourceFallbackPolicy,
} from "./playbackSourcePolicy";
import { createDefaultDownloadSourcePolicy, parseStoredDownloadSourcePolicy, validateStoredDownloadSourcePolicy } from "./downloadSourcePolicy";
import { createDefaultDownloadQualityMappingConfig, parseStoredDownloadQualityMappingConfig, validateStoredDownloadQualityMappingConfig } from "./downloadQualityMapping";
import { INTERFACE_MANAGEMENT_URL_KEY, normalizeInterfaceManagementUrl } from "./interfaceManagement";
import { validateStorageSelection } from "./storageEnvironment";
import { UPDATE_DOWNLOAD_PROXY_CONFIG_DEFINITIONS } from "./updateDownloadProxy";
import {
  ACCESS_POLICY_DEFAULTS_KEY,
  ACCESS_POLICY_VIP_KEY,
  createDefaultAccessPolicyDefaults,
  createDefaultVipAccessPolicy,
  parseStoredAccessPolicyDefaults,
  parseStoredVipAccessPolicy,
  validateStoredAccessPolicyDefaults,
  validateStoredVipAccessPolicy,
} from "./accessPolicySchema";

function parseNumberInRange(val: unknown, min?: number, max?: number, def = 0): number {
  const num = typeof val === "number" ? val : Number(val);
  if (!Number.isFinite(num)) return def;
  const integer = Math.trunc(num);
  if (min !== undefined && integer < min) return def;
  if (max !== undefined && integer > max) return def;
  return integer;
}

function parseBoolean(val: unknown, def = false): boolean {
  if (typeof val === "boolean") return val;
  if (val === "true" || val === 1 || val === "1") return true;
  if (val === "false" || val === 0 || val === "0") return false;
  return def;
}

function parseStringList(val: unknown, def: string[] = []): string[] {
  if (Array.isArray(val)) {
    return val
      .map((item) => String(item ?? "").trim())
      .filter((s) => s.length > 0);
  }
  if (typeof val === "string") {
    return val
      .split(/[\n,;]/)
      .map((s) => s.trim())
      .filter((s) => s.length > 0);
  }
  return def;
}

export const CONFIG_DEFINITIONS: readonly ConfigDefinition[] = [
  ...REQUEST_CACHE_DEFINITIONS,
  ...UPDATE_DOWNLOAD_PROXY_CONFIG_DEFINITIONS,
  {
    key: INTERFACE_MANAGEMENT_URL_KEY, group: "http", groupLabel: "接口管理",
    label: "接口管理面板地址", type: "string", defaultValue: "",
    adminVisible: false, owner: "interface-management",
    validate: v => {
      try { normalizeInterfaceManagementUrl(v); return null; }
      catch { return "请输入不含认证信息、查询参数或锚点的 HTTP/HTTPS 地址"; }
    },
  },
  { key:"nodes.deployment",group:"nodes",groupLabel:"节点管理",label:"节点部署",type:"json",defaultValue:nodeDefaults() as unknown as ConfigJsonValue,owner:"nodes",adminVisible:false,parse:v=>parseNodeSettings(v) as unknown as ConfigJsonValue },
  {
    key: "sync.lwwEnabled", group: "sync", groupLabel: "账号同步",
    label: "同步时间冲突保护", description: "忽略早于已有状态的设备操作",
    type: "boolean", defaultValue: true, parse: v => parseBoolean(v, true),
  },
  {
    key: "sync.logRetentionDays", group: "sync", groupLabel: "账号同步",
    label: "同步日志保留天数", description: "时间和最低条数同时满足才裁剪",
    type: "number", defaultValue: 90, min: 1, max: 730,
    parse: v => parseNumberInRange(v, 1, 730, 90),
  },
  {
    key: "sync.logMinimumEntries", group: "sync", groupLabel: "账号同步",
    label: "每用户最低同步日志数", description: "保留最近若干变更，墓碑不清理",
    type: "number", defaultValue: 1000, min: 1, max: 100000,
    parse: v => parseNumberInRange(v, 1, 100000, 1000),
  },

  // 下载限流
  {
    key: "security.downloadRateLimitWindowSeconds",
    group: "download_rate_limit",
    groupLabel: "下载限流",
    label: "下载限流窗口长度",
    description: "单个 IP 下载限流统计滑动时间窗口（秒）",
    type: "number",
    defaultValue: 60,
    unit: "秒",
    min: 10,
    max: 3600,
    parse: (v) => parseNumberInRange(v, 10, 3600, 60),
    validate: (v) => (typeof v === "number" && v >= 10 && v <= 3600 ? null : "必须在 10 到 3600 秒之间"),
  },
  {
    key: "security.downloadRateLimitMaxRequests",
    group: "download_rate_limit",
    groupLabel: "下载限流",
    label: "窗口内最大下载请求数",
    description: "单个 IP 在限流窗口内允许访问下载相关接口的最大次数",
    type: "number",
    defaultValue: 5,
    unit: "次",
    min: 1,
    max: 100,
    parse: (v) => parseNumberInRange(v, 1, 100, 5),
    validate: (v) => (typeof v === "number" && v >= 1 && v <= 100 ? null : "必须在 1 到 100 次之间"),
  },
  {
    key: "security.downloadRateLimitPaths",
    group: "download_rate_limit",
    groupLabel: "下载限流",
    label: "限流下载入口路径列表",
    description: "共享下载限流计数桶的接口路径模式（支持末尾 * 通配）",
    type: "string[]",
    defaultValue: [
      "/api/config/download/*",
      "/api/config/release-files/*",
      "/api/config/releases/backup-download",
      "/api/config/desktop-updates/win32/x64/latest.yml",
      "/api/config/desktop-updates/win32/x64/*",
      "/api/config/desktop-updates/backup/win32/x64/*",
    ],
    parse: (v) => parseStringList(v, [
      "/api/config/download/*",
      "/api/config/release-files/*",
      "/api/config/releases/backup-download",
      "/api/config/desktop-updates/win32/x64/latest.yml",
      "/api/config/desktop-updates/win32/x64/*",
      "/api/config/desktop-updates/backup/win32/x64/*",
    ]),
    validate: (v) => {
      if (!Array.isArray(v) || v.length === 0) return "限流路径列表不能为空";
      for (const p of v) {
        if (typeof p !== "string" || !p.startsWith("/") || p.length > 200) {
          return "路径格式不合法（必须以 / 开头且不超过 200 字符）";
        }
      }
      return null;
    },
  },

  // 网页音乐限流
  {
    key: "security.webMusicPlaybackRateLimitWindowSeconds",
    group: "web_music_rate_limit",
    groupLabel: "网页音乐限流",
    label: "试听取链限流窗口长度",
    description: "单个 IP 访问网页音乐播放地址接口的滑动时间窗口（秒）",
    type: "number",
    defaultValue: 300,
    unit: "秒",
    min: 10,
    max: 3600,
    parse: (v) => parseNumberInRange(v, 10, 3600, 300),
    validate: (v) => (typeof v === "number" && v >= 10 && v <= 3600 ? null : "必须在 10 到 3600 秒之间"),
  },
  {
    key: "security.webMusicPlaybackRateLimitMaxRequests",
    group: "web_music_rate_limit",
    groupLabel: "网页音乐限流",
    label: "试听取链窗口内最大请求数",
    description: "单个 IP 在试听取链限流窗口内允许访问播放地址接口的最大次数",
    type: "number",
    defaultValue: 10,
    unit: "次",
    min: 1,
    max: 100,
    parse: (v) => parseNumberInRange(v, 1, 100, 10),
    validate: (v) => (typeof v === "number" && v >= 1 && v <= 100 ? null : "必须在 1 到 100 次之间"),
  },
  {
    key: "security.webMusicSearchRateLimitWindowSeconds",
    group: "web_music_rate_limit",
    groupLabel: "网页音乐限流",
    label: "搜索与歌词限流窗口长度",
    description: "单个 IP 访问网页音乐搜索与歌词接口的共享滑动时间窗口（秒）",
    type: "number",
    defaultValue: 300,
    unit: "秒",
    min: 10,
    max: 3600,
    parse: (v) => parseNumberInRange(v, 10, 3600, 300),
    validate: (v) => (typeof v === "number" && v >= 10 && v <= 3600 ? null : "必须在 10 到 3600 秒之间"),
  },
  {
    key: "security.webMusicSearchRateLimitMaxRequests",
    group: "web_music_rate_limit",
    groupLabel: "网页音乐限流",
    label: "搜索与歌词窗口内最大请求数",
    description: "单个 IP 在搜索与歌词共享限流窗口内允许访问两个接口的总次数",
    type: "number",
    defaultValue: 30,
    unit: "次",
    min: 1,
    max: 300,
    parse: (v) => parseNumberInRange(v, 1, 300, 30),
    validate: (v) => (typeof v === "number" && v >= 1 && v <= 300 ? null : "必须在 1 到 300 次之间"),
  },

  // 爬虫拦截
  {
    key: "security.websiteDownloadBotUserAgentSubstrings",
    group: "bot_blocking",
    groupLabel: "爬虫拦截",
    label: "官网下载明显爬虫 UA 关键字",
    description: "访问官网下载接口 /api/config/download/* 时拦截的 User-Agent 子串（不区分大小写）",
    type: "string[]",
    defaultValue: [
      "python/",
      "aiohttp/",
      "python-requests",
      "scrapy",
      "curl/",
      "wget/",
      "httpx",
      "go-http-client",
      "libwww-perl",
    ],
    parse: (v) => parseStringList(v, [
      "python/",
      "aiohttp/",
      "python-requests",
      "scrapy",
      "curl/",
      "wget/",
      "httpx",
      "go-http-client",
      "libwww-perl",
    ]),
    validate: (v) => {
      if (!Array.isArray(v)) return "UA 列表必须为数组";
      for (const item of v) {
        if (typeof item !== "string" || item.length > 100) return "单项关键字不能超过 100 字符";
      }
      return null;
    },
  },
  {
    key: "security.websiteDownloadBlockEmptyUserAgent",
    group: "bot_blocking",
    groupLabel: "爬虫拦截",
    label: "官网下载拦截空 User-Agent",
    description: "是否对 User-Agent 为空的官网下载请求进行 403 拦截",
    type: "boolean",
    defaultValue: false,
    parse: (v) => parseBoolean(v, false),
    validate: (v) => (typeof v === "boolean" ? null : "必须为布尔值"),
  },

  // 认证与会话
  {
    key: "auth.userJwtTtlSeconds",
    group: "auth",
    groupLabel: "认证与会话",
    label: "用户 Token 有效期",
    description: "普通用户 JWT 登录凭证签发有效期（秒）",
    type: "number",
    defaultValue: 604800,
    unit: "秒",
    min: 300,
    max: 2592000,
    parse: (v) => parseNumberInRange(v, 300, 2592000, 604800),
    validate: (v) => (typeof v === "number" && v >= 300 && v <= 2592000 ? null : "必须在 300 到 2592000 秒之间"),
  },
  {
    key: "auth.adminJwtTtlSeconds",
    group: "auth",
    groupLabel: "认证与会话",
    label: "管理后台 Token 有效期",
    description: "管理员 JWT 凭据签发有效期（秒）",
    type: "number",
    defaultValue: 604800,
    unit: "秒",
    min: 300,
    max: 2592000,
    parse: (v) => parseNumberInRange(v, 300, 2592000, 604800),
    validate: (v) => (typeof v === "number" && v >= 300 && v <= 2592000 ? null : "必须在 300 到 2592000 秒之间"),
  },
  {
    key: "auth.verificationCodeTtlMs",
    group: "verification",
    groupLabel: "验证码",
    label: "验证码有效时长",
    description: "邮箱/短信验证码的有效时间（毫秒）",
    type: "number",
    defaultValue: 300000,
    unit: "毫秒",
    min: 60000,
    max: 1800000,
    parse: (v) => parseNumberInRange(v, 60000, 1800000, 300000),
    validate: (v) => (typeof v === "number" && v >= 60000 && v <= 1800000 ? null : "必须在 60000 到 1800000 毫秒之间"),
  },
  {
    key: "auth.verificationSendCooldownMs",
    group: "verification",
    groupLabel: "验证码",
    label: "验证码重发冷却时间",
    description: "同一联系人再次发送验证码的最小间隔时长（毫秒）",
    type: "number",
    defaultValue: 60000,
    unit: "毫秒",
    min: 10000,
    max: 3600000,
    parse: (v) => parseNumberInRange(v, 10000, 3600000, 60000),
    validate: (v) => (typeof v === "number" && v >= 10000 && v <= 3600000 ? null : "必须在 10000 到 3600000 毫秒之间"),
  },

  {
    key: "auth.deviceRegistrationLimitEnabled", group: "auth", groupLabel: "认证与会话",
    label: "启用设备注册限制", description: "限制每台设备历史注册账号数量，不影响已有账号登录",
    type: "boolean", defaultValue: true, parse: v => parseBoolean(v,true),
  },
  {
    key: "auth.deviceRegistrationMaxAccounts", group: "auth", groupLabel: "认证与会话",
    label: "单设备最大注册账号数", description: "删除账号或设备记录不释放注册额度",
    type: "number", defaultValue: 2, min: 1, max: 100,
    parse: v => parseNumberInRange(v,1,100,2),
    validate: v => typeof v === "number" && Number.isInteger(v) && v>=1 && v<=100 ? null : "必须为1至100的整数",
  },
  ...AUTH_ANTI_ABUSE_CONFIG_DEFINITIONS,

  // 同步限制
  {
    key: "sync.maxChangesPerPush",
    group: "sync",
    groupLabel: "数据同步",
    label: "单次推送最大变更项数",
    description: "客户端单次向服务端 push 允许提交的最大操作记录数",
    type: "number",
    defaultValue: 500,
    unit: "条",
    min: 1,
    max: 5000,
    parse: (v) => parseNumberInRange(v, 1, 5000, 500),
    validate: (v) => (typeof v === "number" && v >= 1 && v <= 5000 ? null : "必须在 1 到 5000 之间"),
  },
  {
    key: "sync.maxChangesPerPull",
    group: "sync",
    groupLabel: "数据同步",
    label: "单次拉取最大变更项数",
    description: "客户端单次 pull 增量变更允许返回的最大操作记录数",
    type: "number",
    defaultValue: 1000,
    unit: "条",
    min: 1,
    max: 10000,
    parse: (v) => parseNumberInRange(v, 1, 10000, 1000),
    validate: (v) => (typeof v === "number" && v >= 1 && v <= 10000 ? null : "必须在 1 到 10000 之间"),
  },

  // 对象存储
  {
    key: "storage.largeFileProvider", group: "storage", groupLabel: "对象存储",
    label: "大文件存储", description: "新的安装包和云盘音频使用此供应商",
    type: "string", defaultValue: "qiniu", options: ["qiniu", "r2"],
    validate: value => validateStorageSelection(value, true),
  },
  {
    key: "storage.smallFileProvider", group: "storage", groupLabel: "对象存储",
    label: "小文件存储", description: "新的头像、图片、歌词和反馈附件使用此供应商",
    type: "string", defaultValue: "qiniu", options: ["qiniu", "r2"],
    validate: value => validateStorageSelection(value, false),
  },
  {
    key: "storage.releaseDownloadUrlTtlSeconds",
    group: "storage",
    groupLabel: "七牛与存储",
    label: "安装包私有下载链接有效期",
    description: "安装包和 PC 自动更新文件签名下载 URL 的有效期（秒）",
    type: "number",
    defaultValue: 300,
    unit: "秒",
    min: 60,
    max: 3600,
    parse: (v) => parseNumberInRange(v, 60, 3600, 300),
    validate: (v) => (typeof v === "number" && v >= 60 && v <= 3600 ? null : "必须在 60 到 3600 秒之间"),
  },
  {
    key: "storage.cloudMusicAssetUrlTtlSeconds",
    group: "storage",
    groupLabel: "七牛与存储",
    label: "网盘音乐播放/歌词签名有效期",
    description: "云盘歌曲音频与歌词私有签名链接有效时长（秒）",
    type: "number",
    defaultValue: 3600,
    unit: "秒",
    min: 60,
    max: 86400,
    parse: (v) => parseNumberInRange(v, 60, 86400, 3600),
    validate: (v) => (typeof v === "number" && v >= 60 && v <= 86400 ? null : "必须在 60 到 86400 秒之间"),
  },
  {
    key: "storage.accountAvatarMaxBytes",
    group: "storage",
    groupLabel: "七牛与存储",
    label: "用户头像最大大小",
    description: "用户上传头像文件的最大体积（字节）",
    type: "number",
    defaultValue: 5242880,
    unit: "字节",
    min: 1048576,
    max: 20971520,
    parse: (v) => parseNumberInRange(v, 1048576, 20971520, 5242880),
    validate: (v) => (typeof v === "number" && v >= 1048576 && v <= 20971520 ? null : "必须在 1MB 到 20MB 之间"),
  },
  {
    key: "storage.cloudMusicAudioMaxBytes",
    group: "storage",
    groupLabel: "七牛与存储",
    label: "网盘音频文件最大大小",
    description: "网盘歌曲单曲音频文件上传体积上限（字节）",
    type: "number",
    defaultValue: 524288000,
    unit: "字节",
    min: 10485760,
    max: 2147483648,
    parse: (v) => parseNumberInRange(v, 10485760, 2147483648, 524288000),
    validate: (v) => (typeof v === "number" && v >= 10485760 && v <= 2147483648 ? null : "必须在 10MB 到 2GB 之间"),
  },
  {
    key: "storage.cloudMusicCoverMaxBytes",
    group: "storage",
    groupLabel: "七牛与存储",
    label: "网盘歌曲封面最大大小",
    description: "网盘歌曲封面图片上传体积上限（字节）",
    type: "number",
    defaultValue: 10485760,
    unit: "字节",
    min: 1048576,
    max: 52428800,
    parse: (v) => parseNumberInRange(v, 1048576, 52428800, 10485760),
    validate: (v) => (typeof v === "number" && v >= 1048576 && v <= 52428800 ? null : "必须在 1MB 到 50MB 之间"),
  },

  // 歌曲下载配额
  {
    key: "songDownload.guestDailyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "游客每日下载上限",
    description: "未登录游客设备每日上限（-1 表示不限制）",
    type: "number",
    defaultValue: 2,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 2),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.guestWeeklyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "游客每周下载上限",
    description: "未登录游客设备每周上限（-1 表示不限制）",
    type: "number",
    defaultValue: 10,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 10),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.guestMonthlyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "游客每月下载上限",
    description: "未登录游客设备每月上限（-1 表示不限制）",
    type: "number",
    defaultValue: 30,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 30),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "musicLinkLogs.retentionDays",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "取链日志保留天数",
    type: "number",
    defaultValue: 7,
    adminVisible: false,
    min: 1,
    max: 90,
    parse: (v) => parseNumberInRange(v, 1, 90, 7),
    validate: (v) => typeof v === "number" && Number.isInteger(v) && v >= 1 && v <= 90 ? null : "保留天数必须为 1~90 的整数",
  },
  {
    key: "songPlayback.lowestQualityRouteEnabled",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "全局最低档播放路由",
    type: "boolean",
    defaultValue: false,
    adminVisible: false,
    parse: (v) => (typeof v === "boolean" ? v : v === "true" || v === 1 || v === "1"),
    validate: (v) => (typeof v === "boolean" ? null : "全局最低档播放路由必须为布尔值"),
  },
  {
    key: "songPlayback.wyRealIp",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "网易云统一 realIP",
    type: "string",
    defaultValue: "116.25.146.177",
    adminVisible: false,
    parse: (v) => (typeof v === "string" ? v.trim() : "116.25.146.177"),
    validate: (v) => {
      if (typeof v !== "string") return "网易云 realIP 必须是字符串";
      const trimmed = v.trim();
      if (!trimmed) return null;
      return /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/.test(trimmed)
        ? null
        : "网易云 realIP 必须为合法 IPv4 地址或留空";
    },
  },
  {
    key: "songPlayback.guestTotalLimit",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "游客播放次数",
    type: "number",
    defaultValue: 5,
    adminVisible: false,
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 5),
    validate: (v) => typeof v === "number" && Number.isInteger(v) && v >= -1 && v <= 100000000 ? null : "游客播放次数必须是 -1~100000000 的整数",
  },
  {
    key: "songPlayback.guestLimitMessage",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "游客播放次数耗尽提示",
    type: "string",
    defaultValue: "登录后可无限畅听，游客仅能播放{limit}首。",
    adminVisible: false,
    validate: (v) => typeof v === "string" && v.trim().length > 0 && v.length <= 500 ? null : "提示文案必须为 1~500 字符",
  },
  {
    key: "songPlayback.sourceFallbackPolicy",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "自动换源策略",
    type: "json",
    defaultValue: createDefaultPlaybackSourceFallbackPolicy() as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "song-playback",
    parse: (v) => parseStoredPlaybackSourceFallbackPolicy(v) as unknown as ConfigJsonValue,
    validate: validateStoredPlaybackSourceFallbackPolicy,
  },
  {
    key: "songDownload.sourceFallbackPolicy",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "下载换源策略",
    type: "json",
    defaultValue: createDefaultDownloadSourcePolicy() as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "song-download",
    parse: (v) => parseStoredDownloadSourcePolicy(v) as unknown as ConfigJsonValue,
    validate: validateStoredDownloadSourcePolicy,
  },
  {
    key: "songDownload.qualityMapping",
    group: "song_download",
    groupLabel: "播放与下载",
    label: "下载音质映射",
    type: "json",
    defaultValue: createDefaultDownloadQualityMappingConfig() as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "song-download",
    parse: (v) => parseStoredDownloadQualityMappingConfig(v) as unknown as ConfigJsonValue,
    validate: validateStoredDownloadQualityMappingConfig,
  },
  {
    key: "songDownload.guestTotalLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "游客总下载上限",
    description: "未登录游客设备累计总上限（-1 表示不限制）",
    type: "number",
    defaultValue: 30,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 30),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.standardDailyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "大众用户每日下载上限",
    description: "已注册普通用户每日上限（-1 表示不限制）",
    type: "number",
    defaultValue: 10,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 10),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.standardWeeklyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "大众用户每周下载上限",
    description: "已注册普通用户每周上限（-1 表示不限制）",
    type: "number",
    defaultValue: 100,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 100),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.standardMonthlyLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "大众用户每月下载上限",
    description: "已注册普通用户每月上限（-1 表示不限制）",
    type: "number",
    defaultValue: 1000,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, 1000),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.standardTotalLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "大众用户总下载上限",
    description: "已注册普通用户累计总上限（-1 表示不限制）",
    type: "number",
    defaultValue: -1,
    unit: "次",
    min: -1,
    max: 100000000,
    parse: (v) => parseNumberInRange(v, -1, 100000000, -1),
    validate: (v) => (typeof v === "number" && v >= -1 && v <= 100000000 ? null : "必须为 -1（不限制）或 0~100000000 的整数"),
  },
  {
    key: "songDownload.registerGiftExtraCount",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "新注册赠送额外下载次数",
    description: "用户注册成功时自动赠送的永久额外下载次数（0 表示不赠送）",
    type: "number",
    defaultValue: 10,
    unit: "次",
    min: 0,
    max: 1000000,
    parse: (v) => parseNumberInRange(v, 0, 1000000, 10),
    validate: (v) => (typeof v === "number" && v >= 0 && v <= 1000000 ? null : "必须为 0~1000000 的整数"),
  },
  {
    key: "songDownload.dailyHardLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "单日下载上限",
    description: "单账号、单设备分别累计每日成功下载取链上限，包含常规及永久额外次数，北京时间零点重置",
    type: "number",
    defaultValue: 100,
    unit: "首",
    min: 1,
    max: 1000000,
    adminVisible: false,
    owner: "song-downloads",
    adminEditable: true,
    parse: (v) => parseNumberInRange(v, 1, 1000000, 100),
    validate: (v) => (typeof v === "number" && Number.isInteger(v) && v >= 1 && v <= 1000000 ? null : "必须为 1~1000000 的整数"),
  },
  {
    key: "songDownload.deviceQuotaLimits",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "设备周期配额",
    description: "空对象跟随当前认证主体实际生效的日周月总配额（含游客、VIP、独立覆盖）；设备常规次数由所有账号和游客共用，额外次数不占周期额度",
    type: "json",
    defaultValue: {},
    adminVisible: false,
    owner: "song-downloads",
    adminEditable: true,
    parse: (v) => v && typeof v==="object" && !Array.isArray(v) ? v as Record<string,ConfigJsonValue> : {},
    validate: (v) => {
      if(!v||typeof v!=="object"||Array.isArray(v)) return "设备配额必须是对象";
      const entries=Object.entries(v);
      return entries.length===0 || (entries.length===4 && ["daily","weekly","monthly","total"].every(k=>Object.prototype.hasOwnProperty.call(v,k)) && entries.every(([,n])=>n===null || typeof n==="number" && Number.isInteger(n)&&n>=0&&n<=100000000)) ? null : "设备配额需包含日周月总四个合法上限";
    },
  },
  {
    key: "songDownload.standardBatchLimit",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "注册用户单次批量下载上限",
    description: "已注册普通用户单次批量下载允许的最大歌曲数（客户端本地校验）",
    type: "number",
    defaultValue: 10,
    unit: "首",
    min: 1,
    max: 5000,
    adminVisible: false,
    owner: "song-downloads",
    adminEditable: true,
    parse: (v) => parseNumberInRange(v, 1, 5000, 10),
    validate: (v) => (typeof v === "number" && Number.isInteger(v) && v >= 1 && v <= 5000 ? null : "必须为 1~5000 的整数"),
  },
  {
    key: "songDownload.vipBatchLimits",
    group: "song_download",
    groupLabel: "歌曲下载配额",
    label: "VIP 各档单次批量下载上限",
    description: "按 VIP 等级映射单次批量下载上限（如 {\"1\": 100}，由歌曲下载策略页统一维护）",
    type: "json",
    defaultValue: { "1": 100 },
    adminVisible: false,
    owner: "song-downloads",
    adminEditable: true,
    parse: (v) => {
      const result: Record<string, number> = { "1": 100 };
      if (v && typeof v === "object" && !Array.isArray(v)) {
        for (const [k, rawVal] of Object.entries(v as Record<string, unknown>)) {
          const level = Number(k);
          const limit = Number(rawVal);
          if (
            Number.isInteger(level) &&
            level >= 1 &&
            level <= 1000 &&
            Number.isInteger(limit) &&
            limit >= 1 &&
            limit <= 5000
          ) {
            result[String(level)] = limit;
          }
        }
      }
      return result;
    },
    validate: (v) => {
      if (!v || typeof v !== "object" || Array.isArray(v)) {
        return "VIP 批量下载上限必须是等级映射对象";
      }
      const entries = Object.entries(v as Record<string, unknown>);
      if (entries.length === 0 || entries.length > 50) {
        return "VIP 批量下载上限映射必须包含 1~50 个档位";
      }
      let hasLevel1 = false;
      for (const [k, rawVal] of entries) {
        const level = Number(k);
        const limit = Number(rawVal);
        if (!Number.isInteger(level) || level < 1 || level > 1000) {
          return `VIP 等级 ${k} 不合法`;
        }
        if (!Number.isInteger(limit) || limit < 1 || limit > 5000) {
          return `VIP ${level}档单次批量下载上限必须为 1~5000 的整数`;
        }
        if (level === 1) hasLevel1 = true;
      }
      return hasLevel1 ? null : "必须保留 VIP 1档 单次批量下载上限";
    },
  },
  {
    key: "userPermission.downloadDefaultEnabled",
    group: "song_download",
    groupLabel: "用户权限",
    label: "全局默认允许下载",
    description: "全局一键控制下载总开关（对全部音源含网盘生效，账号单独配置优先；由后台【用户权限】维护）",
    type: "boolean",
    defaultValue: true,
    adminVisible: false,
    owner: "user-permissions",
    adminEditable: true,
    parse: (v) => (typeof v === "boolean" ? v : v === "false" || v === 0 || v === "0" ? false : Boolean(v ?? true)),
    validate: (v) => (typeof v === "boolean" ? null : "必须为布尔值"),
  },
  {
    key: ACCESS_POLICY_DEFAULTS_KEY,
    group: "song_download",
    groupLabel: "权限配置",
    label: "基础默认权限策略",
    description: "全员默认播放、下载、音质路由与原生页面/功能准入配置",
    type: "json",
    defaultValue: createDefaultAccessPolicyDefaults() as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "permissions",
    adminEditable: true,
    parse: (v) => parseStoredAccessPolicyDefaults(v) as unknown as ConfigJsonValue,
    validate: validateStoredAccessPolicyDefaults,
  },
  {
    key: ACCESS_POLICY_VIP_KEY,
    group: "song_download",
    groupLabel: "权限配置",
    label: "VIP 动态特权策略",
    description: "有效 VIP 动态特权开关（默认全关，运行时生效）",
    type: "json",
    defaultValue: createDefaultVipAccessPolicy() as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "permissions",
    adminEditable: true,
    parse: (v) => parseStoredVipAccessPolicy(v) as unknown as ConfigJsonValue,
    validate: validateStoredVipAccessPolicy,
  },
  {
    key: "auth.defaultAvatarFileId",
    group: "auth",
    groupLabel: "认证与会话",
    label: "默认头像文件 ID",
    type: "string",
    defaultValue: "",
    adminVisible: false,
    owner: "default-account-avatar",
    adminEditable: true,
    validate: (v) => typeof v === "string" && (v === "" || /^[a-f0-9-]{36}$/.test(v)) ? null : "头像文件 ID 无效",
  },
  {
    key: "businessPages.domain",
    group: "http",
    groupLabel: "HTTP 与请求安全",
    label: "H5 业务页面域名",
    description: "内嵌 H5 业务页面的统一访问域名（纯 origin），由后台【业务页面】管理模块读写",
    type: "string",
    defaultValue: "",
    adminVisible: false,
    owner: "business-pages",
    adminEditable: true,
    parse: (v) => (typeof v === "string" ? v.trim().replace(/\/+$/, "") : ""),
    validate: (v) => {
      if (typeof v !== "string") return "业务域名必须是字符串";
      const trimmed = v.trim();
      if (!trimmed) return null;
      try {
        const parsed = new URL(trimmed);
        if ((parsed.protocol !== "http:" && parsed.protocol !== "https:") || parsed.username || parsed.password) {
          return "仅支持 http:// 或 https:// 协议且不能包含账号密码";
        }
        if ((parsed.pathname && parsed.pathname !== "/") || parsed.search || parsed.hash) {
          return "必须为纯域名 origin（不能包含路径、参数或锚点）";
        }
        return null;
      } catch {
        return "请输入合法的域名 origin（如 https://h5.example.com）";
      }
    },
  },
  {
    key: "businessPages.nav",
    group: "http",
    groupLabel: "HTTP 与请求安全",
    label: "H5 右上角导航页面开关配置",
    description: "控制内嵌 H5 顶栏右上角导航总开关及各业务页面显隐枚举，由后台【业务页面】维护",
    type: "json",
    defaultValue: {
      enabled: true,
      pageSwitches: {},
      updatedAt: 0,
    },
    adminVisible: false,
    owner: "business-pages",
    adminEditable: true,
    parse: (v) =>
      v && typeof v === "object" && !Array.isArray(v)
        ? (v as ConfigJsonValue)
        : { enabled: true, pageSwitches: {}, updatedAt: 0 },
    validate: (v) => (v && typeof v === "object" && !Array.isArray(v) ? null : "H5 导航配置必须是对象"),
  },
  {
    key: "checkin.config",
    group: "song_download",
    groupLabel: "每日签到",
    label: "每日签到规则与 7 天连签奖励配置",
    description: "由后台【运营与发布 → 签到管理】维护",
    type: "json",
    defaultValue: {
      enabled: true,
      maxAccountsPerDevicePerDay: 1,
      rulesNote: "每日签到可领取永久额外下载次数，连续签到满 7 天可获额外好礼；若中途断签，将从第 1 天重新累计。",
      rewards: [
        { day: 1, rewardType: "extra_quota", extraQuota: 2, vipDays: 0, vipLevel: 1, label: "2 次下载" },
        { day: 2, rewardType: "extra_quota", extraQuota: 2, vipDays: 0, vipLevel: 1, label: "2 次下载" },
        { day: 3, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
        { day: 4, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
        { day: 5, rewardType: "extra_quota", extraQuota: 4, vipDays: 0, vipLevel: 1, label: "4 次下载" },
        { day: 6, rewardType: "extra_quota", extraQuota: 5, vipDays: 0, vipLevel: 1, label: "5 次下载" },
        { day: 7, rewardType: "extra_quota", extraQuota: 10, vipDays: 0, vipLevel: 1, label: "10 次下载" },
      ],
    },
    adminVisible: false,
    owner: "checkin",
    adminEditable: true,
    parse: (v) => (v && typeof v === "object" && !Array.isArray(v) ? (v as ConfigJsonValue) : {}),
    validate: (v) => (v && typeof v === "object" && !Array.isArray(v) ? null : "签到配置必须是对象"),
  },
  {
    key: "clientLogging.policy",
    group: "fault_reports",
    groupLabel: "客户端日志",
    label: "客户端诊断日志采集与上报策略",
    description: "由后台【客户端日志 → 日志配置】维护，随启动 bootstrap 下发",
    type: "json",
    defaultValue: createDefaultClientLoggingPolicy(0) as unknown as ConfigJsonValue,
    adminVisible: false,
    owner: "client-logs",
    adminEditable: true,
    parse: (v) => parseStoredClientLoggingPolicy(v) as unknown as ConfigJsonValue,
    validate: validateStoredClientLoggingPolicy,
  },
  {
    key: "clientLogging.policyHistory",
    group: "fault_reports",
    groupLabel: "客户端日志",
    label: "客户端诊断日志策略历史版本",
    description: "保留最近 20 个已发布的客户端日志策略快照供回滚使用",
    type: "json",
    defaultValue: [],
    adminVisible: false,
    owner: "client-logs",
    adminEditable: true,
    parse: (v) => parseStoredClientLoggingPolicyHistory(v) as unknown as ConfigJsonValue,
    validate: validateStoredClientLoggingPolicyHistory,
  },
] as const;

export const DEFINITION_MAP = new Map<string, ConfigDefinition>(
  CONFIG_DEFINITIONS.map((def) => [def.key, def]),
);

export function getConfigDefinition(key: string): ConfigDefinition | undefined {
  return DEFINITION_MAP.get(key);
}

export function isAdminExposedDefinition(def: ConfigDefinition): boolean {
  return def.adminVisible !== false && !def.owner;
}

export function validateConfigBatch(
  changes: readonly { key: string; value: ConfigJsonValue }[],
  definitionMap: ReadonlyMap<string, ConfigDefinition> = DEFINITION_MAP,
): { valid: boolean; error?: string; normalized: { key: string; value: ConfigJsonValue }[] } {
  const normalized: { key: string; value: ConfigJsonValue }[] = [];
  const keysSet = new Set<string>();

  for (const item of changes) {
    const key = String(item.key ?? "").trim();
    if (!key) return { valid: false, error: "配置 key 不能为空", normalized: [] };
    if (keysSet.has(key)) return { valid: false, error: `重复提交配置 key: ${key}`, normalized: [] };
    keysSet.add(key);

    const def = definitionMap.get(key);
    if (!def) {
      return { valid: false, error: `未知或不允许修改的配置 key: ${key}`, normalized: [] };
    }
    if (def.adminEditable === false) {
      return { valid: false, error: `配置项 ${key} 为只读项，不允许通过后台修改`, normalized: [] };
    }

    const val = def.parse ? def.parse(item.value) : item.value;
    if (def.validate) {
      const err = def.validate(val);
      if (err) return { valid: false, error: `配置 ${def.label} (${key}) 校验失败: ${err}`, normalized: [] };
    }
    normalized.push({ key, value: val });
  }

  return { valid: true, normalized };
}
