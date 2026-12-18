// Generated from shared/pm-doc/schema.json; do not edit generated copies.
import { parseBinding, ProtocolError, type ActionBinding } from "../../action/protocol";

export const pmDocSchema = {
  "schemaVersion": 1,
  "tones": {
    "brand": {
      "label": "品牌蓝"
    },
    "emerald": {
      "label": "翡翠绿"
    },
    "amber": {
      "label": "琥珀橙"
    },
    "violet": {
      "label": "丁香紫"
    },
    "rose": {
      "label": "珊瑚红"
    },
    "muted": {
      "label": "次要灰"
    }
  },
  "cardTones": [
    "brand",
    "emerald",
    "amber",
    "violet",
    "rose"
  ],
  "blocks": {
    "paragraph": {
      "label": "正文段落",
      "core": true
    },
    "image": {
      "label": "图片",
      "core": true
    },
    "heading": {
      "label": "小标题",
      "core": false
    },
    "list": {
      "label": "要点列表",
      "core": false
    },
    "callout": {
      "label": "提示卡片",
      "core": false
    },
    "kv_card": {
      "label": "摘要信息卡",
      "core": false
    },
    "action_bar": {
      "label": "跳转按钮",
      "core": false
    },
    "divider": {
      "label": "分割线",
      "core": false
    }
  },
  "presets": {
    "announcement": {
      "label": "系统公告",
      "blocks": [
        "paragraph",
        "image",
        "heading",
        "list",
        "callout",
        "action_bar",
        "divider"
      ],
      "maxBlocks": 100,
      "maxBytes": 262144,
      "maxTextLength": 50000,
      "maxBlockTextLength": 10000
    },
    "contact": {
      "label": "联系我们",
      "blocks": [
        "paragraph",
        "image",
        "heading",
        "list",
        "callout",
        "action_bar",
        "divider"
      ],
      "maxBlocks": 60,
      "maxBytes": 131072,
      "maxTextLength": 20000,
      "maxBlockTextLength": 5000
    },
    "faq": {
      "label": "常见问题",
      "blocks": [
        "paragraph",
        "image",
        "heading",
        "list",
        "callout",
        "divider"
      ],
      "maxBlocks": 80,
      "maxBytes": 262144,
      "maxTextLength": 50000,
      "maxBlockTextLength": 10000
    },
    "notification": {
      "label": "站内通知",
      "blocks": [
        "paragraph",
        "image",
        "heading",
        "list",
        "callout",
        "kv_card",
        "action_bar",
        "divider"
      ],
      "maxBlocks": 50,
      "maxBytes": 65536,
      "maxTextLength": 10000,
      "maxBlockTextLength": 4000
    }
  },
  "limits": {
    "maxInlinesPerParagraph": 200,
    "maxListItems": 50,
    "maxKvItems": 20,
    "maxActionsPerBar": 4,
    "maxLabelLength": 100,
    "maxAltLength": 200,
    "maxFileIdLength": 120,
    "maxHeadingLength": 200,
    "maxUrlLength": 2048
  },
  "errors": [
    "INVALID_DOCUMENT",
    "UNSUPPORTED_VERSION",
    "UNSUPPORTED_BLOCK",
    "INVALID_BLOCK",
    "INVALID_INLINE",
    "INVALID_TONE",
    "INVALID_LINK",
    "INVALID_ACTION",
    "PAYLOAD_TOO_LARGE",
    "EMPTY_DOCUMENT"
  ]
} as const;

export const PM_DOC_SCHEMA_VERSION = pmDocSchema.schemaVersion;

export type PmDocTone = keyof typeof pmDocSchema.tones;
export type PmDocCardTone = (typeof pmDocSchema.cardTones)[number];
export type PmDocBlockType = keyof typeof pmDocSchema.blocks;
export type PmDocPreset = keyof typeof pmDocSchema.presets;
export type PmDocErrorCode = (typeof pmDocSchema.errors)[number];

export type PmDocLinkTarget =
  | { kind: "action"; binding: ActionBinding }
  | { kind: "external"; url: string };

export type PmDocTextInline = {
  type: "text";
  text: string;
  bold?: boolean;
  italic?: boolean;
  tone?: PmDocTone;
};

export type PmDocLinkInline = {
  type: "link";
  text: string;
  target: PmDocLinkTarget;
  bold?: boolean;
  tone?: PmDocTone;
};

