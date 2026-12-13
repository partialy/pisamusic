import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { configManager } from "../config/configManager";
import { getAppDb, initializeDatabase } from "../db/appDb";
import { readFireflyLeaderboard } from "../db/musicContributionLeaderboardStore";
import { getListeningInsights, getListeningTracks, ingestListeningBatch } from "./listeningService";

const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "pm-listening-insights-"));
process.env.PISA_APP_DB_PATH = path.join(tempDir, "app.db");
process.env.DB_TYPE = "SQLITE";

const USER_ID = "user_insights_1";

test.before(async () => {
  await initializeDatabase();
  await configManager.initialize();
  const now = Date.now();
  await getAppDb().execute(
    "INSERT INTO users(id, email, username, display_name, password_hash, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    [USER_ID, "listener1@example.com", "listener1", "听歌测试", "hash", now, now],
  );
});

test("getListeningInsights 按北京时间汇总近 7/30 天去重趋势、时段、双端与音源", async () => {
  // 基准时间：2026-12-10 23:30:00 北京时间 = 2026-12-10T15:30:00.000Z
  const nowMs = Date.UTC(2026, 11, 10, 15, 30, 0);
  // 片段 1：2026-12-10 23:00-23:10 北京时间（android, kg, 10 分钟, 完播）
  const f1Start = Date.UTC(2026, 11, 10, 15, 0, 0);
  const f1End = f1Start + 10 * 60_000;
  // 片段 2：2026-12-09 09:00-09:05 北京时间（desktop, wy, 5 分钟）
  const f2Start = Date.UTC(2026, 11, 9, 1, 0, 0);
  const f2End = f2Start + 5 * 60_000;

  // 注意 ingestListeningBatch 会校验时间不能超过 Date.now() + 5m，这里改用相对当前时间的北京时间构造
  const realNow = Date.now();
  const bjOffset = 8 * 3600_000;
  const shifted = new Date(realNow + bjOffset);
  const todayBjStart = Date.UTC(shifted.getUTCFullYear(), shifted.getUTCMonth(), shifted.getUTCDate()) - bjOffset;
  const yesterdayBjStart = todayBjStart - 86_400_000;

  // 昨日 23:00-23:10 北京时间（深夜，android，kg）
  const s1 = yesterdayBjStart + 23 * 3600_000;
  const e1 = s1 + 10 * 60_000;
  // 昨日 09:00-09:05 北京时间（清晨，desktop，wy）
  const s2 = yesterdayBjStart + 9 * 3600_000;
  const e2 = s2 + 5 * 60_000;

  await ingestListeningBatch(
    { userId: USER_ID, deviceId: "dev_android_1" },
    {
      schemaVersion: 1,
      platform: "android",
      fragments: [
        {
          eventId: "evt_1",
          playSessionId: "sess_1",
          source: "kg",
          songId: "song_a",
          title: "出现又离开",
          artist: "梁博",
          album: "迷藏",
          trackDurationMs: 240_000,
          startedAtMs: s1,
          endedAtMs: e1,
          activeDurationMs: e1 - s1,
          terminalReason: "natural_end",
        },
      ],
    },
  );

  await ingestListeningBatch(
    { userId: USER_ID, deviceId: "dev_desktop_1" },
    {
      schemaVersion: 1,
      platform: "desktop",
      fragments: [
        {
          eventId: "evt_2",
          playSessionId: "sess_2",
          source: "wy",
          songId: "song_b",
          title: "白鸽与霓虹",
          artist: "落日飞车",
          album: "Soft Storm",
          trackDurationMs: 220_000,
          startedAtMs: s2,
          endedAtMs: e2,
          activeDurationMs: e2 - s2,
          terminalReason: "manual_next",
        },
      ],
    },
  );

  const insights7 = await getListeningInsights(USER_ID, 7, realNow);
  assert.equal(insights7.days, 7);
  assert.equal(insights7.dailyTrend.length, 7);
  assert.equal(insights7.overview.trackCount, 2);
  assert.equal(insights7.overview.topArtist, "梁博");
  assert.equal(insights7.overview.completionRate, 50);
  assert.equal(insights7.timeSlots.peakSlot, "late_night");
  assert.equal(insights7.timeSlots.peakHour, 23);
  assert.equal(insights7.platforms.androidMs, 600_000);
  assert.equal(insights7.platforms.desktopMs, 300_000);
  assert.equal(insights7.sources[0]?.source, "kg");

  const insights30 = await getListeningInsights(USER_ID, 30, realNow);
  assert.equal(insights30.dailyTrend.length, 30);
  void nowMs; void f1End; void f2End;
});

