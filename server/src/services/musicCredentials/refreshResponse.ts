/** 原始刷新响应仅进入加密历史，不进入常规响应和日志。 */
export interface RefreshResponse {
  status: number;
  headers: Record<string, string>;
  setCookies: string[];
  body: string;
  truncated: boolean;
}
export async function captureRefreshResponse(response: Response): Promise<RefreshResponse> {
  const result: RefreshResponse = { status: response.status, headers: Object.fromEntries(response.headers.entries()), setCookies: response.headers.getSetCookie(), body: "", truncated: false };
  const reader = response.body?.getReader();
  if (!reader) return result;
  const chunks: Uint8Array[] = [];
  const limit = 2 * 1024 * 1024;
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const part = value.subarray(0, Math.max(0, limit - size));
      chunks.push(part); size += part.length;
      if (part.length < value.length) { result.truncated = true; break; }
    }
  } catch { result.truncated = true; }
  finally { await reader.cancel().catch(() => {}); reader.releaseLock(); }
  result.body = Buffer.concat(chunks).toString("utf8");
  return result;
}
