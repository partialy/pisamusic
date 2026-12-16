import { ImError } from "../../services/im/imTypes";

const MAX_WS_PAYLOAD_BYTES = 48 * 1024;

const FORBIDDEN_WS_FIELDS = [
  "senderUserId",
  "recipientUserId",
  "role",
  "isOfficial",
  "isPinned",
  "peerProfile",
  "adminOperatorId",
  "adminOperatorUsername",
] as const;

export function normalizeSocketToken(raw: unknown): string {
  const token = typeof raw === "string" ? raw.trim() : "";
  if (!token) return "";
  return token.startsWith("Bearer ") ? token.slice("Bearer ".length).trim() : token;
}

export function assertValidImWsPayload(payload: unknown): Record<string, unknown> {
  if (payload === undefined || payload === null) return {};
  if (typeof payload !== "object" || Array.isArray(payload)) {
    throw new ImError("IM_INVALID_PARAM", "事件载荷格式无效", 400);
  }
  const serializedSize = Buffer.byteLength(JSON.stringify(payload), "utf8");
  if (serializedSize > MAX_WS_PAYLOAD_BYTES) {
    throw new ImError("IM_MESSAGE_TOO_LONG", "事件载荷超过上限", 400);
  }
  const record = payload as Record<string, unknown>;
  for (const field of FORBIDDEN_WS_FIELDS) {
    if (record[field] !== undefined) {
      throw new ImError("IM_FORBIDDEN", `不允许客户端提交受保护字段 ${field}`, 403);
    }
  }
  return record;
}
