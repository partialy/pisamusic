/** 兼容旧发现页配置的直达路径；当前业务 H5 使用 HashRouter。 */
const legacyRoutes: Record<string, string> = {
  "/h5/redeem": "/redeem",
  "/h5/quality": "/quality",
  "/h5/faq": "/docs",
  "/h5/docs": "/docs",
  "/h5/quota": "/quota",
  "/h5/quota-rules": "/quota-rules",
  "/h5/boost": "/boost",
  "/h5/checkin": "/checkin",
  "/h5/checkin/history": "/checkin/history",
  "/h5/activity": "/activity",
  "/h5/contact": "/contact",
};

/** 调用方必须先完成业务域名校验；不改写外部链接或已有 hash 路由。 */
export function normalizeLegacyBusinessPageUrl(url: URL): void {
  const route = legacyRoutes[url.pathname.replace(/\/$/, "")];
  if (!route || !Object.hasOwn(legacyRoutes, url.pathname.replace(/\/$/, "")) || url.hash) return;
  url.pathname = "/h5/";
  url.hash = route;
}
