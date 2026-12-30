import type { PaginatedListData } from "../types/response";
import { listRecentBeijingDays } from "../utils/beijingTime";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";
import type { SongDownloadSubjectType } from "./songDownloadStore";

export type DownloadLeaderboardSort = "downloads" | "activeDays" | "batches" | "lastDownloadedAt";

export type DownloadLeaderboardItem = {
  subjectType: SongDownloadSubjectType;
  subjectKey: string;
  userId: string | null;
  username: string | null;
  userEmail: string | null;
  deviceKind: "android" | "desktop" | null;
  deviceId: string | null;
  deviceName: string | null;
  displayName: string;
  secondaryLabel: string;
  downloadCount: number;
  batchCount: number;
  activeDays: number;
  uniqueSongs: number;
  firstDownloadedAt: number;
  lastDownloadedAt: number;
};

export type DownloadLeaderboardQuery = {
  subjectType: SongDownloadSubjectType;
  days: number | "all";
  startDay?: string;
  endDay?: string;
  source?: string;
  platform?: string;
  keyword?: string;
  sort: DownloadLeaderboardSort;
  offset: unknown;
  limit: unknown;
};

const SORT_COLUMNS: Record<DownloadLeaderboardSort, string> = {
  downloads: "download_count",
  activeDays: "active_days",
  batches: "batch_count",
  lastDownloadedAt: "last_downloaded_at",
};

export async function queryDownloadLeaderboard(
  params: DownloadLeaderboardQuery,
): Promise<PaginatedListData<DownloadLeaderboardItem>> {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(params.offset, params.limit);
  const where: string[] = ["r.subject_type = ?"];
  const args: Array<string | number> = [params.subjectType];

  if (params.startDay || params.endDay) {
    if (params.startDay) {
      where.push("r.download_day >= ?");
      args.push(params.startDay);
    }
    if (params.endDay) {
      where.push("r.download_day <= ?");
      args.push(params.endDay);
    }
  } else if (params.days !== "all") {
    where.push("r.download_day >= ?");
    args.push(listRecentBeijingDays(params.days)[0]!);
  }

  if (params.source && params.source !== "all") {
    where.push("r.source = ?");
    args.push(params.source);
  }
  if (params.platform && params.platform !== "all") {
    where.push("r.platform = ?");
    args.push(params.platform);
  }
  if (params.keyword) {
    const term = `%${params.keyword}%`;
    if (params.subjectType === "user") {
      where.push("(r.user_id LIKE ? OR u.username LIKE ? OR COALESCE(u.display_name, '') LIKE ? OR u.email LIKE ?)");
      args.push(term, term, term, term);
    } else {
      where.push("(r.device_id LIKE ? OR r.subject_key LIKE ? OR COALESCE(ad.device_name, '') LIKE ? OR COALESCE(dd.device_name, '') LIKE ?)");
      args.push(term, term, term, term);
    }
  }
  const whereSql = `WHERE ${where.join(" AND ")}`;

  const joins = `FROM song_download_records r
    LEFT JOIN users u ON u.id = r.user_id
    LEFT JOIN device_info ad ON r.device_kind = 'android' AND ad.id = r.device_id
    LEFT JOIN desktop_device_info dd ON r.device_kind = 'desktop' AND dd.id = r.device_id`;

  const totalRow = (await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM (SELECT 1 ${joins} ${whereSql} GROUP BY r.subject_key) t`,
    args,
  )) ?? { total: 0 };

  const uniqueSongsExpr = db.dialect === "mysql"
    ? "COUNT(DISTINCT CONCAT(r.source, ':', r.song_id))"
    : "COUNT(DISTINCT (r.source || ':' || r.song_id))";
  const sortColumn = SORT_COLUMNS[params.sort];

  const rows = await db.query<{
    subject_key: string;
    user_id: string | null;
    username: string | null;
    display_name: string | null;
    email: string | null;
    device_kind: "android" | "desktop";
    device_id: string;
    android_device_name: string | null;
    desktop_device_name: string | null;
    download_count: number;
    batch_count: number;
    active_days: number;
    unique_songs: number;
    first_downloaded_at: number;
    last_downloaded_at: number;
  }>(
    `SELECT r.subject_key,
      MAX(r.user_id) AS user_id,
      MAX(u.username) AS username,
      MAX(u.display_name) AS display_name,
      MAX(u.email) AS email,
      MAX(r.device_kind) AS device_kind,
      MAX(r.device_id) AS device_id,
      MAX(ad.device_name) AS android_device_name,
      MAX(dd.device_name) AS desktop_device_name,
      COUNT(*) AS download_count,
      COUNT(DISTINCT r.batch_id) AS batch_count,
      COUNT(DISTINCT r.download_day) AS active_days,
      ${uniqueSongsExpr} AS unique_songs,
      MIN(r.created_at) AS first_downloaded_at,
      MAX(r.created_at) AS last_downloaded_at
    ${joins}
    ${whereSql}
    GROUP BY r.subject_key
    ORDER BY ${sortColumn} DESC, download_count DESC, last_downloaded_at DESC, r.subject_key ASC
    LIMIT ? OFFSET ?`,
    [...args, limit, offset],
  );

  return buildPaginatedList(
    rows.map((r) => {
      const deviceName = r.device_kind === "android" ? r.android_device_name : r.desktop_device_name;
      const displayName = params.subjectType === "user"
        ? r.display_name?.trim() || r.username || r.user_id || r.subject_key
        : deviceName?.trim() || r.device_id || r.subject_key;
      const secondaryLabel = params.subjectType === "user"
        ? r.email || r.username || r.subject_key
        : r.subject_key;
      return {
        subjectType: params.subjectType,
        subjectKey: r.subject_key,
        userId: r.user_id,
        username: r.username,
        userEmail: r.email,
        deviceKind: r.device_kind,
        deviceId: r.device_id,
        deviceName,
        displayName,
        secondaryLabel,
        downloadCount: Number(r.download_count) || 0,
        batchCount: Number(r.batch_count) || 0,
        activeDays: Number(r.active_days) || 0,
        uniqueSongs: Number(r.unique_songs) || 0,
        firstDownloadedAt: Number(r.first_downloaded_at) || 0,
        lastDownloadedAt: Number(r.last_downloaded_at) || 0,
      };
    }),
    totalRow.total,
    offset,
    limit,
  );
}
