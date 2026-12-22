import { beginDiagnostic } from "./capture";

const assetPath = /[.](avif|gif|ico|jpeg|jpg|png|svg|webp|aac|flac|m4a|m3u8|mp3|mp4|ogg|wav|woff2?|ttf|otf|zip)$/i;

function skip(url: URL, headers: Headers): boolean {
  return !["http:", "https:"].includes(url.protocol) ||
    /^\/api\/(client-logs|fault-reports|playback-source-traces|music-credentials\/login)(?:\/|$)/.test(url.pathname) ||
    headers.has("Range") || /^(audio|video|image)\//i.test(headers.get("Accept") ?? "") ||
    assetPath.test(url.pathname);
}

/** 业务请求统一采集。媒体和文件传输直接使用它们的原始传输客户端。 */
export async function diagnosticFetch(url: string | URL, options: RequestInit = {}): Promise<Response> {
  const address = new URL(url);
  if (skip(address, new Headers(options.headers))) return fetch(url, options);
  const finish = beginDiagnostic("network_gateway");
  const request = {url: address.toString(), method: options.method ?? "GET"};
  try {
    const response = await fetch(url, options);
    const type = response.headers.get("content-type") ?? "";
    if (!/^(audio|video|image)\//i.test(type) && !/^(application\/vnd.apple.mpegurl|application\/x-mpegurl)/i.test(type)) {
      finish(response.status >= 400 ? "failed" : "ok", {status:response.status,httpFailure:request});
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
