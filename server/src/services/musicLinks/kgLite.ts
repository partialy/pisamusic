import { createHash, randomUUID } from "node:crypto";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { getPlaybackQualityPolicy } from "../../config/playbackQualityPolicy";
import { getAppDb } from "../../db/appDb";
import { recordContributionUsage } from "../../db/musicContributionRewardStore";
import { readAppConfig, type BootstrapConfig } from "../../db/configStore";
import { readStoredMusicSources } from "../../db/system/musicSourcesStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { publicProxyBody, requestProxyJson } from "../musicProxy/request";
import {
  assertMusicLinkRefreshLease, combineMusicLinkRequests, deleteLocalMusicLinksBySource, getLocalMusicLinkRevision,
  readHotMusicLink, recordCacheTier, removeHotMusicLink, withMusicLinkRefreshLock, writeHotMusicLink,
} from "./cache";
import { musicLinkTtl, remainingMusicLinkTtl } from "./cachePolicy";
import {
  buildKgLiteRegistrationTarget, classifyKgLiteFailure, detectKgLiteActualQuality,
  extractKgLiteExpiry, extractKgLiteMediaUrl, isKgLiteFullMedia, KG_LITE_QUALITY_RANK_MAP, planKgLiteCandidates,
  resolveKgLiteAllowedTiers, resolveKgLiteServiceBase, type KgLiteFailure,
} from "./kgLiteProtocol";
import { clearKgDfidMemoryCache, resolveKgDfid } from "./kgRegistration";
import { probeMusicMediaWithPolicy, trustedMusicMediaUrl } from "./mediaProbe";
import { executeOriginMusicLink, finalizeCredentialAttempt, mergeOriginTrace, OriginMusicLinkError } from "./origin";
import { recordMusicLinkStats } from "./stats";
import { LinkOperationTrace, type MusicLinkTrace } from "./trace";
import { MusicLinkError, type LinkPurpose, type MusicLinkEntry, type MusicLinkRequest, type MusicLinkResponse, type OriginFetchResult } from "./types";
import { assertControl } from "../nodes/controlState";

export * from "./kgLiteProtocol";

let runtimeRevision = 1;
const revisionListeners = new Set<() => void>();

export function onKgLiteRevisionBump(listener: () => void): () => void {
  revisionListeners.add(listener);
  return () => { revisionListeners.delete(listener); };
}

export function getKgLiteRuntimeRevision(): number {
  return runtimeRevision;
}

export function bumpKgLiteRuntimeRevision(): number {
  runtimeRevision += 1;
  deleteLocalMusicLinksBySource("kg-lite");
  clearKgDfidMemoryCache("kg-lite");
  for (const listener of revisionListeners) listener();
  return runtimeRevision;
}

function kgLiteLinkCacheKey(
  baseUrl: string,
  hash: string,
  qualityValue: string,
  extra: Record<string, string> | undefined,
  signing: GatewaySignConfig,
  revision: number,
  purpose: LinkPurpose,
): string {
  return createHash("sha256").update(JSON.stringify([
    "kg-lite", purpose === "play" ? "v1" : "download-v1", revision, baseUrl, hash.toLowerCase(), qualityValue,
    extra?.album_id ?? "", extra?.album_audio_id ?? "", signing.as, signing.secret,
  ])).digest("hex");
}

export async function resolveKgLiteDfid(
  bootstrap: BootstrapConfig,
  signing: GatewaySignConfig,
  fetcher?: typeof fetch,
): Promise<string> {
  const reg = buildKgLiteRegistrationTarget(bootstrap);
  return resolveKgDfid(
    reg.url,
    signing,
    () => requestProxyJson(reg.url, signing, { method: "GET", bypassCache: true, fetcher }),
    "kg-lite",
  );
}

