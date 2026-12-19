import type { CommonPlaylist, Song } from "../types/song";
import { onLibraryIdentityChanged } from "../utils/libraryIdentity";
const snapshots = new Map<string, { playlist: CommonPlaylist; songs: Song[]; expires: number; sessionKey?: string | null }>();
onLibraryIdentityChanged(() => snapshots.clear());
export function cacheParsedPlaylist(playlist: CommonPlaylist, songs: Song[], sessionKey?: string | null) {
  while (snapshots.size >= 4) snapshots.delete(snapshots.keys().next().value!);
  snapshots.set(playlist.source + ":" + playlist.id, { playlist, songs, expires: Date.now() + 600000, sessionKey });
}
export function getParsedPlaylist(source: string, id: string, sessionKey?: string | null) {
  const key = source + ":" + id, value = snapshots.get(key);
  if (!value || value.sessionKey !== sessionKey || value.expires <= Date.now()) { snapshots.delete(key); return undefined; }
  return value;
}
