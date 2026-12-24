import { app, net, protocol, session } from "electron";
import path from "node:path";
import { setupEnvironmentUserDataPaths } from "../core/appPaths";
import { logger } from "../utils/logger";
import {
  DiskImageCache,
  MAX_IMAGE_CACHE_BYTES,
  type ImageCacheRecord,
  type ImageCacheSnapshot,
  type ImageFetchResult,
} from "./diskImageCache";
import {
  IMAGE_CACHE_SCHEME,
  buildProxyImageUrl,
  parseProxyImageUrl,
  shouldBypassImageCache,
} from "./urlPolicy";

const FETCH_TIMEOUT_MS = 20_000;

let cacheInstance: DiskImageCache | null = null;
let schemeRegistered = false;
let protocolHandled = false;
let interceptorRegistered = false;

function getImageCacheDirectory(): string {
  setupEnvironmentUserDataPaths();
  const base = app?.getPath ? app.getPath("userData") : path.join(process.cwd(), "userData");
  return path.join(base, "cache", "image_cache");
}

function buildFetchHeaders(url: string, extra?: Record<string, string>): Record<string, string> {
  const headers: Record<string, string> = {
    Accept: "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8",
    ...extra,
  };
  try {
    const host = new URL(url).hostname.toLowerCase();
    if (
      host.endsWith(".hdslb.com") ||
      host.endsWith(".bilivideo.com") ||
      host.endsWith(".bilivideo.cn") ||
      host.endsWith(".bilivideo.net")
    ) {
      headers.Referer = "https://www.bilibili.com/";
    }
  } catch {
    // 忽略无效 URL
  }
  return headers;
}

async function fetchImageFromNetwork(
  url: string,
  extraHeaders?: Record<string, string>,
): Promise<ImageFetchResult | null> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), FETCH_TIMEOUT_MS);
  try {
    const response = await net.fetch(url, {
      method: "GET",
      headers: buildFetchHeaders(url, extraHeaders),
      redirect: "follow",
      cache: "no-store",
      signal: controller.signal,
    });
    if (!response.ok) {
      return {
        status: response.status,
        bytes: Buffer.alloc(0),
        contentType: response.headers.get("content-type"),
      };
    }
    const arrayBuffer = await response.arrayBuffer();
    return {
      status: response.status,
      bytes: Buffer.from(arrayBuffer),
      contentType: response.headers.get("content-type"),
    };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function ensureCacheInstance(): DiskImageCache {
  if (!cacheInstance) {
    cacheInstance = new DiskImageCache({
      directory: getImageCacheDirectory(),
      maxBytes: MAX_IMAGE_CACHE_BYTES,
      fetcher: fetchImageFromNetwork,
    });
  }
  return cacheInstance;
}

export function registerImageCacheScheme(): void {
  if (schemeRegistered) return;
  protocol.registerSchemesAsPrivileged([
    {
      scheme: IMAGE_CACHE_SCHEME,
      privileges: {
        standard: true,
        secure: true,
        supportFetchAPI: true,
        corsEnabled: true,
        bypassCSP: true,
      },
    },
  ]);
  schemeRegistered = true;
}

async function handleProtocolRequest(request: Request): Promise<Response> {
  const originUrl = parseProxyImageUrl(request.url);
  if (!originUrl) {
    return new Response(null, { status: 400 });
  }

  const cache = ensureCacheInstance();
  const record = await cache.getOrFetch(originUrl);
  if (!record) {
    return new Response(null, {
      status: 502,
      headers: {
        "Cache-Control": "no-store",
        "Access-Control-Allow-Origin": "*",
      },
    });
  }

  return new Response(new Uint8Array(record.bytes), {
    status: 200,
    headers: {
      "Content-Type": record.contentType,
      "Content-Length": String(record.bytes.byteLength),
      "Cache-Control": "public, max-age=31536000, immutable",
      "Access-Control-Allow-Origin": "*",
      "Cross-Origin-Resource-Policy": "cross-origin",
    },
  });
}

export async function setupImageCacheProtocol(): Promise<void> {
  try {
    const cache = ensureCacheInstance();
    await cache.initialize();

    if (!protocolHandled) {
      protocol.handle(IMAGE_CACHE_SCHEME, (request) => handleProtocolRequest(request));
      protocolHandled = true;
    }

    if (!interceptorRegistered) {
      session.defaultSession.webRequest.onBeforeRequest(
        {
          urls: ["http://*/*", "https://*/*"],
          types: ["image"],
        },
        (details, callback) => {
          if (
            details.method !== "GET" ||
            details.resourceType !== "image" ||
            details.webContentsId === undefined ||
            shouldBypassImageCache(details.url)
          ) {
            callback({});
            return;
          }
          const versionTag = cache.getVersionTag(details.url);
          callback({ redirectURL: buildProxyImageUrl(details.url, versionTag) });
        },
      );
      interceptorRegistered = true;
    }
  } catch (error) {
    logger.warn("图片缓存初始化失败，已回退为原生图片加载", {
      message: error instanceof Error ? error.message : String(error),
    });
  }
}

export async function readCachedImage(url: string): Promise<ImageCacheRecord | null> {
  return ensureCacheInstance().readCached(url);
}

export async function isImageCached(url: string): Promise<boolean> {
  return ensureCacheInstance().isCached(url);
}

export async function getOrFetchImage(
  url: string,
  options?: { forceRefresh?: boolean },
): Promise<ImageCacheRecord | null> {
  return ensureCacheInstance().getOrFetch(url, options);
}

export async function putCachedImage(
  url: string,
  bytes: Buffer | Uint8Array,
  contentType?: string,
): Promise<boolean> {
  return ensureCacheInstance().put(url, bytes, contentType);
}

export async function evictCachedImage(url: string): Promise<boolean> {
  return ensureCacheInstance().evict(url);
}

export async function clearImageCache(): Promise<void> {
  await ensureCacheInstance().clear();
}

export async function getImageCacheSnapshot(): Promise<ImageCacheSnapshot> {
  return ensureCacheInstance().snapshot();
}

export function closeImageCache(): void {
  cacheInstance?.close();
  cacheInstance = null;
}

export type { ImageCacheRecord, ImageCacheSnapshot } from "./diskImageCache";
export { IMAGE_CACHE_SCHEME, buildProxyImageUrl, parseProxyImageUrl, shouldBypassImageCache } from "./urlPolicy";
