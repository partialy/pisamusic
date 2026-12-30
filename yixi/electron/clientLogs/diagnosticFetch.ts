import { beginDiagnostic } from "./capture";

const assetPath = /[.](avif|gif|ico|jpeg|jpg|png|svg|webp|aac|flac|m4a|m3u8|mp3|mp4|ogg|wav|woff2?|ttf|otf|zip)$/i;
const BODY_READ_TIMEOUT_MS = 800;
export const MAX_RAW_READ_BYTES = 64 * 1024;

function skip(url: URL, headers: Headers): boolean {
  return !["http:", "https:"].includes(url.protocol) ||
    /^\/api\/(client-logs|fault-reports|playback-source-traces|music-credentials\/login)(?:\/|$)/.test(url.pathname) ||
    headers.has("Range") || /^(audio|video|image)\//i.test(headers.get("Accept") ?? "") ||
    assetPath.test(url.pathname);
}

/** 仅对失败响应做有界文本读取，clone 避免消费调用方的响应体；读取上界大于输出上界以保留完整 JSON 结构供脱敏。 */
async function readFailureBody(response: Response): Promise<{text: string; truncated: boolean} | undefined> {
  const type = (response.headers.get("content-type") ?? "").split(";")[0].trim().toLowerCase();
  if (type === "text/event-stream" || !(type.endsWith("/json") || type.endsWith("+json") || /^text\//.test(type))) return undefined;
  const length = Number(response.headers.get("content-length"));
  if (Number.isFinite(length) && length > MAX_RAW_READ_BYTES) return undefined;
  const reader = response.clone().body?.getReader();
  if (!reader) return undefined;
  const decoder = new TextDecoder("utf-8");
  const chunks: string[] = [];
  let bytes = 0;
  let truncated = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    while (true) {
      const pending = reader.read().catch(() => ({done: true as const, value: undefined}));
      const timeout = new Promise<"timeout">(resolve => {
        timer = setTimeout(() => resolve("timeout"), BODY_READ_TIMEOUT_MS);
      });
      const result = await Promise.race([pending, timeout]);
      clearTimeout(timer);
      timer = undefined;
      if (result === "timeout" || result.done || !result.value) {
        if (result === "timeout") truncated = true;
        break;
      }
      const value = result.value;
      const remaining = MAX_RAW_READ_BYTES - bytes;
      if (value.byteLength >= remaining) {
        chunks.push(decoder.decode(value.subarray(0, remaining), {stream: true}));
        truncated = true;
        break;
      }
      chunks.push(decoder.decode(value, {stream: true}));
      bytes += value.byteLength;
    }
    chunks.push(decoder.decode());
    const text = chunks.join("");
    return text ? {text, truncated} : undefined;
  } catch {
    return undefined;
  } finally {
    if (timer) clearTimeout(timer);
    reader.cancel().catch(() => {});
  }
}

/** 业务请求统一采集。媒体和文件传输直接使用它们的原始传输客户端。 */
export async function diagnosticFetch(url: string | URL, options: RequestInit = {}): Promise<Response> {
  const address = new URL(url);
  if (skip(address, new Headers(options.headers))) return fetch(url, options);
  const finish = beginDiagnostic("network_gateway");
  const request = {url: address.toString(), method: options.method ?? "GET"};
  try {
    const response = await fetch(url, options);
    const serverRequestId = response.headers.get("x-request-id")?.trim() || undefined;
    const type = response.headers.get("content-type") ?? "";
    if (!/^(audio|video|image)\//i.test(type) && !/^(application\/vnd.apple.mpegurl|application\/x-mpegurl)/i.test(type)) {
      if (response.status >= 400) {
        const failureBody = await readFailureBody(response);
        finish("failed", {
          status: response.status,
          httpFailure: request,
          serverRequestId,
          responseBody: failureBody?.text,
          responseBodyTruncated: failureBody?.truncated,
        });
      } else {
        finish("ok", {status: response.status, httpFailure: request, serverRequestId});
      }
    }
    return response;
  } catch (error) {
    finish(options.signal?.aborted && options.signal.reason?.name !== "TimeoutError" ? "cancelled" : "failed", {
      httpFailure:request,
      errorMessage:error instanceof Error ? error.name : "UnknownError",
    });
    throw error;
  }
}
