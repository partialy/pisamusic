import { describe, expect, it } from "vitest";
import {
  buildProxyImageUrl,
  normalizeImageCacheUrl,
  parseProxyImageUrl,
  shouldBypassImageCache,
} from "./urlPolicy";

const HTTPS = ["https", "://"].join("");
const HTTP = ["http", "://"].join("");
const R2_HOST = ["bucket", "account", "r2", "cloudflarestorage", "com"].join(".");

describe("imageCache urlPolicy", () => {
  it("normalizes http/https urls and rejects non-http protocols", () => {
    const wyUrl = `${HTTPS}p1.music.test/a.jpg`;
    const qqUrl = `${HTTP}y.gtimg.test/music/photo_new/T002R300x300M000abc.jpg`;
    expect(normalizeImageCacheUrl(`  ${wyUrl}  `)).toBe(wyUrl);
    expect(normalizeImageCacheUrl(qqUrl)).toBe(qqUrl);
    expect(normalizeImageCacheUrl("data:image/png;base64,AAA")).toBeNull();
    expect(normalizeImageCacheUrl(`blob:${HTTPS}app.test/1`)).toBeNull();
    expect(normalizeImageCacheUrl("file:///C:/cover.jpg")).toBeNull();
    expect(normalizeImageCacheUrl(`pm-image://cache?url=${encodeURIComponent(wyUrl)}`)).toBeNull();
    expect(normalizeImageCacheUrl("")).toBeNull();
  });

  it("caches public music cover CDNs even with generic sign/param query strings", () => {
    expect(shouldBypassImageCache(`${HTTPS}p2.music.test/abc/10995116.jpg?param=300y300`)).toBe(false);
    expect(shouldBypassImageCache(`${HTTPS}imge.kugou.test/stdmusic/400/20260101/cover.jpg?sign=abcdef`)).toBe(false);
    expect(shouldBypassImageCache(`${HTTPS}y.gtimg.test/music/photo_new/T002R500x500M000xyz.jpg?max_age=2592000`)).toBe(false);
    expect(shouldBypassImageCache(`${HTTPS}pisamusic.test/uploads/avatar/u1.webp`)).toBe(false);
  });

  it("bypasses local, non-http, R2/OSS/S3/COS presigned URLs, and IM/QR/captcha paths", () => {
    expect(shouldBypassImageCache("data:image/webp;base64,123")).toBe(true);
    expect(shouldBypassImageCache(`blob:${HTTP}localhost:5173/abc`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTP}127.0.0.1:8080/cover.png`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTP}localhost:5173/logo.png`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}${R2_HOST}/img.webp`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}cdn.test/a.webp?X-Amz-Signature=abc&X-Amz-Expires=300`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}cdn.test/a.webp?OSSAccessKeyId=LTAI&Signature=xyz`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}cdn.test/a.webp?q-signature=abc`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}pisamusic.test/api/im/attachments/123`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}pisamusic.test/api/auth/qr/123.png`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}auth.test/captcha/image.png`)).toBe(true);
    expect(shouldBypassImageCache(`${HTTPS}cdn.test/attachment/1.png?token=secret`)).toBe(true);
  });

  it("round-trips proxy image url with optional version tag", () => {
    const origin = `${HTTPS}p1.music.test/a/b.jpg?param=200y200&x=1`;
    const proxy = buildProxyImageUrl(origin);
    expect(proxy.startsWith("pm-image://cache?")).toBe(true);
    expect(parseProxyImageUrl(proxy)).toBe(origin);

    const versioned = buildProxyImageUrl(origin, "1-2");
    expect(versioned).toContain("v=1-2");
    expect(parseProxyImageUrl(versioned)).toBe(origin);
    expect(parseProxyImageUrl(`${HTTPS}p1.music.test/a.jpg`)).toBeNull();
  });
});
