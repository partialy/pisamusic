import {
  extractPmDocFileIds,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  type PmDoc,
} from "../shared/pmDoc/protocol";
import type { FaqBatchDraft, FaqBatchResult, FaqBatchRow } from "../types/faq";

export const FAQ_BATCH_MAX_ITEMS = 5;
export const FAQ_IMPORT_MAX_ITEMS = 99;
export const FAQ_BATCH_MAX_BYTES = 512 * 1024;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function textToFaqPmDoc(rawText: string): PmDoc {
  const lines = rawText
    .replace(/\r\n/g, "\n")
    .split(/\n+/)
    .map((line) => line.trim())
    .filter(Boolean);
  return {
    schemaVersion: PM_DOC_SCHEMA_VERSION,
    blocks: lines.map((line) => ({
      type: "paragraph",
      inlines: [{ type: "text", text: line }],
    })),
  };
}

export function newFaqBatchDraft(
  fields: Partial<Pick<FaqBatchDraft, "title" | "content" | "sortOrder" | "visible">> = {},
): FaqBatchDraft {
  return {
    id: crypto.randomUUID(),
    title: "",
    content: { schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: [] },
    sortOrder: 0,
    visible: true,
    ...fields,
  };
}

export function faqDraftError(draft: FaqBatchDraft): string {
  if (!UUID.test(draft.id)) return "问题标识不合法";
  if (!draft.title.trim() || draft.title.trim().length > 200) return "标题须为1至200字符";
  if (!Number.isSafeInteger(draft.sortOrder) || typeof draft.visible !== "boolean") return "排序或显示状态不合法";
  try {
    const parsed = parsePmDoc(draft.content, { preset: "faq" });
    if (extractPmDocFileIds(parsed).length > 0) return "批量添加不支持包含图片";
  } catch (err) {
    return err instanceof Error ? err.message : "正文内容不合法";
  }
  return "";
}

export function batchBytes(items: FaqBatchDraft[]): number {
  return new TextEncoder().encode(JSON.stringify({ items, verifyOnlyIds: items.map((item) => item.id) })).byteLength;
}

export function splitFaqBatches(items: FaqBatchDraft[], maxItems = FAQ_BATCH_MAX_ITEMS): FaqBatchDraft[][] {
  if (!Number.isInteger(maxItems) || maxItems < 1 || maxItems > FAQ_BATCH_MAX_ITEMS) throw new Error("批次大小不合法");
  const batches: FaqBatchDraft[][] = [];
  let current: FaqBatchDraft[] = [];
  for (const item of items) {
    if (batchBytes([item]) > FAQ_BATCH_MAX_BYTES) throw new Error("单条问题超过请求大小限制");
    if (current.length && (current.length >= maxItems || batchBytes([...current, item]) > FAQ_BATCH_MAX_BYTES)) {
      batches.push(current);
      current = [];
    }
    current.push(item);
  }
  if (current.length) batches.push(current);
  return batches;
}

export function applyFaqBatchResult(rows: FaqBatchRow[], items: FaqBatchDraft[], result: FaqBatchResult): FaqBatchRow[] {
  if (!result || !Array.isArray(result.results) || result.total !== items.length || result.results.length !== items.length) {
    throw new Error("批量响应不完整");
  }
  const map = new Map<string, FaqBatchResult["results"][number]>();
  for (const entry of result.results) {
    if (!entry || !Number.isInteger(entry.index) || items[entry.index]?.id !== entry.id || map.has(entry.id)) {
      throw new Error("批量响应与请求不一致");
    }
    if (entry.status === "failed") {
      if (!Number.isInteger(entry.code) || typeof entry.message !== "string") throw new Error("批量错误响应不合法");
    } else if (!["created", "already_saved"].includes(entry.status) || !Number.isSafeInteger(entry.updatedAt)) {
      throw new Error("批量响应状态不合法");
    }
    map.set(entry.id, entry);
  }
  const succeeded = result.results.filter((r) => r.status !== "failed").length;
  if (result.succeeded !== succeeded || result.failed !== items.length - succeeded) throw new Error("批量响应统计不一致");
  return rows.map((row) => {
    const entry = map.get(row.draft.id);
    if (!entry) return row;
    if (entry.status !== "failed") return { ...row, status: "saved", message: "" };
    return {
      ...row,
      status: entry.code >= 500 ? "uncertain" : entry.code === 409 ? "conflict" : "failed",
      message: entry.message,
    };
  });
}

export type FaqBatchSession = { mode: "manual" | "import"; rows: FaqBatchRow[] };
const SESSION_KEY = "pisa-admin-faq-batch-v2-pmdoc";
function installationId() {
  return sessionStorage.getItem("pisa-admin-installation");
}
export function storeFaqBatchSession(session: FaqBatchSession): boolean {
  try {
    const installation = installationId();
    if (!installation) return false;
    sessionStorage.setItem(SESSION_KEY, JSON.stringify({ ...session, installation }));
    return true;
  } catch {
    return false;
  }
}
export function clearFaqBatchSession() {
  try {
    sessionStorage.removeItem(SESSION_KEY);
  } catch {
    /* 浏览器禁用存储 */
  }
}
export function readFaqBatchSession(): FaqBatchSession | null {
  try {
    const raw = sessionStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const value = JSON.parse(raw) as FaqBatchSession & { installation?: string };
    if (!value.installation || value.installation !== installationId()) {
      clearFaqBatchSession();
      return null;
    }
    if (!["manual", "import"].includes(value.mode) || !Array.isArray(value.rows) || value.rows.length < 1 || value.rows.length > (value.mode === "manual" ? 5 : 99)) {
      return null;
    }
    const ids = new Set<string>();
    for (const row of value.rows) {
      const d = row.draft;
      if (
        !d ||
        !UUID.test(d.id) ||
        ids.has(d.id) ||
        typeof d.title !== "string" ||
        !d.content ||
        d.content.schemaVersion !== PM_DOC_SCHEMA_VERSION ||
        !Array.isArray(d.content.blocks) ||
        typeof d.visible !== "boolean" ||
        !Number.isSafeInteger(d.sortOrder) ||
        !["pending", "failed", "uncertain", "conflict", "saved"].includes(row.status) ||
        typeof row.message !== "string"
      ) {
        return null;
      }
      ids.add(d.id);
    }
    return value;
  } catch {
    return null;
  }
}
