import { randomUUID } from "node:crypto";
import { getMusicServiceBaseUrl, normalizeMusicServiceBaseUrl } from "../../src/musicQuality/musicSourceRuntime";
import { decryptLegacyGateway } from "../system/encryption";
import { signGatewayUrl } from "../system/gatewaySigner";
import { getCachedBootstrapSync, getGatewaySignConfigCached } from "../system/systemClient";

export type GatewaySignConfig = { secret: string; as: string };

const MAX_RESPONSE_BYTES = 1024 * 1024;
const DEFAULT_TIMEOUT_MS = 15_000;
const COOKIE_NAME_RE = /^[!#$%&'*+.^_`|~0-9A-Za-z-]+$/;
const INVALID_COOKIE_VALUE_RE = /[;\x00-\x20\x7f-\uffff]/;

export type ProxyLoginSource = "wy" | "qq";

export type ProxyEndpointSnapshot = {
  source: ProxyLoginSource;
  baseUrl: string;
  gatewaySign: GatewaySignConfig;
};

export type ProxyRequestOptions = {
  method?: "GET" | "POST";
  params?: Record<string, string>;
  credentialHeader?: "X-Music-Credential";
  signal?: AbortSignal;
  fetcher?: typeof fetch;
  timeoutMs?: number;
};

export type ProxyResponse<T = Record<string, unknown>> = {
  status: number;
  body: T;
  setCookies: string[];
};

export class ProxyLoginTransportError extends Error {
  readonly stage: string;
  readonly reason: string;
  readonly httpStatus?: number;

  constructor(stage: string, reason: string, httpStatus?: number) {
    super(`代理登录请求失败（${stage}）：${reason}${httpStatus ? `（HTTP ${httpStatus}）` : ""}`);
    this.stage = stage;
    this.reason = reason;
    this.httpStatus = httpStatus;
  }
}

export class SessionCookieJar {
  private entries = new Map<string, string>();

  get size(): number {
    return this.entries.size;
  }

  get(name: string): string | undefined {
    return this.entries.get(name);
  }

  has(name: string): boolean {
    return this.entries.has(name);
  }

  set(name: string, value: string): void {
    if (!COOKIE_NAME_RE.test(name) || INVALID_COOKIE_VALUE_RE.test(value)) return;
    this.entries.set(name, value);
  }

  delete(name: string): void {
    this.entries.delete(name);
  }

  clear(): void {
    this.entries.clear();
  }

  snapshot(): Map<string, string> {
    return new Map(this.entries);
  }

  restore(snap: Map<string, string>): void {
    this.entries = new Map(snap);
  }

  replaceAll(pairs: Array<[string, string]>): void {
    this.entries.clear();
    for (const [k, v] of pairs) {
      this.set(k, v);
    }
  }

  toHeader(): string {
    return Array.from(this.entries, ([k, v]) => `${k}=${v}`).join("; ");
  }

  applySetCookies(lines: readonly string[], keepEmpty = false): void {
    const now = Date.now();
    for (const line of lines) {
      const [first, ...attrs] = line.split(";");
      const at = first.indexOf("=");
      if (at < 1) continue;
      const name = first.slice(0, at).trim();
      const value = first.slice(at + 1).trim();
      if (!COOKIE_NAME_RE.test(name) || INVALID_COOKIE_VALUE_RE.test(value)) continue;
      const maxAge = attrs.find((a) => /^\s*max-age=/i.test(a))?.replace(/^\s*max-age=/i, "").trim();
      const expires = attrs.find((a) => /^\s*expires=/i.test(a))?.replace(/^\s*expires=/i, "");
      const expired =
        maxAge && /^-?\d+$/.test(maxAge)
          ? Number(maxAge) <= 0
          : expires !== undefined && Date.parse(expires) <= now;
      if (expired || (!keepEmpty && !value)) {
        this.entries.delete(name);
      } else {
        this.entries.set(name, value);
      }
    }
  }
}

export function isTrustedProxyUrl(raw: string): boolean {
  try {
    const url = new URL(raw);
    if (url.username || url.password || url.search || url.hash || url.hostname.endsWith(".invalid")) {
      return false;
    }
    if (url.protocol === "https:") return true;
    return url.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
  } catch {
    return false;
  }
}

export async function resolveProxyEndpointSnapshot(source: ProxyLoginSource): Promise<ProxyEndpointSnapshot> {
  const bootstrap = getCachedBootstrapSync();
  const rawBase =
    source === "wy"
      ? normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.wyBaseUrl)
      : getMusicServiceBaseUrl("qq", bootstrap) || normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.msBaseUrl);

  if (!rawBase || !isTrustedProxyUrl(rawBase)) {
    throw new ProxyLoginTransportError("endpoint", `${source.toUpperCase()} 登录网关地址未配置或不受信任`);
  }
  const gatewaySign = await getGatewaySignConfigCached();
  if (!gatewaySign?.secret || !gatewaySign?.as) {
    throw new ProxyLoginTransportError("endpoint", "网关签名配置未就绪");
  }
  return {
    source,
    baseUrl: rawBase.endsWith("/") ? rawBase : `${rawBase}/`,
    gatewaySign,
  };
}

