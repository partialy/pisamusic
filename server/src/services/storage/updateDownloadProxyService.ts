import { createHash } from "node:crypto";
import { configManager } from "../../config/configManager";
import {
  DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS,
  UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY,
  UPDATE_DOWNLOAD_PROXY_ENABLED_KEY,
  UPDATE_DOWNLOAD_PROXY_SECRET_KEY,
  UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY,
  isUpdateDownloadProxyReady,
  normalizeUpdateDownloadProxyBaseUrl,
  normalizeUpdateDownloadProxySecret,
  normalizeUpdateDownloadProxyTtlSeconds,
  readUpdateDownloadProxyConfig,
} from "../../config/updateDownloadProxy";
import {
  readActiveDesktopUpdateAsset,
  readReleaseFileById,
  type AppUpdate,
  type DesktopUpdaterConfig,
  type ReleaseInfo,
} from "../../db/configStore";
import { invalidateAppConfigCache } from "../appConfigCache";
import { releaseStorageUrl } from "./objectStorage";
import type { StorageObject } from "./types";

const PROXY_RELEASE_KEY_PREFIX_RE = /^pisamusic\/(releases|desktop-updates)\//;
const RELEASE_FILE_DOWNLOAD_PATH_RE = /\/api\/config\/release-files\/([^/?#]+)\/download/;

export class UpdateDownloadProxyError extends Error {
  constructor(
    message: string,
    public readonly status = 400,
  ) {
    super(message);
  }
}

export type AdminUpdateDownloadProxyView = {
  enabled: boolean;
  baseUrl: string;
  hasSecret: boolean;
  secretPreview: string;
  ttlSeconds: number;
  ready: boolean;
};

export type SaveUpdateDownloadProxyInput = {
  enabled?: unknown;
  baseUrl?: unknown;
  secret?: unknown;
  clearSecret?: unknown;
  ttlSeconds?: unknown;
};

function maskSecret(secret: string): string {
  if (!secret) return "";
  if (secret.length <= 8) return "****";
  return `${secret.slice(0, 4)}****${secret.slice(-4)}`;
}

export function extractReleaseFileIdFromUrl(downloadUrl: string): string | null {
  const match = String(downloadUrl ?? "").match(RELEASE_FILE_DOWNLOAD_PATH_RE);
  if (!match?.[1]) return null;
  try {
    return decodeURIComponent(match[1]);
  } catch {
    return match[1];
  }
}

export function isProxySupportedReleaseObject(object: StorageObject): boolean {
  return object.provider === "r2" && PROXY_RELEASE_KEY_PREFIX_RE.test(object.objectKey);
}

/**
 * 与国外 Nginx Lua 验签规则保持逐字节一致：
 * md5_base64url("${expires}${uri} ${secret}")
 */
export function signUpdateProxyUrl(
  baseUrl: string,
  objectKey: string,
  secret: string,
  ttlSeconds = DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS,
  nowMs = Date.now(),
): { url: string; expiresAt: number } {
  const cleanOrigin = normalizeUpdateDownloadProxyBaseUrl(baseUrl);
  const cleanSecret = normalizeUpdateDownloadProxySecret(secret);
  if (!cleanOrigin || !cleanSecret) {
    throw new UpdateDownloadProxyError("加速代理配置不完整", 500);
  }
  const uri = "/" + objectKey.split("/").map(encodeURIComponent).join("/");
  const expires = Math.floor(nowMs / 1000) + ttlSeconds;
  const md5 = createHash("md5")
    .update(`${expires}${uri} ${cleanSecret}`)
    .digest("base64url");
  return {
    url: `${cleanOrigin}${uri}?md5=${md5}&expires=${expires}`,
    expiresAt: expires * 1000,
  };
}

export function getAdminUpdateDownloadProxyConfig(): AdminUpdateDownloadProxyView {
  const cfg = readUpdateDownloadProxyConfig();
  return {
    enabled: cfg.enabled,
    baseUrl: cfg.baseUrl,
    hasSecret: Boolean(cfg.secret),
    secretPreview: maskSecret(cfg.secret),
    ttlSeconds: cfg.ttlSeconds,
    ready: isUpdateDownloadProxyReady(cfg),
  };
}

export async function saveAdminUpdateDownloadProxyConfig(
  input: SaveUpdateDownloadProxyInput,
): Promise<AdminUpdateDownloadProxyView> {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    throw new UpdateDownloadProxyError("请求体必须是对象", 400);
  }

  const current = readUpdateDownloadProxyConfig();
  const enabled = typeof input.enabled === "boolean" ? input.enabled : current.enabled;

  let baseUrl: string;
  try {
    baseUrl =
      input.baseUrl !== undefined
        ? normalizeUpdateDownloadProxyBaseUrl(input.baseUrl)
        : current.baseUrl;
  } catch (e) {
    throw new UpdateDownloadProxyError(e instanceof Error ? e.message : "代理地址不合法", 400);
  }

  const clearSecret = input.clearSecret === true;
  let secret = current.secret;
  if (clearSecret) {
    secret = "";
  } else if (input.secret !== undefined) {
    if (typeof input.secret !== "string") {
      throw new UpdateDownloadProxyError("签名密钥必须为字符串", 400);
    }
    const trimmed = input.secret.trim();
    if (trimmed) {
      try {
        secret = normalizeUpdateDownloadProxySecret(trimmed);
      } catch (e) {
        throw new UpdateDownloadProxyError(e instanceof Error ? e.message : "签名密钥不合法", 400);
      }
    }
  }

  let ttlSeconds = current.ttlSeconds;
  if (input.ttlSeconds !== undefined && input.ttlSeconds !== null && input.ttlSeconds !== "") {
    try {
      ttlSeconds = normalizeUpdateDownloadProxyTtlSeconds(input.ttlSeconds);
    } catch (e) {
      throw new UpdateDownloadProxyError(e instanceof Error ? e.message : "签名有效期不合法", 400);
    }
  }

  if (enabled) {
    if (!baseUrl) {
      throw new UpdateDownloadProxyError("开启加速代理前请先填写代理服务器地址", 400);
    }
    if (!secret) {
      throw new UpdateDownloadProxyError("开启加速代理前请先填写签名共享密钥", 400);
    }
  }

  await configManager.setMany([
    { key: UPDATE_DOWNLOAD_PROXY_ENABLED_KEY, value: enabled },
    { key: UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY, value: baseUrl },
    { key: UPDATE_DOWNLOAD_PROXY_SECRET_KEY, value: secret },
    { key: UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY, value: ttlSeconds },
  ]);
  invalidateAppConfigCache();
  return getAdminUpdateDownloadProxyConfig();
}

export async function resolveReleaseProxyDownloadUrl(
  object: StorageObject,
  nowMs = Date.now(),
): Promise<{ url: string; proxied: boolean; expiresAt?: number }> {
  const cfg = readUpdateDownloadProxyConfig();
  if (!isUpdateDownloadProxyReady(cfg)) {
    throw new UpdateDownloadProxyError("加速代理未开启或配置不完整", 404);
  }
  if (!isProxySupportedReleaseObject(object)) {
    return {
      url: await releaseStorageUrl(object),
      proxied: false,
    };
  }
  const signed = signUpdateProxyUrl(cfg.baseUrl, object.objectKey, cfg.secret, cfg.ttlSeconds, nowMs);
  return {
    url: signed.url,
    proxied: true,
    expiresAt: signed.expiresAt,
  };
}

export async function canUseBackupProxyForReleaseUrl(
  downloadUrl: string,
): Promise<{ available: boolean; fileId: string | null }> {
  if (!isUpdateDownloadProxyReady()) {
    return { available: false, fileId: null };
  }
  const fileId = extractReleaseFileIdFromUrl(downloadUrl);
  if (!fileId) {
    return { available: false, fileId: null };
  }
  const file = await readReleaseFileById(fileId);
  if (!file || file.status !== "uploaded" || !isProxySupportedReleaseObject(file)) {
    return { available: false, fileId: null };
  }
  return { available: true, fileId: file.id };
}

export async function canUseBackupProxyForDesktopUpdater(
  platform = "win32",
  arch = "x64",
): Promise<boolean> {
  if (!isUpdateDownloadProxyReady()) return false;
  const latest = await readActiveDesktopUpdateAsset("latest.yml", platform, arch);
  return Boolean(latest && isProxySupportedReleaseObject(latest));
}

export function buildBackupDesktopFeedUrl(
  feedBaseUrl: string,
  absolutizeUrl?: (url: string) => string,
): string {
  const trimmed = String(feedBaseUrl ?? "").trim().replace(/\/+$/, "");
  if (trimmed) {
    try {
      const parsed = new URL(trimmed);
      const match = parsed.pathname.match(/^\/api\/config\/desktop-updates\/(win32\/x64)$/);
      if (match?.[1]) {
        return `${parsed.origin}/api/config/desktop-updates/backup/${match[1]}`;
      }
    } catch {
      // 回落到当前请求域名拼接。
    }
  }
  const relative = "/api/config/desktop-updates/backup/win32/x64";
  return absolutizeUrl ? absolutizeUrl(relative) : relative;
}

export async function decorateAppUpdateWithBackupProxy<T extends AppUpdate>(
  update: T,
  absolutizeUrl: (url: string) => string,
): Promise<T> {
  const downloadUrl = absolutizeUrl(update.downloadUrl);
  const { available, fileId } = await canUseBackupProxyForReleaseUrl(update.downloadUrl);
  if (!available || !fileId) {
    return {
      ...update,
      downloadUrl,
      backupDownloadAvailable: false,
    };
  }
  return {
    ...update,
    downloadUrl,
    backupDownloadAvailable: true,
    backupDownloadUrl: absolutizeUrl(
      `/api/config/release-files/${encodeURIComponent(fileId)}/download?route=backup`,
    ),
    backupDownloadResolveUrl: absolutizeUrl(
      `/api/config/release-files/${encodeURIComponent(fileId)}/backup-url`,
    ),
  };
}

export async function decorateDesktopUpdaterConfigWithBackupProxy(
  desktop: DesktopUpdaterConfig | undefined,
  absolutizeUrl?: (url: string) => string,
): Promise<DesktopUpdaterConfig | undefined> {
  if (!desktop) return desktop;
  const available = await canUseBackupProxyForDesktopUpdater();
  if (!available) {
    return {
      ...desktop,
      backupDownloadAvailable: false,
    };
  }
  return {
    ...desktop,
    backupDownloadAvailable: true,
    backupFeedBaseUrl: buildBackupDesktopFeedUrl(desktop.feedBaseUrl, absolutizeUrl),
  };
}

export function decorateReleaseForBackupCheck(
  release: ReleaseInfo,
  absolutizeUrl: (url: string) => string,
): Promise<ReleaseInfo> {
  return decorateAppUpdateWithBackupProxy(release, absolutizeUrl);
}
