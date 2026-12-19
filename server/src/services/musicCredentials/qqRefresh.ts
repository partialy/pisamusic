import type { GatewaySignConfig } from "../gatewaySigner";
import { requestProxyJson } from "../musicProxy/request";
import { captureRefreshResponse, type RefreshResponse } from "./refreshResponse";
import { normalizedQqCookie, qqExpired, readQqIdentity, serializeQqCredential } from "./qqCredential";

export class CredentialRefreshError extends Error {
  constructor(message: string, public readonly kind: "retry" | "uncertain" | "reauthorize" | "configuration",
    public readonly retryAfterMs?: number) { super(message); }
}

export function retryAfterMs(header?: string | null) {
  if (!header) return undefined;
  const delay = /^\d+$/.test(header) ? Number(header) * 1000 : Date.parse(header) - Date.now();
  return Number.isFinite(delay) ? Math.max(0, delay) : undefined;
}

export function mergeQqRefreshReply(original: string, payload: unknown) {
  const value = payload as { code?: unknown; data?: unknown } | null;
  if (value?.code !== 0) throw new CredentialRefreshError("QQ 刷新未返回有效凭据", "uncertain");
  try { return serializeQqCredential(value.data, original); }
  catch { throw new CredentialRefreshError("QQ 刷新凭据无效或账号不一致", "reauthorize"); }
}

export async function refreshQqCookie(original: string, base: URL, signing: GatewaySignConfig | undefined,
  options: { signal?: AbortSignal; fetcher?: typeof fetch; onResponse?: (response: RefreshResponse) => void } = {}): Promise<string> {
  let cookie: string;
  try {
    if (readQqIdentity(original).wx) throw Error("wx");
    cookie = normalizedQqCookie(original);
  } catch { throw new CredentialRefreshError("QQ 凭据缺少登录字段、账号不一致或使用微信登录", "reauthorize"); }
  const target = new URL("login/refresh_credential", base);
  const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(5500)]) : AbortSignal.timeout(5500);
  let response: RefreshResponse | undefined;
  let body: unknown, status: number;
  const capture = (value: RefreshResponse) => { response = value; options.onResponse?.(value); };
  try {
    if (signing) {
      const result = await requestProxyJson(target, signing, { ...options, cookie, credentialHeader: "X-Music-Credential", signal, bypassCache: true, sendUpstreamKey: false, onResponse: capture });
      status = result.status;
      body = result.body;
    } else {
      const raw = await (options.fetcher ?? fetch)(target, { headers: { Cookie: cookie, "Cache-Control": "no-store", "X-ApiCache-Bypass": "1", Accept: "application/json" }, redirect: "manual", signal });
      status = raw.status;
      const captured = await captureRefreshResponse(raw);
      capture(captured);
      if (captured.truncated) throw Error("truncated");
      try { body = JSON.parse(captured.body); } catch { body = null; }
    }
  } catch {
    if (response?.status === 429) throw new CredentialRefreshError("QQ 登录服务限流", "retry", retryAfterMs(response.headers["retry-after"]));
    throw new CredentialRefreshError("QQ 刷新响应未能确认", "uncertain");
  }
  if (status === 429) throw new CredentialRefreshError("QQ 登录服务限流", "retry", retryAfterMs(response?.headers["retry-after"]));
  if (status === 401 && body && typeof body === "object" && "msg" in body &&
      typeof body.msg === "string" && /登录鉴权参数无效或已过期|登录参数错误|账号绑定|账号受限|账号已被封禁/.test(body.msg)) {
    throw new CredentialRefreshError("QQ 刷新授权失效，请重新授权", "reauthorize");
  }
  if (status === 403 || status === 404) throw new CredentialRefreshError("QQ 刷新接口不可用，请检查服务地址或权限", "configuration");
  if (status >= 500) throw new CredentialRefreshError("QQ 刷新服务暂不可用", "uncertain");
  if (status < 200 || status >= 300) throw new CredentialRefreshError("QQ 刷新请求被拒绝，请检查授权或服务配置", "configuration");
  return mergeQqRefreshReply(original, body);
}

export async function checkQqRefreshSession(original: string, target: { base: URL; signing?: GatewaySignConfig },
  options: { signal?: AbortSignal; fetcher?: typeof fetch } = {}) {
  try {
    const url = new URL("login/check_expired", target.base), cookie = normalizedQqCookie(original);
    if (target.signing) {
      const reply = await requestProxyJson(url, target.signing,
        { ...options, cookie, credentialHeader: "X-Music-Credential", bypassCache: true, sendUpstreamKey: false });
      return qqExpired(reply.status, reply.body);
    }
    const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(5500)]) : AbortSignal.timeout(5500);
    const reply = await (options.fetcher ?? fetch)(url, { headers: { Cookie: cookie, "Cache-Control": "no-store", "X-ApiCache-Bypass": "1" }, redirect: "manual", signal });
    const response = await captureRefreshResponse(reply);
    return response.truncated ? undefined : qqExpired(reply.status, JSON.parse(response.body));
  } catch { return undefined; }
}
