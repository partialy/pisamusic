export const librarySortLabels = {
  default: "默认排序",
  manual: "手动排序",
  title_asc: "歌名 A → Z",
  title_desc: "歌名 Z → A",
  artist_asc: "歌手 A → Z",
  artist_desc: "歌手 Z → A",
} as const;
export type LibrarySortMode = keyof typeof librarySortLabels;
export type LibrarySortState = { mode: LibrarySortMode; orderedKeys: string[]; revision: string };
export type LibrarySortWrite = {
  scope: string;
  identityRevision: number;
  revision: string;
  mode: LibrarySortMode;
  orderedKeys?: string[];
};
export function emptyLibrarySort(): LibrarySortState {
  return { mode: "default", orderedKeys: [], revision: "" };
}
export function isLibrarySortMode(mode: unknown): mode is LibrarySortMode {
  return typeof mode === "string" && Object.prototype.hasOwnProperty.call(librarySortLabels, mode);
}

type Track = { source: string; id: string; name?: string; singer?: string };
export function libraryTrackKey(track: Track) {
  return track.source + ":" + track.id;
}

const pinyin = new Intl.Collator("zh-CN-u-co-pinyin", { sensitivity: "base" });
/** 只排副本。未参与过手动排列的歌曲按原列表相对顺序追加。 */
export function sortLibraryTracks<T>(items: T[], state: LibrarySortState, track: (item: T) => Track): T[] {
  if (state.mode === "default") return items;
  if (state.mode === "manual") {
    const positions = new Map(state.orderedKeys.map((key, index) => [key, index]));
    const index = (item: T) => positions.get(libraryTrackKey(track(item))) ?? positions.size;
    return items.slice().sort((a, b) => index(a) - index(b));
  }
  const artist = state.mode.startsWith("artist");
  const primary = artist ? "singer" : "name";
  const secondary = artist ? "name" : "singer";
  const direction = state.mode.endsWith("_desc") ? -1 : 1;
  return items.slice().sort((left, right) => {
    const a = track(left), b = track(right);
    const byName = direction * pinyin.compare(a[primary]?.trim() ?? "", b[primary]?.trim() ?? "")
      || pinyin.compare(a[secondary]?.trim() ?? "", b[secondary]?.trim() ?? "");
    if (byName) return byName;
    const x = libraryTrackKey(a), y = libraryTrackKey(b);
    return x < y ? -1 : x === y ? 0 : 1;
  });
}
