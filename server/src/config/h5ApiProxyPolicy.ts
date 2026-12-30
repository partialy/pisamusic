export type H5ApiProxyAuth = "none" | "device" | "optional" | "user";
export type H5ApiEndpointRule = {
  method: "GET" | "POST";
  path: string;
  auth: H5ApiProxyAuth;
  enabled: boolean;
  description?: string;
  query?: Record<string, string[]>;
};
export type H5ApiProxyRule = {
  origin: string;
  enabled: boolean;
  description?: string;
  endpoints: H5ApiEndpointRule[];
};
export type H5ApiProxyPolicy = {
  enabled: boolean;
  version: number;
  updatedAt: number;
  rules: H5ApiProxyRule[];
};

export class H5ApiProxyValidationError extends Error {}
export class H5ApiProxyConflictError extends Error {}

const initialEndpoints: H5ApiEndpointRule[] = [
  { method: "GET", path: "/api/checkin/status", auth: "optional", enabled: true },
  { method: "POST", path: "/api/checkin", auth: "user", enabled: true },
  { method: "GET", path: "/api/checkin/history", auth: "user", enabled: true },
  { method: "POST", path: "/api/redemption-codes/redeem", auth: "user", enabled: true },
  { method: "GET", path: "/api/redemption-codes/history", auth: "user", enabled: true },
  { method: "GET", path: "/api/song-downloads/quota", auth: "optional", enabled: true },
  { method: "GET", path: "/api/config/get", auth: "none", enabled: true, query: { id: ["gain_method", "redeem_rule"] } },
  { method: "GET", path: "/api/config/h5-music-sources", auth: "none", enabled: true },
  { method: "GET", path: "/api/config/h5-nav", auth: "none", enabled: true },
  { method: "GET", path: "/api/config/announcements", auth: "none", enabled: true },
];

export function defaultH5ApiProxyPolicy(): H5ApiProxyPolicy {
  return { enabled: false, version: 0, updatedAt: 0, rules: [{
    origin: "https://pisamusic.partialy.cn", enabled: true,
    description: "官方业务页面", endpoints: structuredClone(initialEndpoints),
  }] };
}

function invalid(message: string): never {
  throw new H5ApiProxyValidationError(message);
}
function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid("配置必须为对象");
  return value as Record<string, unknown>;
}
function bool(value: unknown): boolean {
  if (typeof value !== "boolean") invalid("启用状态必须为布尔值");
  return value;
}
function description(value: unknown): string | undefined {
  if (value === undefined || value === "") return undefined;
  if (typeof value !== "string" || value.length > 200) invalid("备注最多 200 个字符");
  return value.trim();
}
/** pnpm dev 使用 ts-node-dev；普通 node 启动默认保持正式环境限制。 */
export function allowsDevH5HttpOrigin(): boolean {
  return process.env.NODE_ENV === "development" ||
    (process.env.NODE_ENV !== "production" && process.env.TS_NODE_DEV === "true");
}

export function normalizeH5ApiOrigin(value: unknown, allowHttp = allowsDevH5HttpOrigin()): string {
  if (typeof value !== "string" || value.length > 300) invalid("业务域名格式无效");
  const clean = value.trim();
  let url: URL;
  try { url = new URL(clean); } catch { return invalid("业务域名格式无效"); }
  if ((url.protocol !== "https:" && !(allowHttp && url.protocol === "http:")) ||
      url.username || url.password || url.pathname !== "/" ||
      url.search || url.hash || !/^https?:\/\/[a-zA-Z0-9.-]+(?::[0-9]+)?\/?$/.test(clean)) {
    invalid(allowHttp
      ? "开发模式下业务域名必须为精确 HTTP/HTTPS Origin，可包含端口，禁止路径、凭证及通配符"
      : "业务域名必须为精确 HTTPS Origin，可包含端口，禁止路径、凭证及通配符");
  }
  return url.origin;
}

