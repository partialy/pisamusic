import type { TaskRow } from "../scheduledTasks/types";
import type { DbClient } from "../../db/core/types";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { buildProxyTarget, requestProxyJson, type ProxyReply } from "../musicProxy/request";
import { mergeCookie, neteaseRequestCookie, parseCookie, type CookiePair } from "./cookie";
import type { CredentialSource } from "./pool";

const COOKIE_ATTRIBUTES = new Set(["path", "domain", "expires", "max-age", "secure", "httponly", "samesite", "priority", "partitioned"]);
const refreshes = new Set<string>();
function fields(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
function pair(value: string): CookiePair | undefined {
  const text = value.trim();
  const split = text.indexOf("=");
  if (split <= 0) return;
  const name = text.slice(0, split);
  if (COOKIE_ATTRIBUTES.has(name.toLowerCase())) return;
  try { return parseCookie(text)[0]; } catch { return; }
}
export function refreshCookieFromReply(source: CredentialSource, original: string, reply: ProxyReply): string {
  if (reply.status < 200 || reply.status >= 300) throw new Error("音源刷新请求失败");
  const body = fields(reply.body);
  const updates: CookiePair[] = [];
  if (source === "kg") {
    const data = fields(body.data);
    if (Number(body.error_code ?? 0) !== 0 || (body.status !== undefined && Number(body.status) !== 1) ||
      typeof data.token !== "string" || !data.token) throw new Error("酷狗未返回有效刷新凭据");
    for (const key of ["token", "userid", "vip_type", "vip_token"]) {
      const val = data[key];
      if (typeof val === "string" || typeof val === "number") updates.push({ name: key, value: String(val) });
    }
  } else {
    if (Number(body.code) !== 200) throw new Error("网易云刷新失败");
    if (typeof body.cookie === "string") {
      for (const segment of body.cookie.split(";")) {
        const entry = pair(segment);
        if (entry) updates.push(entry);
      }
    }
    for (const header of reply.setCookies) {
      const entry = pair(header.split(";")[0] ?? "");
      if (entry) updates.push(entry);
    }
    const authUpdates = updates.filter(update => update.name === "MUSIC_U");
    const auth = authUpdates[authUpdates.length - 1];
    if (!auth?.value) throw new Error("网易云未返回有效刷新凭据");
  }
  return mergeCookie(original, updates);
}

export async function refreshMusicCredential(db: DbClient, id: string, targetFor: (source: CredentialSource) => URL,
  signing: GatewaySignConfig, options: { signal?: AbortSignal; fetcher?: typeof fetch; fence?: TaskRow } = {}): Promise<{ success: boolean; reason: string }> {
  if (refreshes.has(id)) return { success: false, reason: "账号刷新正在执行" };
  refreshes.add(id);
  const store = new MusicCredentialStore(db);
  let revision: number | undefined;
  try {
    const secret = await store.readSecret(id);
    if (!secret || !secret.row.enabled) return { success: false, reason: "账号不存在或已禁用" };
    revision = secret.row.revision;
    const source = secret.row.source;
    const settings = await readCredentialSettings(db);
    const query = new URLSearchParams();
    if (source === "kg") {
      const parsed = new Map(parseCookie(secret.cookie).map(item => [item.name, item.value]));
      const token = parsed.get("token"), userid = parsed.get("userid");
      if (!token || !userid) throw new Error("酷狗凭据缺少必要字段");
      query.set("token", token); query.set("userid", userid);
    }
    const target = buildProxyTarget(source, targetFor(source), "refresh", query);
    const cookie = source === "wy" ? neteaseRequestCookie(secret.cookie, settings.wyOs, settings.wyAppver) : secret.cookie;
    const reply = await requestProxyJson(target, signing, { cookie, ...options });
    const next = refreshCookieFromReply(source, secret.cookie, reply);
    if (options.signal?.aborted) return { success: false, reason: "刷新已取消" };
    const saved = await store.replaceCookie(id, revision, next, true, options.fence);
    return saved ? { success: true, reason: "刷新成功" } : { success: false, reason: "账号已修改，已丢弃旧刷新结果" };
  } catch {
    if (revision !== undefined) await store.recordRefreshFailure(id, revision).catch(() => {});
    return { success: false, reason: "音源凭据刷新失败，原凭据已保留" };
  } finally { refreshes.delete(id); }
}
