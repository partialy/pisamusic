import { getAppDb } from "./appDb";
import type { MusicLinkEntry } from "../services/musicLinks/types";

type CacheRow = { cache_key: string; response_json: string; accessed_at: number };
const TOUCH_INTERVAL_MS = 60 * 60_000;

function decode(row: CacheRow): MusicLinkEntry {
  return JSON.parse(row.response_json) as MusicLinkEntry;
}

export async function readPersistentMusicLink(key: string): Promise<MusicLinkEntry | undefined> {
  const db = getAppDb();
  const row = await db.queryOne<CacheRow>(
    "SELECT cache_key,response_json,accessed_at FROM music_link_cache WHERE cache_key=?", [key],
  );
  if (!row) return;
  const now = Date.now();
  if (Number(row.accessed_at) < now - TOUCH_INTERVAL_MS) {
    await db.execute("UPDATE music_link_cache SET accessed_at=? WHERE cache_key=? AND accessed_at<?",
      [now, key, now - TOUCH_INTERVAL_MS]).catch(() => {});
  }
  return decode(row);
}

export async function writePersistentMusicLink(key: string, entry: MusicLinkEntry): Promise<void> {
  const db = getAppDb();
  const values = [key, JSON.stringify(entry), entry.fetchedAt, Date.now()];
  await db.execute(db.dialect === "mysql"
    ? "INSERT INTO music_link_cache (cache_key,response_json,fetched_at,accessed_at) VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE response_json=VALUES(response_json),fetched_at=VALUES(fetched_at),accessed_at=VALUES(accessed_at)"
    : "INSERT INTO music_link_cache (cache_key,response_json,fetched_at,accessed_at) VALUES (?,?,?,?) ON CONFLICT(cache_key) DO UPDATE SET response_json=excluded.response_json,fetched_at=excluded.fetched_at,accessed_at=excluded.accessed_at",
  values);
}

export async function removePersistentMusicLink(key: string, entry: MusicLinkEntry): Promise<void> {
  await getAppDb().execute("DELETE FROM music_link_cache WHERE cache_key=? AND response_json=?",
    [key, JSON.stringify(entry)]);
}

export async function recentPersistentMusicLinks(limit: number) {
  const rows = await getAppDb().query<CacheRow>(
    "SELECT cache_key,response_json,accessed_at FROM music_link_cache ORDER BY accessed_at DESC, cache_key LIMIT ?", [limit],
  );
  return rows.map(row => ({ key: row.cache_key, entry: decode(row) }));
}

export async function cleanPersistentMusicLinks(before: number, limit: number): Promise<void> {
  const db = getAppDb();
  const keys = await db.query<{ cache_key: string }>(
    "SELECT cache_key FROM music_link_cache WHERE accessed_at<? ORDER BY accessed_at,cache_key LIMIT ?", [before, limit],
  );
  if (keys.length === 0) return;
  await db.execute("DELETE FROM music_link_cache WHERE accessed_at<? AND cache_key IN (" + keys.map(() => "?").join(",") + ")",
    [before, ...keys.map(row => row.cache_key)]);
}
