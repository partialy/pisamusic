import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { initializeDatabase } from "./appDb";
import type { DbClient } from "./core/types";
import { recordDeviceDailyActivity, recordPageView, recordDownload, recordUserDailyActivity } from "./analyticsStore";
import { readAdminDashboard } from "./dashboardStore";
import { shanghaiDayStart, toShanghaiDay } from "../utils/analyticsDate";

test("readAdminDashboard 聚合注册、活跃（含 user_daily_activity）、官网、待办与音乐业务", async () => {
  const dir = mkdtempSync(join(tmpdir(), "pisa-dashboard-case-"));
  const prevDbPath = process.env.PISA_APP_DB_PATH;
  const prevDbType = process.env.DB_TYPE;
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = join(dir, "app.db");
  let db: DbClient | undefined;

  try {
    db = await initializeDatabase();

    const now = Date.parse("2026-12-14T10:30:00+08:00");
    const today = toShanghaiDay(now);
    const todayStart = shanghaiDayStart(today);
    const yesterdayTs = todayStart - 2 * 60 * 60 * 1000;
    const yesterday = toShanghaiDay(yesterdayTs);

    // 1. Users (1 baseline, 1 yesterday, 2 today)
    const insertUser = `INSERT INTO users (
      id, email, phone, username, display_name, password_hash, avatar, avatar_key,
      vip_enabled, vip_expires_at, vip_level, sync_version, created_at, updated_at, last_login_at
    ) VALUES (?, ?, NULL, ?, ?, 'hash', '', 'default', ?, ?, 1, 0, ?, ?, ?)`;
    await db.execute(insertUser, ["u0", "u0@test.local", "u0", "U0", 1, now + 86400_000, todayStart - 40 * 86400_000, todayStart - 40 * 86400_000, yesterdayTs]);
    await db.execute(insertUser, ["u1", "u1@test.local", "u1", "U1", 0, null, yesterdayTs, yesterdayTs, yesterdayTs]);
    await db.execute(insertUser, ["u2", "u2@test.local", "u2", "U2", 1, now + 86400_000, now - 1000, now - 1000, now - 1000]);
    await db.execute(insertUser, ["u3", "u3@test.local", "u3", "U3", 0, null, now - 500, now - 500, now - 500]);

    // 2. Devices (Android + Desktop)
    await db.execute(
      `INSERT INTO device_info (id, fingerprint, device_name, brand, model, os_version, sdk_version, app_version, app_version_code, first_seen_at, last_active_at)
       VALUES (?, ?, 'Phone A', 'Xiaomi', 'M1', '14', 34, 'v2.4.1', 241, ?, ?)`,
      ["and-1", "fp-and-1", yesterdayTs, now],
    );
    await db.execute(
      `INSERT INTO device_info (id, fingerprint, device_name, brand, model, os_version, sdk_version, app_version, app_version_code, first_seen_at, last_active_at)
       VALUES (?, ?, 'Phone B', 'Huawei', 'P1', '14', 34, 'v2.4.1', 241, ?, ?)`,
      ["and-2", "fp-and-2", now - 2000, now],
    );
    await db.execute(
      `INSERT INTO desktop_device_info (id, fingerprint, device_name, hostname, os_name, os_version, platform, arch, app_version, first_seen_at, last_active_at)
       VALUES (?, ?, 'PC A', 'pc-a', 'Windows', '11', 'win32', 'x64', 'v1.9.2', ?, ?)`,
      ["pc-1", "fp-pc-1", now - 1500, now],
    );

    // 3. Daily device & user activity (verify idempotent upsert on same day)
    await recordDeviceDailyActivity({ deviceType: "android", deviceId: "and-1", appVersion: "v2.4.1", occurredAt: yesterdayTs });
    await recordDeviceDailyActivity({ deviceType: "android", deviceId: "and-1", appVersion: "v2.4.1", occurredAt: now - 3000 });
    await recordDeviceDailyActivity({ deviceType: "android", deviceId: "and-2", appVersion: "v2.4.1", occurredAt: now - 2000 });
    await recordDeviceDailyActivity({ deviceType: "desktop", deviceId: "pc-1", appVersion: "v1.9.2", occurredAt: now - 1000 });

    await recordUserDailyActivity("u1", yesterdayTs);
    await recordUserDailyActivity("u1", now - 5000);
    await recordUserDailyActivity("u1", now - 1000); // duplicate same day should deduplicate
    await recordUserDailyActivity("u2", now - 2000);

    // 4. Website UV/PV & Downloads
    await recordPageView({
      eventId: "pv-1",
      visitorId: "vis-1",
      domain: "pisamusic.cn",
      ipAddress: "127.0.0.1",
      path: "/",
      referrer: "",
      userAgent: "Mozilla/5.0",
      language: "zh-CN",
      timezone: "Asia/Shanghai",
      screenWidth: 1200,
      screenHeight: 800,
      occurredAt: yesterdayTs,
    });
    await recordPageView({
      eventId: "pv-2",
      visitorId: "vis-2",
      domain: "pisamusic.cn",
      ipAddress: "127.0.0.1",
      path: "/",
      referrer: "",
      userAgent: "Mozilla/5.0",
      language: "zh-CN",
      timezone: "Asia/Shanghai",
      screenWidth: 1200,
      screenHeight: 800,
      occurredAt: now - 4000,
    });
    await recordPageView({
      eventId: "pv-3",
      visitorId: "vis-2",
      domain: "pisamusic.cn",
      ipAddress: "127.0.0.1",
      path: "/download",
      referrer: "",
      userAgent: "Mozilla/5.0",
      language: "zh-CN",
      timezone: "Asia/Shanghai",
      screenWidth: 1200,
      screenHeight: 800,
      occurredAt: now - 3000,
    });
    await recordDownload({
      domain: "pisamusic.cn",
      platform: "android",
      version: "v2.4.1",
      fileRecordId: null,
      ipAddress: "127.0.0.1",
      referrer: "",
      userAgent: "Mozilla/5.0",
      occurredAt: now - 2000,
    });

    // 5. Ops & Music business fixtures
    await db.execute(
      `INSERT INTO qa_user_questions (id, user_id, request_id, title, description, status, private_reply, asked_at, created_at, updated_at)
       VALUES ('q1', 'u1', 'req-1', '测试提问', '内容', 'pending', '', ?, ?, ?)`,
      [now, now, now],
    );
    await db.execute(
      `INSERT INTO music_source_credentials (id, source, name, cookie_encrypted, enabled, status, priority, revision, request_count, success_count, failure_count, created_at, updated_at)
       VALUES ('c1', 'kg-lite', 'KL1', 'enc', 1, 'healthy', 1, 1, 10, 10, 0, ?, ?),
              ('c2', 'wy', 'WY1', 'enc', 1, 'invalid', 1, 1, 5, 2, 3, ?, ?)`,
      [now, now, now, now],
    );
    await db.execute(
      `INSERT INTO music_link_cache_stats_hourly (hour_bucket, source, requests, hits)
       VALUES (?, 'kg-lite', 100, 80), (?, 'wy', 50, 25)`,
      [todayStart, todayStart],
    );
    await db.execute(
      `INSERT INTO user_checkin_logs (id, user_id, checkin_day, streak_days, cycle_day, reward_type, extra_quota_granted, vip_days_granted, vip_level_granted, device_kind, device_id, client_ip, created_at)
       VALUES ('ck1', 'u1', ?, 1, 1, 'extra_quota', 5, 0, 1, 'android', 'and-1', '127.0.0.1', ?)`,
      [today, now],
    );
    await db.execute(
      `INSERT INTO song_download_batches (id, client_batch_id, subject_type, subject_key, user_id, device_kind, device_id, platform, item_count, regular_charged_count, extra_charged_count, client_ip, created_at)
       VALUES ('b1', 'cb1', 'user', 'u1', 'u1', 'android', 'and-1', 'android', 1, 1, 0, '127.0.0.1', ?)`,
      [now],
    );
    await db.execute(
      `INSERT INTO song_download_records (id, batch_id, subject_type, subject_key, user_id, device_kind, device_id, platform, source, song_id, song_name, singer, album, cover_url, duration_ms, quality_key, download_day, download_week, download_month, created_at)
       VALUES ('sd1', 'b1', 'user', 'u1', 'u1', 'android', 'and-1', 'android', 'kg-lite', 's1', '稻香', '周杰伦', '魔杰座', '', 223000, 'flac', ?, '2026-W50', '2026-12', ?)`,
      [today, now],
    );

    const data = await readAdminDashboard(7, now);
    assert.equal(data.daily.length, 7);
    assert.equal(data.summary.totalUsers, 4);
    assert.equal(data.summary.newUsersToday, 2);
    assert.equal(data.summary.newUsersYesterday, 1);
    assert.equal(data.summary.totalDevices, 3);
    assert.equal(data.summary.newDevicesToday, 2);
    assert.equal(data.summary.newDevicesYesterday, 1);

    assert.equal(data.summary.activeDevicesToday, 3);
    assert.equal(data.summary.activeDevicesYesterday, 1);
    assert.equal(data.summary.activeUsersToday, 2);
    assert.equal(data.summary.activeUsersYesterday, 1);
    assert.equal(data.summary.activeDevicesRange, 3);
    assert.equal(data.summary.activeUsersRange, 2);

    assert.equal(data.summary.siteVisitsToday, 1);
    assert.equal(data.summary.sitePageViewsToday, 2);
    assert.equal(data.summary.siteVisitsYesterday, 1);
    assert.equal(data.summary.downloadsToday, 1);
    assert.equal(data.summary.downloadsRange, 1);
    assert.equal(data.summary.siteVisitsRange, 2);
    assert.equal(data.summary.downloadConversionRange, 50);

    assert.equal(data.summary.pendingQaQuestions, 1);
    assert.equal(data.summary.todayCheckins, 1);
    assert.equal(data.summary.activeVipUsers, 2);
    assert.equal(data.summary.songDownloadsToday, 1);
    assert.equal(data.summary.musicLinkRequestsToday, 150);
    assert.equal(data.summary.musicLinkHitsToday, 105);
    assert.equal(data.summary.musicLinkHitRateToday, 70);

    assert.deepEqual(
      data.credentialPool.map((p) => ({ source: p.source, healthy: p.healthy, invalid: p.invalid, total: p.total })),
      [
        { source: "kg-lite", healthy: 1, invalid: 0, total: 1 },
        { source: "wy", healthy: 0, invalid: 1, total: 1 },
      ],
    );
    assert.deepEqual(data.musicLinkBySource, [
      { source: "kg-lite", requests: 100, hits: 80, hitRate: 80 },
      { source: "wy", requests: 50, hits: 25, hitRate: 50 },
    ]);

    const yPoint = data.daily.find((d) => d.date === yesterday)!;
    const tPoint = data.daily.find((d) => d.date === today)!;
    assert.equal(yPoint.activeUsers, 1);
    assert.equal(tPoint.activeUsers, 2);
    assert.equal(tPoint.totalDevices, 3);
    assert.equal(tPoint.sitePageViews, 2);
    assert.equal(tPoint.songDownloads, 1);
  } finally {
    await db?.close();
    if (prevDbPath === undefined) delete process.env.PISA_APP_DB_PATH;
    else process.env.PISA_APP_DB_PATH = prevDbPath;
    if (prevDbType === undefined) delete process.env.DB_TYPE;
    else process.env.DB_TYPE = prevDbType;
    rmSync(dir, { recursive: true, force: true });
  }
});
