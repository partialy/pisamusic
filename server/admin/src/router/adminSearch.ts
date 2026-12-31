import { ADMIN_ROUTES, type AdminRouteKey } from "./adminRoutes";

const initials: Record<AdminRouteKey, string> = {
  dashboard: "ybp", interfaceManagement: "jkgl music-service 接口网关 接口面板", apiDocs: "jkwd", tasks: "rwzx", users: "yhgl VIP pjyy sx 私信 会员运营 批量权益 发放福利 权益记录", benefitGrants: "qyff 权益发放记录 批次 福利",
  verificationCodes: "yzmjl", listeningLevels: "tgdj",
  permissions: "qxpz 权限配置 基础默认 VIP特权 用户权限",
  downloadPermissions: "xzqx", downloadQuota: "bfyxz", devices: "sbgl", imInbox: "lxzz sjx 联系作者 收件箱 即时通讯 消息会话 禁言名单 im inbox",
  musicSources: "yypz", musicCredentials: "yypj", musicCredentialPool: "hp pz", musicCache: "hcgl",
  musicLinkLogs: "qlrz", playbackSourceTraces: "hyrz 换源日志 换源流程 自动换源", cloudMusic: "wpyy", files: "wjgl", qualityCatalog: "yzml 音质目录 音质枚举 蝰蛇 母带 quality catalog", shares: "fxgl",
  listenTogether: "yqtgl", update: "bbfb", announcements: "gggl", notifications: "tzzx 站内通知 通知中心 通知模板 群发消息 notification", faqs: "cjwt",
  content: "nryxy", appShare: "appfx", sidebarMenus: "clcd", playerThemes: "bfqzt 播放器皮肤 主题包 上传 可视化搭配 星球星轨", lyricFonts: "gczt 歌词字体 字体库 ttf otf 上传", businessPages: "ywym H5配置 H5配置管理 业务页面",
  redemptionCodes: "dhmgl", checkin: "qdgl", websiteRecords: "gwjl",
  appShareRecords: "fxjl", songDownloads: "gqxz", extraQuotaLedger: "yjcsls 永久次数流水", feedback: "fkgl",
  faultReports: "gzgl", clientLogOverview: "rzgl 客户端日志 概览", clientDiagnosticLogs: "zdrz 诊断日志 全部 网络请求 代码报错 播放错误 下载错误 上报记录 故障 崩溃",
  clientFaultDiagnostics: "gzzd 故障诊断 崩溃 换源", clientLogBatches: "sbjl 上报记录 批次", clientLogConfig: "rzpz 日志配置 策略 清理", systemBasics: "jcpz 应用基础", systemAvailability: "yykyx", systemEmail: "yjfw",
  systemBootstrap: "qdygx", h5ApiProxy: "h5qqdl", systemFeedbackForm: "fkbdpz",
  systemDiscover: "fxypz", systemGateway: "wgydd", encryption: "jmbmd",
  decryptTool: "jmjmgj", scheduledTasks: "dsrw cron", dynamicConfig: "dtpz",
  systemLogs: "xtrz dlrz 登录日志 后台登录 管理员 审计 IP 安全", runtimeConfig: "yxcl", authConfig: "rzpz 运行策略 yxcl", websiteRateLimit: "gwxl 运行策略 yxcl", systemSync: "sjtb", systemIm: "jstx lxzz 即时通讯 联系作者 作者配置 官方头像 释放策略 im", systemRequestCache: "qqhc cache", systemNodes: "jdgl 主机 从机 多机 部署 心跳", systemStorage: "dxcc OSS", databaseMigration: "sjqy sjkgl 数据迁移 数据库版本 完整结构校验 schema migration 备份",
};

