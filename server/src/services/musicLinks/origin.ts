import { defaultMusicLinkCache } from "../../config/musicSources";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readStoredMusicSources } from "../../db/system/musicSourcesStore";
import { signGatewayUrl } from "../gatewaySigner";
import { fetchManagedMusicLink } from "../musicCredentials/managedLink";
import { isCredentialSource } from "../musicCredentials/pool";
import { extractUpstreamRequestId } from "../musicProxy/request";
import { buildMusicLinkTarget } from "./adapter";
import { buildKgLiteLinkTarget } from "./kgLiteProtocol";
import { configuredKgDfid } from "./kgRegistration";
import { enrichQqRequest } from "./qq";
import { LinkOperationTrace } from "./trace";
import {
  MusicLinkError,
  type LinkPurpose,
  type LinkSource,
  type MusicLinkRequest,
  type MusicLinkResponse,
  type OriginFetchResult,
  type OriginTraceEvent,
  type UpstreamFailureDetail,
} from "./types";

const MAX_UPSTREAM_CONCURRENCY = 8;
const upstreamInFlight = new Map<LinkSource, number>();
const backoffUntil = new Map<LinkSource, number>();

function logUpstream(source: LinkSource, fields: Record<string, unknown>) {
  console.info("[music-link]", { event: "upstream", source, ...fields });
}

function parseBodyForLog(raw: string | undefined): unknown {
  if (!raw) return undefined;
  try { return JSON.parse(raw); } catch { return raw.slice(0, 4096); }
}

export class OriginMusicLinkError extends Error {
  readonly status: number;
  readonly events?: OriginTraceEvent[];
  readonly credentialIds?: string[];
  readonly upstreamDetail?: UpstreamFailureDetail;
  constructor(cause: unknown, events?: OriginTraceEvent[], credentialIds?: string[], fallbackDetail?: UpstreamFailureDetail) {
    super(cause instanceof Error ? cause.message : "音源取链请求失败");
    this.status = cause instanceof MusicLinkError ? cause.status : 502;
    this.events = events;
    this.credentialIds = credentialIds;
    this.upstreamDetail = cause instanceof MusicLinkError && cause.upstreamDetail ? cause.upstreamDetail : fallbackDetail;
  }
}

/** 合并回源阶段收集的诊断事件与凭据 ID，避免跨模块重复记录。 */
export function mergeOriginTrace(op: LinkOperationTrace, events?: OriginTraceEvent[], credentialIds?: string[]): void {
  if (credentialIds) {
    for (const id of credentialIds) op.recordCredential(id);
  }
  if (events) {
    for (const event of events) op.add(event.type, event.data);
  }
}

/** 收口凭据成功/失败计次；优先执行本机闭包，远程纯回源则由主节点按可序列化元信息落库。 */
export async function finalizeCredentialAttempt(reply: MusicLinkResponse | undefined, success: boolean): Promise<void> {
  if (!reply) return;
  if (reply.completeCredentialAttempt) {
    await reply.completeCredentialAttempt(success);
    return;
  }
  const deferred = reply.deferredCredentialAttempt;
  if (deferred && typeof deferred.credentialId === "string" && Number.isFinite(deferred.revision)) {
    await new MusicCredentialStore(getAppDb())
      .recordAttempt(deferred.credentialId, deferred.revision, success ? "success" : "failure")
      .catch(() => {});
  }
}

export async function fetchUpstream(
  source: LinkSource,
  target: ReturnType<typeof buildMusicLinkTarget>,
  signing: Parameters<typeof signGatewayUrl>[3],
  managed = false,
  credentialId?: string,
  trace?: LinkOperationTrace,
  qqContext?: { expectedMid: string; qualityValue: string },
  fetcher?: typeof fetch,
): Promise<MusicLinkResponse> {
  const now = Date.now();
  const count = upstreamInFlight.get(source) ?? 0;
  if (count >= MAX_UPSTREAM_CONCURRENCY || now < (backoffUntil.get(source) ?? 0)) {
    throw new MusicLinkError(503, "音源服务繁忙，请稍后重试");
  }
  upstreamInFlight.set(source, count + 1);
  try {
    if (managed && isCredentialSource(source)) {
      const reply = await fetchManagedMusicLink(
        getAppDb(),
        source,
        target.url,
        signing,
        fetcher,
        credentialId,
        {
          method: target.method,
          body: target.body,
          expectedMid: qqContext?.expectedMid,
          qualityValue: qqContext?.qualityValue,
          deferSuccess: true,
        },
        data => {
          trace?.recordCredential(data.credentialId);
          trace?.add("credential", data);
        },
      );
      logUpstream(source, { status: reply.status, durationMs: Date.now() - now });
      if (reply.status === 429 || reply.status === 503) backoffUntil.set(source, Date.now() + 15_000);
      return reply;
    }
    const signed = signGatewayUrl(target.method, target.url.href, target.body, signing);
    const reqBodyForLog = parseBodyForLog(target.body);
    const response = await (fetcher ?? fetch)(signed.url, {
      method: target.method,
      headers: { ...signed.headers, ...(target.body ? { "content-type": "application/json" } : {}) },
      body: target.body || undefined,
      signal: AbortSignal.timeout(5500),
      redirect: "manual",
    });
    const upstreamRequestId = extractUpstreamRequestId(response.headers);
    logUpstream(source, { status: response.status, durationMs: Date.now() - now, upstreamRequestId });
    const verificationPage = response.headers.get("content-type")?.startsWith("text/html");
    if (response.status === 429 || response.status === 503 || verificationPage) backoffUntil.set(source, Date.now() + 15_000);
    if (verificationPage) {
      await response.body?.cancel().catch(() => {});
      throw new MusicLinkError(502, "音源暂时需要验证", {
        requestUrl: target.url.href,
        requestMethod: target.method,
        requestBody: reqBodyForLog,
        upstreamStatus: response.status,
        upstreamBody: { contentType: "text/html" },
        upstreamRequestId,
      });
    }
    if (response.status >= 300 && response.status < 400) {
      const location = response.headers.get("location");
      throw new MusicLinkError(502, "音源返回异常跳转", {
        requestUrl: target.url.href,
        requestMethod: target.method,
        requestBody: reqBodyForLog,
        upstreamStatus: response.status,
        upstreamBody: location ? { location } : null,
        upstreamRequestId,
      });
    }
    const rawText = response.status === 204 ? "" : await response.text();
    let body: unknown = null;
    if (rawText) {
      try { body = JSON.parse(rawText); } catch { body = rawText.slice(0, 4096); }
    }
    return { status: response.status, body, rawBody: body, upstreamRequestId };
  } catch (error) {
    trace?.add("upstream", { status: "failure", host: target.url.hostname, durationMs: Date.now() - now });
    if (error instanceof MusicLinkError) throw error;
    logUpstream(source, { status: "failure", durationMs: Date.now() - now });
    throw new MusicLinkError(502, "音源取链请求失败", {
      requestUrl: target.url.href,
      requestMethod: target.method,
      requestBody: parseBodyForLog(target.body),
      upstreamBody: { error: error instanceof Error ? error.message : String(error) },
    });
  } finally {
    upstreamInFlight.set(source, (upstreamInFlight.get(source) ?? 1) - 1);
  }
}

