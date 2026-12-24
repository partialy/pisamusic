export const IMAGE_CACHE_SCHEME = "pm-image";
const IMAGE_CACHE_HOST = "cache";

const LOCAL_HOSTNAMES = new Set(["localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0"]);

/**
 * R2 / S3 / OSS / COS 临时预签名参数（小写匹配）。
 * 刻意不包含宽泛的 `sign` / `expires`，避免误跳过公开音乐封面 CDN URL。
 */
const PRIVATE_SIGNED_QUERY_KEYS = new Set([
  "x-amz-signature",
  "x-amz-credential",
  "x-amz-security-token",
  "x-amz-expires",
  "awsaccesskeyid",
  "ossaccesskeyid",
  "x-oss-signature",
  "x-oss-security-token",
  "x-oss-credential",
  "q-signature",
  "q-sign-algorithm",
  "q-ak",
]);

const PRIVATE_OR_EPHEMERAL_PATH_PATTERNS = [
  /\/api\/im\//i,
  /\/im\/attachments?\b/i,
  /\/api\/auth\/qr/i,
  /\/(?:qr-?code|captcha)(?:\/|$|\.)/i,
];

export function normalizeImageCacheUrl(rawUrl: string | null | undefined): string | null {
  if (typeof rawUrl !== "string") return null;
  const trimmed = rawUrl.trim();
  if (!trimmed) return null;
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return null;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
  return trimmed;
}

export function shouldBypassImageCache(rawUrl: string | null | undefined): boolean {
  const normalized = normalizeImageCacheUrl(rawUrl);
  if (!normalized) return true;

  let parsed: URL;
  try {
    parsed = new URL(normalized);
  } catch {
    return true;
  }

  const host = parsed.hostname.toLowerCase();
  if (LOCAL_HOSTNAMES.has(host) || host.endsWith(".local")) return true;
  if (host.endsWith(".r2.cloudflarestorage.com")) return true;

  for (const key of parsed.searchParams.keys()) {
    if (PRIVATE_SIGNED_QUERY_KEYS.has(key.toLowerCase())) {
      return true;
    }
  }

  const pathname = parsed.pathname;
  for (const pattern of PRIVATE_OR_EPHEMERAL_PATH_PATTERNS) {
    if (pattern.test(pathname)) return true;
  }

  if (/attachment/i.test(pathname)) {
    for (const key of parsed.searchParams.keys()) {
      const lower = key.toLowerCase();
      if (lower === "token" || lower === "signature" || lower === "sig" || lower === "auth_key") {
        return true;
      }
    }
  }

  return false;
}

export function buildProxyImageUrl(originUrl: string, versionTag?: string): string {
  const params = new URLSearchParams({ url: originUrl });
  if (versionTag) params.set("v", versionTag);
  return `${IMAGE_CACHE_SCHEME}://${IMAGE_CACHE_HOST}?${params.toString()}`;
}

export function parseProxyImageUrl(proxyUrl: string): string | null {
  let parsed: URL;
  try {
    parsed = new URL(proxyUrl);
  } catch {
    return null;
  }
  if (parsed.protocol !== `${IMAGE_CACHE_SCHEME}:`) return null;
  if (parsed.hostname !== IMAGE_CACHE_HOST) return null;
  return normalizeImageCacheUrl(parsed.searchParams.get("url"));
}
