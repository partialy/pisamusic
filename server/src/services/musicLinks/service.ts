import { createHash, randomUUID } from "node:crypto";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { readAppConfig } from "../../db/configStore";
import { getAppDb } from "../../db/appDb";
import { readStoredMusicSources } from "../../db/system/musicSourcesStore";
import { isMaintenanceMode, trackBusinessRequest } from "../../operations/maintenance";
import {
  cleanPersistentMusicLinks, readPersistentMusicLink, recentPersistentMusicLinks, removePersistentMusicLink, writePersistentMusicLink,
} from "../../db/musicLinkCacheStore";
import { createPublicPlayUrl, getPublicAudioFile } from "../cloudMusic/cloudMusicPublicService";
import { buildKgRegistrationTarget, buildMusicLinkTarget, objectValue } from "./adapter";
import { signGatewayUrl } from "../gatewaySigner";
import { fetchManagedMusicLink } from "../musicCredentials/managedLink";
import {
  combineMusicLinkRequests, populateLocalMusicLink, readHotMusicLink, removeHotMusicLink,
  withMusicLinkRefreshLock, writeHotMusicLink,
} from "./cache";
import { musicLinkTtl, remainingMusicLinkTtl } from "./cachePolicy";
import { configuredKgDfid, resolveKgDfid } from "./kgRegistration";
import { probeMusicMedia, trustedMusicMediaUrl } from "./mediaProbe";
import { recordMusicLinkStats } from "./stats";
import { MusicLinkError, type LinkPurpose, type LinkSource, type MusicLinkEntry, type MusicLinkRequest, type MusicLinkResponse } from "./types";
export { MusicLinkError } from "./types";

const MINUTE = 60_000;
const DAY = 1440 * MINUTE;
const MAX_UPSTREAM_CONCURRENCY = 8;
const upstreamInFlight = new Map<LinkSource, number>();
const backoffUntil = new Map<LinkSource, number>();

const responseRecord = objectValue;

function firstUrl(value: unknown): string | undefined {
  if (typeof value === "string") return value.trim() || undefined;
  if (Array.isArray(value)) return value.find((item): item is string => typeof item === "string" && Boolean(item.trim()))?.trim();
}

