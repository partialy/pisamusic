import { Parser } from "htmlparser2";
import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import { parseBinding, type ActionBinding } from "../../shared/pmAction/protocol";
import { migrateAnnouncementContent } from "../../shared/pmAction/migrationMapper";
import {
  extractPmDocPlainText,
  extractPmDocSummary,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  serializeStoredPmDoc,
  type PmDoc,
  type PmDocBlock,
  type PmDocInline,
  type PmDocPreset,
  type PmDocTone,
} from "../../services/pmDocService";

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

export function mapLegacyColorToTone(raw: unknown): PmDocTone | undefined {
  if (typeof raw !== "string") return undefined;
  const key = raw.trim().toLowerCase();
  if (!key) return undefined;
  switch (key) {
    case "brand":
    case "primary":
    case "info":
      return "brand";
    case "emerald":
    case "success":
      return "emerald";
    case "amber":
    case "warning":
      return "amber";
    case "violet":
    case "purple":
      return "violet";
    case "rose":
    case "danger":
    case "error":
      return "rose";
    case "muted":
    case "neutral":
      return "muted";
    default:
      return undefined;
  }
}

function safeParseActionBinding(raw: unknown): ActionBinding | null {
  if (!raw) return null;
  try {
    return parseBinding(raw);
  } catch {
    return null;
  }
}

function flushInlinesAsParagraphs(inlines: PmDocInline[], target: PmDocBlock[]): void {
  if (!inlines.length) return;
  let current: PmDocInline[] = [];

  const pushCurrent = () => {
    if (current.some((item) => item.text.trim().length > 0)) {
      target.push({ type: "paragraph", inlines: current });
    }
    current = [];
  };

  for (const item of inlines) {
    if (item.type === "link") {
      if (item.text.trim()) current.push(item);
      continue;
    }
    const normalized = item.text.replace(/\r\n/g, "\n").replace(/\r/g, "\n");
    const parts = normalized.split("\n");
    parts.forEach((seg, idx) => {
      if (seg.length > 0) {
        current.push({ ...item, text: seg });
      }
      if (idx < parts.length - 1) {
        pushCurrent();
      }
    });
  }
  pushCurrent();
}

function fallbackTextDoc(text: string): PmDoc {
  return {
    schemaVersion: PM_DOC_SCHEMA_VERSION,
    blocks: [{ type: "paragraph", inlines: [{ type: "text", text: text.trim() || "暂无内容" }] }],
  };
}

/**
 * 将历史 AnnouncementContent（schemaVersion: 2，含 text/image/highlight）一次性无损转为 PMDoc v1。
 * 若输入已是合法 PMDoc v1，幂等原样返回。
 */
export function legacyAnnouncementToPmDoc(raw: unknown, preset: PmDocPreset = "announcement"): PmDoc {
  if (isRecord(raw) && raw.schemaVersion === PM_DOC_SCHEMA_VERSION) {
    try {
      return parsePmDoc(raw, { preset, allowUnknownBlocks: true });
    } catch {
      // fall through
    }
  }

  const migrated = (() => {
    try {
      return migrateAnnouncementContent(raw);
    } catch {
      return raw;
    }
  })();

  if (!isRecord(migrated) || !Array.isArray(migrated.blocks)) {
    return fallbackTextDoc(typeof raw === "string" ? raw : "暂无内容");
  }

  const outBlocks: PmDocBlock[] = [];
  let pendingInlines: PmDocInline[] = [];

  const flush = () => {
    flushInlinesAsParagraphs(pendingInlines, outBlocks);
    pendingInlines = [];
  };

  for (const rawBlock of migrated.blocks) {
    if (!isRecord(rawBlock) || typeof rawBlock.type !== "string") continue;

    if (rawBlock.type === "image") {
      flush();
      const fileId = typeof rawBlock.fileId === "string" ? rawBlock.fileId.trim() : "";
      if (!fileId) continue;
      const alt = typeof rawBlock.alt === "string" ? rawBlock.alt.trim().slice(0, 200) : "";
      outBlocks.push({ type: "image", fileId, alt });
      continue;
    }

    if (rawBlock.type === "text") {
      const text = typeof rawBlock.text === "string" ? rawBlock.text : "";
      if (!text) continue;
      const tone = mapLegacyColorToTone(rawBlock.color);
      pendingInlines.push({
        type: "text",
        text,
        ...(rawBlock.bold === true ? { bold: true } : {}),
        ...(rawBlock.italic === true ? { italic: true } : {}),
        ...(tone ? { tone } : {}),
      });
      continue;
    }

    if (rawBlock.type === "highlight") {
      const text = typeof rawBlock.text === "string" ? rawBlock.text : "";
      if (!text.trim()) continue;
      const tone = mapLegacyColorToTone(rawBlock.color) ?? "brand";
      const action = safeParseActionBinding(rawBlock.action);
      if (action) {
        pendingInlines.push({
          type: "link",
          text: text.trim().slice(0, 100),
          target: { kind: "action", binding: action },
          bold: true,
          tone,
        });
      } else {
        pendingInlines.push({
          type: "text",
          text,
          bold: true,
          tone,
        });
      }
    }
  }
  flush();

  if (!outBlocks.length) {
    return fallbackTextDoc("暂无内容");
  }
  return parsePmDoc({ schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: outBlocks }, { preset });
}

