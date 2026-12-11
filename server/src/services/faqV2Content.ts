
import { Parser } from "htmlparser2";
import { parseBinding, ProtocolError, type ActionBinding } from "../shared/pmAction/protocol";
import { cleanFaqHtml, FaqError, faqId, faqObject, sizeOf, type FaqBlock, type FaqContent } from "./faqContent";

type BlockOrder = { end_wrap: number; sort: number };
export type FaqV2Block = BlockOrder & (
  { type: "text"; content: string; color?: string; bold?: boolean; italic?: boolean; action?: ActionBinding | null } |
  { type: "image"; fileId: string; alt: string; content?: string }
);
export type QaStatus = "published" | "hidden";
export type QaPermission = "commentable" | "readonly";
export const FAQ_V2_MAX_BYTES = 512 * 1024;

export function qaText(value: unknown, label: string, max: number, optional = false): string {
  if (value === undefined && optional) return "";
  if (typeof value !== "string" || value.includes("\0")) throw new FaqError(label + "格式不合法");
  const text = value.trim();
  if ((!optional && !text) || [...text].length > max) throw new FaqError(label + "长度不合法，最多" + max + "字");
  return text;
}

export function normalizeFaqV2Blocks(raw: unknown): FaqV2Block[] {
  if (!Array.isArray(raw) || raw.length < 1 || raw.length > 60) throw new FaqError("答案须包含1至60个内容块");
  if (sizeOf(raw) > FAQ_V2_MAX_BYTES) throw new FaqError("答案内容超过512 KiB", 413);
  const blocks = raw.map((value): FaqV2Block => {
    const block = faqObject(value);
    const image = block.type === "image";
    const wrap = block.end_wrap === undefined ? (image ? 1 : 0) : block.end_wrap;
    if (!Number.isSafeInteger(wrap) || Number(wrap) < 0 || Number(wrap) > 3 || !Number.isSafeInteger(block.sort)) {
      throw new FaqError("内容块排序或换行设置不合法");
    }
    const order = { end_wrap: Number(wrap), sort: Number(block.sort) };
    if (image) return { type: "image", ...order, fileId: faqId(block.fileId), alt: qaText(block.alt, "图片说明", 200, true) };
    if (block.type !== "text") throw new FaqError("不支持的内容块类型");
    qaText(block.content, "文字块", 5000);
    const content = block.content as string;
    if ([...content].length > 5000) throw new FaqError("文字块最多5000字");
    const parsed: FaqV2Block = { type: "text", ...order, content };
    if (block.color !== undefined) {
      if (typeof block.color !== "string" || !/^(?:neutral|primary|info|success|warning|danger|#[\da-f]{3}|#[\da-f]{6})$/i.test(block.color)) {
        throw new FaqError("文字颜色不合法");
      }
      parsed.color = block.color.toLowerCase();
    }
    for (const key of ["bold", "italic"] as const) {
      const flag = block[key];
      if (flag === undefined) continue;
      if (typeof flag !== "boolean") throw new FaqError("文字样式不合法");
      parsed[key] = flag;
    }
    if (block.action !== undefined) {
      try { parsed.action = block.action === null ? null : parseBinding(block.action); }
      catch (error) {
        if (error instanceof ProtocolError) throw new FaqError("答案动作不合法：" + error.message);
        throw error;
      }
    }
    return parsed;
  }).sort((a, b) => a.sort - b.sort);
  if (sizeOf(blocks) > FAQ_V2_MAX_BYTES) throw new FaqError("答案内容超过512 KiB", 413);
  return blocks;
}

export function faqV2Text(blocks: FaqV2Block[]): string {
  return blocks.map(b => b.type === "text" ? b.content : b.alt).filter(Boolean).join(" ");
}
export const summaryOf = (text: string) => [...text].slice(0, 200).join("");
export const faqV2ImageIds = (blocks: FaqV2Block[]) =>
  [...new Set(blocks.flatMap(block => block.type === "image" ? [block.fileId] : []))];

const paragraphTags = new Set(["div", "p", "li", "br", "h1", "h2", "h3", "h4", "h5", "h6", "tr", "td", "th", "blockquote", "pre", "hr"]);
function htmlParagraphs(html: string): string[] {
  const parts: string[] = [];
  const separator = (tag: string) => { if (paragraphTags.has(tag)) parts.push("\n"); };
  const parser = new Parser({ ontext: text => parts.push(text), onopentag: separator, onclosetag: separator });
  parser.end(cleanFaqHtml(html).html);
  return parts.join("").split(/\n+/).map(text => text.replace(/\s+/g, " ").trim()).filter(Boolean);
}

export function convertLegacyFaq(answerHtml: string, article: FaqContent | null): FaqV2Block[] {
  const source: FaqBlock[] = article?.blocks ?? [{ type: "html", html: answerHtml }];
  const blocks: FaqV2Block[] = [];
  for (const block of source) {
    if (block.type === "image") {
      blocks.push({ type: "image", fileId: block.fileId, alt: block.alt, end_wrap: 1, sort: 0 });
      continue;
    }
    for (const paragraph of htmlParagraphs(block.html)) {
      const chars = [...paragraph];
      for (let offset = 0; offset < chars.length; offset += 5000) {
        blocks.push({ type: "text", content: chars.slice(offset, offset + 5000).join(""), end_wrap: 1, sort: 0 });
      }
    }
  }
  const ordered = blocks.map((block, sort) => ({ ...block, sort }));
  if (ordered.length <= 60 && sizeOf(ordered) <= FAQ_V2_MAX_BYTES) return normalizeFaqV2Blocks(ordered);

  // 小段落过多时合并相邻文字，保留原换行与图片位置。
  const compact: FaqV2Block[] = [];
  let pending: string[] = [];
  const flush = () => {
    const chars = [...pending.join("\n")];
    for (let offset = 0; offset < chars.length; offset += 5000) {
      const text = chars.slice(offset, offset + 5000).join("");
      if (text.trim()) compact.push({ type: "text", content: text, end_wrap: offset + 5000 >= chars.length ? 1 : 0, sort: compact.length });
    }
    pending = [];
  };
  for (const block of source) {
    if (block.type === "html") pending.push(...htmlParagraphs(block.html));
    else {
      flush();
      compact.push({ type: "image", fileId: block.fileId, alt: block.alt, end_wrap: 1, sort: compact.length });
    }
  }
  flush();
  if (compact.length <= 60 && sizeOf(compact) <= FAQ_V2_MAX_BYTES) return normalizeFaqV2Blocks(compact);

  // 旧版容量可以超过新版上限。保留全部图片和旧正文，在新版保留可展示的段落。
  const note: FaqV2Block = { type: "text", content: "原答案较长，剩余内容可在旧版常见问题中查看。", end_wrap: 1, sort: 0 };
  let slots = 59 - compact.filter(block => block.type === "image").length;
  let budget = FAQ_V2_MAX_BYTES - sizeOf(compact.filter(block => block.type === "image")) - 2048;
  const bounded = compact.filter(block => {
    if (block.type === "image") return true;
    const bytes = sizeOf(block) + 8;
    if (slots < 1 || budget < bytes) return false;
    slots--;
    budget -= bytes;
    return true;
  });
  return normalizeFaqV2Blocks([...bounded, note].map((block, sort) => ({ ...block, sort })));
}

const escapeHtml = (text: string) => text.replace(/[&<>]/g, char => char === "&" ? "&amp;" : char === "<" ? "&lt;" : "&gt;");
export function legacyFaqProjection(blocks: FaqV2Block[]): { type: "text" | "article"; answerHtml: string; article: FaqContent | null } {
  const projected: FaqBlock[] = [];
  let inline = "";
  const flush = () => {
    if (inline) projected.push({ type: "html", html: inline });
    inline = "";
  };
  for (const block of blocks) {
    if (block.type === "image") {
      flush();
      projected.push({ type: "image", fileId: block.fileId, alt: block.alt });
    } else {
      let html = escapeHtml(block.content).replace(/\r\n?|\n/g, "<br>");
      if (block.italic) html = "<em>" + html + "</em>";
      if (block.bold) html = "<strong>" + html + "</strong>";
      inline += html + "<br>".repeat(block.end_wrap);
    }
  }
  flush();
  if (projected.length === 1 && projected[0]?.type === "html" && sizeOf(projected[0].html) <= 35 * 1024) {
    return { type: "text", answerHtml: projected[0].html, article: null };
  }
  return { type: "article", answerHtml: "", article: { schemaVersion: 1, blocks: projected } };
}