export function extractMediaUrl(source: LinkSource, body: unknown): string | undefined {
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

async function probeEntry(source: LinkSource, entry: MusicLinkEntry, mediaHosts: readonly string[]): Promise<boolean> {
  const start = Date.now();
  const status = await probeMusicMedia(entry.mediaUrl, source, mediaHosts);
  log("probe", source, { status, durationMs: Date.now() - start });
  return typeof status === "number" && status >= 200 && status < 300;
}

export async function warmPersistentMusicLinks(): Promise<void> {
  const config = await readStoredMusicSources(getAppDb());
  if (config?.linkCache?.kgPersistence === false) return;
  const ttl = musicLinkTtl("kg", config?.linkCache ?? defaultMusicLinkCache());
  const rows = await recentPersistentMusicLinks(100);
  for (const { key, entry } of rows) {
    populateLocalMusicLink(key, entry, remainingMusicLinkTtl(entry, ttl));
  }
}

export function startMusicLinkCleanup(): void {
  setInterval(() => {
    if (isMaintenanceMode()) return;
    const release = trackBusinessRequest();
    void persistent("cleanup", async () => {
      if ((await readStoredMusicSources(getAppDb()))?.linkCache?.kgPersistence === false) return;
      return cleanPersistentMusicLinks(Date.now() - 90 * DAY, 500);
    }).finally(release);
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

async function fetchUpstream(source: LinkSource, target: ReturnType<typeof buildMusicLinkTarget>, signing: Parameters<typeof signGatewayUrl>[3], managed = false, credentialId?: string): Promise<MusicLinkResponse> {
  const now = Date.now();
  const count = upstreamInFlight.get(source) ?? 0;
  if (count >= MAX_UPSTREAM_CONCURRENCY || now < (backoffUntil.get(source) ?? 0)) {
    throw new MusicLinkError(503, "音源服务繁忙，请稍后重试");
  }
  upstreamInFlight.set(source, count + 1);
  try {
    if (managed && (source === "kg" || source === "wy" || source === "qq")) {
      const reply = await fetchManagedMusicLink(getAppDb(), source, target.url, signing, undefined, credentialId, target.body);
      log("upstream", source, { status: reply.status, durationMs: Date.now() - now });
      if (reply.status === 429 || reply.status === 503) backoffUntil.set(source, Date.now() + 15_000);
      return reply;
    }
    const signed = signGatewayUrl(target.method, target.url.href, target.body, signing);
    const response = await fetch(signed.url, { method: target.method, headers: { ...signed.headers, ...(target.body ? { "content-type": "application/json" } : {}) }, body: target.body || undefined, signal: AbortSignal.timeout(5500), redirect: "manual" });
    log("upstream", source, { status: response.status, durationMs: Date.now() - now });
    const verificationPage = response.headers.get("content-type")?.startsWith("text/html");
    if (response.status === 429 || response.status === 503 || verificationPage) backoffUntil.set(source, Date.now() + 15_000);
    if (verificationPage) {
      await response.body?.cancel().catch(() => {});
      throw new MusicLinkError(502, "音源暂时需要验证");
    }
    if (response.status >= 300 && response.status < 400) throw new MusicLinkError(502, "音源返回异常跳转");
    const body = response.status === 204 ? null : await response.json() as unknown;
    return { status: response.status, body };
  } catch (error) {
    if (error instanceof MusicLinkError) throw error;
    log("upstream", source, { status: "failure", durationMs: Date.now() - now });
    throw new MusicLinkError(502, "音源取链请求失败");
  } finally {
    upstreamInFlight.set(source, (upstreamInFlight.get(source) ?? 1) - 1);
  }
}

export async function resolveMusicLink(request: MusicLinkRequest, purpose: LinkPurpose = "play"): Promise<MusicLinkResponse & {
  probed?: boolean;
  assetVersion?: string;
}> {
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  const source = request.source;
  if (!bootstrap.musicSources?.sources[source].capabilities.includes(purpose)) {
    throw new MusicLinkError(403, "音源暂不支持此用途");
  }
  const audioFile = source === "cloud" ? await getPublicAudioFile(request.id) : undefined;
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  const kgDfid = source === "kg" ? configuredKgDfid(policy.kgDfid) : undefined;
  const target = source === "cloud" ? undefined : buildMusicLinkTarget(request, bootstrap, kgDfid);
  const signing = bootstrap.gatewaySign;
  if (target && !signing?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const key = createHash("sha256").update(JSON.stringify(audioFile
    ? [source, request.id, audioFile.id, audioFile.hash, process.env.QINIU_DOMAIN, process.env.QINIU_DOMAIN_CDN]
    : [source, target?.url.href, signing?.as, signing?.secret, ...(target?.body ? [target.body] : [])])).digest("hex");
  const usePersistent = source === "kg" && policy.kgPersistence;
  const ttl = musicLinkTtl(source, policy);

  async function fetchLink(upstream: NonNullable<typeof target>) {
    if (source !== "kg" || kgDfid) return fetchUpstream(source, upstream, signing!, true);
    const registration = buildKgRegistrationTarget(bootstrap);
    const dfid = await resolveKgDfid(registration.url, signing!, () => fetchUpstream(source, registration, signing!));
    // 自动注册的 dfid 只随回源请求发送，已有链接仍按原键读取和探测。
    const url = new URL(upstream.url);
    url.searchParams.set("dfid", dfid);
    return fetchUpstream(source, { ...upstream, url }, signing!, true);
  }

  async function lookup() {
    const hot = await readHotMusicLink(key);
    if (hot && remainingMusicLinkTtl(hot, ttl) > 0) return { entry: hot, tier: "hot" as const };
    if (!usePersistent) return;
    const stored = await persistent("read", () => readPersistentMusicLink(key));
    if (stored && remainingMusicLinkTtl(stored, ttl) > 0) return { entry: stored, tier: "db" as const };
  }

  let hit = false;
  try {
    const result = await combineMusicLinkRequests(key, async () => {
      const cached = await lookup();
      if (cached && await probeEntry(source, cached.entry, policy.mediaHosts)) {
        log("hit", source, { tier: cached.tier });
        if (cached.tier === "db") {
          await writeHotMusicLink(key, cached.entry, remainingMusicLinkTtl(cached.entry, ttl));
        }
        return { response: cached.entry, hit: true, probed: true };
      }
      return withMusicLinkRefreshLock(key, async () => {
        const updated = await lookup();
        if (updated && updated.entry.version !== cached?.entry.version) {
          if (await probeEntry(source, updated.entry, policy.mediaHosts)) return { response: updated.entry, hit: false, probed: true };
        }
        const stale = updated?.entry ?? cached?.entry;
        if (stale) {
          await removeHotMusicLink(key, stale);
          if (usePersistent) await persistent("remove", () => removePersistentMusicLink(key, stale));
        }
        const response: MusicLinkResponse = audioFile ? { status: 200, body: createPublicPlayUrl(request.id, audioFile) } : await fetchLink(target!);
        const mediaUrl = response.status >= 200 && response.status < 300 ? extractMediaUrl(source, response.body) : undefined;
        if (!mediaUrl) {
          if (cached && response.status < 400) throw new MusicLinkError(502, "音源刷新未返回可用链接");
          return { response, hit: false };
        }
        if (!trustedMusicMediaUrl(mediaUrl, source, policy.mediaHosts)) throw new MusicLinkError(502, "音源返回未受信的媒体地址");
        const entry = {
          ...response, mediaUrl, fetchedAt: Date.now(), version: randomUUID(), expiresAt: extractExpiry(source, response.body),
        };
        if (remainingMusicLinkTtl(entry, ttl) <= 0) throw new MusicLinkError(502, "音源返回的链接已过期");
        const shouldProbe = Boolean(cached) || purpose === "download" || Boolean(response.credentialId);
        if (shouldProbe && !await probeEntry(source, entry, policy.mediaHosts)) throw new MusicLinkError(502, "音源未返回可访问的链接");
        if (usePersistent) await persistent("write", () => writePersistentMusicLink(key, entry));
        await writeHotMusicLink(key, entry, remainingMusicLinkTtl(entry, ttl));
        return { response, hit: false, probed: shouldProbe };
      });
    });
    const media = extractMediaUrl(source, result.response.body);
    if (media && !trustedMusicMediaUrl(media, source, (await readStoredMusicSources(getAppDb()))?.linkCache?.mediaHosts ?? [])) {
      throw new MusicLinkError(502, "音源返回未受信的媒体地址");
    }
    hit = result.hit;
    return { ...result.response, probed: result.probed, assetVersion: audioFile ? `${audioFile.id}:${audioFile.hash}` : undefined };
  } finally {
    await recordMusicLinkStats(key, request, hit);
  }
}

/** 健康检测只回源一次，不读取或污染客户端取链缓存。 */
export async function resolveFreshMusicLink(request: MusicLinkRequest, credentialId?: string) {
  const [{ bootstrap }, config] = await Promise.all([readAppConfig(), readStoredMusicSources(getAppDb())]);
  const source = request.source;
  if (source === "cloud" || !bootstrap.musicSources?.sources[source].capabilities.includes("play")) throw new MusicLinkError(403, "音源暂不可取链");
  if (!bootstrap.gatewaySign?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const policy = config?.linkCache ?? defaultMusicLinkCache();
  const kgDfid = source === "kg" ? configuredKgDfid(policy.kgDfid) : undefined;
  const target = buildMusicLinkTarget(request, bootstrap, kgDfid);
  if (source === "kg" && !kgDfid) {
    const registration = buildKgRegistrationTarget(bootstrap);
    const dfid = await resolveKgDfid(registration.url, bootstrap.gatewaySign, () => fetchUpstream(source, registration, bootstrap.gatewaySign!));
    target.url.searchParams.set("dfid", dfid);
  }
  const response = await fetchUpstream(source, target, bootstrap.gatewaySign, true, credentialId);
  const url = response.status >= 200 && response.status < 300 ? extractMediaUrl(source, response.body) : undefined;
  if (!url || !trustedMusicMediaUrl(url, source, policy.mediaHosts)) throw new MusicLinkError(502, "没有可用的媒体链接");
  return { url, credentialId: response.credentialId };
}