const HTML_BLOCK_TAGS = new Set([
  "div", "p", "li", "br", "h1", "h2", "h3", "h4", "h5", "h6", "tr", "td", "th", "blockquote", "pre", "hr",
]);

function extractHtmlParagraphs(html: string): string[] {
  const parts: string[] = [];
  const onTag = (tag: string) => {
    if (HTML_BLOCK_TAGS.has(tag)) parts.push("\n");
  };
  const parser = new Parser({ ontext: (t) => parts.push(t), onopentag: onTag, onclosetag: onTag }, { decodeEntities: true });
  parser.end(html);
  return parts
    .join("")
    .split(/\n+/)
    .map((line) => line.replace(/\s+/g, " ").trim())
    .filter(Boolean);
}

/**
 * 将历史 FAQ 数据（V2 块数组或 V1 HTML/article）一次性无损转为 PMDoc v1。
 * 若 content_json 已是合法 PMDoc v1，幂等原样返回。
 */
export function legacyFaqToPmDoc(
  contentJson: string | null | undefined,
  blocksJson: string | null | undefined,
  answerHtml: string | null | undefined,
): PmDoc {
  // 1. 若 content_json 已是合法 PMDoc v1，直接幂等返回
  if (contentJson && contentJson.trim()) {
    try {
      const parsed = JSON.parse(contentJson) as unknown;
      if (isRecord(parsed) && parsed.schemaVersion === PM_DOC_SCHEMA_VERSION) {
        return parsePmDoc(parsed, { preset: "faq", allowUnknownBlocks: true });
      }
      // 2. 旧 FAQ V2 数组（FaqV2Block[]）
      if (Array.isArray(parsed) && parsed.length > 0) {
        const sorted = [...parsed]
          .filter(isRecord)
          .sort((a, b) => Number(a.sort ?? 0) - Number(b.sort ?? 0));
        const outBlocks: PmDocBlock[] = [];
        let pending: PmDocInline[] = [];

        const flushPending = () => {
          flushInlinesAsParagraphs(pending, outBlocks);
          pending = [];
        };

        for (const item of sorted) {
          if (item.type === "image") {
            flushPending();
            const fileId = typeof item.fileId === "string" ? item.fileId.trim() : "";
            if (!fileId) continue;
            const alt = typeof item.alt === "string" ? item.alt.trim().slice(0, 200) : "";
            outBlocks.push({ type: "image", fileId, alt });
            continue;
          }
          if (item.type === "text") {
            const content = typeof item.content === "string" ? item.content : "";
            if (!content) continue;
            const tone = mapLegacyColorToTone(item.color);
            const action = safeParseActionBinding(item.action);
            if (action) {
              pending.push({
                type: "link",
                text: content.trim().slice(0, 100) || content.slice(0, 100),
                target: { kind: "action", binding: action },
                ...(item.bold === true ? { bold: true } : {}),
                ...(tone ? { tone } : {}),
              });
            } else {
              pending.push({
                type: "text",
                text: content,
                ...(item.bold === true ? { bold: true } : {}),
                ...(item.italic === true ? { italic: true } : {}),
                ...(tone ? { tone } : {}),
              });
            }
            const endWrap = Number(item.end_wrap ?? 0);
            if (endWrap > 0) {
              flushPending();
            }
          }
        }
        flushPending();
        if (outBlocks.length > 0) {
          return parsePmDoc({ schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: outBlocks }, { preset: "faq" });
        }
      }
    } catch {
      // fall through to V1
    }
  }

  // 3. 历史 V1 article blocks_json 或纯 answer_html
  const outBlocks: PmDocBlock[] = [];
  if (blocksJson && blocksJson.trim()) {
    try {
      const article = JSON.parse(blocksJson) as unknown;
      if (isRecord(article) && Array.isArray(article.blocks)) {
        for (const b of article.blocks) {
          if (!isRecord(b)) continue;
          if (b.type === "image" && typeof b.fileId === "string" && b.fileId.trim()) {
            outBlocks.push({
              type: "image",
              fileId: b.fileId.trim(),
              alt: typeof b.alt === "string" ? b.alt.trim().slice(0, 200) : "",
            });
          } else if (b.type === "html" && typeof b.html === "string") {
            for (const para of extractHtmlParagraphs(b.html)) {
              outBlocks.push({ type: "paragraph", inlines: [{ type: "text", text: para.slice(0, 10000) }] });
            }
          }
        }
      }
    } catch {
      // ignore
    }
  }

  if (!outBlocks.length && answerHtml && answerHtml.trim()) {
    for (const para of extractHtmlParagraphs(answerHtml)) {
      outBlocks.push({ type: "paragraph", inlines: [{ type: "text", text: para.slice(0, 10000) }] });
    }
  }

  if (!outBlocks.length) {
    return fallbackTextDoc("暂无回答");
  }
  return parsePmDoc({ schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: outBlocks.slice(0, 80) }, { preset: "faq" });
}

