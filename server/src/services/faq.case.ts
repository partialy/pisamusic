import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { openSqliteClient } from "../db/core/sqliteClient";
import { upgradeSqliteFaqV2 } from "../db/schema/faqV2Migration";
import { FAQ_SQL } from "../db/schema/faqSchema";
import { MYSQL_TABLES, SCHEMA_VERSION, schemaFingerprint, schemaFingerprintV20 } from "../db/schema/runner";
import { listFaqs, readFaq, writeFaqRecord } from "../db/faqStore";
import { buildAction } from "../shared/pmAction/protocol";
import { parseFaqQuery } from "./faqQuery";
import {
  extractPmDocFileIds,
  extractPmDocPlainText,
  extractPmDocSummary,
  parsePmDoc,
  serializeStoredPmDoc,
  type PmDoc,
} from "./pmDocService";
import { parseFaqPmDoc } from "./qaContentService";
import {
  reserveFaqImage,
  confirmFaqImage,
  readFaqUpload,
  reconcileFaqImages,
  requestFaqImageDeletion,
  discardFaqImages,
  faqImageCandidates,
  claimFaqImageDeletion,
  finishFaqImageDeletion,
  lockFaqImage,
} from "../db/files/faqImageStore";
import { getBusinessApiManifest } from "../routes/businessApi";

const makeTextDoc = (text: string): PmDoc =>
  parsePmDoc({ schemaVersion: 1, blocks: [{ type: "paragraph", inlines: [{ type: "text", text }] }] }, { preset: "faq" });

test("PMDoc FAQ 校验：行内动作、颜色、图片剥离 URL 与非法拒绝", () => {
  const fileId = randomUUID();
  const binding = { default: buildAction("open_page", { page: "redemption" }) };
  const badImgUrl = ["https:", "", "bad.example.test", "t.png"].join("/");
  const doc = parseFaqPmDoc({
    schemaVersion: 1,
    blocks: [
      {
        type: "paragraph",
        inlines: [
          { type: "text", text: "请点击 " },
          { type: "link", text: "兑换入口", tone: "brand", bold: true, target: { kind: "action", binding } },
        ],
      },
      { type: "image", fileId, alt: "说明", url: badImgUrl },
    ],
  });
  assert.deepEqual(extractPmDocFileIds(doc), [fileId]);
  assert.doesNotMatch(serializeStoredPmDoc(doc), /bad\.example\.test/);
  assert.equal(extractPmDocPlainText(doc), "请点击 兑换入口 说明");

  assert.throws(() => parseFaqPmDoc({ schemaVersion: 1, blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "a", tone: "invalid" }] }] }));
  assert.throws(() =>
    parseFaqPmDoc({
      schemaVersion: 1,
      blocks: [{ type: "paragraph", inlines: [{ type: "link", text: "坏", target: { kind: "action", binding: { default: "javascript:alert(1)" } } }] }],
    }),
  );
  assert.throws(() =>
    parseFaqPmDoc({
      schemaVersion: 1,
      blocks: [{ type: "paragraph", inlines: [{ type: "link", text: "坏", target: { kind: "action", binding: { default: "pm://action/open_page?page=download_settings&tab=faq" } } }] }],
    }),
  );
});

test("查询参数与业务 Manifest", () => {
  assert.equal(parseFaqQuery({ limit: "100" }).limit, 20);
  assert.throws(() => parseFaqQuery({ id: "wrong" }));
  assert.throws(() => parseFaqQuery({ offset: ["0", "1"] }));
  assert.throws(() => parseFaqQuery({ offset: "-1" }));
  const paths = getBusinessApiManifest().filter((x) => x.kind === "business");
  assert.ok(paths.some((x) => x.path === "/api/v1/biss/faq/list" && x.auth === "none"));
  assert.ok(paths.some((x) => x.path === "/api/v1/biss/faq/detail" && x.auth === "none"));
  assert.ok(SCHEMA_VERSION >= 48);
  assert.notEqual(schemaFingerprint, schemaFingerprintV20);
  assert.equal(MYSQL_TABLES.filter((t) => t.name === "faq_items").length, 1);
});

