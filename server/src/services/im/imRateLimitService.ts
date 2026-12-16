import type { DbTransaction } from "../../db/core/types";
import { countUserMessagesSinceTx } from "../../db/imStore";
import {
  IM_MAX_UTF8_BYTES,
  IM_PREVIEW_MAX_CHARS,
  ImError,
  truncateUnicode,
  unicodeLength,
} from "./imTypes";

const DISALLOWED_CONTROL_CHARS = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/;
const CLIENT_MSG_ID_RE = /^[a-zA-Z0-9._:-]{1,64}$/;

export function normalizeAndValidateClientMessageId(raw: unknown): string {
  if (typeof raw !== "string") {
    throw new ImError("IM_INVALID_PARAM", "缺少有效的客户端消息标识 clientMessageId", 400);
  }
  const trimmed = raw.trim();
  if (!CLIENT_MSG_ID_RE.test(trimmed)) {
    throw new ImError("IM_INVALID_PARAM", "客户端消息标识格式无效（1-64位字母数字或 . _ : -）", 400);
  }
  return trimmed;
}

export function normalizeAndValidateTextContent(
  raw: unknown,
  maxTextLength: number,
): { content: string; preview: string } {
  if (typeof raw !== "string") {
    throw new ImError("IM_INVALID_PARAM", "消息正文必须为文本", 400);
  }
  const normalized = raw.replace(/\r\n?/g, "\n");
  if (DISALLOWED_CONTROL_CHARS.test(normalized)) {
    throw new ImError("IM_INVALID_PARAM", "消息包含非法控制字符", 400);
  }
  const trimmed = normalized.trim();
  if (!trimmed) {
    throw new ImError("IM_INVALID_PARAM", "消息内容不能为空", 400);
  }
  const chars = unicodeLength(trimmed);
  if (chars > maxTextLength) {
    throw new ImError(
      "IM_MESSAGE_TOO_LONG",
      `消息长度超过上限（最多 ${maxTextLength} 字）`,
      400,
      { maxTextLength, currentLength: chars },
    );
  }
  const bytes = Buffer.byteLength(trimmed, "utf8");
  if (bytes > IM_MAX_UTF8_BYTES) {
    throw new ImError("IM_MESSAGE_TOO_LONG", "消息体积超过上限，请精简后重试", 400);
  }
  const singleLine = trimmed.replace(/\s*\n+\s*/g, " ").trim();
  const preview = truncateUnicode(singleLine, IM_PREVIEW_MAX_CHARS);
  return { content: trimmed, preview };
}

export async function assertWithinSendRateLimitTx(
  tx: DbTransaction,
  senderUserId: string,
  sendPerMinute: number,
  now: number,
): Promise<void> {
  const windowStart = now - 60_000;
  const recentCount = await countUserMessagesSinceTx(tx, senderUserId, windowStart);
  if (recentCount >= sendPerMinute) {
    throw new ImError(
      "IM_RATE_LIMITED",
      `发送过于频繁（每分钟最多 ${sendPerMinute} 条），请稍后再试`,
      429,
      { sendPerMinute, windowSeconds: 60 },
    );
  }
}
