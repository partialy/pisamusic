import {
  parseAction,
  parseBinding,
  selectAction,
  supportsPlatform,
  type ActionBinding,
  type Operation,
} from "../action/protocol";
import type {
  QaCommentItem,
  QaContentBlock,
  QaImageBlock,
  QaNormalizedPostCommentResult,
  QaReplyItem,
  QaTextBlock,
} from "../types/qa";

const COLOR_MAP: Record<string, string> = {
  neutral: "var(--text-secondary)",
  muted: "var(--text-secondary)",
  primary: "var(--color-primary)",
  info: "#0284c7",
  success: "#059669",
  warning: "#d97706",
  danger: "#e11d48",
};

const HEX_COLOR = /^#(?:[0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;
const HTTPS_URL = /^https:\/\/[^\s]+$/i;
const LINK_OPERATIONS = new Set(["open_url", "open_page", "join_room", "open_share"]);

const DESKTOP_SUPPORTED_OPERATIONS: ReadonlySet<Operation> = new Set([
  "open_page",
  "open_dialog",
  "open_url",
  "copy_text",
  "show_message",
  "open_login",
  "share_app",
  "check_update",
  "join_room",
  "open_share",
  "set_theme",
  "search",
  "open_playlist",
  "playback_control",
]);

const DESKTOP_SUPPORTED_PAGES = new Set([
  "discover",
  "settings",
  "announcements",
  "downloads",
  "favorites",
  "about",
  "download_settings",
  "search",
  "library",
  "local_music",
  "credential_contribution",
  "redemption",
  "player",
  "profile",
  "login",
]);

