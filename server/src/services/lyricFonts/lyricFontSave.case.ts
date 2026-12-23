import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { SqliteClient } from "../../db/core/sqliteClient";
import { insertStorageUpload, readStorageUpload } from "../../db/storageUploadStore";
import { r2UploadContext } from "../storage/storageUploads";
import type { StorageObject } from "../storage/types";
import { createFont, updateFont } from "./lyricFontService";
import { readFontSaveStatus } from "./lyricFontSubmissions";

const appDb: typeof import("../../db/appDb") = require("../../db/appDb");
const r2: typeof import("../storage/r2Storage") = require("../storage/r2Storage");
const storage: typeof import("../storage/objectStorage") = require("../storage/objectStorage");
const OWNER = "admin:fixture";
const SHA256 = "a".repeat(64);

test("R2 字体保存校验摘要和文件头，登记原对象并原子确认重试", async t => {
  const raw = new DatabaseSync(":memory:");
  appDb.initSchema(raw);
  const db = new SqliteClient(raw);
  t.after(() => db.close());
  t.mock.method(appDb, "getAppDb", () => db);
  t.mock.method(storage, "isPublicStorageObject", () => false);
  const put = t.mock.method(storage, "putStorageBuffer", () => { throw new Error("不得重新上传 R2 对象"); });
  const fetch = t.mock.method(globalThis, "fetch", () => { throw new Error("不得拉取完整字体"); });
  let checksum = Buffer.from(SHA256, "hex").toString("base64");
  let header = Buffer.from([0, 1, 0, 0]);
  const head = t.mock.method(r2, "headR2ObjectWithChecksum", async () => ({
    ContentLength: 16, ContentType: "font/ttf", ChecksumSHA256: checksum, ETag: '"probe-etag"',
  }));
  const range = t.mock.method(r2, "readR2ObjectPrefix", async (_object: StorageObject, etag: string, size: number, length: number) => {
    assert.deepEqual([etag, size, length], ['"probe-etag"', 16, 4]);
    return header;
  });

  async function registerFixture(variant: "regular" | "bold") {
    const id = randomUUID();
    const objectKey = `pisamusic/lyric-fonts/objects/${variant}-${id}.ttf`;
    await insertStorageUpload({
      id, owner: OWNER, context_key: r2UploadContext(`lyric-font-r2-${variant}`, SHA256), provider: "r2",
      bucket: "private-font-fixture", object_key: objectKey, mime_type: "font/ttf", file_size: 16,
      state: "open", upload_id: null, part_size: 0, expires_at: Date.now() + 60_000,
      ticket_expires_at: Date.now() + 30_000, lease_until: 0, hash: null, object_mime: null,
    });
    return { id, objectKey };
  }

  const regular = await registerFixture("regular");
  const bold = await registerFixture("bold");
  const submission = { submissionId: randomUUID(), id: "sample-font", name: "样本字体", regularSessionId: regular.id, boldSessionId: bold.id };
  assert.deepEqual(await readFontSaveStatus(submission.submissionId, OWNER), { status: "unconfirmed" });

  checksum = "";
  await assert.rejects(createFont(submission, OWNER), /摘要与上传声明不一致/);
  assert.equal(range.mock.callCount(), 0);
  assert.equal((await readStorageUpload(regular.id))?.state, "open");
  checksum = Buffer.from(SHA256, "hex").toString("base64");
  header = Buffer.from("ttcf");
  await assert.rejects(createFont(submission, OWNER), /不支持 TTC/);
  assert.deepEqual(await readFontSaveStatus(submission.submissionId, OWNER), { status: "unconfirmed" });

  header = Buffer.from([0, 1, 0, 0]);
  await Promise.all([createFont(submission, OWNER), createFont({ ...submission }, OWNER)]);
  assert.deepEqual(await readFontSaveStatus(submission.submissionId, OWNER), { status: "saved", fontId: submission.id });
  assert.deepEqual(await readFontSaveStatus(submission.submissionId, "admin:other"), { status: "unconfirmed" });
  assert.deepEqual((await db.query<{ object_key: string }>("SELECT object_key FROM file_records ORDER BY object_key")).map(row => row.object_key), [bold.objectKey, regular.objectKey]);
  assert.equal((await readStorageUpload(regular.id))?.state, "registered");
  assert.equal((await readStorageUpload(bold.id))?.state, "registered");
  const callsBeforeRetry = head.mock.callCount();
  await createFont(submission, OWNER);
  assert.equal(head.mock.callCount(), callsBeforeRetry);
  await assert.rejects(createFont({ ...submission, name: "换了名称" }, OWNER), /已绑定其他保存内容/);
  await assert.rejects(createFont({ ...submission, submissionId: randomUUID(), id: "another-font" }, OWNER), /会话已使用/);

  const metadata = { submissionId: randomUUID(), name: "改名" };
  await updateFont(submission.id, metadata, OWNER);
  await updateFont(submission.id, metadata, OWNER);
  assert.deepEqual(await readFontSaveStatus(metadata.submissionId, OWNER), { status: "saved", fontId: submission.id });
  assert.equal((await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM lyric_fonts"))?.total, 1);
  assert.equal(put.mock.callCount(), 0);
  assert.equal(fetch.mock.callCount(), 0);
});
