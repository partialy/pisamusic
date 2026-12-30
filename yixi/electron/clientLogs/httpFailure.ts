import { isSensitiveKey, REDACTED, redactSensitiveText, sanitizeStructuredValue } from "./sanitizer";

/** Bounded, redacted HTTP diagnostics. Keep field names with "[REDACTED]" values for sensitive credentials. */
const fieldLimit = 512;

function safeText(raw: string): string {
  return redactSensitiveText(raw, fieldLimit);
}

function sanitize(value: unknown, request = false): unknown {
  return sanitizeStructuredValue(value, {
    isRequest: request,
    maxDepth: 4,
    maxKeys: 24,
    maxArrayLen: 12,
    maxStringLen: fieldLimit,
  });
}

function headersRecord(headers?: RequestInit["headers"]) {
  const out: Record<string, string> = Object.create(null);
  if (!headers) return out;
  try {
    new Headers(headers).forEach((v, k) => {
      if (Object.keys(out).length < 32) {
        out[k] =
          isSensitiveKey(k, { isRequest: true }) || /^(referer|location|proxy-authorization)$/i.test(k)
            ? REDACTED
            : safeText(v);
      }
    });
  } catch {
    /* diagnostic only */
  }
  return out;
}

function requestParams(url: URL, body: unknown) {
  const query: Record<string, unknown> = Object.create(null);
  for (const [k, v] of url.searchParams) {
    if (Object.keys(query).length >= 24) break;
    query[safeText(k)] = isSensitiveKey(k, { isRequest: true }) ? REDACTED : safeText(v);
  }
  let parsed: unknown = body;
  if (typeof body === "string") {
    try {
      parsed = JSON.parse(body);
    } catch {
      parsed = "[NON_JSON_BODY]";
    }
  } else if (body instanceof URLSearchParams) {
    parsed = Object.fromEntries(
      [...body].slice(0, 24).map(([k, v]) => [k, isSensitiveKey(k, { isRequest: true }) ? REDACTED : v]),
    );
  } else if (typeof FormData !== "undefined" && body instanceof FormData) {
    parsed = Object.fromEntries(
      [...body]
        .slice(0, 24)
        .map(([k, v]) => [k, isSensitiveKey(k, { isRequest: true }) ? REDACTED : typeof v === "string" ? v : "[FILE]"]),
    );
  } else if (
    body instanceof ArrayBuffer ||
    ArrayBuffer.isView(body) ||
    (typeof Blob !== "undefined" && body instanceof Blob)
  ) {
    parsed = "[BINARY_BODY]";
  }
  return { query, body: parsed === undefined ? null : sanitize(parsed, true) };
}

export type HttpFailureInput = {
  url: string;
  method: string;
  headers?: RequestInit["headers"];
  body?: unknown;
  responseHeaders?: RequestInit["headers"];
  response?: unknown;
  privateBody?: boolean;
};

export function createHttpFailure(input: HttpFailureInput): Record<string, unknown> {
  try {
    const url = new URL(input.url);
    // 保留静态路径与正常歌曲/歌单 ID，仅对私密存储路径或疑似 token/凭据段做局部脱敏
    const requestPath =
      input.privateBody && !url.pathname.startsWith("/api/")
        ? "/[PRIVATE_PATH]"
        : redactSensitiveText(url.pathname, 256);
    let response = input.response;
    if (typeof response === "string") {
      const raw = response;
      try {
        response = JSON.parse(raw);
      } catch {
        response = safeText(raw);
      }
    }
    return {
      method: input.method,
      requestPath,
      requestHost: url.hostname,
      requestHeaders: headersRecord(input.headers),
      requestParams: input.privateBody ? "[PRIVATE_REQUEST]" : requestParams(url, input.body),
      responseHeaders: headersRecord(input.responseHeaders),
      response: input.privateBody ? "[PRIVATE_RESPONSE]" : sanitize(response),
    };
  } catch {
    return { method: input.method, response: "[DIAGNOSTIC_UNAVAILABLE]" };
  }
}

export function boundedHttpFailure(input: HttpFailureInput): Record<string, unknown> {
  const details = createHttpFailure(input);
  // Keep below server's 8192-character JSON bound, leave space for event metadata.
  if (JSON.stringify(details).length > 6500) {
    details.response = "[TRUNCATED] " + JSON.stringify(details.response).slice(0, 1200);
    if (JSON.stringify(details).length > 6500) {
      details.requestParams = "[TRUNCATED] " + JSON.stringify(details.requestParams).slice(0, 1000);
    }
    if (JSON.stringify(details).length > 6500) {
      details.requestHeaders = "[TRUNCATED]";
      details.responseHeaders = "[TRUNCATED]";
    }
  }
  return details;
}

export const MAX_RESPONSE_BODY_BYTES = 8192;

function truncateUtf8(raw: string, maxBytes: number): string {
  const buf = Buffer.from(raw, "utf8");
  if (buf.length <= maxBytes) return raw;
  return buf.subarray(0, maxBytes).toString("utf8").replace(/\uFFFD$/, "");
}

/** 失败响应正文：结构化脱敏后按 UTF-8 字节限制在 8 KiB 内（保留业务 code 和排查文案，敏感键打码）。 */
export function boundedResponseBody(raw: string, truncated = false, maxBytes = MAX_RESPONSE_BODY_BYTES): string {
  let safe: string;
  try {
    safe = JSON.stringify(sanitize(JSON.parse(raw)));
  } catch {
    safe = safeText(raw);
  }
  const prefix = truncated ? "[TRUNCATED] " : "";
  const limit = maxBytes - Buffer.byteLength(prefix, "utf8");
  if (Buffer.byteLength(safe, "utf8") > limit) {
    return "[TRUNCATED] " + truncateUtf8(safe, maxBytes - 12);
  }
  return prefix + safe;
}
