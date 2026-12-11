import { validWyRealIp } from "../../config/playbackQualityPolicy";
import type { BootstrapConfig } from "../../db/configStore";
import { buildProxyTarget } from "../musicProxy/request";
import {
  buildKgLiteLinkTarget, isValidKgLiteHash, isValidKgLiteQualityValue, parseOptionalDurationMs, sanitizeKgLiteExtra,
} from "./kgLite";
import { buildQqLinkTarget, isValidQqSongId, isValidQqSongMid, QQ_QUALITY_PRESET_MAP, sanitizeQqExtra } from "./qq";
import { MusicLinkError, type LinkSource, type MusicLinkRequest, type LinkVariant } from "./types";

const MIGU_FIELDS = ["album_id", "content_id", "copyright_id", "format_type", "resource_type", "song_id"];
const OPAQUE_ID = /^[a-zA-Z0-9_:.|\-]{1,191}$/;

export const objectValue = (value: unknown): Record<string, unknown> =>
  value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};

export function parseLinkRequest(source: LinkSource, id: unknown, value: unknown, variant: LinkVariant, options: {
  realIp?: unknown;
  extra?: unknown;
  allowFallback?: unknown;
  durationMs?: unknown;
} = {}): MusicLinkRequest {
  const idPattern = source === "yt" ? /^[A-Za-z0-9_-]{11}$/ : source === "kg" ? /^[a-f0-9]{32}$/i : source === "wy" ? /^\d{1,19}$/ : source === "joox" ? /^[A-Za-z0-9_+\/-]{1,189}={0,2}$/ : source === "jamendo" ? /^\d{1,19}$/ : OPAQUE_ID;
  const qualityPattern = variant === "br" ? /^[1-9]\d{0,9}$/ : /^[a-z0-9_]{1,32}$/;
  const mayOmitQuality = source !== "kg" && source !== "wy";
  const validId = typeof id === "string" && (
    source === "qq"
      ? (isValidQqSongMid(id) || isValidQqSongId(id))
      : source === "kg-lite"
        ? isValidKgLiteHash(id)
        : idPattern.test(id)
  );
  const validQuality = (
    typeof value === "string" && qualityPattern.test(value)
    && (source !== "qq" || QQ_QUALITY_PRESET_MAP.has(value))
    && (source !== "kg-lite" || isValidKgLiteQualityValue(value))
  ) || (mayOmitQuality && (value === undefined || value === ""));
  if (!validId || !validQuality || (source === "yt" && value !== undefined && value !== "" && value !== "standard") ||
      (options.realIp !== undefined && options.realIp !== "" && (source !== "wy" || !validWyRealIp(options.realIp)))) {
    throw new MusicLinkError(400, "歌曲标识或音质参数无效");
  }
  if (options.allowFallback !== undefined && typeof options.allowFallback !== "boolean") {
    throw new MusicLinkError(400, "音质降级参数无效");
  }
  const durationMs = source === "kg-lite" ? parseOptionalDurationMs(options.durationMs) : undefined;
  const extra = objectValue(options.extra);
  let picked: Record<string, string> | undefined;
  if (source === "migu") {
    const miguPicked: Record<string, string> = {};
    for (const key of MIGU_FIELDS) {
      const val = extra[key];
      if (typeof val === "string" && /^[a-zA-Z0-9_-]{1,191}$/.test(val)) miguPicked[key] = val;
    }
    if (Object.keys(miguPicked).length) picked = miguPicked;
  } else if (source === "qq") {
    picked = sanitizeQqExtra(extra);
  } else if (source === "kg-lite") {
    picked = sanitizeKgLiteExtra(extra);
  }
  return {
    source, variant, id: source === "kg" || source === "kg-lite" ? id.toLowerCase() : id,
    value: typeof value === "string" ? value : "",
    realIp: typeof options.realIp === "string" ? options.realIp : undefined,
    extra: picked,
    ...(typeof options.allowFallback === "boolean" ? { allowFallback: options.allowFallback } : {}),
    ...(durationMs !== undefined ? { durationMs } : {}),
  };
}

function musicServiceExtra(request: MusicLinkRequest): Record<string, string> | undefined {
  const { id, source } = request;
  switch (source) {
    case "jamendo": return { track_id: id };
    case "joox": return { songid: id };
    case "soda": return { track_id: id };
    case "migu": return request.extra;
    case "qianqian": return { tsid: id };
    case "fivesing": {
      const parts = /^([1-9]\d*)\|([a-z]+)$/.exec(id);
      if (!parts) throw new MusicLinkError(400, "5sing 歌曲标识无效");
      return { songid: parts[1], songtype: parts[2] };
    }
    case "bilibili": {
      const parts = /^(BV[a-zA-Z0-9]{10})\|([1-9]\d*)$/.exec(id);
      if (!parts) throw new MusicLinkError(400, "哔哩哔哩歌曲标识无效");
      return { bvid: parts[1], cid: parts[2] };
    }
  }
}

function trustedMusicEndpoint(location: string | undefined, _bootstrap?: BootstrapConfig): URL {
  if (!location || !URL.canParse(location)) throw new MusicLinkError(503, "音源取链未配置");
  const base = new URL(location);
  if (!["http:", "https:"].includes(base.protocol) || base.username || base.password) throw new MusicLinkError(503, "音源端点协议无效");
  return base;
}

export function buildMusicCredentialBase(source: "kg" | "wy", bootstrap: BootstrapConfig) {
  return trustedMusicEndpoint(bootstrap.endpoints[source === "kg" ? "kgBaseUrl" : "wyBaseUrl"], bootstrap);
}

export function buildKgRegistrationTarget(bootstrap: BootstrapConfig): { url: URL; method: "GET"; body: "" } {
  const base = trustedMusicEndpoint(bootstrap.endpoints.kgBaseUrl, bootstrap);
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  return { url: new URL("register/dev", base), method: "GET", body: "" };
}

export function buildMusicLinkTarget(request: MusicLinkRequest, bootstrap: BootstrapConfig, kgDfid?: string): { url: URL; method: "GET" | "POST"; body: string } {
  const { source, variant, value, id } = request;
  if (source === "cloud") throw new MusicLinkError(400, "网盘使用内部签名");
  if (source === "qq") return buildQqLinkTarget(request, bootstrap);
  if (source === "kg-lite") return buildKgLiteLinkTarget(request, bootstrap);
  const legacy = source === "kg" || source === "wy";
  const location = legacy
    ? bootstrap.endpoints[source === "kg" ? "kgBaseUrl" : "wyBaseUrl"]
    : bootstrap.musicSources?.sources[source].serviceBaseUrl;
  const base = trustedMusicEndpoint(location, bootstrap);
  if (legacy) {
    const query = new URLSearchParams({ [source === "kg" ? "hash" : "id"]: id, [variant]: value });
    if (source === "kg" && kgDfid) query.set("dfid", kgDfid);
    if (request.realIp) query.set("realIP", request.realIp);
    return { url: buildProxyTarget(source, base, variant === "level" ? "link-v1" : "link", query), method: "GET", body: "" };
  }
  const quality = source === "kw" && value === "exhigh" ? "high" : value;
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  const url = new URL(quality ? "api/v1/lib/song/url/quality" : "api/v1/lib/song/url", base);
  return {
    url, method: "POST",
    body: JSON.stringify({
      platform: source,
      song: { id, source: source === "kw" ? "kuwo" : source, extra: musicServiceExtra(request) },
      ...(quality ? { quality } : {}),
    }),
  };
}