async function migrateAnnouncementsToPmDoc(tx: DbTransaction): Promise<void> {
  const rows = await tx.query<{ id: string; content_json: string }>(
    "SELECT id, content_json FROM announcements ORDER BY id",
  );
  for (const row of rows) {
    let raw: unknown = row.content_json;
    try {
      raw = JSON.parse(row.content_json);
    } catch {
      // keep raw string
    }
    const doc = legacyAnnouncementToPmDoc(raw, "announcement");
    const serialized = serializeStoredPmDoc(doc);
    if (serialized !== row.content_json) {
      await tx.execute("UPDATE announcements SET content_json = ? WHERE id = ?", [serialized, row.id]);
    }
  }
}

async function migrateContactPageToPmDoc(tx: DbTransaction): Promise<void> {
  const row = await tx.queryOne<{ content: string }>(
    "SELECT content FROM content_pages WHERE code = 'contact'",
  );
  if (!row) return;
  let raw: unknown = row.content;
  try {
    raw = JSON.parse(row.content);
  } catch {
    // keep raw string
  }
  const doc = legacyAnnouncementToPmDoc(raw, "contact");
  const serialized = serializeStoredPmDoc(doc);
  if (serialized !== row.content) {
    await tx.execute("UPDATE content_pages SET content = ? WHERE code = 'contact'", [serialized]);
  }
}

async function migrateFaqsToPmDoc(tx: DbTransaction): Promise<void> {
  const rows = await tx.query<{ id: string; content_json: string; blocks_json: string; answer_html: string }>(
    "SELECT id, content_json, blocks_json, answer_html FROM faq_items ORDER BY id",
  );
  for (const row of rows) {
    const doc = legacyFaqToPmDoc(row.content_json, row.blocks_json, row.answer_html);
    const serialized = serializeStoredPmDoc(doc);
    const plain = extractPmDocPlainText(doc);
    const summary = extractPmDocSummary(doc, 200);
    if (serialized !== row.content_json || row.answer_html !== "" || row.blocks_json !== "") {
      await tx.execute(
        "UPDATE faq_items SET content_json = ?, plain_text = ?, answer_summary = ?, answer_html = '', blocks_json = '' WHERE id = ?",
        [serialized, plain, summary, row.id],
      );
    }
  }
}

export async function runPmDocV48DataMigration(tx: DbTransaction): Promise<void> {
  await migrateAnnouncementsToPmDoc(tx);
  await migrateContactPageToPmDoc(tx);
  await migrateFaqsToPmDoc(tx);
}

export async function upgradeSqlitePmDocV48(tx: DbTransaction): Promise<void> {
  await runPmDocV48DataMigration(tx);
}

export async function upgradeMysqlPmDocV48(client: DbClient, fingerprint: string): Promise<void> {
  const version = 48;
  const task = "upgrade-v48-pmdoc-v1-unification";
  const objects = JSON.stringify(["announcements", "content_pages", "faq_items"]);
  const ledger = await client.queryOne<{
    status: string;
    task_id: string;
    fingerprint: string;
    created_objects_json: string;
  }>(
    "SELECT status, task_id, fingerprint, created_objects_json FROM schema_migrations WHERE version = ?",
    [version],
  );
  if (
    ledger &&
    (ledger.task_id !== task ||
      ledger.fingerprint !== fingerprint ||
      ledger.created_objects_json !== objects ||
      !["applying", "failed"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "PMDoc v1 数据迁移账本不匹配");
  }

  if (ledger) {
    await client.execute("UPDATE schema_migrations SET status = 'applying', error_code = NULL WHERE version = ?", [version]);
  } else {
    await client.execute(
      "INSERT INTO schema_migrations(version, fingerprint, status, task_id, created_objects_json, started_at) VALUES(?, ?, ?, ?, ?, ?)",
      [version, fingerprint, "applying", task, objects, Date.now()],
    );
  }

  try {
    await client.transaction(async (tx) => {
      await runPmDocV48DataMigration(tx);
    });
    await client.execute(
      "UPDATE schema_migrations SET status = 'applied', completed_at = ?, error_code = NULL WHERE version = ?",
      [Date.now(), version],
    );
  } catch (error) {
    await client
      .execute("UPDATE schema_migrations SET status = 'failed', error_code = 'DATA_MIGRATION_FAILED' WHERE version = ?", [version])
      .catch(() => undefined);
    throw error;
  }
}