export type PmDocInline = PmDocTextInline | PmDocLinkInline;

export type PmDocParagraphBlock = {
  type: "paragraph";
  inlines: PmDocInline[];
};

export type PmDocImageBlock = {
  type: "image";
  fileId: string;
  alt: string;
  url?: string;
  aspectRatio?: number;
};

export type PmDocHeadingBlock = {
  type: "heading";
  level: 2 | 3;
  text: string;
};

export type PmDocListBlock = {
  type: "list";
  ordered?: boolean;
  items: PmDocInline[][];
};

export type PmDocCalloutAction = {
  label: string;
  binding: ActionBinding;
};

export type PmDocCalloutBlock = {
  type: "callout";
  tone: PmDocCardTone;
  text: string;
  action?: PmDocCalloutAction | null;
};

export type PmDocKvItem = {
  label: string;
  value: string;
  accent?: boolean;
};

export type PmDocKvCardBlock = {
  type: "kv_card";
  tone: PmDocCardTone;
  items: PmDocKvItem[];
};

export type PmDocActionItem = {
  label: string;
  binding: ActionBinding;
};

export type PmDocActionBarBlock = {
  type: "action_bar";
  actions: PmDocActionItem[];
};

export type PmDocDividerBlock = {
  type: "divider";
};

export type PmDocBlock =
  | PmDocParagraphBlock
  | PmDocImageBlock
  | PmDocHeadingBlock
  | PmDocListBlock
  | PmDocCalloutBlock
  | PmDocKvCardBlock
  | PmDocActionBarBlock
  | PmDocDividerBlock;

export type PmDoc = {
  schemaVersion: typeof PM_DOC_SCHEMA_VERSION;
  blocks: PmDocBlock[];
};

export class PmDocValidationError extends Error {
  readonly code: PmDocErrorCode;
  readonly status: number;

  constructor(code: PmDocErrorCode, message: string, status = 400) {
    super(message);
    this.name = "PmDocValidationError";
    this.code = code;
    this.status = status;
  }
}

const own = (obj: object, key: string): boolean => Object.prototype.hasOwnProperty.call(obj, key);
const isRecord = (v: unknown): v is Record<string, unknown> => !!v && typeof v === "object" && !Array.isArray(v);
const byteSize = (v: unknown): number => new TextEncoder().encode(JSON.stringify(v)).length;
const charLen = (s: string): number => Array.from(s).length;

export function isPmDocTone(value: unknown): value is PmDocTone {
  return typeof value === "string" && own(pmDocSchema.tones, value);
}

export function isPmDocCardTone(value: unknown): value is PmDocCardTone {
  return typeof value === "string" && (pmDocSchema.cardTones as readonly string[]).includes(value);
}

