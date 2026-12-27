import { createHash, randomUUID } from "node:crypto";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { readAppConfig } from "../../db/configStore";
import { getAppDb } from "../../db/appDb";
import { recordContributionUsage } from "../../db/musicContributionRewardStore";
import { readStoredMusicSources } from "../../db/system/musicSourcesStore";
import { isMaintenanceMode, trackBusinessRequest } from "../../operations/maintenance";
import {
  cleanPersistentMusicLinks, readPersistentMusicLink, recentPersistentMusicLinks, removePersistentMusicLink, writePersistentMusicLink,
} from "../../db/musicLinkCacheStore";
import { createPublicPlayUrl, getPublicAudioFile } from "../cloudMusic/cloudMusicPublicService";
import { buildMusicLinkTarget, objectValue } from "./adapter";
import { fetchManagedMusicLink } from "../musicCredentials/managedLink";
import { publicProxyBody } from "../musicProxy/request";
import {
  configureLocalMusicLinks, recordCacheTier, combineMusicLinkRequests, populateLocalMusicLink, readHotMusicLink, removeHotMusicLink,
  withMusicLinkRefreshLock, writeHotMusicLink, assertMusicLinkRefreshLease, getLocalMusicLinkRevision,
} from "./cache";
import { musicLinkTtl, musicLinkUsesPersistentCache, remainingMusicLinkTtl } from "./cachePolicy";
import { configuredKgDfid } from "./kgRegistration";
import { extractKgLiteMediaUrl, resolveKgLiteLink } from "./kgLite";
import { probeMusicMediaWithPolicy, trustedMusicMediaUrl } from "./mediaProbe";
import { executeOriginMusicLink, fetchUpstream, finalizeCredentialAttempt, mergeOriginTrace, OriginMusicLinkError } from "./origin";
import { enrichQqRequest, normalizeQqPublicResponse, parseQqLinkResponse } from "./qq";
import { fullMusicMediaUrl } from "./fullMedia";
import { recordMusicLinkStats } from "./stats";
import { LinkOperationTrace, type MusicLinkTrace } from "./trace";
import { MusicLinkError, type LinkPurpose, type LinkSource, type MusicLinkEntry, type MusicLinkRequest, type MusicLinkResponse, type OriginFetchResult } from "./types";
import { assertControl, readControl } from "../nodes/controlState";
export { MusicLinkError } from "./types";

const MINUTE = 60_000;
const DAY = 1440 * MINUTE;

const responseRecord = objectValue;
const isClusterRole = () => process.env.SERVER_ROLE === "master" || process.env.SERVER_ROLE === "worker";

export type MusicLinkExecutionOptions = {
  epoch?: string;
  fetchOrigin?: (request: MusicLinkRequest, op: LinkOperationTrace) => Promise<OriginFetchResult>;
};

function firstUrl(value: unknown): string | undefined {
  if (typeof value === "string") return value.trim() || undefined;
  if (Array.isArray(value)) return value.find((item): item is string => typeof item === "string" && Boolean(item.trim()))?.trim();
}

