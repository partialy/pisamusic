import type { DbClient } from "../../db/core/types";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { buildProxyTarget, requestProxyJson, type ProxyReply } from "../musicProxy/request";
import { mergeCookie, neteaseRequestCookie, parseCookie, type CookiePair } from "./cookie";
import { ensureKgCredentialDevice, isKgDeviceSource, withKgDfid, normalizeKgDeviceCookie } from "./kgCredentialDevice";
import { validateKgLiteCookie } from "./fingerprint";
import { mergeKugouLoginCookies } from "./loginUpstream";
import { isRefreshableCredentialSource } from "./pool";
import type { RefreshResponse } from "./refreshResponse";
import { CredentialRefreshError, refreshQqCookie, retryAfterMs } from "./qqRefresh";
type GatewayCredentialSource = "kg" | "kg-lite" | "wy";

function fields(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
function scalar(value: unknown): string {
  return typeof value === "string" || typeof value === "number" || typeof value === "boolean" ? String(value).trim() : "";
}
function validCredential(value: string): boolean {
  return !!value && value !== "null" && value !== "undefined";
}
function kugouRefreshRequestFields(token: string, userid: string, vipType: string, vipToken: string): CookiePair[] {
  return [
    { name: "KUGOU_API_PLATFORM", value: "undefined" },
    { name: "token", value: token },
    { name: "userid", value: userid },
    { name: "vip_type", value: vipType || "0" },
    { name: "vip_token", value: vipToken },
  ];
}

/** 对齐 PM ThirdPartyAccountsRepository 使用的刷新请求，而非旧 proxy-service 的刷新策略。 */
export function buildCredentialRefreshRequest(source: GatewayCredentialSource, original: string, base: URL,
  settings: { wyOs: string; wyAppver: string }, now = Date.now()) {
  const query = new URLSearchParams();
  let cookie: string;
  if (source === "kg" || source === "kg-lite") {
    const parsed = new Map(parseCookie(original).map(item => [item.name, item.value]));
    const token = parsed.get("token")?.trim() ?? "", userid = parsed.get("userid")?.trim() ?? "";
    if (!validCredential(token) || !validCredential(userid)) throw new Error("酷狗凭据缺少必要字段");
    query.set("token", token);
    query.set("userid", userid);
    query.set("x-key", process.env.MUSIC_PROXY_UPSTREAM_KEY || "partialy");
    query.set("res-dec", "1");
    query.set("timestamp", String(now));
    // 与 PM 的 buildSyntheticCookie 相同，仅刷新请求使用合成 Cookie；持久化仍保留完整原始字段。
    cookie = source === "kg-lite" ? mergeCookie(validateKgLiteCookie(original), [{name:"KUGOU_API_PLATFORM",value:"lite"}])
      : kugouRefreshRequestFields(token, userid, parsed.get("vip_type") ?? "0", parsed.get("vip_token") ?? "").map(item => item.name + "=" + item.value).join("; ");
    // 保留真实授权设备字段；旧版合成 Cookie 只在没有设备绑定时兼容。
    const dfid=parsed.get("dfid");
    if(dfid)cookie=withKgDfid(source==="kg-lite"?mergeCookie(validateKgLiteCookie(original),[{name:"KUGOU_API_PLATFORM",value:"lite"}]):original,dfid);
  } else {
    query.set("timestamp", String(now));
    // 保留 Server 已确认的网易云平台参数配置。
    cookie = neteaseRequestCookie(original, settings.wyOs, settings.wyAppver);
  }
  return { target: buildProxyTarget(source, base, "refresh", query), cookie };
}

export function refreshCookieFromReply(source: GatewayCredentialSource, original: string, reply: ProxyReply): string {
  if (reply.status < 200 || reply.status >= 300) throw new Error("音源刷新请求失败");
  const body = fields(reply.body);
  if (source === "kg" || source === "kg-lite") {
    const originalCookies = parseCookie(original);
    const previousUid = originalCookies.find(item => item.name === "userid")?.value.trim();
    const loggedInUid = scalar(fields(body.data).userid ?? body.userid);
    const changes = mergeKugouLoginCookies({ jar: new Map() }, body, reply.setCookies);
    const token = changes.get("token"), userid = changes.get("userid");
    if (Number(body.status) !== 1 || Number(body.error_code ?? 0) !== 0 || !token || !validCredential(token) ||
        !userid || !validCredential(userid) || userid !== previousUid || (loggedInUid && loggedInUid !== userid))
      throw new Error("酷狗未返回有效的同账号刷新凭据");

    // 刷新请求使用的默认平台不能覆盖账号原有真实设备值。
    const currentPlatform = originalCookies.find(item => item.name === "KUGOU_API_PLATFORM")?.value;
    const updatedPlatform = changes.get("KUGOU_API_PLATFORM");
    if (currentPlatform && validCredential(currentPlatform) && typeof updatedPlatform === "string" && !validCredential(updatedPlatform)) {
      changes.delete("KUGOU_API_PLATFORM");
    }
    const replacements: CookiePair[] = [];
    const deleted = new Set<string>();
    for (const [name, value] of changes) {
      if (value === null) deleted.add(name);
      else replacements.push({ name, value });
    }
    const cookie = mergeCookie(original, replacements);
    const merged = deleted.size
      ? parseCookie(cookie).filter(({ name }) => !deleted.has(name)).map(({ name, value }) => name + "=" + value).join("; ")
      : cookie;
    const normalized=normalizeKgDeviceCookie(merged);
    return source === "kg-lite" ? validateKgLiteCookie(normalized) : normalized;
  }
  if (Number(body.code) !== 200) throw new Error("网易云刷新失败");
  // PM 只从响应正文 cookie 提取 MUSIC_U；其余响应字段与 Set-Cookie 不参与更新。
  const values = new Map<string, string>();
  if (typeof body.cookie === "string") {
    for (const segment of body.cookie.split(";")) {
      const part = segment.trim(), index = part.indexOf("=");
      if (index > 0) values.set(part.slice(0, index).trim(), part.slice(index + 1).trim());
    }
  }
  const musicU = values.get("MUSIC_U") ?? "";
  if (!validCredential(musicU)) throw new Error("网易云未返回有效刷新凭据");
  return mergeCookie(original, [{ name: "MUSIC_U", value: musicU }]);
}

type RefreshOptions = {
  signal?: AbortSignal; fetcher?: typeof fetch; onResponse?: (response: RefreshResponse) => void;
  qq?: { base: URL; signing?: GatewaySignConfig };
};
type RefreshInput = NonNullable<Awaited<ReturnType<MusicCredentialStore["readSecret"]>>>;

export async function prepareCredentialRefresh(db: DbClient, secret: RefreshInput, targetFor: (source: GatewayCredentialSource) => URL,
  signing: GatewaySignConfig | undefined, options: RefreshOptions) {
  const source = secret.row.source;
  if (!isRefreshableCredentialSource(source)) throw new CredentialRefreshError("该音源暂不支持刷新", "configuration");
  if (source === "qq") {
    if (!options.qq) throw new CredentialRefreshError("QQ 刷新服务未配置", "configuration");
    return refreshQqCookie(secret.cookie, options.qq.base, options.qq.signing, options);
  }
  if (!signing?.secret) throw new CredentialRefreshError("音源签名未配置", "configuration");
  const settings = await readCredentialSettings(db);
  const device = isKgDeviceSource(source) ? await ensureKgCredentialDevice(db,secret,targetFor(source),signing,options.fetcher,options.signal) : undefined;
  const original=device?.cookie??secret.cookie;
  let request: ReturnType<typeof buildCredentialRefreshRequest>;
  try { request = buildCredentialRefreshRequest(source, original, targetFor(source), settings); }
  catch (error) {
    if (error instanceof Error && error.message === "酷狗凭据缺少必要字段") throw new CredentialRefreshError(error.message, "reauthorize");
    throw new CredentialRefreshError("音源刷新地址配置无效", "configuration");
  }
  let captured: RefreshResponse | undefined;
  const reply = await requestProxyJson(request.target, signing, { ...options, cookie: request.cookie, bypassCache: true,
    onResponse: response => { captured = response; options.onResponse?.(response); } });
  const body = fields(reply.body);
  if (reply.status === 429) throw new CredentialRefreshError("音源刷新限流", "retry", retryAfterMs(captured?.headers["retry-after"]));
  if ((source === "kg" || source === "kg-lite") && Number(body.error_code) === 20017 || source === "wy" && Number(body.code) === 301) {
    throw new CredentialRefreshError("音源刷新授权失效，请重新授权", "reauthorize");
  }
  if (reply.status >= 500) throw new CredentialRefreshError("音源刷新服务暂不可用", "uncertain");
  const refreshed=refreshCookieFromReply(source, original, reply);
  return device?withKgDfid(refreshed,device.dfid):refreshed;
}
