import { defaultH5ApiProxyPolicy } from "../config/h5ApiProxyPolicy";
import { createBusinessApiRegistry, type BusinessApiManifestItem } from "./businessApiRegistry";
import { registerFaqBusinessApis } from "./businessFaq";

const registry = createBusinessApiRegistry();
// 新业务模块在此调用 registerXxxBusinessApis(registry)，模块内通过 registry.register 同时注册路由和清单。
registerFaqBusinessApis(registry);
export const businessApiRouter = registry.router;

const legacyMetadata: Record<string, { name: string; description: string }> = {
  "GET /api/checkin/status": { name: "签到状态", description: "查询当前账号签到状态" },
  "POST /api/checkin": { name: "每日签到", description: "提交当前账号的签到" },
  "GET /api/checkin/history": { name: "签到记录", description: "分页查询当前账号签到记录" },
  "POST /api/redemption-codes/redeem": { name: "兑换码核销", description: "使用兑换码领取奖励" },
  "GET /api/redemption-codes/history": { name: "兑换记录", description: "分页查询当前账号兑换记录" },
  "GET /api/song-downloads/quota": { name: "下载配额", description: "查询当前设备或账号下载配额" },
  "GET /api/config/get": { name: "动态配置", description: "按授权的配置 ID 读取公开业务配置" },
  "GET /api/config/h5-music-sources": { name: "音质说明", description: "获取启用音源及音质名称" },
  "GET /api/config/h5-nav": { name: "业务导航配置", description: "获取 H5 页面导航显隐配置" },
  "GET /api/config/announcements": { name: "公告列表", description: "获取公开系统公告" },
};

export type BusinessApiCatalogItem = BusinessApiManifestItem & { kind: "business" | "legacy" };
export function getBusinessApiManifest(): BusinessApiCatalogItem[] {
  // 已有接口只作为快捷选择，不重复注册路由、不自动授予权限。
  const legacy = defaultH5ApiProxyPolicy().rules.flatMap(rule => rule.endpoints).flatMap(endpoint => {
    const meta = legacyMetadata[endpoint.method + " " + endpoint.path];
    if (!meta) return [];
    const { method, path, auth, query } = endpoint;
    return [{ ...meta, method, path, auth, ...(query ? { query } : {}), kind: "legacy" as const }];
  });
  return [...registry.manifest().map(item => ({ ...item, kind: "business" as const })), ...legacy];
}
