/**
 * 统一日志脱敏与错误序列化器：
 * - 敏感凭据保留字段名并打码为 "[REDACTED]"，不隐藏字段存在性；
 * - 文本仅局部替换凭据/本机用户名，绝不因命中关键字抹掉整条错误消息或调用堆栈；
 * - 完整保留排错必需字段：错误名、消息、完整 stack/frames、cause 链、IPC 方法/通道、业务 code 等。
 */

export const REDACTED = "[REDACTED]";
export const REDACTED_EMAIL = "[REDACTED_EMAIL]";

const ALWAYS_SENSITIVE_KEY_RE =
  /^(?:authorization|proxyauthorization|cookie|setcookie|musicu|musica|nmtid|xpmdevicetoken|devicetoken|accesstoken|refreshtoken|idtoken|authtoken|token|password|passwd|pwd|passwordhash|secret|clientsecret|privatekey|apikey|accesskey|credential|credentials|csrf|csrftoken|encdata|signature|sign|xpmsign|xpmnonce|xpmrandom|dfid)$/i;

const SENSITIVE_KEY_SUFFIX_RE =
  /(?:password|passwd|secret|privatekey|apikey|accesskey|authtoken|accesstoken|refreshtoken|devicetoken|cookie|credential|signature)$/i;

const REQUEST_ONLY_SENSITIVE_KEY_RE = /^(?:code|nonce|s|referer|location|smscode|verifycode|captcha)$/i;

const NON_SENSITIVE_EXACT_KEYS = new Set([
  "errorcode",
  "businesscode",
  "bizcode",
  "statuscode",
  "httpstatus",
  "exitcode",
  "ipcmethod",
  "ipcchannel",
  "eventname",
  "traceid",
  "spanid",
  "eventid",
  "sessionid",
  "songid",
  "playlistid",
  "albumid",
  "artistid",
  "filehash",
  "hash",
  "route",
  "component",
  "filename",
  "lineno",
  "colno",
  "stack",
  "frames",
  "message",
  "name",
  "cause",
]);

function normalizeKey(key: string): string {
  return key.replace(/[^a-z0-9]/gi, "").toLowerCase();
}

export function isSensitiveKey(key: string, options: { isRequest?: boolean; value?: unknown } = {}): boolean {
  const normalized = normalizeKey(key);
  if (!normalized || NON_SENSITIVE_EXACT_KEYS.has(normalized)) return false;
  if (ALWAYS_SENSITIVE_KEY_RE.test(normalized) || SENSITIVE_KEY_SUFFIX_RE.test(normalized)) {
    return true;
  }
  if (options.isRequest && REQUEST_ONLY_SENSITIVE_KEY_RE.test(normalized)) {
    return true;
  }
  return false;
}

/**
 * 局部脱敏文本：保留排错结构（换行、{}、<>、行号、文件相对路径、Hash、数字 ID），
 * 仅打码认证头、URL 查询敏感参数、键值形态敏感凭据、邮箱及本机路径用户名。
 */
