import { parseFile } from "music-metadata";
import { captureAccountLibrary, isCurrentLibrary } from "../account/accountLibraryContext";
import { getAppDatabase } from "../database";
import type { TrackSnapshot } from "../database/types";
import { sniffAudioFile } from "../download/audioContainerSniffer";
import { getStartupServiceState } from "../system/systemClient";
import { sanitizeMusicServiceExtra, type OnlineMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import type { LocalSongOrigin } from "../../src/types/localSongOrigin";
import { localFileKey, readPlaybackFile, readPlaybackFileVersion } from "./localPlaybackFile";
import { onlineSongKey, readLocalSourceTag } from "./localSourceTag";
import { resolveLocalTrack } from "./localTrackAccess";

function parseOriginKey(key: string | undefined): { source: OnlineMusicSource; id: string } | undefined {
  if (!key) return undefined;
  const separator = key.indexOf(":");
  if (separator < 0) return undefined;
  const source = key.slice(0, separator);
  const id = key.slice(separator + 1);
  const normalized = onlineSongKey(source, id);
  if (!normalized) return undefined;
  const normSep = normalized.indexOf(":");
  return {
    source: normalized.slice(0, normSep) as OnlineMusicSource,
    id: normalized.slice(normSep + 1),
  };
}

export async function resolveLocalSongOrigin(localId: unknown): Promise<LocalSongOrigin | null> {
  if (typeof localId !== "string" || !localId || getStartupServiceState().localMode) return null;
  const account = captureAccountLibrary();
  const db = getAppDatabase();
  const local = resolveLocalTrack({ source: "local", id: localId } as TrackSnapshot, account.repo);
  if (!local.filePath || local.playable === false) return null;
  const file = await readPlaybackFile(local.filePath);
  if (!file) return null;
  const metadata = await parseFile(file.canonicalPath, { skipCovers: true }).catch(() => undefined);
  const format = await sniffAudioFile(file.canonicalPath).catch(() => null);
  if ((!metadata?.format.codec && !format) || await readPlaybackFileVersion(file) !== file.version) return null;
  const tag = metadata ? readLocalSourceTag(metadata.native) : { state: "absent" as const };
  if (tag.state === "invalid") return null;
  let origin: { source: OnlineMusicSource; id: string } | undefined =
    tag.state === "present" ? { source: tag.source, id: tag.id } : undefined;

  if (!origin) {
    const matches = new Set<string>();
    for (const record of db.listCompletedDownloadTracks()) {
      if (record.track.filePath !== local.filePath && record.track.filePath !== file.canonicalPath &&
          (!record.identity || record.identity !== file.identity)) continue;
      const copy = await readPlaybackFile(record.track.filePath, { identity: record.identity, size: record.size });
      const key = onlineSongKey(record.source, record.songId);
      if (copy && localFileKey(copy) === localFileKey(file) && copy.version === file.version && key) matches.add(key);
    }
    if (matches.size === 1) origin = parseOriginKey(matches.values().next().value);
  }
  if (!origin) return null;

  const { source, id } = origin;
  const downloadedQualityKeys = new Set<string>();
  const completedRequestKeys = new Set<string>();
  let original: TrackSnapshot | undefined;
  let originalId: string | undefined;
  for (const record of db.listCompletedDownloadTracks({ source, songId: id })) {
    const copy = await readPlaybackFile(record.track.filePath, { identity: record.identity, size: record.size, downloaded: true });
    if (!copy) continue;
    if (!original) {
      original = record.track;
      originalId = record.songId;
    }
    completedRequestKeys.add(record.qualityKey);
    if (!record.actualSource || record.actualSource === source ||
        (source === "kg-lite" && record.actualSource === "kgl")) {
      downloadedQualityKeys.add(record.actualQualityKey || record.qualityKey);
    }
  }
  if (await readPlaybackFileVersion(file) !== file.version ||
      !isCurrentLibrary(account) || getStartupServiceState().localMode) return null;

  const durationMs = local.durationMs ?? 0;
  const cover = original?.cover ?? "";
  const resolvedId = originalId || id;
  return {
    song: {
      id: resolvedId, source, urlParam: resolvedId,
      name: original?.name || local.name || "未知歌曲",
      singer: original?.singer || local.singer || "",
      album: original?.album || local.album || "",
      cover: /^https?:\/\//i.test(cover) ? cover : "",
      duration: durationMs,
      durationMs,
      musicServiceExtra: sanitizeMusicServiceExtra(source, original?.musicServiceExtra),
      kgMixSongId: original?.kgMixSongId,
    },
    localFormat: format?.toUpperCase(),
    downloadedQualityKeys: [...downloadedQualityKeys],
    completedRequestKeys: [...completedRequestKeys],
  };
}