export function normalizeH5ApiPath(value: unknown): string {
  if (typeof value !== "string" || value.length > 300 ||
      !/^\/api\/[A-Za-z0-9_-]+(?:\/[A-Za-z0-9_-]+)*$/.test(value)) {
    invalid("接口必须为精确 /api 路径，不含查询参数、编码字符或通配符");
  }
  const denied = ["/api/admin", "/api/auth", "/api/device", "/api/setup", "/api/config/startup",
    "/api/config/desktop-startup", "/api/config/bootstrap", "/api/config/v2/startup",
    "/api/config/v2/desktop-startup", "/api/config/v2/bootstrap", "/api/config/h5-api-proxy"];
  const lower = value.toLowerCase();
  if (denied.some(path => lower === path || lower.startsWith(path + "/"))) invalid("该接口不可向 H5 开放");
  return value;
}

function normalizeQuery(value: unknown, path: string): Record<string, string[]> | undefined {
  if (value === undefined) {
    if (path.toLowerCase() === "/api/config/get") invalid("动态配置接口必须限制 id 参数");
    return undefined;
  }
  const input = record(value);
  const entries = Object.entries(input);
  if (!entries.length || entries.length > 16) invalid("查询参数限制必须包含 1 至 16 项");
  const result: Record<string, string[]> = Object.create(null);
  for (const [key, raw] of entries) {
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(key) || !Array.isArray(raw) || !raw.length || raw.length > 64 ||
      raw.some(v => typeof v !== "string" || !v.length || v.length > 256)) invalid("查询参数白名单格式无效");
    result[key] = [...new Set(raw as string[])];
  }
  if (path.toLowerCase() === "/api/config/get" && (!result.id || Object.keys(result).length !== 1)) invalid("动态配置接口只允许受限 id 参数");
  return result;
}

export function normalizeH5ApiProxyPolicy(value: unknown, allowHttp = allowsDevH5HttpOrigin()): Pick<H5ApiProxyPolicy, "enabled" | "rules"> {
  const input = record(value);
  const enabled = bool(input.enabled);
  if (!Array.isArray(input.rules) || input.rules.length > 32) invalid("最多支持 32 个业务域名");
  const origins = new Set<string>();
  const rules = input.rules.map(raw => {
    const item = record(raw);
    const origin = normalizeH5ApiOrigin(item.origin, allowHttp);
    if (origins.has(origin)) invalid("业务域名重复");
    origins.add(origin);
    if (!Array.isArray(item.endpoints) || item.endpoints.length > 100) invalid("每个业务域名最多支持 100 条规则");
    const seen = new Set<string>();
    const endpoints = item.endpoints.map(rawEndpoint => {
      const endpoint = record(rawEndpoint);
      const method = endpoint.method;
      if (method !== "GET" && method !== "POST") invalid("仅支持 GET、POST");
      const path = normalizeH5ApiPath(endpoint.path);
      const auth = endpoint.auth;
      if (auth !== "none" && auth !== "device" && auth !== "optional" && auth !== "user") invalid("鉴权模式无效");
      const key = method + " " + path;
      if (seen.has(key)) invalid("接口规则重复");
      seen.add(key);
      const query = normalizeQuery(endpoint.query, path);
      return { method, path, auth, enabled: bool(endpoint.enabled), description: description(endpoint.description), ...(query ? { query } : {}) } satisfies H5ApiEndpointRule;
    });
    return { origin, enabled: bool(item.enabled), description: description(item.description), endpoints };
  });
  if (JSON.stringify(rules).length > 100_000) invalid("配置过大");
  return { enabled, rules };
}

export function parseStoredH5ApiProxyPolicy(value: unknown, allowHttp = allowsDevH5HttpOrigin()): H5ApiProxyPolicy {
  const input = record(value);
  if (typeof input.version !== "number" || !Number.isSafeInteger(input.version) || input.version < 0 ||
      typeof input.updatedAt !== "number" || !Number.isSafeInteger(input.updatedAt) || input.updatedAt < 0) invalid("配置版本无效");
  // 已存开发规则切回正式模式后不下发 HTTP；其他 HTTPS 规则继续有效。
  const policy = normalizeH5ApiProxyPolicy(input, true);
  return { ...policy, rules: allowHttp ? policy.rules : policy.rules.filter(rule => rule.origin.startsWith("https://")),
    version: input.version, updatedAt: input.updatedAt };
}
