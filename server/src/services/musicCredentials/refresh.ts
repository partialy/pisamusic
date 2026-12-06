import type { TaskRow } from "../scheduledTasks/types";
import type { DbClient } from "../../db/core/types";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { buildProxyTarget, requestProxyJson, type ProxyReply } from "../musicProxy/request";
import { mergeCookie, neteaseRequestCookie, parseCookie, type CookiePair } from "./cookie";
import { isRefreshableCredentialSource } from "./pool";
import type { RefreshResponse } from "./refreshResponse";
import { refreshQqCookie } from "./qqRefresh";
type GatewayCredentialSource = "kg" | "wy";

const refreshes = new Set<string>();
function fields(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
function scalar(value: unknown): string {
  return typeof value === "string" || typeof value === "number" || typeof value === "boolean" ? String(value).trim() : "";
}
function validCredential(value: string): boolean {
  return !!value && value !== "null" && value !== "undefined";
}
function kugouRefreshFields(token: string, userid: string, vipType: string, vipToken: string): CookiePair[] {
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
  if (source === "kg") {
    const parsed = new Map(parseCookie(original).map(item => [item.name, item.value]));
    const token = parsed.get("token")?.trim() ?? "", userid = parsed.get("userid")?.trim() ?? "";
    if (!validCredential(token) || !validCredential(userid)) throw new Error("酷狗凭据缺少必要字段");
    query.set("token", token);
    query.set("userid", userid);
    query.set("x-key", process.env.MUSIC_PROXY_UPSTREAM_KEY || "partialy");
    query.set("res-dec", "1");
    query.set("timestamp", String(now));
    // 与 PM 的 buildSyntheticCookie 相同，仅刷新请求使用合成 Cookie；持久化仍保留完整原始字段。
    cookie = kugouRefreshFields(token, userid, parsed.get("vip_type") ?? "0", parsed.get("vip_token") ?? "")
      .map(item => item.name + "=" + item.value).join("; ");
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
  if (source === "kg") {
    const data = fields(body.data);
    const token = scalar(data.token), userid = scalar(data.userid);
    const previousUid = new Map(parseCookie(original).map(item => [item.name, item.value])).get("userid")?.trim();
    if (Number(body.status) !== 1 || !validCredential(token) || !validCredential(userid) || userid !== previousUid)
      throw new Error("酷狗未返回有效的同账号刷新凭据");
    return mergeCookie(original, kugouRefreshFields(token, userid, scalar(data.vip_type), scalar(data.vip_token)));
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

export async function refreshMusicCredential(db: DbClient, id: string, targetFor: (source: GatewayCredentialSource) => URL,
  signing: GatewaySignConfig | undefined, options: { signal?: AbortSignal; fetcher?: typeof fetch; fence?: TaskRow; onResponse?: (response: RefreshResponse) => void } = {}): Promise<{ success: boolean; reason: string }> {
  if (refreshes.has(id)) return { success: false, reason: "账号刷新正在执行" };
  refreshes.add(id);
  const store = new MusicCredentialStore(db);
  let revision: number | undefined;
  try {
    const secret = await store.readSecret(id);
    if (!secret || !secret.row.enabled) return { success: false, reason: "账号不存在或已禁用" };
    revision = secret.row.revision;
    const source = secret.row.source;
    if (!isRefreshableCredentialSource(source)) return { success: false, reason: "该音源暂不支持自动或手动刷新" };
    let next: string;
    if (source === "qq") next = await refreshQqCookie(secret.cookie, options);
    else {
      if (!signing?.secret) throw new Error("音源签名未配置");
      const settings = await readCredentialSettings(db);
      const { target, cookie } = buildCredentialRefreshRequest(source, secret.cookie, targetFor(source), settings);
      const reply = await requestProxyJson(target, signing, { cookie, bypassCache: true, ...options });
      next = refreshCookieFromReply(source, secret.cookie, reply);
    }
    if (options.signal?.aborted) return { success: false, reason: "刷新已取消" };
    const saved = await store.replaceCookie(id, revision, next, true, options.fence);
    return saved ? { success: true, reason: "刷新成功" } : { success: false, reason: "账号已修改，已丢弃旧刷新结果" };
  } catch (error) {
    if (revision !== undefined) await store.recordRefreshFailure(id, revision).catch(() => {});
    const known = ["酷狗凭据缺少必要字段","酷狗未返回有效的同账号刷新凭据","网易云刷新失败","网易云未返回有效刷新凭据","QQ 登录凭据缺少 uin 或音乐密钥","暂不支持微信登录凭据刷新","QQ 刷新未返回有效密钥","QQ 刷新账号不一致","QQ 刷新请求失败","音源签名未配置","音源刷新请求失败","音源刷新响应不完整或异常跳转","音源响应格式无效"];
    const reason = error instanceof Error && known.includes(error.message) ? error.message : "音源凭据刷新失败";
    return { success: false, reason: reason + "，原凭据已保留" };
  } finally { refreshes.delete(id); }
}
