import {
  extractPmDocFileIds,
  extractPmDocSummary,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  stripPmDocImageUrls,
  type PmDoc,
} from "../shared/pmDoc/protocol";
import type { QaFaqDetail, QaFaqDraft } from "../types/faq";

export const qaPermissions = [
  { value: "commentable", label: "可评论" },
  { value: "readonly", label: "只读" },
] as const;

export function emptyFaqDoc(): PmDoc {
  return { schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: [] };
}

export function createQaFaqDraft(item?: QaFaqDetail, id = item?.id ?? crypto.randomUUID()): QaFaqDraft {
  const doc = item?.content ?? emptyFaqDoc();
  const generatedSummary = extractPmDocSummary(doc, 200);
  return {
    id,
    title: item?.title ?? "",
    content: doc,
    status: item?.status ?? "published",
    permission: item?.permission ?? "commentable",
    askerName: item?.askerName ?? "",
    sortOrder: item?.sortOrder ?? 0,
    answerSummary: item?.answer === generatedSummary ? "" : item?.answer ?? "",
    expectedUpdatedAt: item?.updatedAt,
  };
}

export function buildQaFaqPayload(draft: QaFaqDraft): QaFaqDraft {
  const validated = parsePmDoc(draft.content, { preset: "faq" });
  return {
    ...draft,
    title: draft.title.trim(),
    content: stripPmDocImageUrls(validated),
  };
}

export function canSaveQaFaq(draft: QaFaqDraft): boolean {
  if (!draft.title.trim() || !draft.content.blocks.length) return false;
  try {
    parsePmDoc(draft.content, { preset: "faq" });
    return true;
  } catch {
    return false;
  }
}

export function unusedFaqFiles(draft: QaFaqDraft, reserved: Iterable<string>): string[] {
  const used = new Set(extractPmDocFileIds(draft.content));
  return [...reserved].filter((id) => !used.has(id));
}
