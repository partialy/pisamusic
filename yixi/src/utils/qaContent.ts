import { parseAction, selectAction, type ActionBinding } from "../action/protocol";
import {
  DESKTOP_OVERLAY_PAGES,
  isDesktopActionSupportedUri as isSupportedDesktopUri,
} from "../action/desktopActionRegistry";
import type {
  QaCommentItem,
  QaNormalizedPostCommentResult,
  QaReplyItem,
} from "../types/qa";
import type { PmDoc } from "../shared/pmDoc/protocol";
import { normalizePmDoc } from "./pmDoc";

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

export function isDesktopActionSupportedUri(uri: string): boolean {
  return isSupportedDesktopUri(uri);
}

export function isRouteLeavingDesktopAction(action?: ActionBinding | null): boolean {
  if (!action) return false;
  try {
    const uri = selectAction(action, "desktop");
    if (!isDesktopActionSupportedUri(uri)) return false;
    const parsed = parseAction(uri);
    if (parsed.operation === "open_page") {
      const page = parsed.params.page;
      if (DESKTOP_OVERLAY_PAGES.has(page)) return false;
      return page !== "discover" && page !== "checkin" && page !== "faq";
    }
    return parsed.operation === "search" || parsed.operation === "open_playlist";
  } catch {
    return false;
  }
}

export function normalizeQaContentDoc(raw: unknown, fallbackAnswer?: string | null): PmDoc {
  return normalizePmDoc(raw, fallbackAnswer ?? "");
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
  const random =
    typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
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
