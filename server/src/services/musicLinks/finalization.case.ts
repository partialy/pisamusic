import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { migrateMusicSources } from "../../config/musicSources";
import { initializeDatabase } from "../../db/appDb";
import { writePersistentMusicLink } from "../../db/musicLinkCacheStore";
import { migrateMusicLinkEnvironment, readStoredMusicSources, writeMusicSources } from "../../db/system/musicSourcesStore";
import { getPreparedDownloadLink, prepareMusicDownloads, MusicDownloadQuotaError } from "./downloads";
import { snapshotLocalMusicLinks } from "./cache";
import { fullMusicMediaUrl } from "./fullMedia";
import { trustedMusicMediaUrl } from "./mediaProbe";
import { invalidateAppConfigCache } from "../appConfigCache";
import type * as LinkService from "./service";

test("迁移配置、每次成功取链独立扣次、失败不扣次", async t => {
  const filename = path.resolve("data", `music-link-final-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  try {
    const sources = migrateMusicSources({}, { enabledSources: [] });
    const raw = JSON.parse(JSON.stringify(sources));
    delete raw.linkCache.kgRefreshMinutes;
    raw.linkCache.kgRefreshDays = 2;
    delete raw.linkCache.kgDfid;
    await db.transaction(tx => writeMusicSources(tx, raw));
    process.env.MUSIC_LINK_KG_DFID = "test-dfid";
    await db.transaction(tx => migrateMusicLinkEnvironment(tx, sources));
    let policy = (await readStoredMusicSources(db))!.linkCache!;
    assert.equal(policy.kgRefreshMinutes, 2880);
    assert.equal(policy.kgDfid, "test-dfid");
    process.env.MUSIC_LINK_KG_DFID = "should-not-overwrite";
    await db.transaction(tx => migrateMusicLinkEnvironment(tx, sources));
    policy = (await readStoredMusicSources(db))!.linkCache!;
    assert.equal(policy.kgDfid, "test-dfid");

    const caller = {
      deviceIdentity: { kind: "android" as const, deviceId: "finalization-test", fingerprint: "test" },
      user: null, clientIp: "",
    };
    const batch = "batch-test-123";
    const task = "task-test-123";
    const request = {
      clientBatchId: batch, platform: "android",
      items: [{ taskId: task, source: "kg", songId: "a".repeat(32), name: "test", singer: "", album: "", cover: "", qualityKey: "kg:128" }],
    };
    const linkRequest = { clientBatchId: batch, taskId: task };
    const service = require("./service") as typeof LinkService;
    const entry = {
      status: 200,
      body: {},
      mediaUrl: "https://cdn.example.com/test.mp3",
      fetchedAt: Date.now() - 18 * 60 * 60_000,
      version: "test",
    };
    await writePersistentMusicLink("legacy-kg", entry);
    await writePersistentMusicLink("expired-soda", { ...entry, source: "soda" });
    await writePersistentMusicLink("valid-migu", { ...entry, source: "migu", fetchedAt: Date.now() - 60_000 });
    await service.warmPersistentMusicLinks();
    assert.deepEqual(snapshotLocalMusicLinks().map(item => item.key).sort(), ["legacy-kg", "valid-migu"]);
    const stub = t.mock.method(service, "resolveMusicLink", async () => ({
      status: 200, body: { data: { url: ["https://music.kugou.com/test.mp3"] } }, probed: true,
    }));
    const prepared = await prepareMusicDownloads(caller, request);
    assert.equal(prepared.allowed, true);
    assert.equal(prepared.chargedCount, 0);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 0);
    const results = await Promise.all([
      getPreparedDownloadLink(caller, "kg", linkRequest),
      getPreparedDownloadLink(caller, "kg", linkRequest),
    ]);
    assert.equal(results.length, 2);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);
    await assert.rejects(getPreparedDownloadLink(caller, "kg", linkRequest), MusicDownloadQuotaError);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);

    const other = { ...caller, deviceIdentity: { ...caller.deviceIdentity, deviceId: "finalization-failure" } };
    assert.equal((await prepareMusicDownloads(other, request)).allowed, true);
    stub.mock.mockImplementation(async () => ({ status: 502, body: {}, probed: false }));
    await assert.rejects(getPreparedDownloadLink(other, "kg", linkRequest));
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);

    await t.test("关闭探测时 WY 下载跳过完整音频与媒体探测并直接发放链接", async () => {
      const wySources = migrateMusicSources({}, { enabledSources: [] });
      wySources.sources.wy.enabled = true;
      wySources.linkCache!.probeEnabled = false;
      await db.transaction(tx => writeMusicSources(tx, wySources));
      invalidateAppConfigCache();

      const mp3Url = "https://m801.music.126.net/fallback.mp3";
      stub.mock.mockImplementation(async () => ({
        status: 200,
        body: {
          code: 200,
          data: [{ url: mp3Url, code: 200, level: "standard", br: 128000, time: 30_000, freeTrialInfo: { start: 0, end: 30 } }],
        },
        probed: false,
      }));

      const wyCaller = {
        deviceIdentity: { kind: "android" as const, deviceId: "wy-probe-off-device", fingerprint: "test" },
        user: null,
        clientIp: "127.0.0.1",
      };
      const wyBatchId = "wy-batch-probe-off";
      const wyTaskId = "wy-task-probe-off";
      const wyPrepared = await prepareMusicDownloads(wyCaller, {
        clientBatchId: wyBatchId,
        platform: "android",
        items: [{
          taskId: wyTaskId,
          source: "wy",
          songId: "534542079",
          name: "测试曲目",
          singer: "测试歌手",
          album: "",
          cover: "",
          durationMs: 240_000,
          qualityKey: "wy-level:jymaster",
        }],
      });
      assert.equal(wyPrepared.allowed, true);
      const dl = await getPreparedDownloadLink(wyCaller, "wy", { clientBatchId: wyBatchId, taskId: wyTaskId });
      assert.equal(dl.status, 200);
      assert.equal(dl.quality, "wy-level:standard");
      assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 3);
    });
  } finally {
    invalidateAppConfigCache();
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});

test("媒体链接协议校验放开域名与端口限制", () => {
  assert.ok(trustedMusicMediaUrl("https://cdn.example.com/a", "kg"));
  assert.ok(trustedMusicMediaUrl("http://127.0.0.1:8080/a", "kg"));
  assert.equal(trustedMusicMediaUrl("ftp://cdn.example.com/a", "kg"), undefined);
  assert.equal(trustedMusicMediaUrl("not-a-url", "kg"), undefined);
});

test("WY 完整音频判断不被 resConsumable 误杀，仍拒绝试听与短音频", () => {
  const url = "https://m801.music.126.net/full.mp3";
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 240_000, freeTrialPrivilege: { resConsumable: true } }],
    }, url, 240_000),
    url,
  );
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 240_000, freeTrialInfo: { start: 0, end: 30 } }],
    }, url, 240_000),
    undefined,
  );
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 30_000, freeTrialPrivilege: { resConsumable: false } }],
    }, url, 240_000),
    undefined,
  );
});
