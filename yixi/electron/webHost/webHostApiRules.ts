export type ProxyAuth = "none" | "device" | "optional" | "user";
type Endpoint = { method: "GET" | "POST"; path: string; auth: ProxyAuth; enabled: boolean; query?: Record<string, string[]> };
type Rule = { origin: string; enabled: boolean; endpoints: Endpoint[] };
export type Policy = { enabled: boolean; version: number; updatedAt: number; rules: Rule[] };
export type AuthorizedProxyRequest = { method: "GET" | "POST"; path: string; auth: ProxyAuth };
export type ProxyErrorCode = "PROXY_DISABLED" | "ORIGIN_NOT_ALLOWED" | "PATH_NOT_ALLOWED" | "METHOD_NOT_ALLOWED" | "POLICY_UNAVAILABLE" | "INVALID_PARAMS";
export class ProxyPolicyError extends Error {
  readonly code: ProxyErrorCode;
  constructor(code: ProxyErrorCode, message: string) { super(message); this.code = code; }
}

const denied = ["/api/admin", "/api/auth", "/api/device", "/api/setup", "/api/config/startup", "/api/config/desktop-startup", "/api/config/bootstrap", "/api/config/v2/startup", "/api/config/v2/desktop-startup", "/api/config/v2/bootstrap", "/api/config/h5-api-proxy"];
function validPath(path: string) {
  const lower = path.toLowerCase();
  return path.length <= 300 && /^\/api\/[A-Za-z0-9_-]+(?:\/[A-Za-z0-9_-]+)*$/.test(path) &&
    !denied.some(p => lower === p || lower.startsWith(p + "/"));
}
function object(raw: unknown): Record<string, unknown> {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) throw new Error("配置格式无效");
  return raw as Record<string, unknown>;
}
function bool(value: unknown): boolean {
  if (typeof value !== "boolean") throw new Error("配置格式无效");
  return value;
}
export function documentOrigin(raw: string, allowHttp = false): string | null {
  try {
    const url = new URL(raw);
    return (url.protocol === "https:" || (allowHttp && url.protocol === "http:")) && !url.username && !url.password ? url.origin : null;
  } catch { return null; }
}
export function parseProxyPolicy(raw: unknown, allowHttp = false): Policy {
  const p = object(raw);
  if (typeof p.version !== "number" || !Number.isSafeInteger(p.version) || p.version < 0 ||
      typeof p.updatedAt !== "number" || !Number.isSafeInteger(p.updatedAt) || p.updatedAt < 0 ||
      !Array.isArray(p.rules) || p.rules.length > 32) throw new Error("配置格式无效");
  const origins = new Set<string>();
  const rules = p.rules.map(value => {
    const rule = object(value);
    if (typeof rule.origin !== "string" || documentOrigin(rule.origin, true) !== rule.origin ||
        origins.has(rule.origin) || !Array.isArray(rule.endpoints) || rule.endpoints.length > 100) throw new Error("来源配置无效");
    origins.add(rule.origin);
    const seen = new Set<string>();
    const endpoints = rule.endpoints.map(value => {
      const e = object(value);
      if ((e.method !== "GET" && e.method !== "POST") || typeof e.path !== "string" || !validPath(e.path) ||
          (e.auth !== "none" && e.auth !== "device" && e.auth !== "optional" && e.auth !== "user")) throw new Error("接口配置无效");
      const key = e.method + " " + e.path;
      if (seen.has(key)) throw new Error("接口规则重复");
      seen.add(key);
      let query: Record<string, string[]> | undefined;
      if (e.query !== undefined) {
        const entries = Object.entries(object(e.query));
        if (!entries.length || entries.length > 16) throw new Error("查询参数规则无效");
        query = Object.create(null) as Record<string, string[]>;
        for (const [key, values] of entries) {
          if (!/^[A-Za-z0-9_-]{1,64}$/.test(key) || !Array.isArray(values) || !values.length || values.length > 64 ||
              values.some(v => typeof v !== "string" || !v.length || v.length > 256)) throw new Error("查询参数规则无效");
          query[key] = values as string[];
        }
      }
      if (e.path.toLowerCase() === "/api/config/get" && (!query?.id || Object.keys(query).length !== 1)) throw new Error("动态配置 ID 未限制");
      return { method: e.method, path: e.path, auth: e.auth, enabled: bool(e.enabled), query } satisfies Endpoint;
    });
    return { origin: rule.origin, enabled: bool(rule.enabled), endpoints };
  });
  return { enabled: bool(p.enabled), version: p.version, updatedAt: p.updatedAt, rules: rules.filter(rule => allowHttp || rule.origin.startsWith("https://")) };
}

export function authorizeProxyRequest(policy: Policy, origin: string, rawMethod: string, rawPath: string): AuthorizedProxyRequest {
  if (!policy.enabled) throw new ProxyPolicyError("PROXY_DISABLED", "宿主请求代理未启用");
  const source = policy.rules.find(r => r.enabled && r.origin === origin);
  if (!source) throw new ProxyPolicyError("ORIGIN_NOT_ALLOWED", "当前业务域名未授权");
  const method = rawMethod.trim().toUpperCase();
  if (method !== "GET" && method !== "POST") throw new ProxyPolicyError("METHOD_NOT_ALLOWED", "不支持该请求方法");
  if (rawPath.length > 4096 || /[\x00-\x20\x7f#\\]/.test(rawPath)) throw new ProxyPolicyError("INVALID_PARAMS", "请求路径无效");
  const split = rawPath.indexOf("?");
  const path = split < 0 ? rawPath : rawPath.slice(0, split);
  if (!validPath(path)) throw new ProxyPolicyError("PATH_NOT_ALLOWED", "当前接口未授权");
  const endpoint = source.endpoints.find(e => e.enabled && e.path === path && e.method === method);
  if (!endpoint) throw new ProxyPolicyError("PATH_NOT_ALLOWED", "当前接口未授权");
  const params = new URLSearchParams(split < 0 ? "" : rawPath.slice(split + 1));
  const seen = new Set<string>();
  for (const [key, value] of params) {
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(key) || seen.has(key) || /[\x00-\x1f\x7f]/.test(value) || value.length > 2048 ||
        (endpoint.query && !endpoint.query[key]?.includes(value))) throw new ProxyPolicyError("INVALID_PARAMS", "查询参数不在允许范围内");
    seen.add(key);
  }
  if (endpoint.query && Object.keys(endpoint.query).some(key => !seen.has(key))) throw new ProxyPolicyError("INVALID_PARAMS", "缺少受控查询参数");
  const query = params.toString();
  return { method, path: query ? path + "?" + query : path, auth: endpoint.auth };
}
