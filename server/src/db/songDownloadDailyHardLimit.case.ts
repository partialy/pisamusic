import assert from "node:assert/strict";
import test from "node:test";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { initializeDatabase } from "./appDb";
import { configManager } from "../config/configManager";
import { acquireDownloadQuotaTx, getDownloadQuotaSnapshot, type SongDownloadAcquireInput } from "./songDownloadStore";
import { batchUpsertQuotaStateOverride } from "./songDownloadAdminStore";
import { readUserById, toPublicUser } from "./userStore";
import { prepareMusicDownloads, getPreparedDownloadLink, MusicDownloadQuotaError } from "../services/musicLinks/downloads";
import { getAdminTierPolicies, saveAdminTierPolicies } from "../services/songDownloadAdminService";
import type * as LinkService from "../services/musicLinks/service";

test("单日硬上限：常规和永久次数、跨端并发、幂等、零点刷新及预检/取链拦截", async t => {
  const folder = fs.mkdtempSync(path.join(os.tmpdir(), "pisa-download-hard-limit-"));
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(folder, "fixture.db");
  const db = await initializeDatabase();
  try {
    await configManager.initialize();
    const defaults = await getAdminTierPolicies();
    assert.equal(defaults.dailyHardLimit, 100);
    await assert.rejects(saveAdminTierPolicies({ ...defaults, dailyHardLimit: 0 }), /单日下载上限/);
    await assert.rejects(saveAdminTierPolicies({ ...defaults, dailyHardLimit: 1.5 }), /单日下载上限/);
    assert.equal((await saveAdminTierPolicies({ ...defaults, dailyHardLimit: 3 })).dailyHardLimit, 3);
    const { dailyHardLimit: _, ...oldPayload } = await getAdminTierPolicies();
    assert.equal((await saveAdminTierPolicies(oldPayload)).dailyHardLimit, 3);

    for (const id of ["u1", "u2"]) {
      await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
        [id, id+"@example.invalid", id, "hash", "", "default", 1, 1]);
    }
    await batchUpsertQuotaStateOverride(["u1", "u2"].map(subjectKey => ({ subjectType: "user" as const, subjectKey })), {
      overrideEnabled: true, dailyLimit: 1, weeklyLimit: null, monthlyLimit: null, totalLimit: null,
      actor: "admin", operationId: "daily-hard-limit-grant", extraDelta: 20,
    });
    const item = { source: "kg" as const, songId: "a".repeat(32), name: "歌曲", singer: "", album: "", cover: "", durationMs: null, qualityKey: "kg:128" };
    const req: SongDownloadAcquireInput = {
      subjectType: "user", subjectKey: "u1", userId: "u1", deviceId: "android-a", deviceKind: "android", platform: "android",
      clientIp: "", clientBatchId: "hard-limit-first", items: [item],
    };
    const beforeMidnight = Date.parse("2026-12-01T15:59:59Z");
    const midnight = beforeMidnight + 1000;
    const first = await acquireDownloadQuotaTx(req, beforeMidnight);
    assert.equal(first.regularChargedCount, 1);
    assert.deepEqual(first.quota.dailyHardLimit, { limit: 3, used: 1, remaining: 2 });
    assert.equal((await acquireDownloadQuotaTx(req, beforeMidnight)).deduplicated, true);
    assert.equal((await getDownloadQuotaSnapshot("user", "u1", beforeMidnight)).dailyHardLimit?.used, 1);
    const batchDenied = await acquireDownloadQuotaTx({ ...req, clientBatchId: "hard-limit-batch", items: [item,item,item] }, beforeMidnight);
    assert.equal(batchDenied.reason, "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
    assert.equal(batchDenied.chargedCount, 0);
    assert.equal(batchDenied.quota.extraRemaining, 20);
    const concurrent = await Promise.all([0,1,2].map(i => acquireDownloadQuotaTx({
      ...req, clientBatchId: "hard-limit-concurrent-"+i,
      ...(i % 2 ? { platform: "desktop" as const, deviceKind: "desktop" as const, deviceId: "desktop-b" } : {}),
    }, beforeMidnight)));
    assert.equal(concurrent.filter(r => r.allowed).length, 2);
    assert.equal(concurrent.filter(r => r.reason === "DAILY_DOWNLOAD_LIMIT_EXCEEDED").length, 1);
    const reached = await getDownloadQuotaSnapshot("user", "u1", beforeMidnight);
    assert.equal(reached.daily.used, 1);
    assert.equal(reached.extraRemaining, 18);
    assert.deepEqual(reached.dailyHardLimit, { limit: 3, used: 3, remaining: 0 });
    assert.equal((await acquireDownloadQuotaTx({ ...req, subjectKey: "u2", userId: "u2", clientBatchId: "other-account" }, beforeMidnight)).allowed, true);
    assert.equal((await getDownloadQuotaSnapshot("device", "android:guest", beforeMidnight)).dailyHardLimit, undefined);
    assert.deepEqual((await getDownloadQuotaSnapshot("user", "u1", midnight)).dailyHardLimit, { limit: 3, used: 0, remaining: 3 });
    assert.equal((await acquireDownloadQuotaTx({ ...req, clientBatchId: "next-day" }, midnight)).allowed, true);

    // 当日计划可以提前建立，但达到上限后不能再访问上游。
    const user = toPublicUser((await readUserById("u1"))!);
    const caller = { deviceIdentity: { kind: "android" as const, deviceId: "android-a", fingerprint: "test" }, user, clientIp: "" };
    const plan = { clientBatchId: "hard-limit-plan", platform: "android", items: [{ ...item, taskId: "hard-limit-task" }] };
    assert.equal((await prepareMusicDownloads(caller, plan)).allowed, true);
    const service = require("../services/musicLinks/service") as typeof LinkService;
    const upstream = t.mock.method(service, "resolveMusicLink", async () => ({ status: 502, body: {}, probed: false }));
    for (let i = 0; i < 3; i++) {
      assert.equal((await acquireDownloadQuotaTx({ ...req, clientBatchId: "hard-limit-today-"+i })).allowed, true);
    }
    const rejected = await prepareMusicDownloads(caller, { ...plan, clientBatchId: "hard-limit-rejected" });
    assert.equal(rejected.allowed, false);
    assert.equal(rejected.reason, "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
    await assert.rejects(getPreparedDownloadLink(caller, "kg", { clientBatchId: plan.clientBatchId, taskId: plan.items[0].taskId }),
      (e: unknown) => e instanceof MusicDownloadQuotaError && e.reason === "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
    assert.equal(upstream.mock.callCount(), 0);
    assert.equal((await getDownloadQuotaSnapshot("user","u1")).dailyHardLimit?.used, 3);

    // 限额热更新即时生效，不清空当天历史。
    await configManager.set("songDownload.dailyHardLimit", 4);
    assert.equal((await getDownloadQuotaSnapshot("user", "u1")).dailyHardLimit?.remaining, 1);

    // VIP 也不能绕过：两个设备同时通过早期预检，最终发链事务只能成功一次。
    await configManager.set("songDownload.dailyHardLimit", 1);
    await db.execute("UPDATE users SET vip_enabled=1, vip_expires_at=? WHERE id='u2'", [Date.now()+86400000]);
    const vip = toPublicUser((await readUserById("u2"))!);
    // 使用独立设备验证同一账号跨端并发；旧设备当日已经耗尽共享硬上限。
    const android = { ...caller, user: vip, deviceIdentity: { ...caller.deviceIdentity, deviceId: "vip-android-new", fingerprint: "vip-device-new" } };
    const desktop = { ...android, deviceIdentity: { ...android.deviceIdentity, kind: "desktop" as const, deviceId: "desktop-b" } };
    const androidPlan = { ...plan, clientBatchId: "vip-android-batch" };
    const desktopPlan = { ...plan, clientBatchId: "vip-desktop-batch", platform: "desktop" };
    assert.equal((await prepareMusicDownloads(android, androidPlan)).allowed, true);
    assert.equal((await prepareMusicDownloads(desktop, desktopPlan)).allowed, true);
    let arrivals = 0;
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    const fallback = setTimeout(release, 2000);
    upstream.mock.mockImplementation(async () => {
      if (++arrivals === 2) release();
      await gate;
      return { status: 200, body: { data: { url: ["https://music.kugou.com/test.mp3"] } }, probed: true };
    });
    try {
      const race = await Promise.allSettled([
        getPreparedDownloadLink(android, "kg", { clientBatchId: androidPlan.clientBatchId, taskId: plan.items[0].taskId }),
        getPreparedDownloadLink(desktop, "kg", { clientBatchId: desktopPlan.clientBatchId, taskId: plan.items[0].taskId }),
      ]);
      assert.equal(arrivals, 2);
      assert.equal(race.filter(r => r.status === "fulfilled").length, 1);
      const failure = race.find(r => r.status === "rejected");
      assert.ok(failure?.status === "rejected" && failure.reason instanceof MusicDownloadQuotaError);
      assert.equal(failure.reason.reason, "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
      assert.equal((await getDownloadQuotaSnapshot("user", "u2")).dailyHardLimit?.used, 1);
    } finally { clearTimeout(fallback); }
  } finally {
    await db.close();
    fs.rmSync(folder, { recursive: true, force: true });
  }
});