export function redactSensitiveText(raw: string, maxLen = 12288): string {
  if (!raw) return "";
  let text = raw
    // Bearer / Basic 认证头
    .replace(/\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]{4,}/gi, `$1 ${REDACTED}`)
    // URL query 中的敏感参数值
    .replace(
      /([?&](?:token|access_token|refresh_token|id_token|auth_token|cookie|password|passwd|pwd|secret|sign|signature|api_key|apikey|access_key|credential|music_u|music_a|auth|dfid)=)([^&#\s"'<>]+)/gi,
      `$1${REDACTED}`,
    )
    // 键值形态敏感值（要求显式 : 或 =，不误杀 "Unexpected token '<'" 或已替换的 Bearer [REDACTED]）
    .replace(
      /(["']?(?:authorization|proxy-authorization|cookie|set-cookie|x-pm-device-token|access[_-]?token|refresh[_-]?token|auth[_-]?token|id[_-]?token|token|password|passwd|pwd|secret|signature|credential|api[_-]?key|access[_-]?key|music_u|music_a|dfid)["']?\s*[:=]\s*["']?)(?!\[REDACTED\]|(?:Bearer|Basic)\s+\[REDACTED\])([^\s,;'"}\]]+)/gi,
      `$1${REDACTED}`,
    )
    // 邮箱地址
    .replace(/\b[\w.+-]+@[\w.-]+\.[a-z]{2,}\b/gi, REDACTED_EMAIL)
    // Windows / macOS / Linux 本机用户目录用户名局部脱敏，保留后续工程路径与行号
    .replace(/([A-Za-z]:[\\/]+Users[\\/]+)([^\\/\s"'():]+)/gi, "$1<USER>")
    .replace(/(\/(?:Users|home)\/)([^/\s"'():]+)/g, "$1<USER>");

  if (text.length > maxLen) {
    text = text.slice(0, maxLen) + " ...[TRUNCATED]";
  }
  return text;
}

export type SerializedError = {
  name: string;
  message: string;
  code?: string | number;
  status?: number;
  stack?: string;
  frames?: string[];
  cause?: SerializedError;
  errors?: SerializedError[];
};

/** 从 V8 堆栈提取可读调用帧（保留函数名、脱敏后文件路径及行号列号）。 */
export function extractStackFrames(stack?: string, maxFrames = 20): string[] {
  if (!stack || typeof stack !== "string") return [];
  const lines = stack.split(/\r?\n/);
  const frames: string[] = [];
  for (const rawLine of lines) {
    const trimmed = rawLine.trim();
    if (!trimmed.startsWith("at ")) continue;
    frames.push(redactSensitiveText(trimmed.slice(3), 240));
    if (frames.length >= maxFrames) break;
  }
  return frames;
}

export function serializeError(
  error: unknown,
  options: { maxDepth?: number; maxStackLen?: number } = {},
): SerializedError {
  return serializeErrorInner(error, 0, options.maxDepth ?? 3, options.maxStackLen ?? 12288, new WeakSet());
}

function serializeErrorInner(
  error: unknown,
  depth: number,
  maxDepth: number,
  maxStackLen: number,
  seen: WeakSet<object>,
): SerializedError {
  if (error instanceof Error) {
    seen.add(error);
    const rec = error as Error & Record<string, unknown>;
    const stack = typeof error.stack === "string" ? redactSensitiveText(error.stack, maxStackLen) : undefined;
    const frames = extractStackFrames(stack);
    const result: SerializedError = {
      name: redactSensitiveText(error.name || "Error", 128),
      message: redactSensitiveText(error.message || "", 2048),
    };
    const code = rec.code ?? rec.businessCode;
    if (typeof code === "string" || (typeof code === "number" && Number.isFinite(code))) {
      result.code = typeof code === "string" ? redactSensitiveText(code, 128) : code;
    }
    const status = rec.httpStatus ?? rec.status;
    if (typeof status === "number" && Number.isFinite(status)) {
      result.status = status;
    }
    if (stack) result.stack = stack;
    if (frames.length) result.frames = frames;
    if (depth < maxDepth && rec.cause !== undefined && rec.cause !== null) {
      if (typeof rec.cause !== "object" || !seen.has(rec.cause as object)) {
        result.cause = serializeErrorInner(rec.cause, depth + 1, maxDepth, Math.min(maxStackLen, 4096), seen);
      }
    }
    if (depth < maxDepth && Array.isArray(rec.errors) && rec.errors.length > 0) {
      result.errors = rec.errors
        .slice(0, 5)
        .filter((item) => typeof item !== "object" || item === null || !seen.has(item as object))
        .map((item) => serializeErrorInner(item, depth + 1, maxDepth, 2048, seen));
    }
    return result;
  }

  if (error && typeof error === "object") {
    const rec = error as Record<string, unknown>;
    seen.add(rec);
    const name = typeof rec.name === "string" && rec.name.trim() ? rec.name.trim() : "Error";
    let message = "";
    if (typeof rec.message === "string") {
      message = rec.message;
    } else {
      try {
        message = JSON.stringify(sanitizeStructuredValue(rec, { maxDepth: 2, maxKeys: 12, maxStringLen: 256 }));
      } catch {
        message = String(error);
      }
    }
    const stack = typeof rec.stack === "string" && rec.stack.trim() ? redactSensitiveText(rec.stack, maxStackLen) : undefined;
    const frames = extractStackFrames(stack);
    const result: SerializedError = {
      name: redactSensitiveText(name, 128),
      message: redactSensitiveText(message, 2048),
    };
    const code = rec.code ?? rec.businessCode;
    if (typeof code === "string" || (typeof code === "number" && Number.isFinite(code))) {
      result.code = typeof code === "string" ? redactSensitiveText(code, 128) : code;
    }
    const status = rec.httpStatus ?? rec.status;
    if (typeof status === "number" && Number.isFinite(status)) {
      result.status = status;
    }
    if (stack) result.stack = stack;
    if (frames.length) result.frames = frames;
    if (depth < maxDepth && rec.cause !== undefined && rec.cause !== null) {
      if (typeof rec.cause !== "object" || !seen.has(rec.cause as object)) {
        result.cause = serializeErrorInner(rec.cause, depth + 1, maxDepth, Math.min(maxStackLen, 4096), seen);
      }
    }
    return result;
  }

  return {
    name: "Error",
    message: redactSensitiveText(String(error ?? "Unknown error"), 2048),
  };
}

export type SanitizeOptions = {
  isRequest?: boolean;
  maxDepth?: number;
  maxKeys?: number;
  maxArrayLen?: number;
  maxStringLen?: number;
};

/**
 * 递归脱敏任意结构化对象：
 * - 敏感字段保留 key，值替换为 "[REDACTED]"；
 * - 支持 Error、Date、RegExp、Map、Set、BigInt 与循环引用。
 */
export function sanitizeStructuredValue(value: unknown, options: SanitizeOptions = {}): unknown {
  const maxDepth = options.maxDepth ?? 6;
  const maxKeys = options.maxKeys ?? 40;
  const maxArrayLen = options.maxArrayLen ?? 24;
  const maxStringLen = options.maxStringLen ?? 4096;
  const isRequest = options.isRequest === true;
  return walk(value, 0, new WeakSet());

  function walk(val: unknown, depth: number, seen: WeakSet<object>): unknown {
    if (val === null || val === undefined) return val ?? null;
    if (typeof val === "boolean" || typeof val === "number") return Number.isFinite(val) || typeof val === "boolean" ? val : String(val);
    if (typeof val === "bigint") return val.toString();
    if (typeof val === "string") return redactSensitiveText(val, maxStringLen);
    if (typeof val === "function") return `[Function ${val.name || "anonymous"}]`;
    if (typeof val === "symbol") return val.toString();
    if (val instanceof Date) return Number.isNaN(val.getTime()) ? "Invalid Date" : val.toISOString();
    if (val instanceof RegExp) return val.toString();
    if (val instanceof Error) return serializeError(val);
    if (ArrayBuffer.isView(val)) return `[${val.constructor?.name || "TypedArray"} byteLength=${val.byteLength}]`;
    if (val instanceof ArrayBuffer) return `[ArrayBuffer byteLength=${val.byteLength}]`;

    if (typeof val !== "object") return "[OMITTED]";
    if (seen.has(val)) return "[Circular]";
    if (depth >= maxDepth) return "[MAX_DEPTH]";

    seen.add(val);
    try {
      if (Array.isArray(val)) {
        const sliced = val.slice(0, maxArrayLen).map((item) => walk(item, depth + 1, seen));
        if (val.length > maxArrayLen) {
          sliced.push(`...(${val.length - maxArrayLen} more items)`);
        }
        return sliced;
      }
      if (val instanceof Map) {
        const out: Record<string, unknown> = Object.create(null);
        let count = 0;
        for (const [k, v] of val.entries()) {
          if (count >= maxKeys) break;
          const keyStr = redactSensitiveText(String(k), 128);
          out[keyStr] = isSensitiveKey(keyStr, { isRequest, value: v }) ? REDACTED : walk(v, depth + 1, seen);
          count++;
        }
        return out;
      }
      if (val instanceof Set) {
        return Array.from(val).slice(0, maxArrayLen).map((item) => walk(item, depth + 1, seen));
      }

      const out: Record<string, unknown> = Object.create(null);
      const entries = Object.entries(val as Record<string, unknown>);
      for (const [k, v] of entries.slice(0, maxKeys)) {
        if (k === "__proto__" || k === "constructor" || k === "prototype") continue;
        if (v === undefined) continue;
        const safeKey = redactSensitiveText(k, 128);
        if (isSensitiveKey(safeKey, { isRequest, value: v })) {
          out[safeKey] = REDACTED;
        } else {
          out[safeKey] = walk(v, depth + 1, seen);
        }
      }
      if (entries.length > maxKeys) {
        out._truncatedKeys = entries.length - maxKeys;
      }
      return out;
    } finally {
      seen.delete(val);
    }
  }
}

export function sanitizeContextRecord(
  context?: Record<string, unknown> | null,
  options: SanitizeOptions = {},
): Record<string, unknown> | undefined {
  if (!context || typeof context !== "object" || Array.isArray(context)) return undefined;
  const sanitized = sanitizeStructuredValue(context, options);
  if (!sanitized || typeof sanitized !== "object" || Array.isArray(sanitized)) return undefined;
  const record = sanitized as Record<string, unknown>;
  return Object.keys(record).length > 0 ? record : undefined;
}