test("SQLite 分页、正文搜索、隐藏过滤与字面通配符", async () => {
  const db = openSqliteClient(":memory:");
  try {
    for (const sql of FAQ_SQL.split(";").filter((x) => x.trim())) await db.execute(sql);
    await db.transaction(upgradeSqliteFaqV2);
    for (let i = 0; i < 24; i++) {
      const id = randomUUID();
      const content = makeTextDoc(i === 0 ? "下载 100%_成功" : "说明 ABC");
      const plainText = extractPmDocPlainText(content);
      await db.transaction((tx) =>
        writeFaqRecord(
          tx,
          {
            id,
            title: "问题" + i,
            content,
            plainText,
            answerSummary: extractPmDocSummary(content, 200),
            sortOrder: i,
            status: i !== 23 ? "published" : "hidden",
            permission: "commentable",
            scope: "all",
            askerId: null,
            askerName: "",
            sourceQuestionId: null,
            askedAt: null,
            answeredAt: Date.now(),
          },
          null,
        ),
      );
    }
    const page = await listFaqs(parseFaqQuery({}), db);
    assert.equal(page.total, 23);
    assert.equal(page.list.length, 20);
    assert.equal(page.hasMore, true);
    const next = await listFaqs(parseFaqQuery({ offset: "20" }), db);
    assert.equal(next.list.length, 3);
    const found = await listFaqs(parseFaqQuery({ keyword: "100%_" }), db);
    assert.equal(found.total, 1);
    const all = await listFaqs(parseFaqQuery({ keyword: "abc" }), db);
    assert.equal(all.total, 22);
    assert.equal((await readFaq(found.list[0]!.id, db))?.title, "问题0");
  } finally {
    await db.close();
  }
});

test("图片归属、引用保护、事务回滚与删除 lease", async () => {
  const db = openSqliteClient(":memory:");
  try {
    await db.execute(
      "CREATE TABLE file_records(id TEXT PRIMARY KEY,usage_type TEXT,owner_type TEXT,owner_user_id TEXT,owner_snapshot_json TEXT,platform TEXT,version TEXT,asset_type TEXT,provider TEXT,bucket TEXT,object_key TEXT,hash TEXT,file_name TEXT,mime_type TEXT,file_size INTEGER,download_url TEXT,status TEXT,referenced_by TEXT,created_at INTEGER,deleted_at INTEGER)",
    );
    const owner = randomUUID(),
      id = randomUUID(),
      now = Date.now(),
      key = "pisamusic/faqs/" + owner + "/" + id + ".png";
    await reserveFaqImage({ id, faqId: owner, bucket: "test", key, expiresAt: now + 60000, fileName: "test.png", mimeType: "image/png", fileSize: 123 }, db);
    assert.equal((await readFaqUpload(id, owner, db)).ready, false);
    await assert.rejects(readFaqUpload(id, randomUUID(), db));
    await confirmFaqImage(id, owner, "hash", db);
    await db.transaction((tx) => reconcileFaqImages(tx, owner, [], [id]));
    await assert.rejects(requestFaqImageDeletion(id, db));
    await discardFaqImages(owner, [id], db);
    assert.equal((await lockFaqImage(db, id, false)).status, "uploaded");
    await assert.rejects(
      db.transaction(async (tx) => {
        await reconcileFaqImages(tx, owner, [id], []);
        throw new Error("rollback");
      }),
    );
    assert.equal((await lockFaqImage(db, id, false)).status, "uploaded");
    await db.transaction((tx) => reconcileFaqImages(tx, owner, [id], []));
    assert.equal((await lockFaqImage(db, id, false)).status, "pending");
    await assert.rejects(db.transaction((tx) => reconcileFaqImages(tx, owner, [], [id])));
    assert.equal(await claimFaqImageDeletion(id, now, db), null);
    const future = now + 60000 + 6 * 60000;
    assert.ok((await faqImageCandidates(future, db)).includes(id));
    const claim = await claimFaqImageDeletion(id, future, db);
    assert.ok(claim);
    assert.equal(await claimFaqImageDeletion(id, future, db), null);
    await finishFaqImageDeletion(id, "wrong", undefined, db);
    assert.equal((await lockFaqImage(db, id, false)).status, "pending");
    await finishFaqImageDeletion(id, claim.leaseId, undefined, db);
    assert.equal((await lockFaqImage(db, id, false)).status, "deleted");
  } finally {
    await db.close();
  }
});
