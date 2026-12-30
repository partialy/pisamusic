import { parseCloudMusicPage } from "./cloudMusicPage";
import type { StorageUploadTicket } from "../../src/types/storageUpload";
import { storageHttpsAddress, uploadStorageObject } from "../system/uploadStorageObject";
import { getCachedBootstrapSync, requestSystem, resolveSystemAssetUrl, unwrapResponse } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { requestMusicProxy } from "../music/playbackLinkClient";
import { publicRequestCache } from "../requestCache/cacheManager";
import type {
  CloudMusicAssetReserveRequest,
  CloudMusicAssetUploadTicket,
  CloudMusicResourceUrl,
  CloudMusicSearchResult,
  CloudMusicSummary,
  CloudMusicTrackDto,
  CloudMusicUploadSession,
  CloudMusicUploadSessionRequest,
  CloudMusicUserSubmitInput,
} from "../../src/types/cloudMusic";

export async function getCloudMusicSummary(): Promise<CloudMusicSummary> {
  const response = await requestSystem<CloudMusicSummary>("/api/cloud-music/summary");
  return unwrapResponse(response);
}

export async function searchCloudMusic(input: {
  keyword?: string;
  offset?: number;
  limit?: number;
}): Promise<CloudMusicSearchResult> {
  const keyword = input.keyword?.trim() ?? "";
  const offset = typeof input.offset === "number" && input.offset >= 0 ? input.offset : 0;
  const limit = typeof input.limit === "number" ? Math.min(100, Math.max(1, input.limit)) : 20;

  return publicRequestCache.load<CloudMusicSearchResult>(
    "cloudSearch",
    "cloud|system",
    [keyword, offset, limit],
    (res) => Array.isArray(res?.list) && res.list.length > 0,
    async () => {
      const params = new URLSearchParams();
      if (keyword) params.set("keyword", keyword);
      params.set("offset", String(offset));
      params.set("limit", String(limit));
      const query = params.toString();
      const path = query ? `/api/cloud-music/v2/search?${query}` : "/api/cloud-music/v2/search";
      const response = await requestSystem<CloudMusicSearchResult>(path);
      const result = unwrapResponse(response);
      return parseCloudMusicPage(result, normalizeCloudTrackCover);
    },
    (res) => res,
    true,
    false,
    (res) => Array.isArray(res?.list) && res.list.length === 0 && res.total === 0,
    "cloud",
  );
}

export async function getCloudMusicTrackDetail(uuid: string): Promise<CloudMusicTrackDto> {
  const cleanUuid = (uuid || "").trim();
  if (!cleanUuid) {
    throw new Error("曲目 UUID 不能为空");
  }
  return publicRequestCache.load<CloudMusicTrackDto>(
    "cloudTrack",
    "cloud|system",
    [cleanUuid],
    (track) => Boolean(track?.uuid),
    async () => {
      const response = await requestSystem<CloudMusicTrackDto>(
        `/api/cloud-music/tracks/${encodeURIComponent(cleanUuid)}`,
      );
      const track = unwrapResponse(response);
      return normalizeCloudTrackCover(track);
    },
    (track) => track,
    true,
    false,
    () => false,
    "cloud",
  );
}

export async function getCloudMusicPlayUrl(uuid: string): Promise<CloudMusicResourceUrl> {
  if (!canMusicSource("cloud", "play", getCachedBootstrapSync())) throw new Error("网盘播放未启用");
  const cleanUuid = (uuid || "").trim();
  if (!cleanUuid) {
    throw new Error("曲目 UUID 不能为空");
  }
  return (await requestMusicProxy<CloudMusicResourceUrl>("/cloud/song/url", "play", { body: { id: cleanUuid } })).payload;
}

export async function getCloudMusicLyricsUrl(uuid: string): Promise<CloudMusicResourceUrl> {
  const cleanUuid = (uuid || "").trim();
  if (!cleanUuid) {
    throw new Error("曲目 UUID 不能为空");
  }
  const response = await requestSystem<CloudMusicResourceUrl>(`/api/cloud-music/tracks/${encodeURIComponent(cleanUuid)}/lyrics-url?includeText=1`);
  return unwrapResponse(response);
}

// ==================== 投稿相关 API ====================

export async function createCloudMusicSubmitSession(
  input: CloudMusicUploadSessionRequest,
  token?: string,
): Promise<CloudMusicUploadSession> {
  const response = await requestSystem<CloudMusicUploadSession>("/api/cloud-music/submit/upload-sessions", {
    method: "POST",
    token,
    body: { ...input, uploadProtocol: 2 },
  });
  const session = unwrapResponse(response);
  return {
    ...session,
    track: normalizeCloudTrackCover(session.track),
  };
}

export async function reserveCloudMusicSubmitAsset(
  uuid: string,
  input: CloudMusicAssetReserveRequest,
  token?: string,
): Promise<CloudMusicAssetUploadTicket> {
  const cleanUuid = (uuid || "").trim();
  const kind = (input.kind || "").trim();
  const response = await requestSystem<CloudMusicAssetUploadTicket>(
    `/api/cloud-music/submit/${encodeURIComponent(cleanUuid)}/assets/${encodeURIComponent(kind)}/reserve`,
    {
      method: "POST",
      token,
      body: { ...input, uploadProtocol: 2 },
    },
  );
  return unwrapResponse(response);
}

