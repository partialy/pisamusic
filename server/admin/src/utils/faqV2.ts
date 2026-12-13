
import { describeAction, parseAction, selectAction, supportsPlatform, type Platform } from "../shared/pmAction/protocol";
import type { QaBlock, QaFaqDetail, QaFaqDraft } from "../types/faq";

export const qaPermissions = [
  { value: "commentable", label: "可评论" },
  { value: "readonly", label: "只读" },
] as const;

export function createQaFaqDraft(item?: QaFaqDetail, id = item?.id ?? crypto.randomUUID()): QaFaqDraft {
  const generatedSummary = [...(item?.content ?? []).map(block => block.type === "text" ? block.content : block.alt)
    .filter(Boolean).join(" ")].slice(0, 200).join("");
  return {
    id, title: item?.title ?? "", content: item?.content ?? [], status: item?.status ?? "published",
    permission: item?.permission ?? "commentable", askerName: item?.askerName ?? "",
    sortOrder: item?.sortOrder ?? 0, answerSummary: item?.answer === generatedSummary ? "" : item?.answer ?? "", expectedUpdatedAt: item?.updatedAt,
  };
}

export function buildQaFaqPayload(draft: QaFaqDraft): QaFaqDraft {
  const content = draft.content.map((block, sort): QaBlock => block.type === "image"
    ? { type: "image", fileId: block.fileId, alt: block.alt, end_wrap: block.end_wrap, sort }
    : { ...block, sort });
  return { ...draft, title: draft.title.trim(), content };
}

export function canSaveQaFaq(draft: QaFaqDraft) {
  return Boolean(draft.title.trim() && draft.content.length &&
    draft.content.every(block => block.type === "text" ? block.content.trim() : block.fileId));
}

export function faqPreviewAction(block: QaBlock, platform: Platform) {
  if (block.type !== "text" || !block.action) return null;
  try {
    const action = parseAction(selectAction(block.action, platform));
    return supportsPlatform(action, platform) ? describeAction(action) : null;
  } catch {
    return null;
  }
}

export function unusedFaqFiles(draft: QaFaqDraft, reserved: Iterable<string>) {
  const used = new Set(draft.content.flatMap(block => block.type === "image" ? [block.fileId] : []));
  return [...reserved].filter(id => !used.has(id));
}
