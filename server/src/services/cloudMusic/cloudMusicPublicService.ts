import {
  readCloudMusicTrack,
  readVisibleCloudMusicSummary,
  searchVisibleCloudMusic,
  type CloudMusicSearchInput,
} from "../../db/cloudMusicStore";
import { readFileRecordById, readFileRecordByIdWithDb } from "../../db/configStore";
import type { DbTransaction } from "../../db/core/types";
import {
  CLOUD_MUSIC_DEFAULT_COVER_PATH,
  assertPrivateCloudAudio,
  createCloudMusicAssetUrl,
  getCloudMusicAssetUrlTtlSeconds,
  getCloudMusicLyricsFormat,
} from "../cloudMusicAssets";
import { readCloudMusicLyricsText } from "./cloudMusicLyricsService";
import { cacheCloudPublicKrc, cacheCloudPublicMetadata } from "./cloudMusicReadCache";
import {
  findCurrentAsset,
  toCloudMusicPublicTrack,
  toCloudMusicTrackDto,
} from "./cloudMusicShared";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import type {
  CloudMusicLyricsUrlResponse,
  CloudMusicPlayUrlResponse,
  CloudMusicPublicSummary,
  CloudMusicPublicTrack,
  CloudMusicSearchResponse,
  CloudMusicSearchV2Response,
} from "./types";

export async function searchPublicTracks(input: CloudMusicSearchInput): Promise<CloudMusicSearchResponse> {
  const result = await searchPublicTracksV2(input);
  return {
    source: "cloud",
    items: result.list,
    total: result.total,
    offset: result.offset,
    limit: result.limit,
  };
}

export async function searchPublicTracksV2(input: CloudMusicSearchInput): Promise<CloudMusicSearchV2Response> {
  const keyword = input.keyword?.trim() ?? "";
  const { offset, limit } = normalizePagination(input.offset, input.limit, { defaultLimit: 30, maxLimit: 200 });
  return cacheCloudPublicMetadata(["search", keyword, offset, limit], async () => {
    const result = await searchVisibleCloudMusic({ keyword, offset, limit });
    const list = (await Promise.all(result.list.map(toCloudMusicTrackDto))).map(toCloudMusicPublicTrack);
    return buildPaginatedList(list, result.total, result.offset, result.limit);
  });
}

export async function getPublicSummary(userId?: string): Promise<CloudMusicPublicSummary> {
  if (userId) return readVisibleCloudMusicSummary(userId);
  return cacheCloudPublicMetadata(["summary"], () => readVisibleCloudMusicSummary());
}

export async function getPublicTrackDetail(uuid: string): Promise<CloudMusicPublicTrack | null> {
  return cacheCloudPublicMetadata(["detail", uuid], async () => {
    const track = await readCloudMusicTrack(uuid);
    if (!track || track.deletedAt !== null) return null;
    if (track.status !== "active" && track.status !== "disabled") return null;
    return toCloudMusicPublicTrack(await toCloudMusicTrackDto(track));
  });
}

export async function getPublicAudioFile(uuid: string, tx?: DbTransaction) {
  const track = await readCloudMusicTrack(uuid, false, tx);
  if (!track || track.deletedAt !== null) {
    const err = new Error("曲目不存在");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }
  if (track.status === "disabled") {
    const err = new Error("曲目已禁用");
    (err as unknown as { statusCode: number; code: string }).statusCode = 403;
    (err as unknown as { code: string }).code = "CLOUD_MUSIC_DISABLED";
    throw err;
  }
  if (track.status !== "active") {
    const err = new Error("曲目不可播放");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  const audioAsset = track.assets.find((item) => item.kind === "audio" && item.state === "uploaded" && item.isCurrent && item.deletedAt === null);
  if (!audioAsset) {
    const err = new Error("音频文件未就绪");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  const audioFile = tx ? await readFileRecordByIdWithDb(tx, audioAsset.fileRecordId) : await readFileRecordById(audioAsset.fileRecordId);
  if (!audioFile || audioFile.status !== "uploaded") {
    const err = new Error("音频文件不存在");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  assertPrivateCloudAudio(audioFile);
  return audioFile;
}

export async function createPublicPlayUrl(uuid: string, audioFile: Awaited<ReturnType<typeof getPublicAudioFile>>): Promise<CloudMusicPlayUrlResponse> {
  const ttlSeconds = getCloudMusicAssetUrlTtlSeconds();
  const url = await createCloudMusicAssetUrl(audioFile, ttlSeconds);
  return {
    uuid,
    source: "cloud",
    url,
    expiresAt: Date.now() + ttlSeconds * 1000,
  };
}

export async function getPublicCoverRedirect(uuid: string): Promise<string> {
  const track = await readCloudMusicTrack(uuid);
  if (!track || track.deletedAt !== null || (track.status !== "active" && track.status !== "disabled")) {
    const err = new Error("曲目不存在");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  const coverAsset = findCurrentAsset(track.assets, "cover-uploaded")
    ?? findCurrentAsset(track.assets, "cover-extracted");
  if (!coverAsset) return CLOUD_MUSIC_DEFAULT_COVER_PATH;

  const coverFile = await readFileRecordById(coverAsset.fileRecordId);
  return coverFile && coverFile.status === "uploaded"
    ? await createCloudMusicAssetUrl(coverFile)
    : CLOUD_MUSIC_DEFAULT_COVER_PATH;
}

export async function getPublicLyricsUrl(uuid: string, includeText = false): Promise<CloudMusicLyricsUrlResponse> {
  const track = await readCloudMusicTrack(uuid);
  if (!track || track.deletedAt !== null) {
    const err = new Error("曲目不存在");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }
  if (track.status === "disabled") {
    const err = new Error("曲目已禁用");
    (err as unknown as { statusCode: number; code: string }).statusCode = 403;
    (err as unknown as { code: string }).code = "CLOUD_MUSIC_DISABLED";
    throw err;
  }
  if (track.status !== "active") {
    const err = new Error("曲目当前不可用");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  const lyricsAsset = track.assets.find((item) => item.kind === "lyrics" && item.state === "uploaded" && item.isCurrent && item.deletedAt === null);
  if (!lyricsAsset) {
    const err = new Error("该曲目暂无歌词");
    (err as unknown as { statusCode: number; code: string }).statusCode = 404;
    (err as unknown as { code: string }).code = "CLOUD_MUSIC_NO_LYRICS";
    throw err;
  }

  const lyricsFile = await readFileRecordById(lyricsAsset.fileRecordId);
  if (!lyricsFile || lyricsFile.status !== "uploaded" || lyricsFile.deletedAt !== null) {
    const err = new Error("歌词文件不存在");
    (err as unknown as { statusCode: number }).statusCode = 404;
    throw err;
  }

  const ttlSeconds = getCloudMusicAssetUrlTtlSeconds();
  const url = await createCloudMusicAssetUrl(lyricsFile, ttlSeconds);
  const format = getCloudMusicLyricsFormat(lyricsFile.fileName, track.lyricsFormat);
  return {
    uuid,
    source: "cloud",
    url,
    expiresAt: Date.now() + ttlSeconds * 1000,
    format,
    ...(includeText && format === "krc" ? {
      text: await cacheCloudPublicKrc(
        [lyricsAsset.id, lyricsAsset.updatedAt, lyricsFile.id, lyricsFile.bucket, lyricsFile.objectKey, lyricsFile.hash, lyricsFile.fileSize],
        () => readCloudMusicLyricsText(lyricsFile),
      ),
    } : {}),
  };
}
