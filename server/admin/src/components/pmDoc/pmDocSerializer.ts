import type { JSONContent } from "@tiptap/core";
import {
  isPmDocCardTone,
  isPmDocTone,
  PM_DOC_SCHEMA_VERSION,
  type PmDoc,
  type PmDocActionItem,
  type PmDocBlock,
  type PmDocCalloutAction,
  type PmDocCardTone,
  type PmDocInline,
  type PmDocKvItem,
  type PmDocLinkTarget,
  type PmDocTone,
} from "../../shared/pmDoc/protocol";

export function createEmptyPmDoc(defaultText = ""): PmDoc {
  return {
    schemaVersion: PM_DOC_SCHEMA_VERSION,
    blocks: defaultText
      ? [{ type: "paragraph", inlines: [{ type: "text", text: defaultText }] }]
      : [],
  };
}

function inlinesToTiptapNodes(inlines: PmDocInline[]): JSONContent[] {
  const nodes: JSONContent[] = [];
  for (const inline of inlines) {
    const marks: Array<{ type: string; attrs?: Record<string, unknown> }> = [];
    if (inline.bold) marks.push({ type: "bold" });
    if (inline.type === "text" && inline.italic) marks.push({ type: "italic" });
    if (inline.tone) marks.push({ type: "pmTone", attrs: { tone: inline.tone } });
    if (inline.type === "link") {
      marks.push({ type: "pmLink", attrs: { targetJson: JSON.stringify(inline.target) } });
    }

    const parts = inline.text.replace(/\r\n/g, "\n").split("\n");
    parts.forEach((seg, idx) => {
      if (seg.length > 0) {
        nodes.push({
          type: "text",
          text: seg,
          ...(marks.length ? { marks } : {}),
        });
      }
      if (idx < parts.length - 1) {
        nodes.push({ type: "hardBreak" });
      }
    });
  }
  return nodes;
}

export function pmDocToTiptap(doc: PmDoc): JSONContent {
  if (!doc.blocks.length) {
    return { type: "doc", content: [{ type: "paragraph" }] };
  }

  const content: JSONContent[] = [];
  for (const block of doc.blocks) {
    if (block.type === "paragraph") {
      const inner = inlinesToTiptapNodes(block.inlines);
      content.push(inner.length ? { type: "paragraph", content: inner } : { type: "paragraph" });
      continue;
    }
    if (block.type === "heading") {
      content.push({
        type: "heading",
        attrs: { level: block.level },
        content: block.text ? [{ type: "text", text: block.text }] : [],
      });
      continue;
    }
    if (block.type === "list") {
      content.push({
        type: block.ordered ? "orderedList" : "bulletList",
        content: block.items.map((itemInlines) => {
          const inner = inlinesToTiptapNodes(itemInlines);
          return {
            type: "listItem",
            content: [inner.length ? { type: "paragraph", content: inner } : { type: "paragraph" }],
          };
        }),
      });
      continue;
    }
    if (block.type === "image") {
      content.push({
        type: "pmImage",
        attrs: {
          fileId: block.fileId,
          alt: block.alt ?? "",
          url: block.url ?? "",
          aspectRatio: block.aspectRatio ?? null,
        },
      });
      continue;
    }
    if (block.type === "callout") {
      content.push({
        type: "pmCallout",
        attrs: {
          tone: block.tone,
          text: block.text,
          actionJson: block.action ? JSON.stringify(block.action) : "",
        },
      });
      continue;
    }
    if (block.type === "kv_card") {
      content.push({
        type: "pmKvCard",
        attrs: {
          tone: block.tone,
          itemsJson: JSON.stringify(block.items),
        },
      });
      continue;
    }
    if (block.type === "action_bar") {
      content.push({
        type: "pmActionBar",
        attrs: {
          actionsJson: JSON.stringify(block.actions),
        },
      });
      continue;
    }
    if (block.type === "divider") {
      content.push({ type: "horizontalRule" });
    }
  }

  return {
    type: "doc",
    content: content.length ? content : [{ type: "paragraph" }],
  };
}

function tiptapNodesToInlines(nodes?: JSONContent[]): PmDocInline[] {
  if (!nodes || !nodes.length) return [];
  const raw: PmDocInline[] = [];

  for (const node of nodes) {
    if (node.type === "hardBreak") {
      raw.push({ type: "text", text: "\n" });
      continue;
    }
    if (node.type !== "text" || typeof node.text !== "string" || node.text.length === 0) continue;

    let bold = false;
    let italic = false;
    let tone: PmDocTone | undefined;
    let linkTarget: PmDocLinkTarget | null = null;

    for (const mark of node.marks ?? []) {
      if (mark.type === "bold") bold = true;
      else if (mark.type === "italic") italic = true;
      else if (mark.type === "pmTone" && isPmDocTone(mark.attrs?.tone)) {
        tone = mark.attrs.tone;
      } else if (mark.type === "pmLink" && typeof mark.attrs?.targetJson === "string" && mark.attrs.targetJson) {
        try {
          linkTarget = JSON.parse(mark.attrs.targetJson) as PmDocLinkTarget;
        } catch {
          linkTarget = null;
        }
      }
    }

    if (linkTarget) {
      raw.push({
        type: "link",
        text: node.text,
        target: linkTarget,
        ...(bold ? { bold: true } : {}),
        ...(tone ? { tone } : {}),
      });
    } else {
      raw.push({
        type: "text",
        text: node.text,
        ...(bold ? { bold: true } : {}),
        ...(italic ? { italic: true } : {}),
        ...(tone ? { tone } : {}),
      });
    }
  }

  // 合并相邻样式完全相同的文本或同一目标的链接节点
  const merged: PmDocInline[] = [];
  for (const item of raw) {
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
    } else if (
      prev &&
      prev.type === "link" &&
      item.type === "link" &&
      Boolean(prev.bold) === Boolean(item.bold) &&
      (prev.tone ?? "") === (item.tone ?? "") &&
      JSON.stringify(prev.target) === JSON.stringify(item.target)
    ) {
      prev.text += item.text;
    } else {
      merged.push({ ...item });
    }
  }
  return merged;
}

