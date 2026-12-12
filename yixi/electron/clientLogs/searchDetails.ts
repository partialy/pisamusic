/** Search diagnostics: bounded response envelope, never raw data, query, headers or credentials. */
type Dict = Record<string, unknown>;
const obj = (v: unknown): Dict => v && typeof v === "object" ? v as Dict : {};
export function safeDiagnosticMessage(value: unknown): string | undefined {
  if (typeof value !== "string" || !value.trim()) return;
  // Free-form server errors can echo sensitive request values. Drop suspicious messages entirely.
  if (/(?:https?:|bearer\s|cookie|token|authorization|password|secret|signature|credential|session[_ -]?id|api[_ -]?key|[\w.+-]+@[\w.-]+\.[a-z]{2,}|[a-z]:[\\/]|[A-Za-z0-9_-]{24,}|\b\d{7,}\b|[{}<>]|[\r\n])/i.test(value)) return "[REDACTED]";
  return value.trim().slice(0, 256);
}
export function safeBusinessCode(value: unknown): number | undefined {
  return typeof value === "number" && Number.isSafeInteger(value) ? value : undefined;
}
export function searchRoute(path: unknown): string | undefined {
  if (typeof path !== "string" || path.length > 128 || !/^\/[a-zA-Z0-9_/-]+$/.test(path)) return;
  if (/\/(?:search(?:_by_type|\/search_by_type|\/suggest|\/song)?|getSearchTip|hot_tab|search\/hot|cloudsearch(?:\/pc)?)$/i.test(path)) return path;
}
export type SearchHttpDetails = {
  method?: unknown; requestPath?: unknown; status?: unknown; businessCode?: unknown;
  responseSuccess?: unknown; responseMessage?: unknown; responseFormat?: unknown; errorMessage?: unknown;
};
export function isExplicitSearchFailure(response: unknown): boolean {
  const r = obj(response);
  return r.success === false ||
    (typeof r.code === "number" && ![0,200].includes(r.code)) ||
    (typeof r.error_code === "number" && r.error_code !== 0) ||
    (typeof r.status === "number" && (r.status === 0 || r.status >= 400));
}
export function searchResponseDetails(response: unknown): SearchHttpDetails {
  const r = obj(response);
  return {
    businessCode: safeBusinessCode(r.code) ?? safeBusinessCode(r.error_code),
    responseSuccess: typeof r.success === "boolean" ? r.success : undefined,
    responseMessage: safeDiagnosticMessage(r.msg ?? r.message ?? r.error ?? r.detail),
    responseFormat: response == null ? "empty" : Array.isArray(response) ? "array" : typeof response === "object" ? "object" : "invalid",
  };
}
export function diagnosticErrorDetails(error: unknown): SearchHttpDetails {
  const e = obj(error);
  return {
    status: "httpStatus" in e ? e.httpStatus ?? undefined : e.status,
    businessCode: safeBusinessCode(e.code),
    errorMessage: safeDiagnosticMessage(e.message) ?? (error instanceof Error ? error.name : "UnknownError"),
  };
}
export function safeSearchDetails(details: SearchHttpDetails) {
  const requestPath = searchRoute(details.requestPath);
  const method = typeof details.method === "string" && /^(GET|POST|PUT|DELETE|PATCH|HEAD)$/.test(details.method) ? details.method : undefined;
  const businessCode = safeBusinessCode(details.businessCode);
  const responseMessage = safeDiagnosticMessage(details.responseMessage);
  const errorMessage = safeDiagnosticMessage(details.errorMessage);
  const responseFormat = typeof details.responseFormat === "string" && ["empty","array","object","invalid"].includes(details.responseFormat) ? details.responseFormat : undefined;
  return {method,requestPath,businessCode,responseSuccess:typeof details.responseSuccess === "boolean" ? details.responseSuccess : undefined,responseMessage,responseFormat,errorMessage};
}
