import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rm } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";
import { initializeDatabase } from "../db/appDb";
import { createFileRecord } from "../db/files/fileRecordStore";
import { insertStorageUpload } from "../db/storageUploadStore";
import { completeFileImageReplacement, prepareFileImageReplacement, readFileImageCompressionSource } from "./fileImageCompression";
import { executeFileBatchDeletion, listAdminFileRecords, previewFileBatchDeletion } from "./fileManagementService";
import type { StorageObject } from "./storage/types";

test("验证文件管理的排序、删除保护与压缩替换", async t => {
  const dbPath = path.resolve("data", "test-admin-file-operations-" + randomUUID() + ".db");
  process.env.PISA_APP_DB_PATH = dbPath;
  process.env.DB_TYPE = "SQLITE";
  const db = await initializeDatabase();
  try {
    const now = Date.now();
    const base = { platform: "", version: "", assetType: "image", provider: "qiniu" as const, bucket: "demo",
      hash: "", mimeType: "image/jpeg" };
    await createFileRecord({ ...base, id: "batch-big", usageType: "discover-image", objectKey: "pisamusic/batch-big",
      fileName: "batch-test-big.jpg", fileSize: 2048 });
    await createFileRecord({ ...base, id: "batch-small", usageType: "discover-image", objectKey: "pisamusic/batch-small",
      fileName: "batch-test-small.jpg", fileSize: 10 });
    await createFileRecord({ ...base, id: "batch-retained", usageType: "playlist-cover", objectKey: "pisamusic/batch-retained",
      fileName: "batch-test-retained.jpg", fileSize: 512, ownerSnapshot: { compressionReplacedBy: "next", compressionReplacedAt: now } });
    await createFileRecord({ ...base, id: "batch-cloud", usageType: "cloud-music", assetType: "cover-uploaded",
      objectKey: "pisamusic/batch-cloud", fileName: "batch-test-cloud.jpg", fileSize: 256 });
    await db.execute("INSERT INTO cloud_music_tracks(uuid,title,created_at,updated_at) VALUES('batch-track','歌曲',?,?)", [now, now]);
    await db.execute(`INSERT INTO cloud_music_assets(id,track_uuid,file_record_id,kind,state,is_current,created_at,updated_at)
      VALUES('batch-asset','batch-track','batch-cloud','cover-uploaded','uploaded',1,?,?)`, [now, now]);

    const ascending = await listAdminFileRecords({ keyword: "batch-test", limit: 1, sort: "size-asc", offset: 1 });
    assert.equal(ascending.list[0].id, "batch-cloud");
    assert.equal(ascending.total, 4);
    const descending = await listAdminFileRecords({ keyword: "batch-test", limit: 1, sort: "size-desc" });
    assert.equal(descending.list[0].id, "batch-big");
    const ids = ["batch-cloud", "batch-retained", "batch-small", "batch-small", "missing"];
    const preview = await previewFileBatchDeletion({ ids });
    assert.deepEqual(preview.map(item => item.status), ["blocked", "blocked", "ready", "missing"]);
    await assert.rejects(executeFileBatchDeletion({ ids }), /请先确认/);
    const result = await executeFileBatchDeletion({ ids: ["batch-cloud", "batch-retained"], confirm: true });
    assert.deepEqual(result.map(item => item.status), ["blocked", "blocked"]);
    assert.equal((await db.queryOne<{ file_record_id: string }>(
      "SELECT file_record_id FROM cloud_music_assets WHERE id='batch-asset'"))?.file_record_id, "batch-cloud");

    await t.test("压缩确认验证候选版本，成功后可幂等重试且保留原图", async context => {
      const avatar = await createFileRecord({ ...base, id: "old-avatar", usageType: "account-avatar",
        ownerType: "user", ownerUserId: "u", objectKey: "pisamusic/account-avatars/u/a.jpg", fileName: "a.jpg", fileSize: 1024 });
      await db.execute(`INSERT INTO users(id,email,username,password_hash,display_name,avatar_key,created_at,updated_at)
        VALUES('u','file-test@example.test','tester','','用户',?,?,?)`, [avatar.objectKey, now, now]);
      const owner = "admin:test";
      const sessionId = randomUUID();
      const publicImages = require("./storage/publicImages") as typeof import("./storage/publicImages");
      const storage = require("./storage/storageUploads") as typeof import("./storage/storageUploads");
      const objectStorage = require("./storage/objectStorage") as typeof import("./storage/objectStorage");
      const object = { provider: "qiniu" as const, bucket: "demo", objectKey: "pisamusic/account-avatars/u/b.webp" };
      context.mock.method(publicImages, "readStoredImageBytes", async (_object: StorageObject, size: number) => Buffer.alloc(size));
      context.mock.method(publicImages, "readImageInfo", (bytes: Uint8Array) => ({
        mimeType: bytes.length === avatar.fileSize ? "image/jpeg" : "image/webp", width: 128, height: 128,
      }));
      context.mock.method(publicImages, "preparePublicImageUpload", async (_owner: string, key: string) => {
        await insertStorageUpload({ id: sessionId, owner, context_key: key, provider: object.provider,
          bucket: object.bucket, object_key: object.objectKey, mime_type: "image/webp", file_size: 200,
          upload_id: null, part_size: 0, state: "open", expires_at: now + 60000, ticket_expires_at: now + 60000,
          lease_until: 0, hash: null, object_mime: null });
        return { sessionId };
      });
      context.mock.method(storage, "verifyStorageUpload", async () => ({
        object, stat: { bucket: object.bucket, key: object.objectKey, hash: "new", mimeType: "image/webp", fileSize: 200 },
      }));
      context.mock.method(objectStorage, "publicStorageUrl", () => "https://example.test/avatar.webp");
      const source = await readFileImageCompressionSource(avatar.id);
      await assert.rejects(prepareFileImageReplacement(avatar.id, owner,
        { version: source.version, fileSize: 1024, mimeType: "image/webp" }), /体积或格式/);
      await prepareFileImageReplacement(avatar.id, owner, { version: source.version, fileSize: 200, mimeType: "image/webp" });
      const complete = () => completeFileImageReplacement(avatar.id, owner, { version: source.version, sessionId });
      await db.execute("UPDATE users SET avatar_key='default' WHERE id='u'");
      await assert.rejects(complete(), /没有可替换/);
      await db.execute("UPDATE users SET avatar_key=? WHERE id='u'", [avatar.objectKey]);
      assert.equal((await complete()).objectKey, object.objectKey);
      assert.equal((await complete()).id, sessionId);
      assert.equal((await db.queryOne<{ status: string }>("SELECT status FROM file_records WHERE id=?", [avatar.id]))?.status, "uploaded");
      assert.equal((await previewFileBatchDeletion({ ids: [avatar.id] }))[0].status, "blocked");
    });
  } finally {
    await db.close();
    await Promise.all(["", "-shm", "-wal"].map(suffix => rm(dbPath + suffix, { force: true })));
  }
});
