import { getAppDb } from "./appDb";
import { listRooms } from "./listenTogetherStore";
import { flushMusicLinkStats } from "../services/musicLinks/stats";
import {
  buildShanghaiDayRange,
  shanghaiDayStart,
  toShanghaiDay,
} from "../utils/analyticsDate";
import type {
  AdminDashboardData,
  DashboardCredentialPoolItem,
  DashboardDailyPoint,
  DashboardMusicLinkSourceItem,
  DashboardNamedValue,
  DashboardRangeDays,
} from "../types/dashboard";

const ONE_DAY_MS = 24 * 60 * 60 * 1000;

function aggregateTopVersions(rows: { name: string; count: number }[]): DashboardNamedValue[] {
  if (rows.length <= 6) {
    return rows.map((r) => ({ name: r.name, value: Number(r.count) }));
  }
  const top6 = rows.slice(0, 6).map((r) => ({ name: r.name, value: Number(r.count) }));
  const otherSum = rows.slice(6).reduce((acc, r) => acc + Number(r.count), 0);
  if (otherSum > 0) {
    top6.push({ name: "其他", value: otherSum });
  }
  return top6;
}

function shanghaiDayExpr(dialect: "sqlite" | "mysql", column: string): string {
  return dialect === "mysql"
    ? `DATE_FORMAT(TIMESTAMPADD(SECOND, FLOOR(${column} / 1000) + 28800, '1970-01-01'), '%Y-%m-%d')`
    : `strftime('%Y-%m-%d', ${column} / 1000, 'unixepoch', '+8 hours')`;
}

function roundPercent(numerator: number, denominator: number): number {
  return denominator > 0 ? Math.round((numerator / denominator) * 1000) / 10 : 0;
}

