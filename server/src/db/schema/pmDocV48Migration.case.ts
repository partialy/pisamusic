import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { CREATE_SQL, initSchema } from "../appDb";
import { APP_SHARE_TRACKING_SQL } from "../appShareTrackingSchema";
import { SqliteClient } from "../core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "./runner";
import { prepareSqliteStartup } from "./sqliteStartup";
import { sqliteExpectedFingerprint, verifySqliteCatalog } from "./sqliteBaseline";
import { readLatestLedger } from "./ledger";
import { SCHEMA_VERSION, schemaFingerprintV47 } from "./version";
import { legacyAnnouncementToPmDoc, legacyFaqToPmDoc } from "./pmDocV48Migration";
import { extractPmDocPlainText, parsePmDoc } from "../../services/pmDocService";

test("legacyAnnouncementToPmDoc 无损转换文本、高亮动作与图片并幂等", () => {
  const fileId = randomUUID();
  const doc = legacyAnnouncementToPmDoc(
    {
      schemaVersion: 2,
      blocks: [
        { type: "text", text: "第一段\n第二段 ", bold: true, color: "primary" },
        {
          type: "highlight",
          color: "warning",
          text: "立即续期",
          action: { default: "pm://action/open_page?page=credential_contribution" },
        },
        { type: "image", fileId, alt: "封面" },
      ],
    },
    "announcement",
  );
  assert.equal(doc.schemaVersion, 1);
  assert.equal(doc.blocks.length, 3);
  assert.equal(doc.blocks[0]?.type, "paragraph");
  assert.equal(doc.blocks[1]?.type, "paragraph");
  assert.equal(doc.blocks[2]?.type, "image");
  assert.equal(extractPmDocPlainText(doc), "第一段 第二段 立即续期 封面");
  assert.deepEqual(legacyAnnouncementToPmDoc(doc, "announcement"), doc);
});

test("legacyFaqToPmDoc 无损转换 FAQ V2 块数组并幂等", () => {
  const fileId = randomUUID();
  const legacyV2 = JSON.stringify([
    { type: "text", content: "点这里", color: "success", bold: true, end_wrap: 0, sort: 0, action: { default: "pm://action/open_page?page=downloads" } },
    { type: "text", content: "查看下载", end_wrap: 1, sort: 1 },
    { type: "image", fileId, alt: "截图", end_wrap: 1, sort: 2 },
  ]);
  const doc = legacyFaqToPmDoc(legacyV2, "", "");
  assert.equal(doc.schemaVersion, 1);
  assert.equal(doc.blocks.length, 2);
  assert.equal(doc.blocks[0]?.type, "paragraph");
  assert.equal(doc.blocks[1]?.type, "image");
  assert.equal(extractPmDocPlainText(doc), "点这里查看下载 截图");
  assert.deepEqual(legacyFaqToPmDoc(JSON.stringify(doc), "", ""), doc);
});

test("SQLite V47 -> V48 就地迁移公告、联系我们与 FAQ 并保持幂等", async () => {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys=ON");
  const db = new SqliteClient(raw);
  try {
    initSchema(raw);
    await initializeSqliteSchemaMetadata(db);
    const annId = "ann-v47-1";
    const faqId = randomUUID();
    const imgId = randomUUID();

    await db.execute(
      `INSERT INTO announcements (id, content_json, time, publisher, confirm_text, show_every_time, show_goto_button, goto_url, enabled, announcement_version, delivery_json, sort_order)
       VALUES (?, ?, '2026-12-17', 'PisaMusic', '我知道了', 0, 0, '', 1, 2, NULL, 0)`,
      [
        annId,
        JSON.stringify({
          schemaVersion: 2,
          blocks: [
            { type: "text", text: "旧公告正文", color: "info" },
            { type: "image", fileId: imgId, alt: "公告图" },
          ],
        }),
      ],
    );

    await db.execute(
      `INSERT INTO content_pages (code, title, content, version, updated_at) VALUES ('contact', '联系我们', ?, 1, 1000)`,
      [
        JSON.stringify({
          schemaVersion: 2,
          blocks: [{ type: "highlight", color: "primary", text: "复制邮箱", action: { default: "pm://action/copy_text?text=hi%40partialy.cn" } }],
        }),
      ],
    );

    await db.execute(
      `INSERT INTO faq_items (id, title, type, answer_html, blocks_json, plain_text, visible, sort_order, created_at, updated_at, answer_summary, content_json, status, permission, scope, answered_at)
       VALUES (?, '旧问答', 'text', '<p>旧html</p>', '', '旧摘要', 1, 0, 10, 20, '旧摘要', ?, 'published', 'commentable', 'all', 20)`,
      [faqId, JSON.stringify([{ type: "text", content: "V2 旧答案", color: "warning", end_wrap: 1, sort: 0 }])],
    );

    await db.execute("UPDATE schema_migrations SET version = 47, fingerprint = ?", [schemaFingerprintV47]);
    const fp = sqliteExpectedFingerprint(CREATE_SQL, APP_SHARE_TRACKING_SQL);
    const boot = () =>
      db.withSchemaLock((tx) =>
        prepareSqliteStartup(tx, fp, async () => {
          throw new Error("unexpected legacy bootstrap");
        }),
      );

    await boot();
    await boot();

    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
    assert.equal((await verifySqliteCatalog(db)).passed, true);

    const annRow = await db.queryOne<{ content_json: string }>("SELECT content_json FROM announcements WHERE id = ?", [annId]);
    const annDoc = parsePmDoc(JSON.parse(annRow!.content_json), { preset: "announcement" });
    assert.equal(extractPmDocPlainText(annDoc), "旧公告正文 公告图");

    const contactRow = await db.queryOne<{ content: string }>("SELECT content FROM content_pages WHERE code = 'contact'");
    const contactDoc = parsePmDoc(JSON.parse(contactRow!.content), { preset: "contact" });
    assert.equal(extractPmDocPlainText(contactDoc), "复制邮箱");

    const faqRow = await db.queryOne<{ content_json: string; answer_html: string; blocks_json: string }>(
      "SELECT content_json, answer_html, blocks_json FROM faq_items WHERE id = ?",
      [faqId],
    );
    const faqParsed = parsePmDoc(JSON.parse(faqRow!.content_json), { preset: "faq" });
    assert.equal(extractPmDocPlainText(faqParsed), "V2 旧答案");
    assert.equal(faqRow!.answer_html, "");
    assert.equal(faqRow!.blocks_json, "");
  } finally {
    await db.close();
  }
});
