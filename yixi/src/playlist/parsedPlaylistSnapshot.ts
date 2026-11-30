import type { CommonPlaylist, Song } from "../types/song";
import { onLibraryIdentityChanged } from "../utils/libraryIdentity";
const snapshots = new Map<string, { playlist: CommonPlaylist; songs: Song[]; expires: number }>();
onLibraryIdentityChanged(() => snapshots.clear());
export function cacheParsedPlaylist(playlist: CommonPlaylist, songs: Song[]) {
  while (snapshots.size >= 4) snapshots.delete(snapshots.keys().next().value!);
  snapshots.set(playlist.source + ":" + playlist.id, { playlist, songs, expires: Date.now() + 600000 });
}
export function getParsedPlaylist(source: string, id: string) {
  const key = source + ":" + id, value = snapshots.get(key);
  if (!value || value.expires <= Date.now()) { snapshots.delete(key); return undefined; }
  return value;
}