const configTargets = [
  { route: "users", section: "benefit-grants", title: "权益发放记录", aliases: "qyff 批量权益 发放福利 权益历史" },
  { route: "authConfig", section: "verification", title: "验证码", aliases: "yzm 验证码限流 发送频率" },
  { route: "authConfig", section: "auth", title: "认证与会话", aliases: "rzyhh 设备注册上限 登录 会话 token auth" },
  { route: "websiteRateLimit", section: "download_rate_limit", title: "下载限流", aliases: "xzxl 下载请求 IP 限流" },
  { route: "websiteRateLimit", section: "web_music_rate_limit", title: "网页音乐限流", aliases: "wyyyxl 试听取链 搜索 歌词 限流" },
  { route: "websiteRateLimit", section: "bot_blocking", title: "爬虫拦截", aliases: "pclj UA User-Agent bot" },
  { route: "systemBasics", section: "sync", title: "数据同步", aliases: "sjtb 账号同步 同步日志 冲突保护" },
  { route: "imInbox", section: "im-config", title: "联系作者配置", aliases: "jstx lxzz 即时通讯 联系作者 作者绑定 官方昵称 官方头像 连接释放 限流 im" },
  { route: "appShareRecords", section: "app-share-config", title: "App分享", aliases: "appfx App 分享配置 二维码 分享文案 分享图标" },
  { route: "downloadQuota", section: "download-permissions", title: "下载权限", aliases: "xzqx 全局下载权限 用户下载权限 下载授权" },
  { route: "downloadQuota", section: "song-download-overview", title: "概览与排行", aliases: "gqxz 歌曲下载 下载统计 下载趋势 排行" },
  { route: "downloadQuota", section: "song-download-leaderboard", title: "下载排行榜", aliases: "xzphb 用户排行 谁下载最多 活跃天数 下载次数排行 账号榜 游客设备榜" },
  { route: "downloadQuota", section: "song-download-records", title: "下载流水", aliases: "xzls 歌曲下载 下载记录" },
  { route: "downloadQuota", section: "extra-quota-ledger", title: "永久次数流水", aliases: "永久次数 额外次数 奖励 收支 账本 对账" },
  { route: "downloadQuota", section: "song-download-quota", title: "配额用量明细", aliases: "peylmx 下载用量 用户配额 设备配额" },
  { route: "systemStorage", section: "provider", title: "存储供应商", aliases: "R2 七牛 qiniu ccgys 大文件 小文件 公开桶 私有桶" },
  { route: "systemStorage", section: "links", title: "签名链接有效期", aliases: "qmljyxq ttl 时效 私有链接 安装包下载 音频签名" },
  { route: "systemStorage", section: "limits", title: "上传大小限制", aliases: "scdxxz 上传上限 头像 封面 单曲音频 字节" },
  { route: "downloadQuota", section: "guest-playback", title: "游客播放", aliases: "ykbf 试听 播放次数 游客总播放次数 耗尽提示 登录提示 guest guestTotalLimit guestLimitMessage" },
  { route: "downloadQuota", section: "playback-quality", title: "播放路由策略", aliases: "bfyz 音质 档位 最低档 网易云 realip nonVipQualityCount lowestQualityRouteEnabled wyRealIp" },
  { route: "downloadQuota", section: "source-fallback", title: "播放换源策略", aliases: "zdhy 换源 自动换源 自动换源策略 播放自动换源 酷狗 酷我 网易 QQ playbackSourceFallback" },
  { route: "downloadQuota", section: "download-source-fallback", title: "下载换源策略", aliases: "xz zdhy 下载自动换源策略 KG WY KW QQ songDownload.sourceFallbackPolicy" },
  { route: "downloadQuota", section: "download-quality-mapping", title: "下载音质映射", aliases: "xzyzyp 音质档位 降级 songDownload.qualityMapping" },
  { route: "downloadQuota", section: "download-tiers", title: "下载配额策略", aliases: "xzpe 次数 批量下载 游客下载 单日配额 每日下载 每周下载 每月下载 注册赠送 VIP档位 quota dailyHardLimit 单日下载上限 registerGiftExtraCount vipBatchLimits" },
  { route: "musicSources", section: "source-domains", title: "音源域名替换", aliases: "yyymth 服务地址 端点 endpoint" },
  { route: "musicCache", section: "cache-policy", title: "取链缓存策略", aliases: "qlhc TTL DFID 探测 缓存有效期" },
  { route: "systemBasics", section: "service-status", title: "服务开关与维护提示", aliases: "应用可用性 yykyx wh tx 停服 维护 服务开关 appAvailable unavailableReason" },
  { route: "systemBasics", section: "email-gateway", title: "验证码发信网关", aliases: "邮件服务 yjfw yzmfxwg 邮件验证码 发信地址 邮件网关 serviceUrl" },
  { route: "systemBasics", section: "email-providers", title: "邮件服务商", aliases: "yjfws 邮件默认服务商 mail provider" },
  { route: "systemBasics", section: "bootstrap-version", title: "启动配置版本", aliases: "启动与更新 qdygx qdpzbb 启动版本 启动更新时间 bootstrap" },
  { route: "systemBasics", section: "desktop-updater", title: "桌面自动更新", aliases: "zmzdgx PC更新 PC自动更新 启动检查 Feed updater" },
  { route: "systemDiscover", section: "modules", title: "发现页模块编排", aliases: "fxypz 发现页配置 积木 开关 排序 预览" },
  { route: "systemDiscover", section: "notices", title: "发现页公告与轮播", aliases: "fxygg 运营轮播 服务入口 常见问题" },
  { route: "feedback", section: "feedback-types", title: "反馈类型", aliases: "反馈表单配置 fkbdpz fklx 反馈分类 反馈类型提示" },
  { route: "feedback", section: "feedback-limits", title: "反馈提交限制", aliases: "fktjxz 反馈字数 描述字数上限 反馈图片数量 单张图片大小" },
  { route: "systemGateway", section: "decrypt-tool", title: "加解密工具", aliases: "加密解密工具 解密 jmjmgj encData x-pm-random" },
  { route: "systemGateway", section: "gateway-sign", title: "网关签名", aliases: "wgqm 签名密钥 签名算法 gatewaySign" },
  { route: "systemGateway", section: "gateway-endpoints", title: "音源端点入口", aliases: "yydd 音源端点 网关端点" },
  { route: "businessPages", section: "proxy-status", title: "H5 请求代理状态", aliases: "qqdlzt h5qqdl H5 请求代理 H5代理开关" },
  { route: "businessPages", section: "proxy-rules", title: "业务来源与接口规则", aliases: "ywlyjk H5 鉴权 业务域名 允许来源 接口白名单 proxy origin" },
  { route: "encryption", section: "plaintext-paths", title: "明文路径", aliases: "mwlj 明文白名单 明文接口 通配路径 plaintextPaths x-pm-random" },
  { route: "dynamicConfig", section: "dynamic-entries", title: "动态配置列表", aliases: "dtpzlb 配置ID 键值 可信原生动作来源 trusted_action_origins gain_method" },
  { route: "content", section: "agreement", title: "服务协议", aliases: "fwxy 用户协议 条款 agreement" },
  { route: "content", section: "privacy", title: "隐私政策", aliases: "yszc 隐私条款 推广隐私 privacy" },
  { route: "content", section: "about", title: "关于我们", aliases: "gywm 版权 官网 应用简介 about" },
  { route: "content", section: "contact", title: "联系我们", aliases: "lxwm 联系方式 交流群 邮箱 contact" },
  { route: "sidebarMenus", section: "list", title: "侧栏横栏区块", aliases: "clhl 横栏入口 横栏排序 侧栏红点" },
  { route: "sidebarMenus", section: "grid", title: "侧栏宫格入口", aliases: "clgg 三宫格 四宫格 宫格布局" },
  { route: "sidebarMenus", section: "builtin", title: "侧栏内置入口", aliases: "clnz 导入歌单 链接导入 定时关闭 主题外观" },
  { route: "businessPages", section: "business-domain", title: "H5 业务域名", aliases: "ywym 业务页面域名 批量替换 origin" },
  { route: "businessPages", section: "business-nav", title: "H5 业务导航", aliases: "ywdh 右上角导航 页面显隐 H5 导航" },
  { route: "checkin", section: "checkin-rules", title: "每日签到规则", aliases: "qdgz 签到开关 同设备账号限制 签到说明" },
  { route: "checkin", section: "checkin-rewards", title: "七天连签奖励", aliases: "lxjl 签到奖励 阶梯奖励 连续签到 VIP 时长 下载次数" },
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
