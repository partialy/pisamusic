import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { openSqliteClient } from "../db/core/sqliteClient";
import { upgradeSqliteFaqV2 } from "../db/schema/faqV2Migration";
import { FAQ_SQL } from "../db/schema/faqSchema";
import { createFaqBatch } from "./faqService";
import { faqDoc, readFaq } from "../db/faqStore";
import { FaqError } from "./faqCommon";
import { extractPmDocPlainText } from "./pmDocService";

const docOf = (text: string) => ({
  schemaVersion: 1,
  blocks: [{ type: "paragraph", inlines: [{ type: "text", text }] }],
});

const draft = (overrides: Record<string, unknown> = {}) => ({
  id: randomUUID(),
  title: "问题",
  content: docOf("正文"),
  visible: true,
  sortOrder: 0,
  ...overrides,
});

async function fixture() {
  const db = openSqliteClient(":memory:");
  for (const sql of FAQ_SQL.split(";").filter((s) => s.trim())) await db.execute(sql);
  await db.transaction(upgradeSqliteFaqV2);
  return db;
}

test("批量逐条提交，失败不影响其他条目，统一落库 PMDoc v1", async () => {
  const db = await fixture();
  try {
    const a = draft({ content: docOf("安全正文") });
    const bad = draft({ content: { schemaVersion: 1, blocks: [] } });
    const b = draft({ visible: false, sortOrder: 2 });
    const r = await createFaqBatch({ items: [a, bad, b] }, db);
    assert.deepEqual(
      r.results.map((x) => x.status),
      ["created", "failed", "created"],
    );
    assert.equal(r.succeeded, 2);
    assert.equal(r.failed, 1);
    const savedA = await readFaq(String(a.id), db);
    assert.ok(savedA);
    assert.equal(extractPmDocPlainText(faqDoc(savedA)), "安全正文");
    assert.equal(await readFaq(String(bad.id), db), null);
    assert.equal((await readFaq(String(b.id), db))?.visible, 0);
    const retry = await createFaqBatch({ items: [{ ...bad, content: docOf("补充") }] }, db);
    assert.equal(retry.succeeded, 1);
  } finally {
    await db.close();
  }
});

test("同 UUID 幂等重试、不同正文冲突，不更新旧记录", async () => {
  const db = await fixture();
  try {
    const a = draft();
    const first = await createFaqBatch({ items: [a] }, db);
    const second = await createFaqBatch({ items: [{ ...a, title: " 问题 " }] }, db);
    assert.equal(second.results[0]?.status, "already_saved");
    assert.equal(
      (await readFaq(String(a.id), db))?.updated_at,
      first.results[0]?.status === "created" ? first.results[0].updatedAt : 0,
    );
    const conflict = await createFaqBatch({ items: [{ ...a, content: docOf("新正文") }] }, db);
    assert.equal(conflict.results[0]?.status, "failed");
    assert.equal(conflict.results[0]?.status === "failed" && conflict.results[0].code, 409);
    const savedA = await readFaq(String(a.id), db);
    assert.ok(savedA);
    assert.equal(extractPmDocPlainText(faqDoc(savedA)), "正文");
  } finally {
    await db.close();
  }
});

test("结构错误整批拒绝，批量含图片和更新语义拒绝", async () => {
  const db = await fixture();
  try {
    const a = draft();
    await assert.rejects(createFaqBatch({ items: [a, a] }, db), FaqError);
    await assert.rejects(createFaqBatch({ items: [a, draft({ id: "bad" })] }, db), FaqError);
    await assert.rejects(createFaqBatch({ items: Array.from({ length: 6 }, () => draft()) }, db), FaqError);
    await assert.rejects(
      createFaqBatch({ items: [draft({ content: docOf("a".repeat(530000)) })] }, db),
      (e: unknown) => e instanceof FaqError && e.status === 413,
    );
    assert.equal(await readFaq(String(a.id), db), null);
    const withImage = draft({
      content: { schemaVersion: 1, blocks: [{ type: "image", fileId: randomUUID(), alt: "图" }] },
    });
    const r = await createFaqBatch({ items: [withImage, draft({ expectedUpdatedAt: 1 }), a] }, db);
    assert.equal(r.failed, 2);
    assert.equal(r.succeeded, 1);
  } finally {
    await db.close();
  }
});

test("并发同 UUID 只创建一次", async () => {
  const db = await fixture();
  try {
    const a = draft();
    const results = await Promise.all([createFaqBatch({ items: [a] }, db), createFaqBatch({ items: [a] }, db)]);
    assert.deepEqual(
      results.map((x) => x.results[0]?.status).sort(),
      ["already_saved", "created"],
    );
    assert.equal((await db.queryOne<{ n: number }>("SELECT COUNT(*) AS n FROM faq_items"))?.n, 1);
  } finally {
    await db.close();
  }
});

test("待确认请求只核对原记录，不复活已删除的问题", async () => {
  const db = await fixture();
  try {
    const a = draft(),
      b = draft();
    await createFaqBatch({ items: [a] }, db);
    const r = await createFaqBatch({ items: [a, b], verifyOnlyIds: [a.id, b.id] }, db);
    assert.equal(r.results[0]?.status, "already_saved");
    assert.equal(r.results[1]?.status === "failed" && r.results[1].code, 404);
    assert.equal(await readFaq(String(b.id), db), null);
    await db.execute("DELETE FROM faq_items WHERE id=?", [String(a.id)]);
    const absent = await createFaqBatch({ items: [a], verifyOnlyIds: [a.id] }, db);
    assert.equal(absent.results[0]?.status === "failed" && absent.results[0].code, 404);
    assert.equal(await readFaq(String(a.id), db), null);
    await assert.rejects(createFaqBatch({ items: [b], verifyOnlyIds: [randomUUID()] }, db), FaqError);
    assert.equal((await createFaqBatch({ items: [b] }, db)).succeeded, 1);
  } finally {
    await db.close();
  }
});
