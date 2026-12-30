import type { DbClient } from "../../db/core/types";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readContribution, type ContributionRow } from "../../db/musicContributionStore";
import { readCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { extractKgLiteMediaUrl } from "../musicLinks/kgLiteProtocol";
import { parseQqLinkResponse } from "../musicLinks/qq";
import { trustedMusicMediaUrl } from "../musicLinks/mediaProbe";
import { MusicLinkError, type MusicLinkResponse } from "../musicLinks/types";
import { buildProxyTarget, publicProxyBody, requestProxyJson } from "../musicProxy/request";
import { neteaseRequestCookie, parseCookie } from "./cookie";
import { CredentialPool, type CredentialSource } from "./pool";
import { ensureKgCredentialDevice, isKgDeviceSource } from "./kgCredentialDevice";
import { resolveKgDfid, configuredKgDfid } from "../musicLinks/kgRegistration";
import { nextSharedCredentialIndex } from "../musicLinks/cache";
import { is20028Response, isKg20028Source, triggerAsync20028Disable } from "./kg20028Service";
import { detectKgRuntimeInvalidReason, triggerAsyncKgRuntimeInvalidDisable } from "./kgRuntimeInvalidService";

export type ManagedLinkOptions = {
  method?: "GET" | "POST";
  body?: string;
  expectedMid?: string;
  qualityValue?: string;
  deferSuccess?: boolean;

};

const pool = new CredentialPool();
const MAX_ATTEMPTS = 3;
type AttemptOutcome = "success" | "failure" | "invalid" | "cooldown" | "error_20028";
const SENSITIVE_COOKIE_KEYS = new Set([
  "qm_keyst", "qqmusic_key", "musickey", "music_key", "psrf_qqaccess_token", "psrf_qqrefresh_token",
  "migu_music_sid", "5sing_auth", "access_token",
]);

function isMusicServiceSource(source: CredentialSource): boolean {
  return source !== "kg" && source !== "kg-lite" && source !== "wy";
}

function modeForSource(source: CredentialSource, settings: Awaited<ReturnType<typeof readCredentialSettings>>) {
  switch (source) {
    case "kg": return settings.kgMode;
    case "kg-lite": return settings.kgLiteMode ?? settings.kgMode;
    case "wy": return settings.wyMode;
    case "qq": return settings.qqMode;
    case "migu": return settings.miguMode;
    case "fivesing": return settings.fivesingMode;
    case "qianqian": return settings.qianqianMode;
  }
}

function outcome(source: CredentialSource, reply: MusicLinkResponse, options?: ManagedLinkOptions): AttemptOutcome {
  // 仅明确认证失败/限流/20028才切换，不把歌曲版权、会员或音质拒绝当作账号异常。
  const body = reply.body && typeof reply.body === "object" ? reply.body as Record<string, unknown> : {};
  if (isKg20028Source(source) && is20028Response(reply.body)) return "error_20028";
  if (detectKgRuntimeInvalidReason(source, reply.status, reply.body)) return "invalid";
  if (source === "wy" && Number(body.code) === 301) return "invalid";
  if (reply.status === 429) return "cooldown";
  if (reply.status !== 200 || body.success === false) return "failure";
  if (source === "kg-lite") return extractKgLiteMediaUrl(reply.body) ? "success" : "failure";
  if (source === "qq" && options?.expectedMid) {
    return parseQqLinkResponse(reply.status, reply.body, options.expectedMid, options.qualityValue ?? "standard").ok
      ? "success"
      : "failure";
  }
  const data = body.data;
  const isUrl = (v: unknown) => typeof v === "string" && Boolean(trustedMusicMediaUrl(v.trim(), source));
  const hasUrl = (v: unknown) => isUrl(v) || Array.isArray(v) && v.some(isUrl);
  const media = isMusicServiceSource(source)
    ? body.success !== false && (body.code == null || [0, 200].includes(Number(body.code))) && hasUrl(data)
    : source === "wy"
      ? Number(body.code) === 200 && Array.isArray(data) && data.some(item => item && (item.code == null || Number(item.code) === 200) && hasUrl(item.url))
      : Number(body.error_code ?? 0) === 0 && (body.status == null || Number(body.status) === 1) && (hasUrl(body.url) || hasUrl(body.backupUrl) || !!(data && typeof data === "object" && (hasUrl((data as Record<string, unknown>).url) || hasUrl((data as Record<string, unknown>).backupUrl))));
  return media ? "success" : "failure";
}

export async function fetchManagedMusicLink(db: DbClient, source: CredentialSource, target: URL, signing: GatewaySignConfig, fetcher?: typeof fetch, credentialId?: string, bodyOrOptions?: string | ManagedLinkOptions, observe?: (data: { credentialId: string | null; outcome: string; durationMs: number; status?: number; upstreamRequestId?: string | null }) => void): Promise<MusicLinkResponse & { credentialId?: string }> {
  const options: ManagedLinkOptions = typeof bodyOrOptions === "string" ? { body: bodyOrOptions } : (bodyOrOptions ?? {});
  const store = new MusicCredentialStore(db);
  const [settings, rows, contributions] = await Promise.all([readCredentialSettings(db), store.list(source),
    db.query<ContributionRow>("SELECT * FROM music_credential_contributions WHERE source=?", [source])]);
  const contributionByCredential = new Map(contributions.map(row => [row.credential_id, row]));
  const eligible = (row: ContributionRow | null | undefined, now: number) =>
    row == null || row.review_status === "approved" && !Number(row.manual_disabled) && row.withdrawn_at === null && (row.valid_until == null || Number(row.valid_until) > now);
  const mode = modeForSource(source, settings);
  const available = pool.candidates(source, rows.map(row => ({
    id: row.id, source: row.source, enabled: Boolean(row.enabled) && eligible(contributionByCredential.get(row.id), Date.now()), status: row.status,
    priority: Number(row.priority), cooldownUntil: row.cooldown_until === null ? null : Number(row.cooldown_until),
  })), mode);
  let candidates = credentialId ? available.filter(item => item.id === credentialId) : available;
  if(!credentialId && mode==="round-robin" && candidates.length>1 && (process.env.SERVER_ROLE==="master"||process.env.SERVER_ROLE==="worker")){
    const ordered=[...candidates].sort((a,b)=>a.priority-b.priority||a.id.localeCompare(b.id));
    const index=await nextSharedCredentialIndex(source,ordered.length);
    candidates=[...ordered.slice(index),...ordered.slice(0,index)];
  }
  if (credentialId && !candidates.length) throw new MusicLinkError(409, "指定凭据不可用");
  const makeCookie = (raw?: string) => source === "wy"
    ? raw ? neteaseRequestCookie(raw, settings.wyOs, settings.wyAppver) : "os=" + settings.wyOs + "; appver=" + settings.wyAppver
    : raw;
  const musicService = isMusicServiceSource(source);
  const resolvedMethod = options.method ?? (source === "qq" ? "GET" : musicService ? "POST" : "GET");
  const requestOptions = musicService
    ? { method: resolvedMethod, ...(resolvedMethod === "POST" ? { body: options.body } : {}), sendUpstreamKey: false }
    : (source === "kg" || source === "kg-lite")
      ? { bypassCache: true }
      : {};
  const registrationBase = new URL("../",target);
  const attemptTarget = (dfid?:string) => {
    if (source !== "kg" && source !== "kg-lite") return target;
    const next = new URL(target.href);
    next.searchParams.set("timestamp", String(Date.now()));
    next.searchParams.delete("dfid");
    if(source==="kg"&&dfid)next.searchParams.set("dfid",dfid);
    return next;
  };
  let previous: MusicLinkResponse | undefined;
  for (const candidate of candidates.slice(0, MAX_ATTEMPTS)) {
    pool.markAttempt(source, candidate.id);
    let secret;
    try { secret = await store.readSecret(candidate.id); }
    catch { throw new MusicLinkError(503, "音源凭据无法解密，请检查服务端配置"); }
    if (!secret || !secret.row.enabled || secret.row.status === "invalid") continue;
    const contribution = secret.row.submitted_by_user_id ? await readContribution(db, secret.row.id) : null;
    if (!eligible(contribution, Date.now())) continue;
    if (secret.row.status === "cooldown" && Number(secret.row.cooldown_until ?? Infinity) > Date.now()) continue;
    const device = isKgDeviceSource(source) ? await ensureKgCredentialDevice(db,secret,registrationBase,signing,fetcher) : undefined;
    let reply;
    const started=Date.now();
    try { reply = await requestProxyJson(attemptTarget(device?.dfid), signing, { ...requestOptions, cookie: device?.cookie ?? makeCookie(secret.cookie), fetcher }); }
    catch (error) {
      observe?.({credentialId:candidate.id,outcome:'failure',durationMs:Date.now()-started});
      await store.recordAttempt(secret.row.id, secret.row.revision, "failure").catch(() => {});
      throw error;
    }
    const result = outcome(source, reply, options);
    const safeBody = publicProxyBody(reply.body);
    if (musicService) {
      const serialized = JSON.stringify(safeBody) ?? "";
      if (parseCookie(secret.cookie).some(({name,value}) => SENSITIVE_COOKIE_KEYS.has(name.toLowerCase()) && value.length >= 8 && serialized.includes(value))) {
        observe?.({credentialId:candidate.id,outcome:"failure",status:502,durationMs:Date.now()-started});
        await store.recordAttempt(secret.row.id, secret.row.revision, "failure").catch(() => {});
        throw new MusicLinkError(502, "音源返回不安全的响应");
      }
    }
    observe?.({credentialId:candidate.id,outcome:result,status:reply.status,durationMs:Date.now()-started,upstreamRequestId:reply.upstreamRequestId ?? null});
    const safe: MusicLinkResponse = { status: reply.status, body: safeBody, rawBody: reply.body, upstreamRequestId: reply.upstreamRequestId ?? null, credentialId: secret.row.id };
    if (result === "success" && options.deferSuccess) {
      let completed = false;
      safe.deferredCredentialAttempt = { credentialId: secret.row.id, revision: Number(secret.row.revision) };
      safe.completeCredentialAttempt = async success => {
        if (completed) return;
        completed = true;
        await store.recordAttempt(secret.row.id, secret.row.revision, success ? "success" : "failure").catch(() => {});
      };
    } else if (result === "error_20028") {
      await store.recordAttempt(secret.row.id, secret.row.revision, "failure").catch(() => {});
      triggerAsync20028Disable(db, secret.row.id, source, reply.body);
    } else if (result === "invalid" && isKg20028Source(source)) {
      const invalidCode = detectKgRuntimeInvalidReason(source, reply.status, reply.body) ?? "error_20017";
      await store.recordAttempt(secret.row.id, secret.row.revision, "invalid").catch(() => {});
      triggerAsyncKgRuntimeInvalidDisable(db, secret.row.id, source, invalidCode, reply.status, reply.body);
    } else {
      await store.recordAttempt(secret.row.id, secret.row.revision, result).catch(() => {});
    }
    const occurredAt = Date.now();
    if (contribution && eligible(contribution, occurredAt) && result === "success") {
      safe.contributionUsage = { credentialId: secret.row.id, revision: Number(secret.row.revision), occurredAt };
    }
    if (result !== "invalid" && result !== "cooldown" && result !== "error_20028") return safe;
    previous = safe;
  }
  if (credentialId) {
    if (previous) return previous;
    throw new MusicLinkError(409, "指定凭据不可用");
  }
  if (previous && (previous.status === 429 || candidates.length > MAX_ATTEMPTS || is20028Response(previous.rawBody ?? previous.body))) return previous;
  // 没有可用账号时才匿名取链；不因版权或权限拒绝触发匿名回退。
  const started=Date.now();
  try {
    const anonymousDfid = isKgDeviceSource(source) ? (source==="kg"?configuredKgDfid(target.searchParams.get("dfid")??""):undefined) ?? await resolveKgDfid(
      buildProxyTarget(source,registrationBase,"register"),signing,()=>requestProxyJson(buildProxyTarget(source,registrationBase,"register"),signing,{fetcher,bypassCache:true}),source) : undefined;
    const reply = await requestProxyJson(attemptTarget(anonymousDfid), signing, { ...requestOptions, cookie: anonymousDfid?"dfid="+anonymousDfid:makeCookie(), fetcher });
    observe?.({credentialId:null,outcome:outcome(source,reply,options),status:reply.status,durationMs:Date.now()-started,upstreamRequestId:reply.upstreamRequestId ?? null});
    return { status: reply.status, body: publicProxyBody(reply.body), rawBody: reply.body, upstreamRequestId: reply.upstreamRequestId ?? null };
  } catch(error) { observe?.({credentialId:null,outcome:'failure',durationMs:Date.now()-started}); throw error; }
}
