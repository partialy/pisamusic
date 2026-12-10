export type H5RecommendedOpenMode = "fullscreen_web" | "web";

export type H5PageStatus = "ready" | "placeholder";

export type H5PageCategory = "home" | "quota" | "quality" | "activity" | "docs";

export type H5PageApiCall = {
  method: "GET" | "POST";
  path: string;
  /** 仅固定值限制；分页等动态查询参数不在此登记。 */
  query?: Record<string, string[]>;
};

const pageApiCalls = (...calls: H5PageApiCall[]): H5PageApiCall[] => [
  { method: "GET", path: "/api/config/h5-nav" },
  ...calls,
];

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
  apiCalls: H5PageApiCall[];
};

export type H5PageManifestDocument = {
  schemaVersion: number;
  basePath: string;
  /** 聚合全部页面与公共模块的去重业务接口清单，供管理后台统一查看与一键放开。 */
  apiCalls: H5PageApiCall[];
  pages: H5PageManifestItem[];
};

export const H5_PAGE_MANIFEST_SCHEMA_VERSION = 2;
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
    apiCalls: pageApiCalls(),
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
    apiCalls: pageApiCalls(),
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
    apiCalls: pageApiCalls({ method: "GET", path: "/api/config/h5-music-sources" }),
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
    apiCalls: pageApiCalls({ method: "GET", path: "/api/song-downloads/quota" }),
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
    apiCalls: pageApiCalls({ method: "GET", path: "/api/config/get", query: { id: ["gain_method"] } }),
  },
  {
    key: "checkin",
    path: "/checkin",
    title: "每日签到",
    subtitle: "每日签到领取额外下载次数与连续签到奖励",
    category: "activity",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 50,
    apiCalls: pageApiCalls(
      { method: "GET", path: "/api/checkin/status" },
      { method: "POST", path: "/api/checkin" },
      // 签到记录为签到页的子路由，不新增导航入口。
      { method: "GET", path: "/api/checkin/history" },
    ),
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
    apiCalls: pageApiCalls(),
  },
  {
    key: "redeem",
    path: "/redeem",
    title: "兑换码中心",
    subtitle: "输入兑换码以兑换奖励",
    category: "activity",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 70,
    apiCalls: pageApiCalls(
      { method: "GET", path: "/api/config/get", query: { id: ["redeem_rule"] } },
      { method: "POST", path: "/api/redemption-codes/redeem" },
      { method: "GET", path: "/api/redemption-codes/history" },
    ),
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
    apiCalls: pageApiCalls(),
  },
  {
    key: "docs",
    path: "/docs",
    title: "常见问题",
    subtitle: "关于软件的使用方式和常见问题解决方案",
    category: "docs",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: false,
    sortOrder: 80,
    apiCalls: pageApiCalls(
      { method: "GET", path: "/api/v1/biss/faq/list" },
      { method: "GET", path: "/api/v1/biss/faq/detail" },
    ),
  },
];

export function collectAllH5ApiCalls(pages: H5PageManifestItem[] = H5_PAGE_MANIFEST): H5PageApiCall[] {
  const merged = new Map<string, H5PageApiCall>();
  const sorted = [...pages].sort((a, b) => a.sortOrder - b.sortOrder);
  for (const page of sorted) {
    for (const call of page.apiCalls) {
      const key = `${call.method} ${call.path}`;
      const existing = merged.get(key);
      if (!existing) {
        merged.set(key, {
          method: call.method,
          path: call.path,
          ...(call.query
            ? {
                query: Object.fromEntries(
                  Object.entries(call.query).map(([k, values]) => [k, [...new Set(values)]]),
                ),
              }
            : {}),
        });
        continue;
      }
      if (call.query) {
        const nextQuery: Record<string, string[]> = { ...(existing.query ?? {}) };
        for (const [k, values] of Object.entries(call.query)) {
          nextQuery[k] = [...new Set([...(nextQuery[k] ?? []), ...values])];
        }
        existing.query = nextQuery;
      }
    }
  }
  return [...merged.values()];
}

export function buildH5ManifestDocument(): H5PageManifestDocument {
  const pages = [...H5_PAGE_MANIFEST].sort((a, b) => a.sortOrder - b.sortOrder);
  return {
    schemaVersion: H5_PAGE_MANIFEST_SCHEMA_VERSION,
    basePath: H5_BASE_PATH,
    apiCalls: collectAllH5ApiCalls(pages),
    pages,
  };
}
