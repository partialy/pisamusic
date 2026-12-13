import { signGatewayUrl, type GatewaySignConfig } from "../gatewaySigner";
import { MusicLinkError, type MusicLinkResponse } from "../musicLinks/types";
import { captureRefreshResponse, type RefreshResponse } from "../musicCredentials/refreshResponse";
import type { CredentialSource } from "../musicCredentials/pool";

export type ProxyOperation = "link" | "link-v1" | "refresh" | "register" | "privilege-lite";
const paths: Record<"kg" | "kg-lite" | "wy", Partial<Record<ProxyOperation, string>>> = {
  kg: { link: "song/url", refresh: "login/token", register: "register/dev" },
  "kg-lite": { link: "song/url", refresh: "login/token", register: "register/dev", "privilege-lite": "privilege/lite" },
  wy: { link: "song/url", "link-v1": "song/url/v1", refresh: "login/refresh" },
};
export function buildProxyTarget(source: "kg" | "kg-lite" | "wy", base: URL, operation: ProxyOperation, query?: URLSearchParams): URL {
  const suffix = paths[source][operation];
  if (!suffix || base.protocol !== "https:" || base.username || base.password || base.search || base.hash) {
    throw new MusicLinkError(503, "音源代理端点配置无效");
  }
  const url = new URL(base.href);
  if (!url.pathname.endsWith("/")) url.pathname += "/";
  const target = new URL(suffix, url);
  if (query) target.search = query.toString();
  return target;
}

export type ProxyReply = MusicLinkResponse & { setCookies: string[] };
export async function requestProxyJson(target: URL, signing: GatewaySignConfig, options: {
  cookie?: string; credentialHeader?: "X-Music-Credential"; signal?: AbortSignal; fetcher?: typeof fetch; method?: "GET" | "POST"; body?: string; sendUpstreamKey?: boolean; bypassCache?: boolean; onResponse?: (response: RefreshResponse) => void;
} = {}): Promise<ProxyReply> {
  const method = options.method ?? "GET";
  const bodyText = method === "POST" ? options.body ?? "" : "";
  const signed = signGatewayUrl(method, target.href, bodyText, signing);
  const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(5500)]) : AbortSignal.timeout(5500);
  const key = options.sendUpstreamKey === false ? undefined : process.env.MUSIC_PROXY_UPSTREAM_KEY;
  try {
    const response = await (options.fetcher ?? fetch)(signed.url, {
      method, body: bodyText || undefined, headers: { ...signed.headers, ...(bodyText ? { "content-type": "application/json" } : {}), ...(options.cookie ? { [options.credentialHeader ?? "Cookie"]: options.cookie } : {}), ...(options.credentialHeader ? { "Cache-Control": "no-store" } : {}), ...(key ? { "x-key": key } : {}), ...(options.bypassCache ? { "x-apicache-bypass": "1" } : {}) },
      redirect: "manual", signal,
    });
    if (options.onResponse) {
      const captured = await captureRefreshResponse(response);
      options.onResponse(captured);
      if (captured.truncated || (response.status >= 300 && response.status < 400)) throw new MusicLinkError(502, "音源刷新响应不完整或异常跳转");
      let body: unknown = null;
      try { body = JSON.parse(captured.body); } catch { if (response.ok) throw new MusicLinkError(502, "音源响应格式无效"); }
      return { status: response.status, body, setCookies: captured.setCookies };
    }
    if (response.status >= 300 && response.status < 400) {
      await response.body?.cancel().catch(() => {});
      throw new MusicLinkError(502, "音源返回异常跳转");
    }
    if (response.headers.get("content-type")?.startsWith("text/html")) {
      await response.body?.cancel().catch(() => {});
      throw new MusicLinkError(502, "音源暂时需要验证");
    }
    let body: unknown = null;
    if (response.status !== 204) {
      const stream = response.body?.getReader();
      if (stream) {
        const chunks: Uint8Array[] = []; let size = 0;
        try {
          while (true) {
            const { done, value } = await stream.read();
            if (done) break;
            size += value.byteLength;
            if (size > 2 * 1024 * 1024) throw new MusicLinkError(502, "音源响应过大");
            chunks.push(value);
          }
        } finally { await stream.cancel().catch(() => {}); stream.releaseLock(); }
        try { body = JSON.parse(Buffer.concat(chunks).toString("utf8")); }
        catch {
          if (response.ok) throw new MusicLinkError(502, "音源响应格式无效");
        }
      }
    }
    return { status: response.status, body, setCookies: response.headers.getSetCookie() };
  } catch (error) {
    if (error instanceof MusicLinkError) throw error;
    throw new MusicLinkError(502, "音源取链请求失败");
  }
}

const secretKeys = new Set(["dfid", "cookie", "cookies", "set-cookie", "authorization", "token", "vip_token", "music_u", "music_a", "refresh_token", "access_token", "qm_keyst", "qqmusic_key", "musickey", "music_key", "psrf_qqaccess_token", "psrf_qqrefresh_token", "psrf_qqopenid", "psrf_qqunionid"]);
/** 公共取链响应中不能出现托管账号凭据；内部刷新保留原始响应。 */
export function publicProxyBody(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(publicProxyBody);
  if (!value || typeof value !== "object") return value;
  return Object.fromEntries(Object.entries(value).filter(([key]) => !secretKeys.has(key.toLowerCase())).map(([key, val]) => [key, publicProxyBody(val)]));
}