export async function readAdminDashboard(
  days: DashboardRangeDays = 30,
  now = Date.now(),
): Promise<AdminDashboardData> {
  await flushMusicLinkStats().catch(() => undefined);

  const db = getAppDb();
  const { startAt, dates } = buildShanghaiDayRange(days, now);
  const startDateStr = dates[0] ?? toShanghaiDay(now);

  const { startAt: sevenDaysStartAt, dates: sevenDaysDates } = buildShanghaiDayRange(7, now);
  const sevenDaysStartStr = sevenDaysDates[0] ?? startDateStr;

  const today = toShanghaiDay(now);
  const todayStartAt = shanghaiDayStart(today);
  const yesterday = dates[dates.length - 2] ?? toShanghaiDay(todayStartAt - ONE_DAY_MS);
  const last24hStartAt = now - ONE_DAY_MS;

  const dailyMap = new Map<string, DashboardDailyPoint>();
  for (const date of dates) {
    dailyMap.set(date, {
      date,
      newUsers: 0,
      totalUsers: 0,
      newAndroidDevices: 0,
      newDesktopDevices: 0,
      totalDevices: 0,
      activeAndroidDevices: 0,
      activeDesktopDevices: 0,
      activeUsers: 0,
      siteVisits: 0,
      sitePageViews: 0,
      androidDownloads: 0,
      desktopDownloads: 0,
      songDownloads: 0,
    });
  }

  type DayCountRow = { day: string; cnt: number };
  type DownloadDayRow = { day: string; platform: string; cnt: number };
  type CountRow = { total: number };
  type VersionGroupRow = { name: string; count: number };
  type CredentialPoolRow = {
    source: string;
    total: number;
    enabled_cnt: number;
    healthy_cnt: number;
    invalid_cnt: number;
  };
  type LinkSourceRow = { source: string; requests: number; hits: number };
  type TaskSummaryRow = { total: number; failed: number | null };

  const distinctDeviceExpr =
    db.dialect === "mysql"
      ? "COUNT(DISTINCT CONCAT(device_type, ':', device_id))"
      : "COUNT(DISTINCT device_type || ':' || device_id)";

  const [
    userRows,
    baselineUserRow,
    androidDevRows,
    desktopDevRows,
    baselineAndroidRow,
    baselineDesktopRow,
    activeAndroidRows,
    activeDesktopRows,
    activeUserRows,
    siteVisitRows,
    sitePvRows,
    downloadRows,
    songDownloadRows,
  ] = await Promise.all([
    db.query<DayCountRow>(
      `SELECT ${shanghaiDayExpr(db.dialect, "created_at")} AS day, COUNT(*) AS cnt
       FROM users
       WHERE created_at >= ?
       GROUP BY day`,
      [startAt],
    ),
    db.queryOne<{ cnt: number }>(`SELECT COUNT(*) AS cnt FROM users WHERE created_at < ?`, [startAt]),
    db.query<DayCountRow>(
      `SELECT ${shanghaiDayExpr(db.dialect, "first_seen_at")} AS day, COUNT(*) AS cnt
       FROM device_info
       WHERE first_seen_at >= ?
       GROUP BY day`,
      [startAt],
    ),
    db.query<DayCountRow>(
      `SELECT ${shanghaiDayExpr(db.dialect, "first_seen_at")} AS day, COUNT(*) AS cnt
       FROM desktop_device_info
       WHERE first_seen_at >= ?
       GROUP BY day`,
      [startAt],
    ),
    db.queryOne<{ cnt: number }>(`SELECT COUNT(*) AS cnt FROM device_info WHERE first_seen_at < ?`, [startAt]),
    db.queryOne<{ cnt: number }>(`SELECT COUNT(*) AS cnt FROM desktop_device_info WHERE first_seen_at < ?`, [startAt]),
    db.query<DayCountRow>(
      `SELECT activity_day AS day, COUNT(DISTINCT device_id) AS cnt
       FROM device_daily_activity
       WHERE device_type = 'android' AND activity_day >= ?
       GROUP BY activity_day`,
      [startDateStr],
    ),
    db.query<DayCountRow>(
      `SELECT activity_day AS day, COUNT(DISTINCT device_id) AS cnt
       FROM device_daily_activity
       WHERE device_type = 'desktop' AND activity_day >= ?
       GROUP BY activity_day`,
      [startDateStr],
    ),
    db.query<DayCountRow>(
      `SELECT activity_day AS day, COUNT(DISTINCT user_id) AS cnt
       FROM user_daily_activity
       WHERE activity_day >= ?
       GROUP BY activity_day`,
      [startDateStr],
    ),
    db.query<DayCountRow>(
      `SELECT visit_day AS day, COUNT(*) AS cnt
       FROM site_visit_records
       WHERE visit_day >= ?
       GROUP BY visit_day`,
      [startDateStr],
    ),
    db.query<DayCountRow>(
      `SELECT visit_day AS day, COUNT(*) AS cnt
       FROM site_page_view_records
       WHERE visit_day >= ?
       GROUP BY visit_day`,
      [startDateStr],
    ),
    db.query<DownloadDayRow>(
      `SELECT download_day AS day, platform, COUNT(*) AS cnt
       FROM download_records
       WHERE download_day >= ?
       GROUP BY download_day, platform`,
      [startDateStr],
    ),
    db.query<DayCountRow>(
      `SELECT download_day AS day, COUNT(*) AS cnt
       FROM song_download_records
       WHERE download_day >= ?
       GROUP BY download_day`,
      [startDateStr],
    ),
  ]);

  for (const row of userRows) {
    const point = dailyMap.get(row.day);
    if (point) point.newUsers = Number(row.cnt);
  }
  for (const row of androidDevRows) {
    const point = dailyMap.get(row.day);
    if (point) point.newAndroidDevices = Number(row.cnt);
  }
  for (const row of desktopDevRows) {
    const point = dailyMap.get(row.day);
    if (point) point.newDesktopDevices = Number(row.cnt);
  }
  for (const row of activeAndroidRows) {
    const point = dailyMap.get(row.day);
    if (point) point.activeAndroidDevices = Number(row.cnt);
  }
  for (const row of activeDesktopRows) {
    const point = dailyMap.get(row.day);
    if (point) point.activeDesktopDevices = Number(row.cnt);
  }
  for (const row of activeUserRows) {
    const point = dailyMap.get(row.day);
    if (point) point.activeUsers = Number(row.cnt);
  }
  for (const row of siteVisitRows) {
    const point = dailyMap.get(row.day);
    if (point) point.siteVisits = Number(row.cnt);
  }
  for (const row of sitePvRows) {
    const point = dailyMap.get(row.day);
    if (point) point.sitePageViews = Number(row.cnt);
  }
  const downloadsByDay = new Map<string, number>();
  const downloadsByPlatform = new Map<string, number>();
  for (const row of downloadRows) {
    const point = dailyMap.get(row.day);
    if (!point) continue;
    const count = Number(row.cnt);
    downloadsByDay.set(row.day, (downloadsByDay.get(row.day) ?? 0) + count);
    downloadsByPlatform.set(row.platform, (downloadsByPlatform.get(row.platform) ?? 0) + count);
    if (row.platform === "android") point.androidDownloads = count;
    else if (row.platform === "desktop") point.desktopDownloads = count;
  }
  for (const row of songDownloadRows) {
    const point = dailyMap.get(row.day);
    if (point) point.songDownloads = Number(row.cnt);
  }

  let runningUsers = Number(baselineUserRow?.cnt ?? 0);
  let runningDevices = Number(baselineAndroidRow?.cnt ?? 0) + Number(baselineDesktopRow?.cnt ?? 0);
  let siteVisitsRange = 0;
  let sitePageViewsRange = 0;
  let songDownloadsRange = 0;

  const daily: DashboardDailyPoint[] = [];
  for (const date of dates) {
    const point = dailyMap.get(date)!;
    runningUsers += point.newUsers;
    runningDevices += point.newAndroidDevices + point.newDesktopDevices;
    point.totalUsers = runningUsers;
    point.totalDevices = runningDevices;
    siteVisitsRange += point.siteVisits;
    sitePageViewsRange += point.sitePageViews;
    songDownloadsRange += point.songDownloads;
    daily.push(point);
  }

  const todayPoint = dailyMap.get(today)!;
  const yesterdayPoint = dailyMap.get(yesterday) ?? todayPoint;
  const downloadsRange = [...downloadsByDay.values()].reduce((total, count) => total + count, 0);

  const [
    totalUsersRow,
    newUsers7dRow,
    loggedInUsers7dRow,
    androidDevicesRow,
    desktopDevicesRow,
    activeDevices7dRow,
    activeDevicesRangeRow,
    activeUsersRangeRow,
    siteVisits7dRow,
    downloads7dRow,
    pendingFeedbackRow,
    pendingFaultReportsRow,
    pendingCloudMusicRow,
    pendingQaQuestionsRow,
    pendingCredentialSubmissionsRow,
    crashes24hRow,
    scheduledTasksRow,
    todayCheckinsRow,
    activeVipUsersRow,
    contributorCountRow,
    validSharesRow,
    shareAccessesRow,
    syncedLibraryItemsRow,
    uploadedFilesRow,
    androidVersionRows,
    desktopVersionRows,
    credentialPoolRows,
    musicLinkRows,
  ] = await Promise.all([
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM users`, []),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM users WHERE created_at >= ?`, [sevenDaysStartAt]),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM users WHERE last_login_at IS NOT NULL AND last_login_at >= ?`,
      [sevenDaysStartAt],
    ),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM device_info`, []),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM desktop_device_info`, []),
    db.queryOne<CountRow>(
      `SELECT ${distinctDeviceExpr} AS total FROM device_daily_activity WHERE activity_day >= ?`,
      [sevenDaysStartStr],
    ),
    db.queryOne<CountRow>(
      `SELECT ${distinctDeviceExpr} AS total FROM device_daily_activity WHERE activity_day >= ?`,
      [startDateStr],
    ),
    db.queryOne<CountRow>(
      `SELECT COUNT(DISTINCT user_id) AS total FROM user_daily_activity WHERE activity_day >= ?`,
      [startDateStr],
    ),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM site_visit_records WHERE visit_day >= ?`, [
      sevenDaysStartStr,
    ]),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM download_records WHERE download_day >= ?`, [
      sevenDaysStartStr,
    ]),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM feedback WHERE status = 'pending'`, []),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM client_log_events WHERE level IN ('ERROR', 'FATAL') AND occurred_at >= ?`,
      [last24hStartAt],
    ),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM cloud_music_tracks WHERE status = ? AND deleted_at IS NULL`,
      ["pending_review"],
    ),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM qa_user_questions WHERE status = 'pending'`, []),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM music_credential_submissions WHERE decision = 'pending'`,
      [],
    ),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM client_log_events WHERE category = 'crash' AND occurred_at >= ?`,
      [last24hStartAt],
    ),
    db.queryOne<TaskSummaryRow>(
      `SELECT COUNT(*) AS total, SUM(CASE WHEN status = 'failed' THEN 1 ELSE 0 END) AS failed FROM scheduled_tasks`,
      [],
    ),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM user_checkin_logs WHERE checkin_day = ?`, [today]),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM users WHERE vip_enabled = 1 AND (vip_expires_at IS NULL OR vip_expires_at > ?)`,
      [now],
    ),
    db.queryOne<CountRow>(
      `SELECT COUNT(*) AS total FROM music_contributors WHERE active_account_count > 0`,
      [],
    ),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM share_records WHERE valid = 1`, []),
    db.queryOne<CountRow>(`SELECT COALESCE(SUM(access_count), 0) AS total FROM share_records`, []),
    db.queryOne<CountRow>(`SELECT COUNT(*) AS total FROM user_sync_items WHERE deleted = 0`, []),
    db.queryOne<{ total: number; total_bytes: number }>(
      `SELECT COUNT(*) AS total, COALESCE(SUM(file_size), 0) AS total_bytes FROM file_records WHERE status = 'uploaded'`,
      [],
    ),
    db.query<VersionGroupRow>(
      `SELECT app_version AS name, COUNT(*) AS count
       FROM device_info
       WHERE app_version IS NOT NULL AND TRIM(app_version) <> ''
       GROUP BY app_version
       ORDER BY count DESC`,
      [],
    ),
    db.query<VersionGroupRow>(
      `SELECT app_version AS name, COUNT(*) AS count
       FROM desktop_device_info
       WHERE app_version IS NOT NULL AND TRIM(app_version) <> ''
       GROUP BY app_version
       ORDER BY count DESC`,
      [],
    ),
    db.query<CredentialPoolRow>(
      `SELECT source,
              COUNT(*) AS total,
              SUM(CASE WHEN enabled = 1 THEN 1 ELSE 0 END) AS enabled_cnt,
              SUM(CASE WHEN enabled = 1 AND status = 'healthy' THEN 1 ELSE 0 END) AS healthy_cnt,
              SUM(CASE WHEN status = 'invalid' THEN 1 ELSE 0 END) AS invalid_cnt
       FROM music_source_credentials
       GROUP BY source
       ORDER BY source ASC`,
      [],
    ),
    db.query<LinkSourceRow>(
      `SELECT source, COALESCE(SUM(requests), 0) AS requests, COALESCE(SUM(hits), 0) AS hits
       FROM music_link_cache_stats_hourly
       WHERE hour_bucket >= ? AND hour_bucket <= ?
       GROUP BY source
       ORDER BY requests DESC`,
      [todayStartAt, now],
    ),
  ]);

  const androidDevices = Number(androidDevicesRow?.total ?? 0);
  const desktopDevices = Number(desktopDevicesRow?.total ?? 0);
  const siteVisits7d = Number(siteVisits7dRow?.total ?? 0);
  const downloads7d = Number(downloads7dRow?.total ?? 0);

  const onlineRooms = listRooms();
  const onlineListenRooms = onlineRooms.length;
  const onlineListenPeople = onlineRooms.reduce((sum, room) => sum + room.members.length, 0);

  const credentialPool: DashboardCredentialPoolItem[] = credentialPoolRows.map((row) => ({
    source: row.source,
    total: Number(row.total ?? 0),
    enabled: Number(row.enabled_cnt ?? 0),
    healthy: Number(row.healthy_cnt ?? 0),
    invalid: Number(row.invalid_cnt ?? 0),
  }));

  let musicLinkRequestsToday = 0;
  let musicLinkHitsToday = 0;
  const musicLinkBySource: DashboardMusicLinkSourceItem[] = musicLinkRows
    .map((row) => {
      const requests = Number(row.requests ?? 0);
      const hits = Number(row.hits ?? 0);
      musicLinkRequestsToday += requests;
      musicLinkHitsToday += hits;
      return {
        source: row.source,
        requests,
        hits,
        hitRate: requests > 0 ? roundPercent(hits, requests) : null,
      };
    })
    .filter((item) => item.requests > 0);

  const musicLinkHitRateToday =
    musicLinkRequestsToday > 0 ? roundPercent(musicLinkHitsToday, musicLinkRequestsToday) : null;

  return {
    rangeDays: days,
    timezone: "Asia/Shanghai",
    generatedAt: now,
    summary: {
      totalUsers: Number(totalUsersRow?.total ?? 0),
      newUsersToday: todayPoint.newUsers,
      newUsersYesterday: yesterdayPoint.newUsers,
      newUsers7d: Number(newUsers7dRow?.total ?? 0),
      loggedInUsers7d: Number(loggedInUsers7dRow?.total ?? 0),
      totalDevices: androidDevices + desktopDevices,
      androidDevices,
      desktopDevices,
      newAndroidDevicesToday: todayPoint.newAndroidDevices,
      newDesktopDevicesToday: todayPoint.newDesktopDevices,
      newDevicesToday: todayPoint.newAndroidDevices + todayPoint.newDesktopDevices,
      newAndroidDevicesYesterday: yesterdayPoint.newAndroidDevices,
      newDesktopDevicesYesterday: yesterdayPoint.newDesktopDevices,
      newDevicesYesterday: yesterdayPoint.newAndroidDevices + yesterdayPoint.newDesktopDevices,

      activeAndroidDevicesToday: todayPoint.activeAndroidDevices,
      activeDesktopDevicesToday: todayPoint.activeDesktopDevices,
      activeDevicesToday: todayPoint.activeAndroidDevices + todayPoint.activeDesktopDevices,
      activeUsersToday: todayPoint.activeUsers,
      activeAndroidDevicesYesterday: yesterdayPoint.activeAndroidDevices,
      activeDesktopDevicesYesterday: yesterdayPoint.activeDesktopDevices,
      activeDevicesYesterday:
        yesterdayPoint.activeAndroidDevices + yesterdayPoint.activeDesktopDevices,
      activeUsersYesterday: yesterdayPoint.activeUsers,
      activeDevices7d: Number(activeDevices7dRow?.total ?? 0),
      activeDevicesRange: Number(activeDevicesRangeRow?.total ?? 0),
      activeUsersRange: Number(activeUsersRangeRow?.total ?? 0),

      siteVisitsToday: todayPoint.siteVisits,
      siteVisitsYesterday: yesterdayPoint.siteVisits,
      siteVisits7d,
      siteVisitsRange,
      sitePageViewsToday: todayPoint.sitePageViews,
      sitePageViewsYesterday: yesterdayPoint.sitePageViews,
      sitePageViewsRange,
      androidDownloadsToday: todayPoint.androidDownloads,
      desktopDownloadsToday: todayPoint.desktopDownloads,
      downloadsToday: downloadsByDay.get(todayPoint.date) ?? 0,
      androidDownloadsYesterday: yesterdayPoint.androidDownloads,
      desktopDownloadsYesterday: yesterdayPoint.desktopDownloads,
      downloadsYesterday: downloadsByDay.get(yesterdayPoint.date) ?? 0,
      downloads7d,
      downloadsRange,
      downloadConversion7d: roundPercent(downloads7d, siteVisits7d),
      downloadConversionRange: roundPercent(downloadsRange, siteVisitsRange),

      pendingFeedback: Number(pendingFeedbackRow?.total ?? 0),
      pendingFaultReports: Number(pendingFaultReportsRow?.total ?? 0),
      pendingCloudMusic: Number(pendingCloudMusicRow?.total ?? 0),
      pendingQaQuestions: Number(pendingQaQuestionsRow?.total ?? 0),
      pendingCredentialSubmissions: Number(pendingCredentialSubmissionsRow?.total ?? 0),
      crashes24h: Number(crashes24hRow?.total ?? 0),
      failedScheduledTasks: Number(scheduledTasksRow?.failed ?? 0),
      totalScheduledTasks: Number(scheduledTasksRow?.total ?? 0),
      todayCheckins: Number(todayCheckinsRow?.total ?? 0),
      onlineListenRooms,
      onlineListenPeople,
      activeVipUsers: Number(activeVipUsersRow?.total ?? 0),
      contributorCount: Number(contributorCountRow?.total ?? 0),
      validShares: Number(validSharesRow?.total ?? 0),
      shareAccesses: Number(shareAccessesRow?.total ?? 0),
      syncedLibraryItems: Number(syncedLibraryItemsRow?.total ?? 0),
      uploadedFiles: Number(uploadedFilesRow?.total ?? 0),
      uploadedFileBytes: Number(uploadedFilesRow?.total_bytes ?? 0),

      songDownloadsToday: todayPoint.songDownloads,
      songDownloadsYesterday: yesterdayPoint.songDownloads,
      songDownloadsRange,
      musicLinkRequestsToday,
      musicLinkHitsToday,
      musicLinkHitRateToday,
    },
    daily,
    distributions: {
      devicePlatforms: [
        { name: "Android", value: androidDevices },
        { name: "PC", value: desktopDevices },
      ],
      androidVersions: aggregateTopVersions(androidVersionRows),
      desktopVersions: aggregateTopVersions(desktopVersionRows),
      downloadsByPlatform: [
        { name: "Android", value: downloadsByPlatform.get("android") ?? 0 },
        { name: "PC", value: downloadsByPlatform.get("desktop") ?? 0 },
        { name: "iOS", value: downloadsByPlatform.get("ios") ?? 0 },
        { name: "Mac", value: downloadsByPlatform.get("mac") ?? 0 },
      ],
    },
    credentialPool,
    musicLinkBySource,
  };
}
