import type { FaqBatchDraft } from "../types/faq";
import { FAQ_IMPORT_MAX_ITEMS, faqDraftError, newFaqBatchDraft, textToFaqPmDoc } from "./faqBatch";

export const FAQ_MARKDOWN_MAX_BYTES = 5 * 1024 * 1024;
export type FaqImportIssue = { blockIndex: number; startLine: number; endLine: number; errorLine: number; message: string };
export type FaqImportResult = { candidateCount: number; items: FaqBatchDraft[]; issues: FaqImportIssue[]; warnings: string[] };

const boundary = /^[ \t]*---[ \t]*$/;
const openFence = /^[ \t]*```(?:html|text|markdown)?[ \t]*$/i;
const closeFence = /^[ \t]*```[ \t]*$/;
const heading = /^[ \t]*##[ \t]+([0-9]+)\.[ \t]+(.+?)[ \t]*$/;
const blank = (line: string) => line.trim() === "";
type Candidate = { start: number; end: number; opened: boolean; closed: boolean };

function stripHtmlTagsToPlain(raw: string): string {
  return raw
    .replace(/<(?:br|\/p|\/div|\/li|\/h[1-6]|\/blockquote)\s*\/?>/gi, "\n")
    .replace(/<[^>]+>/g, "")
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'");
}

export function parseFaqMarkdown(text: string): FaqImportResult {
  const lines = text.replace(/^\uFEFF/, "").replace(/\r\n/g, "\n").split("\n");
  const blocks: Candidate[] = [];
  let start = 0;
  let opened = false;
  function add(end: number, closed: boolean) {
    let first = start;
    let last = end;
    while (first <= last && blank(lines[first]!)) first++;
    while (last >= first && blank(lines[last]!)) last--;
    if (first > last) return;
    blocks.push({ start: first, end: last, opened, closed });
    if (blocks.length > FAQ_IMPORT_MAX_ITEMS) throw new Error("单个文件最多包含99个问题（含格式异常的问题）");
  }
  for (let i = 0; i < lines.length; i++) {
    if (boundary.test(lines[i]!)) {
      add(i - 1, true);
      start = i + 1;
      opened = true;
    }
  }
  add(lines.length - 1, false);
  const result: FaqImportResult = { candidateCount: blocks.length, items: [], issues: [], warnings: [] };
  const numbers = new Set<number>();
  const titles = new Set<string>();
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i]!;
    const blockIndex = i + 1;
    const issue = (line: number, message: string) =>
      result.issues.push({ blockIndex, startLine: b.start + 1, endLine: b.end + 1, errorLine: line + 1, message });
    if (!b.opened) { issue(b.start, "缺少问题开头的 --- 分隔线"); continue; }
    if (!b.closed) { issue(b.end, "缺少问题结尾的 --- 分隔线"); continue; }
    const match = heading.exec(lines[b.start]!);
    if (!match) { issue(b.start, "标题必须为「## 序号. 标题」"); continue; }
    const sortOrder = Number(match[1]);
    const title = match[2]!.trim();
    if (!Number.isSafeInteger(sortOrder) || sortOrder < 1) { issue(b.start, "标题序号必须为正安全整数"); continue; }
    if (!title || title.length > 200) { issue(b.start, "标题须为1至200字符"); continue; }

    let cursor = b.start + 1;
    while (cursor <= b.end && blank(lines[cursor]!)) cursor++;
    if (cursor > b.end) { issue(b.end, "正文内容为空"); continue; }

    let rawBody = "";
    if (openFence.test(lines[cursor]!)) {
      const bodyStart = cursor + 1;
      cursor = bodyStart;
      while (cursor <= b.end && !closeFence.test(lines[cursor]!)) cursor++;
      if (cursor > b.end) { issue(b.end, "代码块缺少结束围栏"); continue; }
      const bodyEnd = cursor - 1;
      const invalidFence = lines.slice(bodyStart, cursor).findIndex((line) => /^[ \t]*```/.test(line));
      if (invalidFence >= 0) { issue(bodyStart + invalidFence, "正文中存在额外或异常代码围栏"); continue; }
      rawBody = stripHtmlTagsToPlain(lines.slice(bodyStart, bodyEnd + 1).join("\n"));
    } else {
      rawBody = lines.slice(cursor, b.end + 1).join("\n");
    }

    const content = textToFaqPmDoc(rawBody);
    const draft = newFaqBatchDraft({ title, sortOrder, content });
    const invalid = faqDraftError(draft);
    if (invalid) { issue(b.start + 1, invalid); continue; }
    if (numbers.has(sortOrder)) result.warnings.push(`第 ${blockIndex} 个问题（第 ${b.start + 1} 行）序号重复，请核对排序。`);
    if (titles.has(title)) result.warnings.push(`第 ${blockIndex} 个问题（第 ${b.start + 1} 行）标题重复，请核对。`);
    numbers.add(sortOrder);
    titles.add(title);
    result.items.push(draft);
  }
  return result;
}

export async function readFaqMarkdownFile(file: Pick<File, "name" | "size" | "arrayBuffer">): Promise<FaqImportResult> {
  if (!/\.md$/i.test(file.name)) throw new Error("请选择 .md 格式文件");
  if (file.size > FAQ_MARKDOWN_MAX_BYTES) throw new Error("Markdown 文件不得超过5 MiB");
  const bytes = await file.arrayBuffer();
  if (bytes.byteLength > FAQ_MARKDOWN_MAX_BYTES) throw new Error("Markdown 文件不得超过5 MiB");
  let text: string;
  try {
    text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    throw new Error("文件不是有效的 UTF-8 编码");
  }
  const result = parseFaqMarkdown(text);
  if (!result.candidateCount) throw new Error("文件中没有可识别的问题");
  return result;
}
