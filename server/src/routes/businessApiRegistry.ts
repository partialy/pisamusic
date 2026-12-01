import { Router, type RequestHandler } from "express";
import { normalizeH5ApiPath, type H5ApiProxyAuth } from "../config/h5ApiProxyPolicy";

export const BUSINESS_API_PREFIX = "/api/v1/biss";
export type BusinessApiManifestItem = {
  name: string;
  description: string;
  method: "GET" | "POST";
  path: string;
  auth: H5ApiProxyAuth;
  query?: Record<string, string[]>;
};
export type BusinessApiDefinition = Omit<BusinessApiManifestItem, "path" | "query"> & {
  /** 相对于 BUSINESS_API_PREFIX 的精确路径，例如 /activity/list。 */
  path: string;
};

/** 路由与 Manifest 同源注册。auth 仅是 Admin 推荐值，实际业务仍需自身鉴权。 */
export function createBusinessApiRegistry() {
  const router = Router({ caseSensitive: true, strict: true });
  const entries = new Map<string, BusinessApiManifestItem>();
  function register(definition: BusinessApiDefinition, ...handlers: RequestHandler[]) {
    const { method, path, auth, name, description } = definition;
    if (method !== "GET" && method !== "POST") throw new Error("业务接口仅支持 GET、POST");
    if (!["none", "device", "optional", "user"].includes(auth)) throw new Error("业务接口鉴权模式无效");
    if (typeof path !== "string" || !/^\/[a-z0-9_-]+(?:\/[a-z0-9_-]+)*$/.test(path) ||
        path === BUSINESS_API_PREFIX || path.startsWith(BUSINESS_API_PREFIX + "/")) {
      throw new Error("业务接口必须使用小写精确相对路径");
    }
    if (typeof name !== "string" || !name.trim() || name.length > 80 ||
        typeof description !== "string" || !description.trim() || description.length > 200) {
      throw new Error("业务接口必须提供名称和描述");
    }
    if (!handlers.length || handlers.some(handler => typeof handler !== "function")) throw new Error("业务接口缺少处理器");
    const fullPath = normalizeH5ApiPath(BUSINESS_API_PREFIX + path);
    const key = method + " " + fullPath;
    if (entries.has(key)) throw new Error("业务接口重复注册：" + key);
    if (method === "GET") router.get(path, ...handlers);
    else router.post(path, ...handlers);
    entries.set(key, { name: name.trim(), description: description.trim(), method, path: fullPath, auth });
  }
  return {
    router,
    register,
    manifest: (): BusinessApiManifestItem[] => [...entries.values()].map(item => ({ ...item })),
  };
}
export type BusinessApiRegistry = ReturnType<typeof createBusinessApiRegistry>;
