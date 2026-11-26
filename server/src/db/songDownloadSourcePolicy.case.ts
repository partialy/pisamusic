import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { migrateMusicSources } from "../config/musicSources";
import { initializeDatabase } from "./appDb";
import { acquireDownloadQuotaTx, SongDownloadSourceDisabledError, type SongDownloadAcquireInput } from "./songDownloadStore";
import { writeMusicSources } from "./system/musicSourcesStore";

test("关闭下载后新批次不扣配额，旧成功批次仍然幂等", async () => {
  const filename = path.resolve("data", `download-source-policy-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  try {
    const request: SongDownloadAcquireInput = {
      clientBatchId: "accepted-batch", subjectType: "device", subjectKey: "test",
      userId: null, deviceKind: "android", deviceId: "test", platform: "android", clientIp: "",
      items: [{ source: "kg", songId: "hash", name: "曲目", singer: "", album: "", cover: "", durationMs: null, qualityKey: "kg:128" }],
    };
    const accepted = await acquireDownloadQuotaTx(request);
    assert.equal(accepted.allowed, true);
    const sources = migrateMusicSources({}, { enabledSources: [] });
    sources.sources.kg.disabledCapabilities = ["download"];
    await db.transaction(tx => writeMusicSources(tx, sources));
    await assert.rejects(acquireDownloadQuotaTx({
      ...request,
      clientBatchId: "rejected-batch",
      items: [...request.items, { ...request.items[0], source: "wy", songId: "42", qualityKey: "wy-br:128000" }],
    }), SongDownloadSourceDisabledError);
    const replay = await acquireDownloadQuotaTx(request);
    assert.equal(replay.batchId, accepted.batchId);
    assert.equal(replay.deduplicated, true);
    assert.deepEqual(replay.quota, accepted.quota);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 1);
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});
