import { parseBinding } from "../../shared/pmAction/protocol";
import type { AnnouncementBlock, AnnouncementContent } from "../../types/config";
import type { QaBlock } from "../../types/faq";
import type { BlockCapabilities, UnifiedBlock, UnifiedBlockKind } from "./types";

let nextRuntimeKey = 1;

export function createBlockRuntimeId(): string {
  return `blk_${nextRuntimeKey++}`;
}

export function createDefaultUnifiedBlock(kind: UnifiedBlockKind): UnifiedBlock {
  if (kind === "image") {
    return { id: createBlockRuntimeId(), kind: "image", text: "", fileId: "", url: "", alt: "", endWrap: 1 };
  }
  if (kind === "highlight") {
    return {
      id: createBlockRuntimeId(),
      kind: "highlight",
      text: "",
      color: "info",
      action: null,
      endWrap: 0,
    };
  }
  return { id: createBlockRuntimeId(), kind: "text", text: "", endWrap: 0 };
}

export function fromAnnouncementContent(
  content: AnnouncementContent,
  prevBlocks?: UnifiedBlock[],
): UnifiedBlock[] {
  return content.blocks.map((block, index) => {
    const id = prevBlocks?.[index]?.id ?? createBlockRuntimeId();
    if (block.type === "text") {
      return {
        id,
        kind: "text",
        text: block.text,
        bold: block.bold,
        italic: block.italic,
        color: block.color,
        endWrap: 0,
      };
    }
    if (block.type === "image") {
      return {
        id,
        kind: "image",
        text: "",
        fileId: block.fileId,
        url: block.url,
        alt: block.alt,
        endWrap: 1,
      };
    }
    return {
      id,
      kind: "highlight",
      text: block.text,
      color: block.color || "info",
      action: block.action ?? null,
      actionLabel: block.actionLabel,
      endWrap: 0,
    };
  });
}

export function toAnnouncementContent(blocks: UnifiedBlock[]): AnnouncementContent {
  const mapped: AnnouncementBlock[] = blocks.map((block) => {
    if (block.kind === "image") {
      return {
        type: "image",
        fileId: block.fileId ?? "",
        alt: block.alt ?? "",
        ...(block.url ? { url: block.url } : {}),
      };
    }
    if (block.kind === "highlight") {
      return {
        type: "highlight",
        color: block.color || "info",
        text: block.text,
        action: block.action ?? null,
        ...(block.actionLabel ? { actionLabel: block.actionLabel } : {}),
      };
    }
    return {
      type: "text",
      text: block.text,
      ...(block.bold ? { bold: true } : {}),
      ...(block.italic ? { italic: true } : {}),
      ...(block.color ? { color: block.color } : {}),
    };
  });
  return { schemaVersion: 2, blocks: mapped };
}

export function fromQaBlocks(blocks: QaBlock[], prevBlocks?: UnifiedBlock[]): UnifiedBlock[] {
  return blocks.map((block, index) => {
    const id = prevBlocks?.[index]?.id ?? createBlockRuntimeId();
    if (block.type === "image") {
      return {
        id,
        kind: "image",
        text: "",
        fileId: block.fileId,
        url: block.content,
        alt: block.alt,
        endWrap: block.end_wrap,
      };
    }
    return {
      id,
      kind: "text",
      text: block.content,
      color: block.color,
      bold: block.bold,
      italic: block.italic,
      action: block.action ?? null,
      endWrap: block.end_wrap,
    };
  });
}

export function toQaBlocks(blocks: UnifiedBlock[]): QaBlock[] {
  return blocks.map((block, sort) => {
    if (block.kind === "image") {
      return {
        type: "image",
        fileId: block.fileId ?? "",
        content: block.url ?? "",
        alt: block.alt ?? "",
        sort,
        end_wrap: block.endWrap,
      };
    }
    return {
      type: "text",
      content: block.text,
      sort,
      end_wrap: block.endWrap,
      ...(block.color ? { color: block.color } : {}),
      ...(block.bold ? { bold: true } : {}),
      ...(block.italic ? { italic: true } : {}),
      ...(block.action !== undefined ? { action: block.action } : {}),
    };
  });
}

export function normalizeHex6(raw: string): string {
  const hex = raw.trim();
  if (/^#[0-9a-fA-F]{8}$/.test(hex)) {
    return `#${hex.slice(1, 7).toLowerCase()}`;
  }
  if (/^#[0-9a-fA-F]{6}$/.test(hex)) {
    return hex.toLowerCase();
  }
  if (/^#[0-9a-fA-F]{3}$/.test(hex)) {
    return `#${hex[1]}${hex[1]}${hex[2]}${hex[2]}${hex[3]}${hex[3]}`.toLowerCase();
  }
  return hex;
}

export function getBlockErrors(
  blocks: UnifiedBlock[],
  caps: BlockCapabilities,
): Map<number, string> {
  const errors = new Map<number, string>();
  blocks.forEach((block, index) => {
    if (block.kind === "image") {
      if (!block.fileId?.trim()) {
        errors.set(index, "尚未上传图片");
      }
      return;
    }
    const textValid = caps.mode === "faq" ? Boolean(block.text.trim()) : Boolean(block.text);
    if (!textValid) {
      errors.set(index, block.kind === "highlight" ? "缺少高亮文字" : "缺少文字内容");
      return;
    }
    if (block.kind === "highlight" && !block.text.trim()) {
      errors.set(index, "缺少高亮文字");
      return;
    }
    if (block.action) {
      try {
        parseBinding(block.action);
      } catch {
        errors.set(index, "动作配置无效");
      }
    }
  });
  return errors;
}
