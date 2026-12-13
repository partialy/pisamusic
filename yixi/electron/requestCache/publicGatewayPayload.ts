type Source = "kg" | "wy" | "qq" | "kg-lite";
export type PublicGatewayKind = "daily" | "songSearch" | "playlistSearch" | "categories" | "playlistDetail" | "playlistTracks" | "categoryList" | "recommended" | "hotSearch" | "newSongs";

function record(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
function pick(value: unknown, fields: readonly string[]): Record<string, unknown> {
  const row = record(value);
  return Object.fromEntries(fields.filter(field => typeof row[field] === "string" || typeof row[field] === "number" || typeof row[field] === "boolean" || row[field] === null).map(field => [field, row[field]]));
}
function rows(value: unknown, map: (row: unknown) => unknown) {
  return Array.isArray(value) ? value.map(map) : undefined;
}
const covers = ["sizable_cover", "flexible_cover", "Image", "img", "cover_url", "cover", "cd_url", "album_sizable_cover", "pic", "coverImgUrl", "picUrl", "coverUrl", "imgurl", "img1v1Url"];
function artist(value: unknown) { return pick(value, ["id", "name", "Name", "AuthorId"]); }
function album(value: unknown) {
  return { ...pick(value, ["id", "name", "picUrl"]), xInfo: pick(record(value).xInfo, ["picUrl"]) };
}
function kgSong(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["FileHash", "MixSongID", "OriSongName", "SongName", "Suffix", "SingerName", "AlbumName", "Duration", "PayType", ...covers]),
    SQ: pick(row.SQ, ["Hash"]), HQ: pick(row.HQ, ["Hash"]), Singers: rows(row.Singers, artist) };
}
function wySong(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["id", "name", "dt", "duration", "fee", ...covers]),
    ar: rows(row.ar, artist) ?? rows(row.artists, artist) ?? [],
    al: album(row.al ?? row.album) };
}
function kgDailySong(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["hash", "hash_flac", "hash_ape", "hash_320", "hash_128", "songname", "author_name", "album_name", "time_length",
    "file_size", "filesize_128", "filesize_320", "filesize_flac", "filesize_ape", "filesize_other", "filesize_192", "pay_type", ...covers]),
    singerinfo: rows(row.singerinfo, artist) ?? [] };
}
function kgPlaylist(value: unknown) {
  return { ...pick(value, ["gid", "specialname", "intro", "song_count", "play_count", "collect_count", ...covers]),
    abtags: rows(record(value).abtags, tag => pick(tag, ["tag_name", "tag_id"])) ?? [] };
}
function wyPlaylist(value: unknown) {
  return pick(value, ["id", "name", "description", "playCount", "trackCount", ...covers]);
}
function kgDetail(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["global_collection_id", "name", "intro", "count", "collect_total", "is_pri", "is_publish", "is_drop", "status", ...covers]),
    musiclib_tags: rows(row.musiclib_tags, tag => pick(tag, ["tag_name", "tag_id"])) ?? [] };
}
function kgTrack(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["hash", "fileid", "mixsongid", "name", "timelen", "size", "feetype", ...covers]),
    singerinfo: rows(row.singerinfo, artist) ?? [], albuminfo: album(row.albuminfo) };
}
function kgTopPlaylist(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["global_collection_id", "specialname", "intro", "play_count", "collectcount", "song_count", ...covers]),
    tags: rows(row.tags, tag => pick(tag, ["tag_name", "tag_id"])) ?? rows(row.abtags, tag => pick(tag, ["name", "tag_id"])) ?? [] };
}
function wyTopPlaylist(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["id", "name", "description", "copywriter", "playCount", "subscribedCount", "trackCount", ...covers]),
    tags: Array.isArray(row.tags) ? row.tags.filter(tag => typeof tag === "string") : [] };
}
function hotGroup(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["name", "keyword", "reason"]), keywords: rows(row.keywords, item => pick(item, ["keyword", "name", "reason"])) };
}
export function isPublicKgPlaylist(value: unknown, id: string) {
  const row = record(value);
  return row.is_pri === 0 && row.is_publish === 1 && row.is_drop === 0 && String(row.global_collection_id ?? "") === id;
}
export function isPublicWyPlaylist(value: unknown, id: string) {
  const row = record(value);
  return row.privacy === 0 && row.cloudTrackCount === 0 && String(row.id ?? "") === id;
}
export function verifiesWyPublicPage(detail: unknown, response: unknown, id: string, offset: number, limit: number): boolean {
  const authority = record(detail), page = record(response), playlist = record(authority.playlist);
  if (authority.code !== 200 || page.code !== 200 || !isPublicWyPlaylist(playlist, id) ||
      !Number.isSafeInteger(offset) || offset < 0 || !Number.isSafeInteger(limit) || limit <= 0) return false;
  if (!Array.isArray(playlist.trackIds) || playlist.trackCount !== playlist.trackIds.length || !Array.isArray(page.songs) || !page.songs.length) return false;
  const ids = playlist.trackIds.map(track => record(track).id);
  const actual = page.songs.map(track => record(track).id);
  if (ids.some(id => typeof id !== "number" || !Number.isSafeInteger(id) || id <= 0)) return false;
  const expected = ids.slice(offset, offset + limit);
  return actual.length === expected.length && actual.every((id, index) => id === expected[index]);
}
function wyDetail(value: unknown) {
  const row = record(value);
  return { ...pick(row, ["id", "name", "description", "playCount", "subscribedCount", "trackCount", "privacy", "cloudTrackCount", ...covers]),
    tags: Array.isArray(row.tags) ? row.tags.filter(tag => typeof tag === "string") : [] };
}
export function projectWyTrackPage(value: unknown) {
  const page = record(value);
  return { code: page.code, songs: rows(page.songs, wySong) };
}
function kgTag(value: unknown) {
  return { ...pick(value, ["parent_id", "sort", "tag_id", "tag_name", "resourceCount"]),
    son: rows(record(value).son, tag => pick(tag, ["parent_id", "sort", "tag_id", "tag_name", "resourceCount"])) ?? [] };
}
function wyTag(value: unknown) { return pick(value, ["name", "resourceCount", "category", "type", "hot"]); }