test("readFireflyLeaderboard V2 支持游客（userId=null）脱敏展示且不泄露个人汇总", async () => {
  const db = getAppDb();
  const now = Date.now();
  await db.execute(
    "INSERT INTO music_contributors(user_id, became_at, account_count, active_account_count, total_downloads_earned, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
    [USER_ID, now - 1000, 1, 1, 1280, now],
  );
  const guest = await readFireflyLeaderboard(db, null, 2);
  assert.ok("selfSummary" in guest);
  assert.equal(guest.selfSummary, null);
  assert.equal(guest.rankGap, null);
  assert.ok(guest.list.every((row) => row.isSelf === false));

  const authed = await readFireflyLeaderboard(db, USER_ID, 2);
  assert.ok("selfSummary" in authed);
  assert.ok(authed.selfSummary !== null);
  assert.equal(authed.selfSummary?.totalDownloadsEarned, 1280);
});

test("封面可选、旧事件幂等、空值和乱序不覆盖、查询与洞察一致", async () => {
  const userId="cover-test", now=Date.now();
  await getAppDb().execute("INSERT INTO users(id,email,username,display_name,password_hash,created_at,updated_at) VALUES(?,?,?,?,?,?,?)",[userId,"cover@example.invalid",userId,"封面测试","hash",now,now]);
  const old="https://imge.kugou.com/stdmusic/240/old.jpg";
  const fresh="https://imge.kugou.com/stdmusic/240/new.jpg";
  const base={source:"kg",songId:"same",title:"歌曲",artist:"歌手",album:"专辑",trackDurationMs:120000,terminalReason:null};
  const f=(id:string,offset:number,coverUrl?:string)=>({...base,eventId:id,playSessionId:id,startedAtMs:now+offset,endedAtMs:now+offset+60000,activeDurationMs:60000,...(coverUrl===undefined?{}:{coverUrl})});
  const send=(...fragments:unknown[])=>ingestListeningBatch({userId,deviceId:"cover-device"},{schemaVersion:1,platform:"android",fragments});
  const list=()=>getListeningTracks(userId,{offset:0,limit:20});
  const legacy=f("legacy",-600000);
  assert.deepEqual((await send(legacy)).acceptedEventIds,["legacy"]);
  assert.equal((await list()).list[0]?.coverUrl,null);
  assert.deepEqual((await send({...legacy,coverUrl:null})).duplicateEventIds,["legacy"]);
  assert.deepEqual((await send({...legacy,coverUrl:old})).duplicateEventIds,["legacy"]);
  assert.equal((await send({...legacy,title:"变更事实"})).rejected.length,1);
  assert.deepEqual((await send(f("fresh",-180000,fresh))).acceptedEventIds,["fresh"]);
  assert.deepEqual((await send(f("older",-420000,old),f("empty",-60000),f("private",-300000,"https://imge.kugou.com/a.jpg?token=secret"))).acceptedEventIds,["older","empty","private"]);
  assert.equal((await list()).list[0]?.coverUrl,fresh);
  assert.equal((await list()).list[0]?.listenedMs,300000);
  assert.equal((await getListeningInsights(userId,7,now)).overview.topTrack?.coverUrl,fresh);
  assert.equal((await send({...f("fresh",-180000,fresh),coverUrl:old})).rejected.length,1);
  const privateRow=await getAppDb().queryOne<{payload_json:string;cover_url:string|null}>("SELECT payload_json,cover_url FROM listening_fragments WHERE event_id='private'");
  assert.equal(privateRow?.cover_url,null);
  assert.ok(!privateRow?.payload_json.includes("secret"));
});

test("KL 听歌片段按独立音源保存并能按 KL 查询", async () => {
  const now = Date.now();
  const songId = "a".repeat(32);
  const coverUrl = "https://imge.kugou.com/stdmusic/240/kl.jpg";
  const fragment = { songId, title: "同一哈希", coverUrl,
    startedAtMs: now - 60_000, endedAtMs: now, activeDurationMs: 60_000 };
  const fragments = ["kg", "kg-lite"].map(source => ({
    ...fragment, source, eventId: "event-" + source, playSessionId: "session-" + source,
  }));
  const result = await ingestListeningBatch({ userId: USER_ID, deviceId: "kl-device" },
    { schemaVersion: 1, platform: "desktop", fragments });
  assert.deepEqual(result.acceptedEventIds, ["event-kg", "event-kg-lite"]);
  const kl = await getListeningTracks(USER_ID, { source: "kg-lite" });
  assert.equal(kl.total, 1);
  assert.equal(kl.list[0]?.source, "kg-lite");
  assert.equal(kl.list[0]?.songId, songId);
  assert.equal(kl.list[0]?.coverUrl, coverUrl);
  const kg = await getListeningTracks(USER_ID, { source: "kg" });
  assert.ok(kg.list.some(track => track.songId === songId && track.source === "kg"));
});