async function cloudMusicStorageParts(id: string, partNumbers: number[], token: string) {
  if (!/^[a-f0-9-]{36}$/.test(id) || !Array.isArray(partNumbers) || partNumbers.length < 1 || partNumbers.length > 12 ||
     partNumbers.some(part => !Number.isInteger(part) || part < 1 || part > 10000)) throw new Error("无效的分片请求");
  const response = await requestSystem<Array<{ partNumber: number; uploadUrl: string }>>("/api/storage/uploads/" + id + "/parts", {
    method: "POST", token, body: { partNumbers }, recordFailure: false,
  });
  return unwrapResponse(response);
}

export async function cloudMusicUploadR2Blob(id: string, data: ArrayBuffer, partNumber: number | null, token: string) {
  if (!/^[a-f0-9-]{36}$/.test(id) || !(data instanceof ArrayBuffer) || data.byteLength < 1 || data.byteLength > 64 * 1024 * 1024) {
    throw new Error("网盘上传对象无效");
  }
  if (partNumber !== null) {
    const part = (await cloudMusicStorageParts(id, [partNumber], token))[0];
    if (!part || part.partNumber !== partNumber) throw new Error("分片上传凭证不匹配");
    const response = await fetch(storageHttpsAddress(part.uploadUrl), {
      method: "PUT", body: data, redirect: "error", signal: AbortSignal.timeout(90_000),
    });
    if (!response.ok) throw new Error("网盘分片上传失败：HTTP " + response.status);
    return;
  }
  const response = await requestSystem<StorageUploadTicket>("/api/storage/uploads/" + id + "/renew", {
    method: "POST", token, body: {}, recordFailure: false,
  });
  const ticket = unwrapResponse(response);
  if (ticket.method !== "PUT" || ticket.sessionId !== id) throw new Error("网盘上传凭证不匹配");
  await uploadStorageObject(ticket, data, ticket.key, "application/octet-stream");
}

export async function completeCloudMusicSubmitAsset(
  uuid: string,
  kind: "audio" | "cover-uploaded" | "lyrics",
  token?: string,
): Promise<CloudMusicTrackDto> {
  const cleanUuid = (uuid || "").trim();
  const response = await requestSystem<CloudMusicTrackDto>(
    `/api/cloud-music/submit/${encodeURIComponent(cleanUuid)}/assets/${encodeURIComponent(kind)}/complete`,
    {
      method: "POST",
      token,
    },
  );
  const track = unwrapResponse(response);
  return normalizeCloudTrackCover(track);
}

export async function removeCloudMusicSubmitCover(
  uuid: string,
  token?: string,
): Promise<CloudMusicTrackDto> {
  const cleanUuid = (uuid || "").trim();
  const response = await requestSystem<CloudMusicTrackDto>(
    `/api/cloud-music/submit/${encodeURIComponent(cleanUuid)}/cover`,
    {
      method: "DELETE",
      token,
    },
  );
  const track = unwrapResponse(response);
  return normalizeCloudTrackCover(track);
}

export async function saveCloudMusicSubmission(
  uuid: string,
  input: CloudMusicUserSubmitInput,
  token?: string,
): Promise<CloudMusicTrackDto> {
  const cleanUuid = (uuid || "").trim();
  const response = await requestSystem<CloudMusicTrackDto>(
    `/api/cloud-music/submit/${encodeURIComponent(cleanUuid)}/save`,
    {
      method: "POST",
      token,
      body: input,
    },
  );
  const track = unwrapResponse(response);
  return normalizeCloudTrackCover(track);
}

export async function getMyCloudMusicSubmissions(
  offset = 0,
  limit = 30,
  token?: string,
): Promise<import("../../src/types/cloudMusic").CloudMusicSubmissionHistoryResult> {
  const params = new URLSearchParams();
  params.set("offset", String(Math.max(0, offset)));
  params.set("limit", String(Math.min(100, Math.max(1, limit))));

  const response = await requestSystem<import("../../src/types/cloudMusic").CloudMusicSubmissionHistoryResult>(
    `/api/cloud-music/v2/submit/my-history?${params.toString()}`,
    {
      method: "GET",
      token,
    },
  );
  const result = unwrapResponse(response);
  return parseCloudMusicPage(result, normalizeCloudTrackCover);
}

export async function resubmitCloudMusicTrack(
  uuid: string,
  input: CloudMusicUserSubmitInput,
  token?: string,
): Promise<CloudMusicTrackDto> {
  const cleanUuid = (uuid || "").trim();
  const response = await requestSystem<CloudMusicTrackDto>(
    `/api/cloud-music/submit/${encodeURIComponent(cleanUuid)}/resubmit`,
    {
      method: "POST",
      token,
      body: input,
    },
  );
  const track = unwrapResponse(response);
  return normalizeCloudTrackCover(track);
}

function normalizeCloudTrackCover(track: CloudMusicTrackDto): CloudMusicTrackDto {
  if (!track || !track.cover) return track;
  const coverUrl = track.cover.url || "";
  const absoluteUrl = coverUrl ? resolveSystemAssetUrl(coverUrl) : "";
  return {
    ...track,
    cover: {
      ...track.cover,
      url: absoluteUrl,
    },
  };
}