async function probeKgLiteEntry(entry: MusicLinkEntry, enabled: boolean, op: LinkOperationTrace): Promise<boolean> {
  if (trustedMusicMediaUrl(entry.mediaUrl, "kg-lite")) op.add("media_url", { url: entry.mediaUrl });
  const status = await probeMusicMediaWithPolicy(entry.mediaUrl, "kg-lite", enabled, [], data => {
    op.add("media_probe", data);
    if (data.type === "result" && typeof data.errorCode === "string") op.errorCode = data.errorCode;
  });
  return status === "skipped" || (typeof status === "number" && status >= 200 && status < 300);
}

export async function resolveKgLiteLink(
  request: MusicLinkRequest,
  vip: boolean,
  trace?: MusicLinkTrace,
  options?: {
    fetcher?: typeof fetch;
    purpose?: LinkPurpose;
    contribution?: { durationMs?: number | null };
    epoch?: string;
    fetchOrigin?: (request: MusicLinkRequest, op: LinkOperationTrace) => Promise<OriginFetchResult>;
  },
): Promise<MusicLinkResponse & { probed?: boolean }> {
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  const purpose = options?.purpose ?? "play";
  const downloading = purpose === "download";
  if (!bootstrap.musicSources?.sources["kg-lite"]?.capabilities.includes(purpose)) {
    throw new MusicLinkError(403, downloading ? "酷狗概念版暂不支持下载" : "酷狗概念版暂不支持播放");
  }
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const base = resolveKgLiteServiceBase(bootstrap);
  const revision = getKgLiteRuntimeRevision();
  const startCacheRevision = getLocalMusicLinkRevision();
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  const ttl = musicLinkTtl("kg-lite", policy);
  const probeEnabled = policy.probeEnabled !== false;
  const allowFallback = request.allowFallback !== false;

  const catalog = bootstrap.musicSources.qualities["kg-lite"];
  const allowed = downloading ? catalog.filter(tier => tier.downloadable)
    : resolveKgLiteAllowedTiers(vip, getPlaybackQualityPolicy(), catalog);
  if (downloading && !allowed.some(tier => tier.value === request.value)) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  const allowedValues = new Set(allowed.map(tier => tier.value));
  const { candidates, routedToLowest } = planKgLiteCandidates(request.value, allowFallback, allowed);
  if (routedToLowest) {
    trace?.add("quality_route", {
      mode: "lowest",
      requested: request.value ? `kg-lite:${request.value}` : null,
      effective: candidates[0]?.key ?? null,
    });
  }

  let lastFailure: KgLiteFailure | undefined;
  let lastReply: MusicLinkResponse | undefined;

  for (const tier of candidates) {
    if (revision !== getKgLiteRuntimeRevision()) {
      throw new MusicLinkError(503, "酷狗概念版配置已更新，请重试");
    }
    const candidateReq: MusicLinkRequest = { ...request, value: tier.value };
    const cacheKey = kgLiteLinkCacheKey(base.href, request.id, tier.value, request.extra, signing, revision, purpose);
    const op = new LinkOperationTrace();
    trace?.setStage("cache_lookup");
    op.add("probe_policy", { enabled: probeEnabled });

    const outcome = await combineMusicLinkRequests(cacheKey, async () => {
      let hotTier: "redis" | "memory" = "memory";
      const cached = await readHotMusicLink(cacheKey, value => { hotTier = value; }, {
        epoch: options?.epoch,
        populateTtl: entry => remainingMusicLinkTtl(entry, ttl),
      });
      if (cached && remainingMusicLinkTtl(cached, ttl) > 0) {
        op.add("cache_lookup", { tier: hotTier, hit: true });
        op.cacheStatus = hotTier;
        if (trustedMusicMediaUrl(cached.mediaUrl, "kg-lite")) op.url = cached.mediaUrl;
        op.captureResponse(cached.body, base.href);
        if (await probeKgLiteEntry(cached, probeEnabled, op)) {
          op.cacheHitNoCredential = true;
          recordCacheTier(hotTier);
          return { ok: true as const, response: cached, effectiveQuality: tier.key, actualValue: tier.value, hit: true, probed: probeEnabled };
        }
        await removeHotMusicLink(cacheKey, cached);
      } else {
        op.add("cache_lookup", { tier: "hot", hit: false });
      }

      return withMusicLinkRefreshLock(cacheKey, async () => {
        if (revision !== getKgLiteRuntimeRevision()) {
          throw new MusicLinkError(503, "酷狗概念版配置已更新，请重试");
        }
        let refreshedTier: "redis" | "memory" = "memory";
        const updated = await readHotMusicLink(cacheKey, value => { refreshedTier = value; }, {
          epoch: options?.epoch,
          populateTtl: entry => remainingMusicLinkTtl(entry, ttl),
        });
        if (updated && updated.version !== cached?.version && remainingMusicLinkTtl(updated, ttl) > 0) {
          if (await probeKgLiteEntry(updated, probeEnabled, op)) {
            await assertMusicLinkRefreshLease();
            if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
            op.cacheHitNoCredential = true;
            recordCacheTier(refreshedTier);
            return { ok: true as const, response: updated, effectiveQuality: tier.key, actualValue: tier.value, hit: false, probed: probeEnabled };
          }
          await removeHotMusicLink(cacheKey, updated);
        }

        recordCacheTier("origin");
        op.cacheStatus = "origin";
        op.errorStage = "upstream";
        let origin: OriginFetchResult;
        try {
          origin = options?.fetchOrigin
            ? await options.fetchOrigin(candidateReq, op)
            : await executeOriginMusicLink(candidateReq, { purpose, fetcher: options?.fetcher });
        } catch (error) {
          if (error instanceof OriginMusicLinkError) {
            mergeOriginTrace(op, error.events, error.credentialIds);
            if (error.upstreamDetail) {
              op.captureResponse(
                error.upstreamDetail.upstreamBody ?? { error: error.message },
                error.upstreamDetail.requestUrl ?? base.href,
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
        const rawReply = origin.response;
        let credentialSuccess = false;
        try {
        const cleanBody = publicProxyBody(rawReply.body);
        op.captureResponse(rawReply.rawBody ?? rawReply.body, origin.requestUrl ?? base.href, {
          method: origin.requestMethod ?? "GET",
          params: origin.requestBody,
          upstreamStatus: rawReply.status,
          upstreamRequestId: origin.upstreamRequestId ?? rawReply.upstreamRequestId ?? null,
        });

        const mediaUrl = rawReply.status >= 200 && rawReply.status < 300 ? extractKgLiteMediaUrl(cleanBody) : undefined;
        if (!mediaUrl) {
          const failure = classifyKgLiteFailure(rawReply.status, cleanBody);
          op.errorCode = failure.code;
          return { ok: false as const, failure, response: { status: failure.status, body: cleanBody }, hit: false };
        }
        if (!trustedMusicMediaUrl(mediaUrl, "kg-lite") || !isKgLiteFullMedia(cleanBody, mediaUrl, request.durationMs)) {
          op.errorCode = "KG_LITE_NOT_FULL_MEDIA";
          return {
            ok: false as const,
            failure: { stopFallback: downloading || !allowFallback, status: 502, code: "KG_LITE_NOT_FULL_MEDIA", message: "酷狗概念版未返回完整音频" },
            response: { status: 502, body: cleanBody },
            hit: false,
          };
        }

        const actualValue = detectKgLiteActualQuality(tier.value, cleanBody);
        const actualRank = actualValue ? (KG_LITE_QUALITY_RANK_MAP.get(actualValue) ?? -1) : -1;
        const requestedRank = KG_LITE_QUALITY_RANK_MAP.get(tier.value) ?? -1;
        if (!actualValue || !allowedValues.has(actualValue) || actualRank > requestedRank) {
          op.errorCode = "KG_LITE_UNKNOWN_QUALITY";
          return {
            ok: false as const,
            failure: { stopFallback: !allowFallback, status: 502, code: "KG_LITE_UNKNOWN_QUALITY", message: "无法确认酷狗概念版实际返回音质" },
            response: { status: 502, body: cleanBody },
            hit: false,
          };
        }
        if (!allowFallback && actualValue !== tier.value) {
          op.errorCode = "KG_LITE_SILENT_DOWNGRADE_REJECTED";
          return {
            ok: false as const,
            failure: { stopFallback: true, status: 403, code: "KG_LITE_SILENT_DOWNGRADE_REJECTED", message: "所选音质不可用且已禁止自动降级" },
            response: { status: 403, body: cleanBody },
            hit: false,
          };
        }

        const actualKey = `kg-lite:${actualValue}`;
        const entry: MusicLinkEntry = {
          status: 200,
          body: cleanBody,
          effectiveQuality: actualKey,
          source: "kg-lite",
          mediaUrl,
          fetchedAt: Date.now(),
          version: randomUUID(),
          expiresAt: extractKgLiteExpiry(cleanBody),
        };
        if (remainingMusicLinkTtl(entry, ttl) <= 0) {
          throw new MusicLinkError(502, "音源返回的链接已过期");
        }
        const shouldProbe = downloading || Boolean(cached) || Boolean(rawReply.credentialId);
        if (shouldProbe && !await probeKgLiteEntry(entry, probeEnabled, op)) {
          throw new MusicLinkError(502, "音源未返回可访问的链接");
        }

        if (revision !== getKgLiteRuntimeRevision()) {
          throw new MusicLinkError(503, "酷狗概念版配置已更新，请重试");
        }
        const writeKey = actualValue === tier.value
          ? cacheKey
          : kgLiteLinkCacheKey(base.href, request.id, actualValue, request.extra, signing, revision, purpose);
        await assertMusicLinkRefreshLease();
        if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
        if (options?.contribution && rawReply.status === 200 && rawReply.contributionUsage &&
            isKgLiteFullMedia(cleanBody, mediaUrl, options.contribution.durationMs ?? request.durationMs)) {
          await recordContributionUsage(getAppDb(), entry.version, rawReply.contributionUsage);
        }
        await assertMusicLinkRefreshLease();
        if (process.env.SERVER_ROLE === "master") await assertControl(options?.epoch);
        await writeHotMusicLink(writeKey, entry, remainingMusicLinkTtl(entry, ttl), { epoch: options?.epoch, revision: startCacheRevision });
        credentialSuccess = rawReply.status === 200;
        op.add("cache_write", { status: "attempted", persistent: false, quality: actualKey });
        op.url = mediaUrl;
        op.errorStage = null;
        op.errorCode = null;
        return { ok: true as const, response: entry, effectiveQuality: actualKey, actualValue, writeKey, hit: false, probed: shouldProbe && probeEnabled };
        } finally { await finalizeCredentialAttempt(rawReply, credentialSuccess); }
      });
    }, op, (shared, joined) => trace?.operation(shared, cacheKey, joined));

    if (outcome.ok) {
      const statsReq: MusicLinkRequest = { ...request, value: outcome.actualValue };
      await recordMusicLinkStats(outcome.writeKey ?? cacheKey, statsReq, outcome.hit);
      trace?.effective(outcome.effectiveQuality);
      if (trace) {
        trace.row.cache_hit = outcome.hit ? 1 : 0;
        if (outcome.hit && !trace.row.credential_id) trace.row.credential_id = "no";
        trace.row.media_url = outcome.response.mediaUrl;
        trace.setStage("issuance");
      }
      return { status: 200, body: outcome.response.body, effectiveQuality: outcome.effectiveQuality, probed: outcome.probed };
    }

    await recordMusicLinkStats(cacheKey, candidateReq, false);
    lastFailure = outcome.failure;
    lastReply = outcome.response;
    if (outcome.failure.stopFallback || !allowFallback) break;
    trace?.add("fallback", { requested: tier.key, reason: outcome.failure.code });
  }

  if (lastFailure && [400, 403, 404, 503].includes(lastFailure.status)) {
    throw new MusicLinkError(lastFailure.status, lastFailure.message);
  }
  if (lastReply) return lastReply;
  throw new MusicLinkError(lastFailure?.status ?? 502, lastFailure?.message ?? "酷狗概念版取链失败");
}