function readCardTone(raw: unknown, fallback: PmDocCardTone = "brand"): PmDocCardTone {
  return isPmDocCardTone(raw) ? raw : fallback;
}

export function tiptapToPmDoc(json: JSONContent): PmDoc {
  const blocks: PmDocBlock[] = [];

  for (const node of json.content ?? []) {
    if (node.type === "paragraph") {
      const inlines = tiptapNodesToInlines(node.content);
      if (inlines.some((item) => item.text.trim().length > 0)) {
        blocks.push({ type: "paragraph", inlines });
      }
      continue;
    }

    if (node.type === "heading") {
      const inlines = tiptapNodesToInlines(node.content);
      const text = inlines.map((i) => i.text).join("").trim();
      if (text) {
        const level = node.attrs?.level === 2 ? 2 : 3;
        blocks.push({ type: "heading", level, text });
      }
      continue;
    }

    if (node.type === "bulletList" || node.type === "orderedList") {
      const items: PmDocInline[][] = [];
      for (const li of node.content ?? []) {
        if (li.type !== "listItem") continue;
        const firstPara = (li.content ?? []).find((c) => c.type === "paragraph");
        const inlines = tiptapNodesToInlines(firstPara?.content);
        if (inlines.some((i) => i.text.trim().length > 0)) {
          items.push(inlines);
        }
      }
      if (items.length) {
        blocks.push({
          type: "list",
          ...(node.type === "orderedList" ? { ordered: true } : {}),
          items,
        });
      }
      continue;
    }

    if (node.type === "pmImage") {
      const fileId = typeof node.attrs?.fileId === "string" ? node.attrs.fileId.trim() : "";
      const alt = typeof node.attrs?.alt === "string" ? node.attrs.alt.trim() : "";
      const url = typeof node.attrs?.url === "string" ? node.attrs.url.trim() : "";
      const aspectRatio = typeof node.attrs?.aspectRatio === "number" ? node.attrs.aspectRatio : undefined;
      if (fileId) {
        blocks.push({
          type: "image",
          fileId,
          alt,
          ...(url ? { url } : {}),
          ...(aspectRatio ? { aspectRatio } : {}),
        });
      }
      continue;
    }

    if (node.type === "pmCallout") {
      const tone = readCardTone(node.attrs?.tone, "amber");
      const text = typeof node.attrs?.text === "string" ? node.attrs.text.trim() : "";
      let action: PmDocCalloutAction | undefined;
      if (typeof node.attrs?.actionJson === "string" && node.attrs.actionJson.trim()) {
        try {
          const parsed = JSON.parse(node.attrs.actionJson) as PmDocCalloutAction;
          if (parsed?.label?.trim() && parsed?.binding) action = parsed;
        } catch {
          action = undefined;
        }
      }
      if (text) {
        blocks.push({ type: "callout", tone, text, ...(action ? { action } : {}) });
      }
      continue;
    }

    if (node.type === "pmKvCard") {
      const tone = readCardTone(node.attrs?.tone, "emerald");
      let items: PmDocKvItem[] = [];
      if (typeof node.attrs?.itemsJson === "string" && node.attrs.itemsJson) {
        try {
          const parsed = JSON.parse(node.attrs.itemsJson) as PmDocKvItem[];
          if (Array.isArray(parsed)) {
            items = parsed
              .filter((x) => x && typeof x.label === "string" && typeof x.value === "string" && x.label.trim() && x.value.trim())
              .map((x) => ({ label: x.label.trim(), value: x.value.trim(), ...(x.accent ? { accent: true } : {}) }));
          }
        } catch {
          items = [];
        }
      }
      if (items.length) {
        blocks.push({ type: "kv_card", tone, items });
      }
      continue;
    }

    if (node.type === "pmActionBar") {
      let actions: PmDocActionItem[] = [];
      if (typeof node.attrs?.actionsJson === "string" && node.attrs.actionsJson) {
        try {
          const parsed = JSON.parse(node.attrs.actionsJson) as PmDocActionItem[];
          if (Array.isArray(parsed)) {
            actions = parsed.filter((x) => x && typeof x.label === "string" && x.label.trim() && x.binding);
          }
        } catch {
          actions = [];
        }
      }
      if (actions.length) {
        blocks.push({ type: "action_bar", actions });
      }
      continue;
    }

    if (node.type === "horizontalRule") {
      blocks.push({ type: "divider" });
    }
  }

  return { schemaVersion: PM_DOC_SCHEMA_VERSION, blocks };
}