export function extractMediaUrl(source: LinkSource, body: unknown): string | undefined {
  if (source === "kg-lite") return extractKgLiteMediaUrl(body);
  const result = responseRecord(body);
  if (source === "kg") {
    if (Number(result.error_code ?? 0) !== 0) return;
    const nested = responseRecord(result.data);
    return firstUrl(nested.url) ?? firstUrl(nested.backupUrl) ?? firstUrl(result.url) ?? firstUrl(result.backupUrl);
  }
  if (source === "cloud") return firstUrl(result.url);
  if (source !== "wy") {
    if (result.success === false || (result.code != null && ![0, 200].includes(Number(result.code)))) return;
    const media = firstUrl(result.data);
    if (source === "soda" && media && /#auth=/.test(media)) return;
    return media;
  }
  if (Number(result.code) !== 200 || !Array.isArray(result.data)) return;
  return result.data.map(item => firstUrl(responseRecord(item).url)).find(Boolean);
}

function log(event: string, source: LinkSource, fields: Record<string, unknown>) {
  console.info("[music-link]", { event, source, ...fields });
}

async function persistent<T>(event: string, action: () => Promise<T>): Promise<T | undefined> {
  try { return await action(); }
  catch { console.warn("[music-link] 持久缓存操作失败", { event }); }
}

async function probeEntry(source: LinkSource, entry: MusicLinkEntry, enabled: boolean, trace: LinkOperationTrace): Promise<boolean> {
  if (trustedMusicMediaUrl(entry.mediaUrl, source)) trace.add('media_url', { url: loggedMediaUrl(source, entry.mediaUrl) });
  if (source === "qq") {
    trace.add("media_probe", { status: "skipped", reason: "qq_disabled" });
    return true;
  }
  const start = Date.now();
  const status = await probeMusicMediaWithPolicy(entry.mediaUrl, source, enabled, [], data => {
    trace.add("media_probe", data);
    if (data.type === "result" && typeof data.errorCode === "string") trace.errorCode = data.errorCode;
  });
  log("probe", source, { status, durationMs: Date.now() - start });
  return status === "skipped" || typeof status === "number" && status >= 200 && status < 300;
}

export async function warmPersistentMusicLinks(): Promise<void> {
  const config = await readStoredMusicSources(getAppDb());
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  configureLocalMusicLinks(policy);
  let epoch: string | undefined;
  if (process.env.SERVER_ROLE === "master") {
    const gate = await readControl().catch(() => undefined);
    if (!gate || gate.paused) return;
    epoch = gate.epoch;
  }
  const rows = await recentPersistentMusicLinks(100);
  for (const { key, entry } of rows) {
    // 历史持久化记录只有酷狗，尚未写入音源字段。
    const source = entry.source ?? "kg";
    if (musicLinkUsesPersistentCache(source)) {
      populateLocalMusicLink(key, entry, remainingMusicLinkTtl(entry, musicLinkTtl(source, policy)), epoch);
    }
  }
}

export function startMusicLinkCleanup(): void {
  // 其他实例同步配置，不依赖用户恰好发起取链。
  setInterval(() => {
    if (isMaintenanceMode()) return;
    const release = trackBusinessRequest();
    void readStoredMusicSources(getAppDb()).then(config => configureLocalMusicLinks(config?.linkCache ?? defaultMusicLinkCache()))
      .catch(() => {}).finally(release);
  }, 15_000).unref();
  setInterval(() => {
    if (isMaintenanceMode()) return;
    const release = trackBusinessRequest();
    void persistent("cleanup", () => cleanPersistentMusicLinks(Date.now() - 90 * DAY, 500)).finally(release);
  }, 30 * MINUTE).unref();
}

function extractExpiry(source: LinkSource, body: unknown): number | undefined {
  const result = responseRecord(body);
  const item = source === "wy" && Array.isArray(result.data) ? responseRecord(result.data[0]) : result;
  const epoch = Number(item.expiresAt ?? result.expiresAt);
  if (!Number.isSafeInteger(epoch)) return;
  if (epoch >= 1_000_000_000_000) return epoch;
  if (epoch >= 1_000_000_000) return epoch * 1000;
}

function loggedMediaUrl(_source: LinkSource, value: string): string {
  return value;
}

function loggedLinkBody(_source: LinkSource, body: unknown): unknown {
  return body;
}

export async function executeMusicLink(
  request: MusicLinkRequest,
  purpose: LinkPurpose = "play",
  trace?: MusicLinkTrace,
  contribution?: { durationMs?: number | null },
  options?: MusicLinkExecutionOptions,
): Promise<MusicLinkResponse & {
  probed?: boolean;
  assetVersion?: string;
}> {
  if (request.source === "kg-lite") {
    return resolveKgLiteLink(request, request.kgLiteVip === true, trace, {
      purpose,
      contribution,
      epoch: options?.epoch,
      fetchOrigin: options?.fetchOrigin,
    });
  }
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  const source = request.source;
  if (!bootstrap.musicSources?.sources[source].capabilities.includes(purpose)) {
    throw new MusicLinkError(403, "音源暂不支持此用途");
  }
  const audioFile = source === "cloud" ? await getPublicAudioFile(request.id) : undefined;
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  const kgDfid = source === "kg" ? configuredKgDfid(policy.kgDfid) : undefined;
  const signing = bootstrap.gatewaySign;
  if (source !== "cloud" && !signing?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const target = source === "cloud" || source === "qq" ? undefined : buildMusicLinkTarget(request, bootstrap, kgDfid);
  const key = createHash("sha256").update(JSON.stringify(audioFile
    ? [source, request.id, audioFile.id, audioFile.hash, audioFile.provider, audioFile.bucket, audioFile.objectKey,
      audioFile.provider === "r2" ? process.env.R2_ENDPOINT || process.env.R2_ACCOUNT_ID : process.env.QINIU_DOMAIN_CDN || process.env.QINIU_DOMAIN]
    : source === "qq"
      ? ["qq", "v2", request.id, request.value || "standard", signing?.as, signing?.secret]
      : [source, target?.url.href, signing?.as, signing?.secret, ...(target?.body ? [target.body] : [])])).digest("hex");
  const probeEnabled = policy.probeEnabled !== false;
  const op = new LinkOperationTrace();
  trace?.setStage("cache_lookup");
  op.add("probe_policy",{enabled:probeEnabled});
  const usePersistent = musicLinkUsesPersistentCache(source);
  const ttl = musicLinkTtl(source, policy);
  const startRevision = getLocalMusicLinkRevision();
  let requestUrl = target?.url.href ?? "";

  async function lookup() {
    let tier: "redis" | "memory" = "memory";
    const hot = await readHotMusicLink(key, value => { tier = value; }, {
      epoch: options?.epoch,
      populateTtl: entry => remainingMusicLinkTtl(entry, ttl),
    });
    if (hot && remainingMusicLinkTtl(hot, ttl) > 0) { op.add("cache_lookup",{tier,hit:true}); return { entry: hot, tier }; }
    op.add("cache_lookup",{tier:"hot",hit:false});
    if (!usePersistent) return;
    const stored = await persistent("read", () => readPersistentMusicLink(key));
    if (stored && remainingMusicLinkTtl(stored, ttl) > 0) { op.add("cache_lookup",{tier:"db",hit:true}); return { entry: stored, tier: "db" as const }; }
    op.add("cache_lookup",{tier:"db",hit:false});
  }

  let hit = false;
  try {
    const result = await combineMusicLinkRequests(key, async () => {
      const cached = await lookup();
      if (cached) { op.cacheStatus=cached.tier; if(trustedMusicMediaUrl(cached.entry.mediaUrl,source)) op.url=loggedMediaUrl(source,cached.entry.mediaUrl); op.captureResponse(loggedLinkBody(source,cached.entry.body), requestUrl); }
      if (cached && (cached.tier!=="db" || !isClusterRole()) && await probeEntry(source, cached.entry, probeEnabled, op)) {
        op.cacheHitNoCredential = true;
        recordCacheTier(cached.tier);
        log("hit", source, { tier: cached.tier });
        if (cached.tier === "db") await writeHotMusicLink(key, cached.entry, remainingMusicLinkTtl(cached.entry, ttl), { epoch: options?.epoch, revision: startRevision });
        return { response: cached.entry, hit: true, probed: probeEnabled };
      }
      const lockStart=Date.now();
      return withMusicLinkRefreshLock(key, async () => {
        op.add("refresh_lock",{durationMs:Date.now()-lockStart});
        const updated = await lookup();
        if (updated && (updated.entry.version !== cached?.entry.version || updated.tier==="db")) {
          op.cacheStatus=updated.tier; op.captureResponse(loggedLinkBody(source,updated.entry.body), requestUrl);
          if(trustedMusicMediaUrl(updated.entry.mediaUrl,source)) op.url=loggedMediaUrl(source,updated.entry.mediaUrl);
          if (await probeEntry(source, updated.entry, probeEnabled, op)) {
            await assertMusicLinkRefreshLease();
            if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
            op.cacheHitNoCredential = true;
            if (updated.tier === "db") await writeHotMusicLink(key, updated.entry, remainingMusicLinkTtl(updated.entry, ttl), { epoch: options?.epoch, revision: startRevision });
            recordCacheTier(updated.tier); return { response: updated.entry, hit: true, probed: probeEnabled };
          }
        }
        await assertMusicLinkRefreshLease();
        const stale = updated?.entry ?? cached?.entry;
        if (stale) {
          await removeHotMusicLink(key, stale);
          if (usePersistent) await persistent("remove", () => removePersistentMusicLink(key, stale));
        }
        recordCacheTier("origin");
        op.cacheStatus="origin"; op.url=null; op.errorStage="upstream"; op.errorCode=null;
        let qqContext: { expectedMid: string; qualityValue: string } | undefined;
        let qqParsedExpiry: number | undefined;
        let rawReply: MusicLinkResponse;
        if (audioFile) {
          rawReply = { status: 200, body: await createPublicPlayUrl(request.id, audioFile) };
          op.captureResponse(loggedLinkBody(source, rawReply.rawBody ?? rawReply.body), "");
          op.add("upstream", { status: rawReply.status, durationMs: 0, credentialId: null, host: null });
        } else {
          let origin: OriginFetchResult;
          try {
            origin = options?.fetchOrigin
              ? await options.fetchOrigin(request, op)
              : await executeOriginMusicLink(request, { purpose });
          } catch (error) {
            if (error instanceof OriginMusicLinkError) {
              mergeOriginTrace(op, error.events, error.credentialIds);
              if (error.upstreamDetail) {
                op.captureResponse(
                  error.upstreamDetail.upstreamBody ?? { error: error.message },
                  error.upstreamDetail.requestUrl ?? requestUrl,
                  {
                    method: error.upstreamDetail.requestMethod,
                    params: error.upstreamDetail.requestBody,
                    upstreamStatus: error.upstreamDetail.upstreamStatus,
                    upstreamRequestId: error.upstreamDetail.upstreamRequestId,
                  },
                );
              }
            }
            throw error;
          }
          mergeOriginTrace(op, origin.events, origin.credentialIds);
          rawReply = origin.response;
          qqContext = origin.qqContext;
          if (origin.requestUrl) requestUrl = origin.requestUrl;
          op.captureResponse(loggedLinkBody(source, rawReply.rawBody ?? rawReply.body), requestUrl, {
            method: origin.requestMethod,
            params: origin.requestBody,
            upstreamStatus: rawReply.status,
            upstreamRequestId: origin.upstreamRequestId ?? rawReply.upstreamRequestId ?? null,
          });
        }
        let { contributionUsage, completeCredentialAttempt: _complete, deferredCredentialAttempt: _deferred, rawBody: _rawBody, ...response }: MusicLinkResponse = rawReply;
        let credentialSuccess = false;
        try {
        if (source === "qq" && qqContext) {
          const parsed = parseQqLinkResponse(rawReply.status, rawReply.body, qqContext.expectedMid, qqContext.qualityValue);
          if (parsed.ok) {
            qqParsedExpiry = parsed.link.expiresAt;
            response = {
              status: 200,
              body: normalizeQqPublicResponse(parsed.link.url),
              credentialId: rawReply.credentialId,
            };
          } else {
            contributionUsage = undefined;
            const status = rawReply.status >= 400 ? rawReply.status : 502;
            response = {
              status,
              body: { code: status, msg: parsed.reason, success: false },
              credentialId: rawReply.credentialId,
            };
          }
        }
        const mediaUrl = response.status >= 200 && response.status < 300 ? extractMediaUrl(source, response.body) : undefined;
        if (!mediaUrl) {
          if (cached && response.status < 400) throw new MusicLinkError(502, "音源刷新未返回可用链接");
          return { response, hit: false };
        }
        if (!trustedMusicMediaUrl(mediaUrl, source)) {
          op.errorStage = "media_probe";
          op.errorCode = "INVALID_MEDIA_URL";
          throw new MusicLinkError(502, "音源返回无效的媒体地址");
        }
        op.url=loggedMediaUrl(source,mediaUrl);
        op.add('media_url',{url:op.url});
        const entry = {
          ...response, source, mediaUrl, fetchedAt: Date.now(), version: randomUUID(), expiresAt: qqParsedExpiry ?? extractExpiry(source, response.body),
        };
        if (remainingMusicLinkTtl(entry, ttl) <= 0) { op.errorCode='LINK_EXPIRED'; throw new MusicLinkError(502, "音源返回的链接已过期"); }
        const shouldProbe = source !== "qq" && (Boolean(cached) || purpose === "download" || Boolean(response.credentialId));
        op.errorStage="media_probe";
        if (shouldProbe && !await probeEntry(source, entry, probeEnabled, op)) throw new MusicLinkError(502, "音源未返回可访问的链接");
        if (!shouldProbe) op.add("media_probe",{status:"skipped",reason:source==="qq"?"qq_disabled":probeEnabled?"not_required":"disabled"});
        await assertMusicLinkRefreshLease();
        if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
        if (contribution && contributionUsage && request.value !== "preview" &&
            fullMusicMediaUrl(source, response.body, mediaUrl, contribution.durationMs)) {
          const db = getAppDb();
          try {
            await recordContributionUsage(db, entry.version, contributionUsage);
          } catch {
            try { await recordContributionUsage(db, entry.version, contributionUsage); }
            catch {
              console.warn("[music-credentials] 贡献次数入账失败", { credentialId: contributionUsage.credentialId, eventId: entry.version });
              throw new MusicLinkError(503, "音源贡献计数暂未完成，请重试");
            }
          }
        }
        op.errorStage=null; op.errorCode=null;
        await assertMusicLinkRefreshLease();
        if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
        if (usePersistent) await persistent("write", () => writePersistentMusicLink(key, entry, assertMusicLinkRefreshLease));
        await writeHotMusicLink(key, entry, remainingMusicLinkTtl(entry, ttl), { epoch: options?.epoch, revision: startRevision });
        op.add("cache_write",{status:"attempted",persistent:usePersistent});
        credentialSuccess = response.status === 200;
        return { response, hit: false, probed: shouldProbe && probeEnabled };
        } finally {
          await finalizeCredentialAttempt(rawReply, credentialSuccess);
        }
      });
    },op,(shared,joined)=>trace?.operation(shared,key,joined));
    const media = extractMediaUrl(source, result.response.body);
    if (audioFile && media) await getPublicAudioFile(request.id);
    if (media && !trustedMusicMediaUrl(media, source)) {
      throw new MusicLinkError(502, "音源返回无效的媒体地址");
    }
    hit = result.hit;
    if(trace) {
      trace.row.cache_hit=hit?1:0;
      if (hit && !trace.row.credential_id) trace.row.credential_id = "no";
    }
    if (media && trace) { trace.row.media_url=loggedMediaUrl(source,media); trace.setStage("issuance"); }
    return { ...result.response, probed: result.probed, assetVersion: audioFile ? `${audioFile.id}:${audioFile.hash}` : undefined };
  } finally {
    await recordMusicLinkStats(key, request, hit);
  }
}

/** 健康检测只回源一次，不读取或污染客户端取链缓存。 */
export async function executeFreshMusicLink(request: MusicLinkRequest, credentialId?: string) {
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  const source = request.source;
  if (source === "cloud" || !bootstrap.musicSources?.sources[source].capabilities.includes("play")) throw new MusicLinkError(403, "音源暂不可取链");
  if (!bootstrap.gatewaySign?.secret) throw new MusicLinkError(503, "音源签名未配置");
  if (source === "kg-lite") {
    const target = buildMusicLinkTarget({ ...request, value: request.value || "128" }, bootstrap);
    const reply = await fetchManagedMusicLink(getAppDb(), source, target.url, bootstrap.gatewaySign, undefined, credentialId,
      { method: "GET", deferSuccess: true });
    let success = false;
    try {
      const clean = publicProxyBody(reply.body);
      const url = reply.status === 200 ? extractKgLiteMediaUrl(clean) : undefined;
      if (!url || !trustedMusicMediaUrl(url, source)) throw new MusicLinkError(502, "没有可用的媒体链接");
      success = true;
      return { url, credentialId: reply.credentialId };
    } finally { await reply.completeCredentialAttempt?.(success); }
  }
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  const kgDfid = source === "kg" ? configuredKgDfid(policy.kgDfid) : undefined;
  const effectiveRequest = source === "qq" ? await enrichQqRequest(request, bootstrap, bootstrap.gatewaySign) : request;
  const target = buildMusicLinkTarget(effectiveRequest, bootstrap, kgDfid);
  const qqContext = source === "qq" ? { expectedMid: effectiveRequest.id, qualityValue: effectiveRequest.value || "standard" } : undefined;
  const response = await fetchUpstream(source, target, bootstrap.gatewaySign, true, credentialId, undefined, qqContext);
  let credentialSuccess = false;
  try {
    if (source === "qq" && qqContext) {
      const parsed = parseQqLinkResponse(response.status, response.body, qqContext.expectedMid, qqContext.qualityValue);
      if (!parsed.ok) throw new MusicLinkError(502, parsed.reason);
      credentialSuccess = response.status === 200;
      return { url: parsed.link.url, credentialId: response.credentialId };
    }
    const url = response.status >= 200 && response.status < 300 ? extractMediaUrl(source, response.body) : undefined;
    if (!url || !trustedMusicMediaUrl(url, source)) throw new MusicLinkError(502, "没有可用的媒体链接");
    credentialSuccess = response.status === 200;
    return { url, credentialId: response.credentialId };
  } finally {
    await response.completeCredentialAttempt?.(credentialSuccess);
  }
}