const DESKTOP_SUPPORTED_DIALOGS = new Set(["feedback", "sleep_timer", "link_import", "theme"]);

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function readString(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

function readNumber(value: unknown, fallback = 0): number {
  const num = typeof value === "number" ? value : Number(value);
  return Number.isFinite(num) ? num : fallback;
}

export function clampEndWrap(value: unknown, fallback = 0): number {
  const num = typeof value === "number" && Number.isFinite(value) ? Math.trunc(value) : fallback;
  return Math.max(0, Math.min(3, num));
}

export function isValidQaColor(value: unknown): value is string {
  return typeof value === "string" && (Object.prototype.hasOwnProperty.call(COLOR_MAP, value.trim().toLowerCase()) || HEX_COLOR.test(value.trim()));
}

export function resolveQaColor(color?: string | null): string | undefined {
  if (!color) return undefined;
  const trimmed = color.trim();
  const key = trimmed.toLowerCase();
  if (Object.prototype.hasOwnProperty.call(COLOR_MAP, key)) {
    return COLOR_MAP[key];
  }
  return HEX_COLOR.test(trimmed) ? trimmed : undefined;
}

export function isDesktopActionSupportedUri(uri: string): boolean {
  try {
    const parsed = parseAction(uri);
    if (!DESKTOP_SUPPORTED_OPERATIONS.has(parsed.operation) || !supportsPlatform(parsed, "desktop")) {
      return false;
    }
    if (parsed.operation === "open_page") {
      return DESKTOP_SUPPORTED_PAGES.has(parsed.params.page);
    }
    if (parsed.operation === "open_dialog") {
      return DESKTOP_SUPPORTED_DIALOGS.has(parsed.params.dialog);
    }
    return true;
  } catch {
    return false;
  }
}

export function parseDesktopQaAction(value: unknown): ActionBinding | null {
  if (!value) return null;
  try {
    const binding = parseBinding(value);
    const uri = selectAction(binding, "desktop");
    return isDesktopActionSupportedUri(uri) ? binding : null;
  } catch {
    return null;
  }
}

export function getDesktopQaActionOperation(action?: ActionBinding | null): string | undefined {
  if (!action) return undefined;
  try {
    const uri = selectAction(action, "desktop");
    if (!isDesktopActionSupportedUri(uri)) return undefined;
    return parseAction(uri).operation;
  } catch {
    return undefined;
  }
}

export function shouldUnderlineQaAction(action?: ActionBinding | null): boolean {
  const op = getDesktopQaActionOperation(action);
  return Boolean(op && LINK_OPERATIONS.has(op));
}

export function isCopyQaAction(action?: ActionBinding | null): boolean {
  return getDesktopQaActionOperation(action) === "copy_text";
}

export function isRouteLeavingDesktopAction(action?: ActionBinding | null): boolean {
  if (!action) return false;
  try {
    const uri = selectAction(action, "desktop");
    if (!isDesktopActionSupportedUri(uri)) return false;
    const parsed = parseAction(uri);
    if (parsed.operation === "open_page") {
      return !["player", "login", "discover", "redemption"].includes(parsed.params.page);
    }
    return parsed.operation === "search" || parsed.operation === "open_playlist" || parsed.operation === "check_update";
  } catch {
    return false;
  }
}

export function normalizeQaContentBlocks(raw: unknown, fallbackAnswer?: string | null): QaContentBlock[] {
  const indexed: Array<{ index: number; block: QaContentBlock }> = [];
  if (Array.isArray(raw)) {
    raw.forEach((entry, index) => {
      if (!isRecord(entry) || typeof entry.type !== "string") return;
      const sort = typeof entry.sort === "number" && Number.isFinite(entry.sort) ? Math.trunc(entry.sort) : index;
      if (entry.type === "text" && typeof entry.content === "string" && entry.content.length > 0) {
        const hasRawAction = entry.action !== undefined && entry.action !== null;
        const action = parseDesktopQaAction(entry.action);
        const block: QaTextBlock = {
          sort,
          type: "text",
          content: entry.content,
          ...(isValidQaColor(entry.color) ? { color: entry.color.trim().toLowerCase() } : {}),
          ...(entry.bold === true ? { bold: true } : {}),
          ...(entry.italic === true ? { italic: true } : {}),
          ...(action ? { action } : {}),
          ...(hasRawAction && !action ? { unsupportedAction: true } : {}),
          end_wrap: clampEndWrap(entry.end_wrap, 0),
        };
        indexed.push({ index, block });
        return;
      }
      if (entry.type === "image") {
        const fileId = typeof entry.fileId === "string" ? entry.fileId.trim() : "";
        const url = typeof entry.content === "string" && HTTPS_URL.test(entry.content.trim()) ? entry.content.trim() : "";
        if (!fileId && !url) return;
        const block: QaImageBlock = {
          sort,
          type: "image",
          fileId,
          content: url,
          alt: typeof entry.alt === "string" ? entry.alt.trim() : "",
          end_wrap: clampEndWrap(entry.end_wrap, 1),
        };
        indexed.push({ index, block });
      }
    });
  }
  const normalized = indexed
    .sort((a, b) => (a.block.sort !== b.block.sort ? a.block.sort - b.block.sort : a.index - b.index))
    .map((item) => item.block);

  if (normalized.length === 0 && typeof fallbackAnswer === "string" && fallbackAnswer.trim().length > 0) {
    return [{ sort: 0, type: "text", content: fallbackAnswer.trim(), end_wrap: 0 }];
  }
  return normalized;
}

export function normalizeQaReply(raw: unknown): QaReplyItem {
  const row = isRecord(raw) ? raw : {};
  const authorName = readString(row.authorName).trim() || readString(row.authorNickname).trim() || "用户";
  const replyToName = readString(row.replyToName).trim() || readString(row.replyToNickname).trim();
  return {
    id: readString(row.id),
    rootCommentId: readString(row.rootCommentId),
    replyToCommentId: typeof row.replyToCommentId === "string" && row.replyToCommentId.trim() ? row.replyToCommentId.trim() : null,
    replyToName,
    authorName,
    isOfficial: Boolean(row.isOfficial),
    content: readString(row.content),
    hidden: Boolean(row.hidden),
    createdAt: readNumber(row.createdAt, 0),
  };
}

export function normalizeQaComment(raw: unknown): QaCommentItem {
  const row = isRecord(raw) ? raw : {};
  const authorName = readString(row.authorName).trim() || readString(row.authorNickname).trim() || "用户";
  const replies = Array.isArray(row.replies) ? row.replies.map((item) => normalizeQaReply(item)) : [];
  const replyCount = Math.max(replies.length, readNumber(row.replyCount, replies.length));
  return {
    id: readString(row.id),
    faqId: readString(row.faqId),
    authorName,
    isOfficial: Boolean(row.isOfficial),
    content: readString(row.content),
    hidden: Boolean(row.hidden),
    createdAt: readNumber(row.createdAt, 0),
    replyCount,
    replies,
    hasMoreReplies: Boolean(row.hasMoreReplies) || replyCount > replies.length,
  };
}

export function normalizeQaPostCommentResult(raw: unknown): QaNormalizedPostCommentResult {
  const row = isRecord(raw) ? raw : {};
  if (row.kind === "reply" && isRecord(row.reply)) {
    return { kind: "reply", reply: normalizeQaReply(row.reply) };
  }
  if (row.kind === "comment" && isRecord(row.comment)) {
    return { kind: "comment", comment: normalizeQaComment(row.comment) };
  }
  const rootCommentId = typeof row.rootCommentId === "string" ? row.rootCommentId.trim() : "";
  if (rootCommentId) {
    return { kind: "reply", reply: normalizeQaReply(row) };
  }
  return { kind: "comment", comment: normalizeQaComment(row) };
}

export function isQaNotFoundError(error: unknown): boolean {
  if (isRecord(error) && error.code === 404) return true;
  const message =
    error instanceof Error
      ? error.message
      : isRecord(error) && typeof error.message === "string"
        ? error.message
        : typeof error === "string"
          ? error
          : "";
  return /404|已撤下|不存在/.test(message);
}

export function createQaRequestId(prefix = "qa"): string {
  const random = typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
    ? crypto.randomUUID().replace(/-/g, "").slice(0, 16)
    : `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 10)}`;
  return `${prefix}_${random}`.slice(0, 64);
}

export function formatQaDate(timestamp?: number | null, withTime = false): string {
  if (!timestamp || !Number.isFinite(timestamp) || timestamp <= 0) return "";
  const date = new Date(timestamp);
  if (Number.isNaN(date.getTime())) return "";
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  if (!withTime) {
    const nowYear = new Date().getFullYear();
    return y === nowYear ? `${m}-${d}` : `${y}-${m}-${d}`;
  }
  const hh = String(date.getHours()).padStart(2, "0");
  const mm = String(date.getMinutes()).padStart(2, "0");
  return `${y}-${m}-${d} ${hh}:${mm}`;
}

export function formatQaRelativeTime(timestamp?: number | null): string {
  if (!timestamp || !Number.isFinite(timestamp) || timestamp <= 0) return "";
  const diffMs = Date.now() - timestamp;
  if (diffMs < 60_000) return "刚刚";
  if (diffMs < 3_600_000) return `${Math.floor(diffMs / 60_000)} 分钟前`;
  if (diffMs < 86_400_000) return `${Math.floor(diffMs / 3_600_000)} 小时前`;
  if (diffMs < 7 * 86_400_000) return `${Math.floor(diffMs / 86_400_000)} 天前`;
  return formatQaDate(timestamp, false);
}
