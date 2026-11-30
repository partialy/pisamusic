import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { migrateMusicSources, normalizeMusicMediaHost } from "../../config/musicSources";
import { initializeDatabase } from "../../db/appDb";
import { migrateMusicLinkEnvironment, readStoredMusicSources, writeMusicSources } from "../../db/system/musicSourcesStore";
import { getPreparedDownloadLink, prepareMusicDownloads, MusicDownloadQuotaError } from "./downloads";
import { isPublicMusicMediaAddress, trustedMusicMediaUrl } from "./mediaProbe";
import type * as LinkService from "./service";

test("迁移配置、每次成功取链独立扣次、失败不扣次", async t => {
  const filename = path.resolve("data", `music-link-final-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  try {
    const sources = migrateMusicSources({}, { enabledSources: [] });
    const raw = JSON.parse(JSON.stringify(sources));
    delete raw.linkCache.kgPersistence;
    delete raw.linkCache.kgDfid;
    delete raw.linkCache.mediaHosts;
    await db.transaction(tx => writeMusicSources(tx, raw));
    process.env.MUSIC_LINK_KG_PERSISTENCE = "0";
    process.env.MUSIC_LINK_KG_DFID = "test-dfid";
    process.env.MUSIC_LINK_MEDIA_HOSTS = "CDN.example.com, bad/path";
    await db.transaction(tx => migrateMusicLinkEnvironment(tx, sources));
    let policy = (await readStoredMusicSources(db))!.linkCache!;
    assert.equal(policy.kgPersistence, false);
    assert.equal(policy.kgDfid, "test-dfid");
    assert.deepEqual(policy.mediaHosts, ["cdn.example.com"]);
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
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});

test("媒体主机及连接地址校验", () => {
  assert.equal(normalizeMusicMediaHost(" CDN.EXAMPLE.COM "), "cdn.example.com");
  for (const host of ["127.0.0.1", "localhost", "*.example.com", "https://example.com", "example.com:8080"]) {
    assert.equal(normalizeMusicMediaHost(host), undefined);
  }
  assert.ok(trustedMusicMediaUrl("https://cdn.example.com/a", "kg", ["cdn.example.com"]));
  assert.equal(trustedMusicMediaUrl("https://sub.cdn.example.com/a", "kg", ["cdn.example.com"]), undefined);
  assert.equal(trustedMusicMediaUrl("https://127.0.0.1/a", "kg", ["127.0.0.1"]), undefined);
  for (const ip of ["127.0.0.1", "10.0.0.1", "169.254.169.254", "192.168.1.1", "::1", "::ffff:127.0.0.1", "fc00::1"]) {
    assert.equal(isPublicMusicMediaAddress(ip), false, ip);
  }
  assert.equal(isPublicMusicMediaAddress("8.8.8.8"), true);
  assert.equal(isPublicMusicMediaAddress("2001:4860:4860::8888"), true);
});
