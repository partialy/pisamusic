import { readAppConfig } from "../../db/configStore";
import { requestProxyJson, publicProxyBody } from "../musicProxy/request";
import { objectValue } from "./adapter";
import { MusicLinkError } from "./types";

export type DynamicQualitySource = "kg" | "kg-lite" | "wy" | "qq";
const sources = new Set<string>(["kg","kg-lite","wy","qq"]);
export function isDynamicQualitySource(value: unknown): value is DynamicQualitySource {
  return typeof value === "string" && sources.has(value);
}
export async function queryDownloadQualities(source: DynamicQualitySource, id: unknown, albumId?: unknown, albumAudioId?: unknown, fetcher?: typeof fetch) {
  const isKg = source === "kg" || source === "kg-lite";
  const re = isKg ? /^[a-f0-9]{32}$/i : source === "wy" ? /^\d{1,19}$/ : /^[A-Za-z0-9]{1,32}$/;
  if (typeof id !== "string" || !re.test(id)) throw new MusicLinkError(400,"歌曲标识无效");
  for (const item of [albumId,albumAudioId]) {
    if (item !== undefined && (typeof item !== "string" || !/^\d{1,20}$/.test(item))) throw new MusicLinkError(400,"歌曲专辑标识无效");
  }
  const { bootstrap } = await readAppConfig();
  if (!bootstrap.musicSources?.sources[source].capabilities.includes("download")) throw new MusicLinkError(403,"当前音源暂不支持下载");
  const configured = bootstrap.endpoints.msBaseUrl;
  if (!configured || !URL.canParse(configured)) throw new MusicLinkError(503,"动态音质服务未配置");
  const base = new URL(configured);
  if (!["https:","http:"].includes(base.protocol) || base.username || base.password || base.search || base.hash) throw new MusicLinkError(503,"动态音质服务地址无效");
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  const target = new URL("api/v1/" + source + "/song/quality",base);
  target.searchParams.set(isKg ? "hash" : source === "qq" && !/^\d+$/.test(id) ? "mid" : "id",id);
  if (isKg && typeof albumId === "string") target.searchParams.set("album_id",albumId);
  if (isKg && typeof albumAudioId === "string") target.searchParams.set("album_audio_id",albumAudioId);
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) throw new MusicLinkError(503,"音源签名未配置");
  // Public metadata only. Never forward personal cookies or issue a playback/download link.
  const reply = await requestProxyJson(target,signing,{fetcher,bypassCache:true});
  const root = objectValue(reply.body), data = objectValue(root.data);
  if (reply.status !== 200 || root.code !== 0 || root.success !== true || data.source !== source ||
      String(data.songId).toLowerCase() !== id.toLowerCase() || !Array.isArray(data.qualities)) {
    throw new MusicLinkError(502,"歌曲音质查询失败，请稍后重试");
  }
  const valid = data.qualities.map(objectValue);
  if (valid.some(q => typeof q.quality !== "string" || !/^[a-z0-9_]{1,32}$/.test(q.quality) || (q.exists !== true && q.exists !== false && q.exists !== null))) {
    throw new MusicLinkError(502,"音质响应格式无效");
  }
  return publicProxyBody({source,songId:id,qualities:valid});
}