/** Preserve the UI's public DTO shape without storing per-account state, headers or opaque upstream fields. */
export function projectPublicGatewayPayload(value: unknown, source: Source, kind: PublicGatewayKind): unknown {
  const root = record(value);
  if (source === "kg") {
    const header = pick(root, ["status", "error_code", "errcode"]);
    const data = record(root.data);
    if (kind === "playlistDetail") return { ...header, data: rows(root.data, kgDetail) };
    if (kind === "playlistTracks") return { ...header, data: { ...pick(data, ["begin_idx", "pagesize", "page", "count"]),
      list_info: kgDetail(data.list_info), songs: rows(data.songs ?? data.info, kgTrack) } };
    if (kind === "categoryList" || kind === "recommended") return { ...header, data: { ...pick(data, ["has_next", "total", "page", "pagesize"]), special_list: rows(data.special_list, kgTopPlaylist) } };
    if (kind === "newSongs") return { ...header, data: rows(root.data, row => pick(row, ["hash","hash_super","hash_flac","hash_320","hash_128","songname","author_name","album_name","timelength","filesize","filesize_128","filesize_320","filesize_flac","filesize_high","filesize_super","pay_type", ...covers])) };
    if (kind === "hotSearch") return { ...header, data: { ...pick(data, ["timestamp"]), list: rows(data.info ?? data.list ?? root.info, hotGroup) } };
    if (kind === "daily") return { ...header, data: { ...pick(data, ["creation_date", "song_list_size", "sub_title", "cover_img_url"]), song_list: rows(data.song_list, kgDailySong) } };
    if (kind === "categories") return { ...header, data: rows(root.data, kgTag) };
    return { ...header, data: { ...pick(data, ["total", "page", "pagesize", "size"]),
      lists: rows(data.lists ?? data.songs, kind === "songSearch" ? kgSong : kgPlaylist) } };
  }
  if (kind === "playlistDetail") return { code: root.code, playlist: wyDetail(root.playlist) };
  if (kind === "categoryList" || kind === "recommended") return { code: root.code, more: root.more, total: root.total, playlists: rows(root.playlists, wyTopPlaylist) };
  if (kind === "categories") return { code: root.code, all: wyTag(root.all), sub: rows(root.sub, wyTag),
    categories: Object.fromEntries(Object.entries(record(root.categories)).filter(([key, value]) => /^\d+$/.test(key) && typeof value === "string")) };
  const result = record(root.result);
  return { code: root.code, result: kind === "songSearch" ?
    { ...pick(result, ["songCount"]), songs: rows(result.songs, wySong) } :
    { ...pick(result, ["playlistCount"]), playlists: rows(result.playlists, wyPlaylist) } };
}