function getSetCookieLines(res: Response): string[] {
  const headers = res.headers as Headers & { getSetCookie?: () => string[] };
  if (typeof headers.getSetCookie === "function") {
    return headers.getSetCookie();
  }
  const single = res.headers.get("set-cookie");
  return single ? [single] : [];
}

async function readBoundedText(res: Response, stage: string): Promise<string> {
  const reader = res.body?.getReader();
  if (!reader) return "";
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const next = await reader.read();
    if (next.done) break;
    total += next.value.byteLength;
    if (total > MAX_RESPONSE_BYTES) {
      await reader.cancel().catch(() => {});
      throw new ProxyLoginTransportError(stage, "响应体超出大小限制");
    }
    chunks.push(next.value);
  }
  return Buffer.concat(chunks).toString("utf8");
}

function decodeGatewayJson(res: Response, rawText: string, stage: string): Record<string, unknown> {
  if (!rawText.trim()) return {};
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    throw new ProxyLoginTransportError(stage, "响应不是有效 JSON");
  }
  if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
    const obj = parsed as { isEnc?: boolean; encData?: string };
    if (obj.isEnc && typeof obj.encData === "string") {
      const respKey = res.headers.get("x-pm-random");
      if (!respKey) {
        throw new ProxyLoginTransportError(stage, "加密响应缺少解密头");
      }
      try {
        const inner = JSON.parse(decryptLegacyGateway(respKey, obj.encData));
        return inner && typeof inner === "object" && !Array.isArray(inner)
          ? (inner as Record<string, unknown>)
          : {};
      } catch {
        throw new ProxyLoginTransportError(stage, "加密响应解密失败");
      }
    }
    return parsed as Record<string, unknown>;
  }
  return {};
}

export async function requestProxyLogin(
  endpoint: ProxyEndpointSnapshot,
  jar: SessionCookieJar,
  path: string,
  options: ProxyRequestOptions = {},
): Promise<ProxyResponse<Record<string, unknown>>> {
  const method = options.method ?? "GET";
  const params = options.params ?? {};
  const url = new URL(path.replace(/^\//, ""), endpoint.baseUrl);
  // 非 QQ 源保留每请求唯一 UUID nonce + 时间戳防缓存；QQ 统一改由 X-ApiCache-Bypass: 1 控制缓存绕过。
  if (endpoint.source !== "qq") {
    url.searchParams.set("timestamp", Date.now().toString());
    url.searchParams.set("pisa_login_nonce", randomUUID());
  }

  const isJsonPost = method === "POST" && endpoint.source !== "qq";
  if (!isJsonPost) {
    for (const [k, v] of Object.entries(params)) {
      url.searchParams.set(k, v);
    }
  }
  const body = isJsonPost ? JSON.stringify(params) : undefined;
  const signed = signGatewayUrl(method, url.href, body ?? "", endpoint.gatewaySign);

  const headers: Record<string, string> = {
    ...signed.headers,
    "Cache-Control": "no-store, no-cache, max-age=0",
    Pragma: "no-cache",
    "X-ApiCache-Bypass": "1",
    Accept: "application/json",
  };
  if (isJsonPost) {
    headers["Content-Type"] = "application/json";
  }
  if (jar.size > 0) {
    const headerName = options.credentialHeader === "X-Music-Credential" ? "X-Music-Credential" : "Cookie";
    headers[headerName] = jar.toHeader();
  }

  const timeoutSignal = AbortSignal.timeout(options.timeoutMs ?? DEFAULT_TIMEOUT_MS);
  const signal = options.signal ? AbortSignal.any([options.signal, timeoutSignal]) : timeoutSignal;
  const fetcher = options.fetcher ?? fetch;

  let res: Response;
  try {
    res = await fetcher(signed.url, {
      method,
      headers,
      body,
      cache: "no-store",
      redirect: "error",
      signal,
    });
  } catch (error) {
    if (error instanceof Error && error.name === "AbortError") {
      throw new ProxyLoginTransportError(path, "请求已取消");
    }
    if (error instanceof Error && error.name === "TimeoutError") {
      throw new ProxyLoginTransportError(path, "请求超时");
    }
    throw new ProxyLoginTransportError(path, "网络请求失败或发生非预期跳转");
  }

  if (!res.ok) {
    await res.body?.cancel().catch(() => {});
    const reason = res.status === 401 || res.status === 403 ? "网关鉴权失败或拒绝访问" : "上游请求失败";
    throw new ProxyLoginTransportError(path, reason, res.status);
  }

  const setCookies = getSetCookieLines(res);
  const rawText = await readBoundedText(res, path);
  const decoded = decodeGatewayJson(res, rawText, path);
  return { status: res.status, body: decoded, setCookies };
}
