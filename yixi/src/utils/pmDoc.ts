import { parseAction, parseBinding, selectAction, type ActionBinding } from "../action/protocol";
import { isDesktopActionSupportedUri } from "../action/desktopActionRegistry";
import {
  extractPmDocPlainText,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  type PmDoc,
  type PmDocTone,
} from "../shared/pmDoc/protocol";

const LINK_OPERATIONS = new Set(["open_url", "open_page", "open_setting", "open_faq", "join_room", "open_share"]);

const TONE_COLOR_MAP: Record<PmDocTone, string> = {
  brand: "var(--color-primary, #1677ff)",
  emerald: "#059669",
  amber: "#d97706",
  violet: "#7c3aed",
  rose: "#e11d48",
  muted: "var(--text-secondary)",
};

export type ResolvedDesktopPmDocAction = {
  binding: ActionBinding;
  uri: string;
  operation: string;
  isCopy: boolean;
  underline: boolean;
};

export function createPlainTextPmDoc(text: string): PmDoc {
  const trimmed = text.trim();
  return {
    schemaVersion: PM_DOC_SCHEMA_VERSION,
    blocks: trimmed ? [{ type: "paragraph", inlines: [{ type: "text", text: trimmed }] }] : [],
  };
}

export function normalizePmDoc(raw: unknown, fallbackText = ""): PmDoc {
  if (raw && typeof raw === "object" && !Array.isArray(raw)) {
    try {
      return parsePmDoc(raw, { allowUnknownBlocks: true });
    } catch {
      // fall through to fallback
    }
  }
  return createPlainTextPmDoc(fallbackText);
}

export function resolvePmDocToneColor(tone?: PmDocTone | null): string | undefined {
  if (!tone) return undefined;
  return TONE_COLOR_MAP[tone];
}

export function resolveDesktopPmDocAction(raw?: ActionBinding | null): ResolvedDesktopPmDocAction | null {
  if (!raw) return null;
  try {
    const binding = parseBinding(raw);
    const uri = selectAction(binding, "desktop");
    if (!isDesktopActionSupportedUri(uri)) return null;
    const parsed = parseAction(uri);
    return {
      binding,
      uri,
      operation: parsed.operation,
      isCopy: parsed.operation === "copy_text",
      underline: LINK_OPERATIONS.has(parsed.operation),
    };
  } catch {
    return null;
  }
}

export function getPmDocPreviewText(doc?: PmDoc | null, fallback = "暂无内容"): string {
  if (!doc) return fallback;
  const plain = extractPmDocPlainText(doc);
  if (plain) return plain;
  if (doc.blocks.some((b) => b.type === "image")) return "【图片】";
  return fallback;
}