export function isSafeHttpsUrl(value: string): boolean {
  if (!/^https:\/\/[^/?#]+/i.test(value) || /[\\\u0000-\u0020\u007f]/.test(value)) return false;
  if (charLen(value) > pmDocSchema.limits.maxUrlLength) return false;
  try {
    const parsed = new URL(value);
    return (
      parsed.protocol === "https:" &&
      Boolean(parsed.hostname) &&
      !parsed.username &&
      !parsed.password &&
      !/^https:\/\/[^/?#]*@/i.test(value)
    );
  } catch {
    return false;
  }
}

function assertKnownKeys(obj: Record<string, unknown>, allowed: readonly string[], code: PmDocErrorCode, field: string): void {
  for (const key of Object.keys(obj)) {
    if (!allowed.includes(key)) {
      throw new PmDocValidationError(code, `${field}包含不支持的字段：${key}`);
    }
  }
}

function parseActionSafe(raw: unknown, field: string): ActionBinding {
  try {
    return parseBinding(raw);
  } catch (err) {
    const msg = err instanceof ProtocolError ? err.message : "动作格式不合法";
    throw new PmDocValidationError("INVALID_ACTION", `${field}不合法：${msg}`);
  }
}

function parseNonEmptyText(value: unknown, field: string, maxLen: number, trim = true): string {
  if (typeof value !== "string" || value.includes("\0")) {
    throw new PmDocValidationError("INVALID_INLINE", `${field}必须是有效文本`);
  }
  const result = trim ? value.trim() : value;
  if (!result.trim()) {
    throw new PmDocValidationError("INVALID_INLINE", `${field}不能为空`);
  }
  if (charLen(result) > maxLen) {
    throw new PmDocValidationError("INVALID_INLINE", `${field}不能超过 ${maxLen} 个字符`);
  }
  return result;
}

function parseOptionalBool(value: unknown, field: string): boolean | undefined {
  if (value === undefined) return undefined;
  if (typeof value !== "boolean") {
    throw new PmDocValidationError("INVALID_INLINE", `${field}必须是布尔值`);
  }
  return value ? true : undefined;
}

function parseOptionalTone(value: unknown, field: string): PmDocTone | undefined {
  if (value === undefined || value === null || value === "") return undefined;
  if (!isPmDocTone(value)) {
    throw new PmDocValidationError("INVALID_TONE", `${field}颜色不受支持`);
  }
  return value;
}

function parseInline(raw: unknown, field: string, maxTextLen: number): PmDocInline {
  if (!isRecord(raw)) {
    throw new PmDocValidationError("INVALID_INLINE", `${field}必须是对象`);
  }
  if (raw.type === "text") {
    assertKnownKeys(raw, ["type", "text", "bold", "italic", "tone"], "INVALID_INLINE", field);
    if (typeof raw.text !== "string" || raw.text.includes("\0") || raw.text.length === 0) {
      throw new PmDocValidationError("INVALID_INLINE", `${field}文本不能为空`);
    }
    if (charLen(raw.text) > maxTextLen) {
      throw new PmDocValidationError("INVALID_INLINE", `${field}文本不能超过 ${maxTextLen} 个字符`);
    }
    const bold = parseOptionalBool(raw.bold, `${field}加粗`);
    const italic = parseOptionalBool(raw.italic, `${field}斜体`);
    const tone = parseOptionalTone(raw.tone, field);
    return {
      type: "text",
      text: raw.text,
      ...(bold ? { bold: true } : {}),
      ...(italic ? { italic: true } : {}),
      ...(tone ? { tone } : {}),
    };
  }
  if (raw.type === "link") {
    assertKnownKeys(raw, ["type", "text", "target", "bold", "tone"], "INVALID_LINK", field);
    const text = parseNonEmptyText(raw.text, `${field}链接文案`, pmDocSchema.limits.maxLabelLength, false);
    if (!isRecord(raw.target)) {
      throw new PmDocValidationError("INVALID_LINK", `${field}缺少链接目标`);
    }
    let target: PmDocLinkTarget;
    if (raw.target.kind === "action") {
      assertKnownKeys(raw.target, ["kind", "binding"], "INVALID_LINK", `${field}动作目标`);
      target = { kind: "action", binding: parseActionSafe(raw.target.binding, `${field}动作`) };
    } else if (raw.target.kind === "external") {
      assertKnownKeys(raw.target, ["kind", "url"], "INVALID_LINK", `${field}外链目标`);
      if (typeof raw.target.url !== "string" || !isSafeHttpsUrl(raw.target.url.trim())) {
        throw new PmDocValidationError("INVALID_LINK", `${field}外部链接仅允许有效的 HTTPS 地址`);
      }
      target = { kind: "external", url: raw.target.url.trim() };
    } else {
      throw new PmDocValidationError("INVALID_LINK", `${field}链接目标类型不受支持`);
    }
    const bold = parseOptionalBool(raw.bold, `${field}加粗`);
    const tone = parseOptionalTone(raw.tone, field);
    return {
      type: "link",
      text,
      target,
      ...(bold ? { bold: true } : {}),
      ...(tone ? { tone } : {}),
    };
  }
  throw new PmDocValidationError("INVALID_INLINE", `${field}包含不支持的行内类型`);
}

function mergeAdjacentTextInlines(inlines: PmDocInline[]): PmDocInline[] {
  const merged: PmDocInline[] = [];
  for (const item of inlines) {
    const prev = merged[merged.length - 1];
    if (
      prev &&
      prev.type === "text" &&
      item.type === "text" &&
      Boolean(prev.bold) === Boolean(item.bold) &&
      Boolean(prev.italic) === Boolean(item.italic) &&
      (prev.tone ?? "") === (item.tone ?? "")
    ) {
      prev.text += item.text;
    } else {
      merged.push({ ...item });
    }
  }
  return merged;
}

function parseInlinesArray(raw: unknown, field: string, maxBlockTextLen: number): { inlines: PmDocInline[]; textLen: number } {
  if (!Array.isArray(raw) || raw.length === 0 || raw.length > pmDocSchema.limits.maxInlinesPerParagraph) {
    throw new PmDocValidationError("INVALID_BLOCK", `${field}需包含 1 至 ${pmDocSchema.limits.maxInlinesPerParagraph} 个行内片段`);
  }
  let total = 0;
  const parsed = raw.map((item, idx) => {
    const node = parseInline(item, `${field}第 ${idx + 1} 段文本`, maxBlockTextLen);
    total += charLen(node.text);
    return node;
  });
  if (total > maxBlockTextLen) {
    throw new PmDocValidationError("INVALID_BLOCK", `${field}总字数不能超过 ${maxBlockTextLen}`);
  }
  const merged = mergeAdjacentTextInlines(parsed);
  if (!merged.some((item) => item.text.trim().length > 0)) {
    throw new PmDocValidationError("INVALID_BLOCK", `${field}不能为空白内容`);
  }
  return { inlines: merged, textLen: total };
}

export type ParsePmDocOptions = {
  preset?: PmDocPreset;
  allowUnknownBlocks?: boolean;
};

export function parsePmDoc(raw: unknown, options: ParsePmDocOptions = {}): PmDoc {
  if (!isRecord(raw)) {
    throw new PmDocValidationError("INVALID_DOCUMENT", "文档格式必须是 JSON 对象");
  }
  assertKnownKeys(raw, ["schemaVersion", "blocks"], "INVALID_DOCUMENT", "文档");
  if (raw.schemaVersion !== PM_DOC_SCHEMA_VERSION) {
    throw new PmDocValidationError("UNSUPPORTED_VERSION", `不支持的文档协议版本：${String(raw.schemaVersion)}`);
  }

  const presetDef = options.preset ? pmDocSchema.presets[options.preset] : null;
  const allowedBlocks: readonly string[] = presetDef ? presetDef.blocks : Object.keys(pmDocSchema.blocks);
  const maxBlocks = presetDef ? presetDef.maxBlocks : 100;
  const maxBytes = presetDef ? presetDef.maxBytes : 262144;
  const maxTextLength = presetDef ? presetDef.maxTextLength : 50000;
  const maxBlockTextLength = presetDef ? presetDef.maxBlockTextLength : 10000;

  if (byteSize(raw) > maxBytes) {
    throw new PmDocValidationError("PAYLOAD_TOO_LARGE", `文档体积超过上限 (${Math.floor(maxBytes / 1024)} KiB)`, 413);
  }
  if (!Array.isArray(raw.blocks) || raw.blocks.length === 0) {
    throw new PmDocValidationError("EMPTY_DOCUMENT", "文档至少需要包含 1 个内容块");
  }
  if (raw.blocks.length > maxBlocks) {
    throw new PmDocValidationError("INVALID_DOCUMENT", `内容块数量不能超过 ${maxBlocks} 个`);
  }

  const blocks: PmDocBlock[] = [];
  let totalTextChars = 0;

  for (let i = 0; i < raw.blocks.length; i++) {
    const rawBlock = raw.blocks[i];
    const field = `第 ${i + 1} 个内容块`;
    if (!isRecord(rawBlock) || typeof rawBlock.type !== "string") {
      throw new PmDocValidationError("INVALID_BLOCK", `${field}格式不合法`);
    }
    if (!allowedBlocks.includes(rawBlock.type)) {
      if (options.allowUnknownBlocks && !own(pmDocSchema.blocks, rawBlock.type)) {
        continue;
      }
      throw new PmDocValidationError("UNSUPPORTED_BLOCK", `${field}类型不受当前场景支持：${rawBlock.type}`);
    }

    if (rawBlock.type === "paragraph") {
      assertKnownKeys(rawBlock, ["type", "inlines"], "INVALID_BLOCK", field);
      const { inlines, textLen } = parseInlinesArray(rawBlock.inlines, field, maxBlockTextLength);
      totalTextChars += textLen;
      blocks.push({ type: "paragraph", inlines });
      continue;
    }

    if (rawBlock.type === "image") {
      assertKnownKeys(rawBlock, ["type", "fileId", "alt", "url", "aspectRatio"], "INVALID_BLOCK", field);
      const fileId = parseNonEmptyText(rawBlock.fileId, `${field}图片文件 ID`, pmDocSchema.limits.maxFileIdLength);
      const alt =
        rawBlock.alt === undefined
          ? ""
          : typeof rawBlock.alt === "string" && !rawBlock.alt.includes("\0") && charLen(rawBlock.alt.trim()) <= pmDocSchema.limits.maxAltLength
            ? rawBlock.alt.trim()
            : (() => { throw new PmDocValidationError("INVALID_BLOCK", `${field}图片说明不能超过 ${pmDocSchema.limits.maxAltLength} 字`); })();
      let url: string | undefined;
      if (rawBlock.url !== undefined && rawBlock.url !== "") {
        if (typeof rawBlock.url !== "string" || !isSafeHttpsUrl(rawBlock.url.trim())) {
          throw new PmDocValidationError("INVALID_BLOCK", `${field}图片地址必须是有效 HTTPS URL`);
        }
        url = rawBlock.url.trim();
      }
      let aspectRatio: number | undefined;
      if (rawBlock.aspectRatio !== undefined) {
        if (typeof rawBlock.aspectRatio !== "number" || !Number.isFinite(rawBlock.aspectRatio) || rawBlock.aspectRatio <= 0.1 || rawBlock.aspectRatio > 10) {
          throw new PmDocValidationError("INVALID_BLOCK", `${field}图片宽高比无效`);
        }
        aspectRatio = Number(rawBlock.aspectRatio.toFixed(4));
      }
      totalTextChars += charLen(alt);
      blocks.push({
        type: "image",
        fileId,
        alt,
        ...(url ? { url } : {}),
        ...(aspectRatio !== undefined ? { aspectRatio } : {}),
      });
      continue;
    }

    if (rawBlock.type === "heading") {
      assertKnownKeys(rawBlock, ["type", "level", "text"], "INVALID_BLOCK", field);
      const level = rawBlock.level === undefined ? 3 : rawBlock.level;
      if (level !== 2 && level !== 3) {
        throw new PmDocValidationError("INVALID_BLOCK", `${field}标题级别仅支持 2 或 3`);
      }
      const text = parseNonEmptyText(rawBlock.text, `${field}小标题`, pmDocSchema.limits.maxHeadingLength);
      totalTextChars += charLen(text);
      blocks.push({ type: "heading", level, text });
      continue;
    }

    if (rawBlock.type === "list") {
      assertKnownKeys(rawBlock, ["type", "ordered", "items"], "INVALID_BLOCK", field);
      const ordered = parseOptionalBool(rawBlock.ordered, `${field}有序列表`);
      if (!Array.isArray(rawBlock.items) || rawBlock.items.length === 0 || rawBlock.items.length > pmDocSchema.limits.maxListItems) {
        throw new PmDocValidationError("INVALID_BLOCK", `${field}需包含 1 至 ${pmDocSchema.limits.maxListItems} 项`);
      }
      const items: PmDocInline[][] = [];
      for (let j = 0; j < rawBlock.items.length; j++) {
        const res = parseInlinesArray(rawBlock.items[j], `${field}第 ${j + 1} 项`, maxBlockTextLength);
        totalTextChars += res.textLen;
        items.push(res.inlines);
      }
      blocks.push({ type: "list", ...(ordered ? { ordered: true } : {}), items });
      continue;
    }

    if (rawBlock.type === "callout") {
      assertKnownKeys(rawBlock, ["type", "tone", "text", "action"], "INVALID_BLOCK", field);
      if (!isPmDocCardTone(rawBlock.tone)) {
        throw new PmDocValidationError("INVALID_TONE", `${field}提示卡片颜色不受支持`);
      }
      const text = parseNonEmptyText(rawBlock.text, `${field}提示文案`, maxBlockTextLength);
      let action: PmDocCalloutAction | null | undefined;
      if (rawBlock.action !== undefined && rawBlock.action !== null) {
        if (!isRecord(rawBlock.action)) {
          throw new PmDocValidationError("INVALID_ACTION", `${field}卡片动作格式不合法`);
        }
        assertKnownKeys(rawBlock.action, ["label", "binding"], "INVALID_ACTION", `${field}卡片动作`);
        action = {
          label: parseNonEmptyText(rawBlock.action.label, `${field}动作按钮文案`, pmDocSchema.limits.maxLabelLength),
          binding: parseActionSafe(rawBlock.action.binding, `${field}卡片动作`),
        };
      }
      totalTextChars += charLen(text);
      blocks.push({
        type: "callout",
        tone: rawBlock.tone,
        text,
        ...(action ? { action } : {}),
      });
      continue;
    }

    if (rawBlock.type === "kv_card") {
      assertKnownKeys(rawBlock, ["type", "tone", "items"], "INVALID_BLOCK", field);
      if (!isPmDocCardTone(rawBlock.tone)) {
        throw new PmDocValidationError("INVALID_TONE", `${field}摘要卡颜色不受支持`);
      }
      if (!Array.isArray(rawBlock.items) || rawBlock.items.length === 0 || rawBlock.items.length > pmDocSchema.limits.maxKvItems) {
        throw new PmDocValidationError("INVALID_BLOCK", `${field}需包含 1 至 ${pmDocSchema.limits.maxKvItems} 行`);
      }
      const items: PmDocKvItem[] = rawBlock.items.map((item, j) => {
        if (!isRecord(item)) throw new PmDocValidationError("INVALID_BLOCK", `${field}第 ${j + 1} 行格式不合法`);
        assertKnownKeys(item, ["label", "value", "accent"], "INVALID_BLOCK", `${field}第 ${j + 1} 行`);
        const label = parseNonEmptyText(item.label, `${field}第 ${j + 1} 行名称`, pmDocSchema.limits.maxLabelLength);
        const value = parseNonEmptyText(item.value, `${field}第 ${j + 1} 行内容`, pmDocSchema.limits.maxLabelLength * 2);
        const accent = parseOptionalBool(item.accent, `${field}高亮`);
        totalTextChars += charLen(label) + charLen(value);
        return { label, value, ...(accent ? { accent: true } : {}) };
      });
      blocks.push({ type: "kv_card", tone: rawBlock.tone, items });
      continue;
    }

    if (rawBlock.type === "action_bar") {
      assertKnownKeys(rawBlock, ["type", "actions"], "INVALID_BLOCK", field);
      if (!Array.isArray(rawBlock.actions) || rawBlock.actions.length === 0 || rawBlock.actions.length > pmDocSchema.limits.maxActionsPerBar) {
        throw new PmDocValidationError("INVALID_BLOCK", `${field}需包含 1 至 ${pmDocSchema.limits.maxActionsPerBar} 个动作按钮`);
      }
      const actions: PmDocActionItem[] = rawBlock.actions.map((item, j) => {
        if (!isRecord(item)) throw new PmDocValidationError("INVALID_ACTION", `${field}第 ${j + 1} 个动作格式不合法`);
        assertKnownKeys(item, ["label", "binding"], "INVALID_ACTION", `${field}第 ${j + 1} 个动作`);
        const label = parseNonEmptyText(item.label, `${field}按钮文案`, pmDocSchema.limits.maxLabelLength);
        const binding = parseActionSafe(item.binding, `${field}第 ${j + 1} 个动作`);
        totalTextChars += charLen(label);
        return { label, binding };
      });
      blocks.push({ type: "action_bar", actions });
      continue;
    }

    if (rawBlock.type === "divider") {
      assertKnownKeys(rawBlock, ["type"], "INVALID_BLOCK", field);
      blocks.push({ type: "divider" });
      continue;
    }
  }

  if (blocks.length === 0) {
    throw new PmDocValidationError("EMPTY_DOCUMENT", "文档没有可展示的内容块");
  }
  if (totalTextChars > maxTextLength) {
    throw new PmDocValidationError("PAYLOAD_TOO_LARGE", `文档正文总字数不能超过 ${maxTextLength}`, 413);
  }

  const doc: PmDoc = { schemaVersion: PM_DOC_SCHEMA_VERSION, blocks };
  if (byteSize(doc) > maxBytes) {
    throw new PmDocValidationError("PAYLOAD_TOO_LARGE", `文档体积超过上限 (${Math.floor(maxBytes / 1024)} KiB)`, 413);
  }
  return doc;
}

export function extractPmDocPlainText(doc: PmDoc): string {
  const parts: string[] = [];
  for (const block of doc.blocks) {
    if (block.type === "paragraph") {
      parts.push(block.inlines.map((i) => i.text).join(""));
    } else if (block.type === "heading") {
      parts.push(block.text);
    } else if (block.type === "list") {
      parts.push(block.items.map((item) => item.map((i) => i.text).join("")).join("；"));
    } else if (block.type === "callout") {
      parts.push(block.text);
    } else if (block.type === "kv_card") {
      parts.push(block.items.map((item) => `${item.label} ${item.value}`).join(" · "));
    } else if (block.type === "image" && block.alt) {
      parts.push(block.alt);
    }
  }
  return parts.join(" ").replace(/\s+/g, " ").trim();
}

export function extractPmDocSummary(doc: PmDoc, maxChars = 200): string {
  return Array.from(extractPmDocPlainText(doc)).slice(0, maxChars).join("");
}

export function extractPmDocFileIds(doc: PmDoc): string[] {
  const ids = new Set<string>();
  for (const block of doc.blocks) {
    if (block.type === "image" && block.fileId) {
      ids.add(block.fileId);
    }
  }
  return [...ids];
}

export function stripPmDocImageUrls(doc: PmDoc): PmDoc {
  return {
    schemaVersion: doc.schemaVersion,
    blocks: doc.blocks.map((block) => {
      if (block.type !== "image") return block;
      const { url: _unused, ...rest } = block;
      return rest;
    }),
  };
}

export function interpolatePmDocText(raw: string, vars: Readonly<Record<string, string | number>>): string {
  return raw.replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (match, key: string) => {
    if (!own(vars, key)) return match;
    return String(vars[key]);
  });
}

/**
 * 仅对 PMDoc 字符串叶子节点进行安全占位符替换（纯 JSON 语义，不拼 HTML），
 * 替换后重新执行 parsePmDoc 保证产物符合协议及 ActionBinding 安全约束。
 */
export function renderPmDocTemplate(
  templateDoc: PmDoc,
  vars: Readonly<Record<string, string | number>>,
  preset: PmDocPreset = "notification",
): PmDoc {
  const mapInlines = (inlines: PmDocInline[]): PmDocInline[] =>
    inlines.map((inline) => {
      if (inline.type === "text") {
        return { ...inline, text: interpolatePmDocText(inline.text, vars) };
      }
      const target: PmDocLinkTarget =
        inline.target.kind === "external"
          ? { kind: "external", url: interpolatePmDocText(inline.target.url, vars) }
          : {
              kind: "action",
              binding: {
                default: interpolatePmDocText(inline.target.binding.default, vars),
                ...(inline.target.binding.overrides
                  ? {
                      overrides: Object.fromEntries(
                        Object.entries(inline.target.binding.overrides).map(([k, v]) => [k, interpolatePmDocText(v ?? "", vars)]),
                      ),
                    }
                  : {}),
              },
            };
      return { ...inline, text: interpolatePmDocText(inline.text, vars), target };
    });

  const renderedBlocks = templateDoc.blocks.map((block): PmDocBlock => {
    if (block.type === "paragraph") {
      return { type: "paragraph", inlines: mapInlines(block.inlines) };
    }
    if (block.type === "heading") {
      return { ...block, text: interpolatePmDocText(block.text, vars) };
    }
    if (block.type === "list") {
      return { ...block, items: block.items.map(mapInlines) };
    }
    if (block.type === "callout") {
      return {
        ...block,
        text: interpolatePmDocText(block.text, vars),
        ...(block.action
          ? {
              action: {
                label: interpolatePmDocText(block.action.label, vars),
                binding: {
                  default: interpolatePmDocText(block.action.binding.default, vars),
                  ...(block.action.binding.overrides
                    ? {
                        overrides: Object.fromEntries(
                          Object.entries(block.action.binding.overrides).map(([k, v]) => [k, interpolatePmDocText(v ?? "", vars)]),
                        ),
                      }
                    : {}),
                },
              },
            }
          : {}),
      };
    }
    if (block.type === "kv_card") {
      return {
        ...block,
        items: block.items.map((it) => ({
          ...it,
          label: interpolatePmDocText(it.label, vars),
          value: interpolatePmDocText(it.value, vars),
        })),
      };
    }
    if (block.type === "action_bar") {
      return {
        type: "action_bar",
        actions: block.actions.map((a) => ({
          label: interpolatePmDocText(a.label, vars),
          binding: {
            default: interpolatePmDocText(a.binding.default, vars),
            ...(a.binding.overrides
              ? {
                  overrides: Object.fromEntries(
                    Object.entries(a.binding.overrides).map(([k, v]) => [k, interpolatePmDocText(v ?? "", vars)]),
                  ),
                }
              : {}),
          },
        })),
      };
    }
    if (block.type === "image") {
      return { ...block, alt: interpolatePmDocText(block.alt, vars) };
    }
    return block;
  });

  return parsePmDoc({ schemaVersion: PM_DOC_SCHEMA_VERSION, blocks: renderedBlocks }, { preset });
}
