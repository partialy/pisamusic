import { ADMIN_ROUTES, type AdminRouteKey } from "./adminRoutes";

const initials: Record<AdminRouteKey, string> = {
  dashboard: "ybp", apiDocs: "jkwd", tasks: "rwzx", users: "yhgl VIP pjyy sx 私信 会员运营",
  userAssets: "yhzcytb", verificationCodes: "yzmjl", listeningLevels: "tgdj",
  downloadPermissions: "xzqx", downloadQuota: "bfyxz", devices: "sbgl",
  musicSources: "yypz", musicCredentials: "yypj", musicCache: "hcgl",
  musicLinkLogs: "qlrz", cloudMusic: "wpyy", files: "wjgl", shares: "fxgl",
  listenTogether: "yqtgl", update: "bbfb", announcements: "gggl", faqs: "cjwt",
  content: "nryxy", appShare: "appfx", sidebarMenus: "clcd", businessPages: "ywym",
  redemptionCodes: "dhmgl", checkin: "qdgl", websiteRecords: "gwjl",
  appShareRecords: "fxjl", songDownloads: "gqxz", feedback: "fkgl",
  faultReports: "gzgl", systemAvailability: "yykyx", systemEmail: "yjfw",
  systemBootstrap: "qdygx", h5ApiProxy: "h5qqdl", systemFeedbackForm: "fkbdpz",
  systemDiscover: "fxypz", systemGateway: "wgydd", encryption: "jmbmd",
  decryptTool: "jmjmgj", scheduledTasks: "dsrw cron", dynamicConfig: "dtpz",
  runtimeConfig: "yxcl", systemStorage: "dxcc OSS", databaseMigration: "sjqy",
};

const configTargets = [
  { route: "systemStorage", section: "provider", title: "存储供应商", aliases: "R2 七牛 qiniu ccgys 大文件 小文件 公开桶 私有桶" },
  { route: "systemStorage", section: "links", title: "签名链接有效期", aliases: "qmljyxq ttl 时效 私有链接 安装包下载 音频签名" },
  { route: "systemStorage", section: "limits", title: "上传大小限制", aliases: "scdxxz 上传上限 头像 封面 单曲音频 字节" },
  { route: "downloadQuota", section: "guest-playback", title: "游客播放", aliases: "ykbf 试听 播放次数 游客总播放次数 耗尽提示 登录提示 guest guestTotalLimit guestLimitMessage" },
  { route: "downloadQuota", section: "playback-quality", title: "播放音质策略", aliases: "bfyz 音质 档位 最低档 网易云 realip nonVipQualityCount lowestQualityRouteEnabled wyRealIp" },
  { route: "downloadQuota", section: "download-tiers", title: "下载配额策略", aliases: "xzpe 次数 批量下载 游客下载 单日配额 每日下载 每周下载 每月下载 注册赠送 VIP档位 quota registerGiftExtraCount vipBatchLimits" },
  { route: "musicSources", section: "source-domains", title: "音源域名替换", aliases: "yyymth 服务地址 端点 endpoint" },
  { route: "musicCache", section: "cache-policy", title: "取链缓存策略", aliases: "qlhc TTL DFID 探测 缓存有效期" },
] satisfies { route: AdminRouteKey; section: string; title: string; aliases: string }[];

export type AdminSearchResult = {
  key: string;
  routeKey: AdminRouteKey;
  title: string;
  breadcrumb: string;
  path: string;
  section?: string;
  aliases: string;
};

const searchIndex = ADMIN_ROUTES.flatMap<AdminSearchResult>((route) => {
  const breadcrumb = [route.groupTitle, route.subGroupTitle].filter(Boolean).join(" / ");
  return [
    { key: route.key, routeKey: route.key, title: route.title, breadcrumb, path: route.path,
      aliases: `${initials[route.key]} ${route.key} ${route.path}` },
    ...configTargets.filter((target) => target.route === route.key).map((target) => ({
      key: `${route.key}:${target.section}`, routeKey: route.key, title: target.title,
      breadcrumb: [breadcrumb, route.title].filter(Boolean).join(" / "), path: route.path,
      section: target.section, aliases: target.aliases,
    })),
  ];
});

export function searchAdminWorkspace(query: string): AdminSearchResult[] {
  const normalized = query.trim().normalize("NFKC").toLowerCase();
  if (!normalized) return searchIndex.filter((item) => !item.section);

  const terms = normalized.split(/\s+/);
  return searchIndex.map((item) => {
    const title = item.title.toLowerCase();
    const aliases = item.aliases.toLowerCase();
    const haystack = `${title} ${aliases} ${item.breadcrumb.toLowerCase()}`;
    const score = !terms.every((term) => haystack.includes(term)) ? 0
      : title === normalized || aliases.split(/\s+/).includes(normalized) ? 4
      : title.startsWith(normalized) ? 3
      : title.includes(normalized) ? 2
      : 1;
    return { item, score };
  }).filter(({ score }) => score > 0).sort((a, b) => b.score - a.score).map(({ item }) => item);
}
