import { normalizeH5ApiProxyPolicy } from "../config/h5ApiProxyPolicy";

export type H5PageApiCall = {
  method: "GET" | "POST";
  path: string;
  query?: Record<string, string[]>;
};

/** 远程页面清单只是声明，不能直接成为授权规则。旧版或无效声明保留为未知。 */
export function parsePageApiCalls(raw: unknown): H5PageApiCall[] | undefined {
  if (!Array.isArray(raw) || raw.length > 100) return undefined;
  try {
    const endpoints = raw.map(value => {
      if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("接口声明无效");
      const { method, path, query } = value as Record<string, unknown>;
      return { method, path, query, auth: "none", enabled: true };
    });
    const normalized = normalizeH5ApiProxyPolicy({
      enabled: false,
      rules: [{ origin: "https://manifest.invalid", enabled: false, endpoints }],
    });
    return normalized.rules[0].endpoints.map(({ method, path, query }) => ({
      method, path, ...(query ? { query } : {}),
    }));
  } catch { return undefined; }
}
