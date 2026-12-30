import { pathToFileURL } from "node:url";
import { getAppDatabase } from "../database";
import type { DownloadSongOrigin } from "../database/downloadRepository";
import { reserveLocalPlayback } from "../download/localPlaybackReservation";
import { localFileKey, readPlaybackFile, readPlaybackFileVersion, type PlaybackFileExpectation } from "./localPlaybackFile";
import { onlineSongKey } from "./localSourceTag";

type IndexedPlaybackFile = { key: string; path: string; expected: PlaybackFileExpectation };
const failedVersions = new Map<string, string>();

function rememberFailedVersion(fileKey: string, version: string) {
  failedVersions.set(fileKey, version);
  if (failedVersions.size > 128) failedVersions.delete(failedVersions.keys().next().value!);
}

function downloadedFiles(origin?: DownloadSongOrigin) {
  return getAppDatabase().listCompletedDownloadTracks(origin).map(record => ({
    track: record.track,
    key: onlineSongKey(record.source, record.songId),
    path: record.track.filePath,
    expected: { identity: record.identity, size: record.size, downloaded: true },
  }));
}

function indexedPlaybackFiles(key?: string) {
  const db = getAppDatabase();
  const separator = key?.indexOf(":") ?? -1;
  const origin = key ? { source: key.slice(0, separator), songId: key.slice(separator + 1) } : undefined;
  const files: IndexedPlaybackFile[] = [];
  for (const file of downloadedFiles(origin)) {
    if (file.key) files.push({ path: file.path, key: file.key, expected: file.expected });
  }
  for (const track of db.listTaggedLocalFiles(key)) {
    files.push({
      key: track.key,
      path: track.path,
      expected: { signature: track.signature },
    });
  }
  return files;
}

export async function listLocalPlaybackKeys() {
  const files = indexedPlaybackFiles();
  const available = new Set<string>();
  for (let offset = 0; offset < files.length; offset += 12) {
    await Promise.all(files.slice(offset, offset + 12).map(async file => {
      if (available.has(file.key)) return;
      const readable = await readPlaybackFile(file.path, file.expected);
      if (readable && failedVersions.get(localFileKey(readable)) !== readable.version) available.add(file.key);
    }));
  }
  return [...available].sort();
}

export async function listReadableDownloadedSongs() {
  const files = downloadedFiles();
  const songs: (typeof files[number]["track"] & { localFileKey: string })[] = [];
  for (let offset = 0; offset < files.length; offset += 12) {
    const results = await Promise.all(files.slice(offset, offset + 12).map(async file => {
      const readable = await readPlaybackFile(file.path, file.expected);
      return readable ? { ...file.track, localFileKey: localFileKey(readable) } : undefined;
    }));
    for (const song of results) if (song) songs.push(song);
  }
  return songs;
}

export async function reserveIndexedPlaybackUrl(song: { id: string; source: string }) {
  const key = onlineSongKey(song.source, song.id);
  if (!key) return undefined;
  for (const file of indexedPlaybackFiles(key)) {
    const url = pathToFileURL(file.path);
    try {
      const token = await reserveLocalPlayback(song, file.path, async identity => {
        const version = await readPlaybackFileVersion(identity, file.expected);
        const fileKey = localFileKey(identity);
        if (!version || failedVersions.get(fileKey) === version) return false;
        return { onFailure: () => rememberFailedVersion(fileKey, version) };
      });
      url.searchParams.set("pisaPlayback", token);
      return url.toString();
    } catch {
      // A stale record must not block an alternate copy or the regular playback path.
    }
  }
  return undefined;
}