/**
 * 纯上游回源：不读/写任何缓存、不持锁、不做媒体探测、不记贡献与取链统计。
 * 供从机 `/internal/music/link` 与主节点/单机未命中分支统一复用。
 */
export async function executeOriginMusicLink(
  request: MusicLinkRequest,
  options?: { purpose?: LinkPurpose; fetcher?: typeof fetch },
): Promise<OriginFetchResult> {
  const source = request.source;
  if (source === "cloud") {
    throw new MusicLinkError(400, "网盘音源不支持远端回源");
  }
  const purpose = options?.purpose ?? "play";
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  if (!bootstrap.musicSources?.sources[source]?.capabilities.includes(purpose)) {
    throw new MusicLinkError(403, source === "kg-lite" && purpose === "download" ? "酷狗概念版暂不支持下载" : "音源暂不支持此用途");
  }
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const op = new LinkOperationTrace();
  const started = Date.now();
  let lastTargetUrl: string | undefined;
  let lastTargetMethod: string | undefined;
  let lastTargetBody: unknown;
  try {
    if (source === "kg-lite") {
      const target = buildKgLiteLinkTarget(request, bootstrap);
      lastTargetUrl = target.url.href;
      lastTargetMethod = "GET";
      const reply = await fetchManagedMusicLink(
        getAppDb(),
        "kg-lite",
        target.url,
        signing,
        options?.fetcher,
        undefined,
        { method: "GET", deferSuccess: true },
        event => {
          op.recordCredential(event.credentialId);
          op.add("credential", event);
        },
      );
      op.add("upstream", {
        status: reply.status,
        durationMs: Date.now() - started,
        credentialId: reply.credentialId ?? null,
        host: target.url.hostname,
        upstreamRequestId: reply.upstreamRequestId ?? null,
      });
      return {
        response: reply,
        requestUrl: target.url.href,
        requestMethod: "GET",
        upstreamRequestId: reply.upstreamRequestId ?? null,
        events: op.events,
        credentialIds: op.credentialIds,
      };
    }
    const policy = config?.linkCache ?? defaultMusicLinkCache();
    const kgDfid = source === "kg" ? configuredKgDfid(policy.kgDfid) : undefined;
    let activeTarget: ReturnType<typeof buildMusicLinkTarget>;
    let qqContext: { expectedMid: string; qualityValue: string } | undefined;
    if (source === "qq") {
      const enriched = await enrichQqRequest(request, bootstrap, signing, op);
      const qualityValue = enriched.value || "standard";
      qqContext = { expectedMid: enriched.id, qualityValue };
      activeTarget = buildMusicLinkTarget(enriched, bootstrap);
    } else {
      activeTarget = buildMusicLinkTarget(request, bootstrap, kgDfid);
    }
    lastTargetUrl = activeTarget.url.href;
    lastTargetMethod = activeTarget.method;
    lastTargetBody = parseBodyForLog(activeTarget.body);
    const reply = await fetchUpstream(source, activeTarget, signing, true, undefined, op, qqContext, options?.fetcher);
    op.add("upstream", {
      status: reply.status,
      durationMs: Date.now() - started,
      credentialId: reply.credentialId ?? null,
      host: activeTarget.url.hostname,
      upstreamRequestId: reply.upstreamRequestId ?? null,
    });
    return {
      response: reply,
      requestUrl: activeTarget.url.href,
      requestMethod: activeTarget.method,
      requestBody: lastTargetBody,
      upstreamRequestId: reply.upstreamRequestId ?? null,
      qqContext,
      events: op.events,
      credentialIds: op.credentialIds,
    };
  } catch (error) {
    const fallbackDetail: UpstreamFailureDetail | undefined = lastTargetUrl
      ? {
          requestUrl: lastTargetUrl,
          requestMethod: lastTargetMethod,
          requestBody: lastTargetBody,
          upstreamBody: { error: error instanceof Error ? error.message : String(error) },
        }
      : undefined;
    throw new OriginMusicLinkError(error, op.events, op.credentialIds, fallbackDetail);
  }
}
