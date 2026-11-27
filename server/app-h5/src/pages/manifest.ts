export type H5RecommendedOpenMode = "fullscreen_web" | "web";

export type H5PageStatus = "ready" | "placeholder";

export type H5PageCategory = "home" | "quota" | "quality" | "activity" | "docs";

export type H5PageManifestItem = {
  key: string;
  path: string;
  title: string;
  subtitle: string;
  category: H5PageCategory;
  status: H5PageStatus;
  /** 建议在客户端侧栏/九宫格中采用的打开方式，H5 自带顶栏时建议 fullscreen_web */
  recommendedOpenMode: H5RecommendedOpenMode;
  /** 建议在弹窗公告中是否保留客户端自带顶栏（false 表示 H5 自带顶栏，避免双顶栏） */
  recommendedShowHeaderBar: boolean;
  /** 是否支持后台模拟游客/登录/VIP 用户预览态 */
  supportsMockUser: boolean;
  sortOrder: number;
};

export type H5PageManifestDocument = {
  schemaVersion: number;
  basePath: string;
  pages: H5PageManifestItem[];
};

export const H5_PAGE_MANIFEST_SCHEMA_VERSION = 1;
export const H5_BASE_PATH = "/h5";
export const QUALITY_GUIDE_SUBTITLE = "KG和WY相对稳定，其他源偶尔会失败，建议优先使用稳定的源";
export const BOOST_PAGE_TITLE = "提升配额";
export const BOOST_PAGE_SUBTITLE = "获取更多下载限额";

export const H5_PAGE_MANIFEST: H5PageManifestItem[] = [
  {
    key: "home",
    path: "/",
    title: "服务中心首页",
    subtitle: "聚合配额查询、规则说明、音质权限、签到与兑换入口",
    category: "home",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 1,
  },
  {
    key: "quota-rules",
    path: "/quota-rules",
    title: "下载配额说明",
    subtitle: "了解下载次数及额外次数规则",
    category: "quota",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: false,
    sortOrder: 10,
  },
  {
    key: "quality",
    path: "/quality",
    title: "音质说明",
    subtitle: QUALITY_GUIDE_SUBTITLE,
    category: "quality",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: false,
    sortOrder: 20,
  },
  {
    key: "quota",
    path: "/quota",
    title: "下载配额查询",
    subtitle: "查看当前登录账号的剩余下载额度与周期刷新情况",
    category: "quota",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 30,
  },
  {
    key: "boost",
    path: "/boost",
    title: BOOST_PAGE_TITLE,
    subtitle: BOOST_PAGE_SUBTITLE,
    category: "quota",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 40,
  },
  {
    key: "checkin",
    path: "/checkin",
    title: "每日签到",
    subtitle: "每日签到领取额外下载次数（规划中占位页）",
    category: "activity",
    status: "placeholder",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 50,
  },
  {
    key: "activity",
    path: "/activity",
    title: "活动中心",
    subtitle: "限时活动与福利任务说明（规划中占位页）",
    category: "activity",
    status: "placeholder",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 60,
  },
  {
    key: "redeem",
    path: "/redeem",
    title: "兑换码中心",
    subtitle: "输入兑换码领取 VIP 时长或额外下载次数（规划中占位页）",
    category: "activity",
    status: "placeholder",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 70,
  },
  {
    key: "contact",
    path: "/contact",
    title: "联系作者",
    subtitle: "联系方式将在此页面开放。",
    category: "docs",
    status: "placeholder",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: false,
    sortOrder: 75,
  },
  {
    key: "docs",
    path: "/docs",
    title: "使用文档与常见问题",
    subtitle: "客户端功能指引与常见问题解答（规划中占位页）",
    category: "docs",
    status: "placeholder",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: false,
    sortOrder: 80,
  },
];

export function buildH5ManifestDocument(): H5PageManifestDocument {
  return {
    schemaVersion: H5_PAGE_MANIFEST_SCHEMA_VERSION,
    basePath: H5_BASE_PATH,
    pages: [...H5_PAGE_MANIFEST].sort((a, b) => a.sortOrder - b.sortOrder),
  };
}
