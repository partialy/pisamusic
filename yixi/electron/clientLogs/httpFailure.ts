/** Bounded, redacted HTTP diagnostics. Never persist successful request bodies or credentials. */
const REDACTED = "[REDACTED]";
const sensitive = (key: string) => /(?:auth|cookie|token|password|passwd|secret|signature|credential|session|apikey|accesskey|privatekey|encrypt|encdata|csrf|musicu|musica|nmtid|dfid|userid|deviceid|xpm|^s$|^sign$|^key$|^code$|^nonce$)/i.test(key.replace(/[^a-z0-9]/gi,""));
const fieldLimit = 384;
function safeText(raw: string): string {
  return raw.replace(/(?:https?|file):\/\/[^\s"'<>]+/gi, "[URL]")
    .replace(/\b(?:Bearer|Basic)\s+[^\s,;]+/gi, REDACTED)
    .replace(/(["']?(?:cookie|token|authorization|password|passwd|secret|signature|credential|session|api[_-]?key)["']?\s*[:=]\s*["']?)[^\s,;"'}]+/gi, "$1"+REDACTED)
    .replace(/[A-Za-z0-9_-]{32,}/g, REDACTED)
    .replace(/[\w.+-]+@[\w.-]+\.[a-z]{2,}/gi, REDACTED)
    .slice(0, fieldLimit);
}
function sanitize(value: unknown, depth = 0, request = false): unknown {
  if (value == null || typeof value === "boolean" || typeof value === "number") return value ?? null;
  if (typeof value === "string") return safeText(value);
  if (depth >= 4) return "[MAX_DEPTH]";
  if (Array.isArray(value)) return value.slice(0, 12).map(v => sanitize(v, depth+1, request));
  if (typeof value !== "object") return "[OMITTED]";
  const out: Record<string,unknown> = Object.create(null);
  for (const [k,v] of Object.entries(value).slice(0,24)) {
    if (k === "__proto__" || k === "constructor" || k === "prototype") continue;
    out[safeText(k)] = (sensitive(k) && (request || k !== "code" || typeof v !== "number")) ? REDACTED : sanitize(v, depth+1, request);
  }
  return out;
}
function headersRecord(headers?: RequestInit["headers"]) {
  const out: Record<string,string> = Object.create(null);
  if (!headers) return out;
  try {
    new Headers(headers).forEach((v,k) => {
      if (Object.keys(out).length < 32) out[k] = sensitive(k) || /^(referer|location|proxy-authorization)$/i.test(k) ? REDACTED : safeText(v);
    });
  } catch { /* diagnostic only */ }
  return out;
}
function requestParams(url: URL, body: unknown) {
  const query: Record<string,unknown> = Object.create(null);
  for (const [k,v] of url.searchParams) {
    if (Object.keys(query).length >= 24) break;
    query[safeText(k)] = sensitive(k) ? REDACTED : safeText(v);
  }
  let parsed: unknown = body;
  if (typeof body === "string") {
    try { parsed = JSON.parse(body); } catch { parsed = "[NON_JSON_BODY]"; }
  } else if (body instanceof URLSearchParams) {
    parsed = Object.fromEntries([...body].slice(0,24).map(([k,v]) => [k,sensitive(k)?REDACTED:v]));
  } else if (typeof FormData !== "undefined" && body instanceof FormData) {
    parsed = Object.fromEntries([...body].slice(0,24).map(([k,v]) => [k,sensitive(k)?REDACTED:typeof v === "string"?v:"[FILE]"]));
  } else if (body instanceof ArrayBuffer || ArrayBuffer.isView(body) || (typeof Blob !== "undefined" && body instanceof Blob)) parsed = "[BINARY_BODY]";
  // Request 'code' is often a verification code, never retain it.
  const bodyValue = parsed && typeof parsed === "object" && !Array.isArray(parsed)
    ? Object.fromEntries(Object.entries(parsed).map(([k,v])=>[k,sensitive(k)?REDACTED:v])) : parsed;
  return {query,body:bodyValue === undefined ? null : sanitize(bodyValue,0,true)};
}
export type HttpFailureInput = {url:string;method:string;headers?:RequestInit["headers"];body?:unknown;responseHeaders?:RequestInit["headers"];response?:unknown;privateBody?:boolean};
export function createHttpFailure(input: HttpFailureInput): Record<string,unknown> {
  try {
    const url = new URL(input.url);
    // Private/auth/storage URLs can embed signed paths; keep only static route shape.
    const requestPath = input.privateBody && !url.pathname.startsWith("/api/") ? "/[PRIVATE_PATH]" : url.pathname.split("/").map(s => s.length > 24 || /%|^[0-9]{7,}$/.test(s) ? "[REDACTED]" : s).join("/").slice(0,256);
    let response = input.response;
    if (typeof response === "string") {const raw=response;try {response=JSON.parse(raw);} catch {response=safeText(raw);}}
    return {
      method:input.method,requestPath,requestHost:url.hostname,
      requestHeaders:headersRecord(input.headers),
      requestParams:input.privateBody ? "[PRIVATE_REQUEST]" : requestParams(url,input.body),
      responseHeaders:headersRecord(input.responseHeaders),
      response:input.privateBody ? "[PRIVATE_RESPONSE]" : sanitize(response),
    };
  } catch { return {method:input.method, response:"[DIAGNOSTIC_UNAVAILABLE]"}; }
}
export function boundedHttpFailure(input:HttpFailureInput): Record<string,unknown> {
  const details=createHttpFailure(input);
  // Keep below server's 8192-character JSON bound, leave space for event metadata.
  if (JSON.stringify(details).length > 6500) {
    details.response="[TRUNCATED] "+JSON.stringify(details.response).slice(0,1200);
    if (JSON.stringify(details).length > 6500) details.requestParams="[TRUNCATED] "+JSON.stringify(details.requestParams).slice(0,1000);
    if (JSON.stringify(details).length > 6500) {details.requestHeaders="[TRUNCATED]";details.responseHeaders="[TRUNCATED]";}
  }
  return details;
}
export const MAX_RESPONSE_BODY_BYTES = 8192;
function truncateUtf8(raw: string, maxBytes: number): string {
  const buf = Buffer.from(raw, "utf8");
  if (buf.length <= maxBytes) return raw;
  return buf.subarray(0, maxBytes).toString("utf8").replace(/\uFFFD$/, "");
}
/** 失败响应正文：结构化脱敏后按 UTF-8 字节限制在 8 KiB 内。 */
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
