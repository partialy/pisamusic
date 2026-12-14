import { recordDiagnostic } from "../clientLogs/capture";
import { getCachedBootstrapSync } from "../system/systemClient";
import { downloadQualitiesDirect } from "./native/operations";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent } from "./native/routePolicy";
import { requestMusicReadonlyProxy } from "./playbackLinkClient";
import type { SongDownloadQualityParams, SongDownloadQualityResult } from "../../src/types/songDownloadQualities";

export async function getDownloadSongQualities(params: SongDownloadQualityParams): Promise<SongDownloadQualityResult> {
  const { source, id, albumId, albumAudioId } = params;
  if (!["kg", "kg-lite", "wy", "qq"].includes(source) || typeof id !== "string" || !id.trim()) throw new Error("歌曲标识无效");
  const ticket = musicApiRouteTicket(getCachedBootstrapSync()?.musicSources);
  const decision = resolveMusicApiRouteDecision(ticket, source, "qualityInfo");
  recordDiagnostic("music_api_route", "ok", {
    source,
    protocolSource: decision.protocolSource,
    routeMode: ticket.mode,
    apiRoute: decision.route,
    routeOperation: "qualityInfo",
  });
  const guard = () => requireMusicApiRouteCurrent(ticket, musicApiRouteTicket(getCachedBootstrapSync()?.musicSources));
  if (decision.route === "direct") {
    const result = await downloadQualitiesDirect(source, id.trim(), albumId, albumAudioId, decision.cacheNamespace, guard);
    guard();
    return result;
  }
  const query: Record<string, string> = { id: id.trim() };
  if (albumId && /^[0-9]{1,20}$/.test(albumId)) query.album_id = albumId;
  if (albumAudioId && /^[0-9]{1,20}$/.test(albumAudioId)) query.album_audio_id = albumAudioId;
  const { payload } = await requestMusicReadonlyProxy<unknown>("/" + source + "/song/download-qualities", { query });
  const root = payload as Record<string, unknown> | null;
  if (!root || root.success === false || (typeof root.code === "number" && root.code !== 0)) throw new Error("歌曲音质查询失败");
  const result = (root.data ?? root) as SongDownloadQualityResult;
  if (result.source !== source || String(result.songId).toLowerCase() !== id.trim().toLowerCase() || !Array.isArray(result.qualities)) throw new Error("歌曲音质响应无效");
  guard();
  return result;
}
