import { MusicLinkError } from "../musicLinks/types";
import { youtubeCredentialForWorker } from "./browserCredential";

const errorMessages: Record<string, string> = {
  CREDENTIAL_INVALID: "YouTube 登录态已失效，请更换凭据",
  CONTENT_NOT_ALLOWED: "此歌曲未开放 YouTube 直链播放",
  PLAYBACK_RESTRICTED: "YouTube 限制了此歌曲的播放",
  NO_DIRECT_URL: "YouTube 未返回可用的音频直链",
  MEDIA_LINK_REJECTED: "YouTube 媒体地址无法通过播放探测",
  UPSTREAM_LIMITED: "YouTube 请求受限，请稍后再试",
  UPSTREAM_RESTRICTED: "YouTube 拒绝了该请求",
};

export class YoutubeServiceError extends MusicLinkError {
  constructor(status: number, readonly code: string) {
    super(status, errorMessages[code] ?? "YouTube 音源服务暂不可用");
  }
}

function serviceConfig() {
  const location = process.env.YT_MUSIC_SERVICE_URL?.trim();
  const token = process.env.YT_MUSIC_SERVICE_TOKEN?.trim();
  if (!location || !token || !/^[A-Za-z0-9_-]{32,256}$/.test(token) || !URL.canParse(location)) {
    throw new MusicLinkError(503, "YouTube 音源服务未配置");
  }
  const base = new URL(location);
  const loopback = ["localhost", "127.0.0.1", "[::1]"].includes(base.hostname);
  if ((base.protocol !== "https:" && !(loopback && base.protocol === "http:")) ||
      base.username || base.password || base.search || base.hash) {
    throw new MusicLinkError(503, "YouTube 音源服务地址无效");
  }
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  return { base, token };
}

async function call(path: string, body?: unknown): Promise<unknown> {
  const { base, token } = serviceConfig();
  let response: Response;
  try {
    response = await fetch(new URL(path, base), {
      method: body === undefined ? "GET" : "POST", redirect: "error", signal: AbortSignal.timeout(18000),
      headers: { Authorization: "Bearer " + token, ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  } catch {
    throw new YoutubeServiceError(502, "UPSTREAM_UNAVAILABLE");
  }
  const result = await response.json().catch(() => null);
  if (!response.ok || result?.success !== true) {
    const code = typeof result?.code === "string" && Object.hasOwn(errorMessages, result.code) ? result.code : "UPSTREAM_UNAVAILABLE";
    throw new YoutubeServiceError(code === "CREDENTIAL_INVALID" ? 424 :
      [403, 429].includes(response.status) ? response.status : 502, code);
  }
  return result.data;
}

export async function validateYoutubeCredential(raw: string): Promise<void> {
  const data = await call("internal/credential/validate", { credential: youtubeCredentialForWorker(raw) });
  if (!data || typeof data !== "object" || !("authenticated" in data) || data.authenticated !== true) {
    throw new YoutubeServiceError(502, "UPSTREAM_UNAVAILABLE");
  }
}

export async function requestYoutubeLink(id: string, raw: string): Promise<string> {
  const data = await call("internal/song/url", { id, credential: youtubeCredentialForWorker(raw) });
  if (typeof data !== "string" || !URL.canParse(data)) throw new YoutubeServiceError(502, "NO_DIRECT_URL");
  const url = new URL(data);
  if (url.protocol !== "https:" || !url.hostname.endsWith(".googlevideo.com") ||
      url.port || url.username || url.password || url.hash) throw new YoutubeServiceError(502, "NO_DIRECT_URL");
  return data;
}

export async function requestYoutubeSearch(keyword: string, offset: number, limit: number) {
  const query = new URLSearchParams({ platform: "yt", keyword, offset: String(offset), limit: String(limit) });
  const data = await call("api/v1/lib/song/search?" + query);
  if (!Array.isArray(data)) throw new YoutubeServiceError(502, "UPSTREAM_UNAVAILABLE");
  return data;
}
