import { configManager } from "./configManager";
import { CONFIG_SECRET_MASK_SENTINEL, type ConfigDefinition } from "./configTypes";

export const UPDATE_DOWNLOAD_PROXY_ENABLED_KEY = "updater.downloadProxyEnabled" as const;
export const UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY = "updater.downloadProxyBaseUrl" as const;
export const UPDATE_DOWNLOAD_PROXY_SECRET_KEY = "updater.downloadProxySecret" as const;
export const UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY = "updater.downloadProxyTtlSeconds" as const;

export const DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS = 900;
export const MIN_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS = 60;
export const MAX_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS = 86400;

export type UpdateDownloadProxyRuntimeConfig = {
  enabled: boolean;
  baseUrl: string;
  secret: string;
  ttlSeconds: number;
};

function parseBooleanValue(val: unknown, fallback = false): boolean {
  if (typeof val === "boolean") return val;
  if (val === "true" || val === 1 || val === "1") return true;
  if (val === "false" || val === 0 || val === "0") return false;
  return fallback;
}

export function normalizeUpdateDownloadProxyBaseUrl(raw: unknown): string {
  if (raw === undefined || raw === null) return "";
  if (typeof raw !== "string") throw new Error("代理地址必须为字符串");
  const trimmed = raw.trim().replace(/\/+$/, "");
  if (!trimmed) return "";
  if (trimmed.length > 512 || /[\s\\]/.test(trimmed)) {
    throw new Error("代理地址格式不正确");
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error("请输入合法的代理域名地址（如 https://proxy.download.yixivip.top）");
  }
  if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
    throw new Error("代理地址仅支持 http:// 或 https:// 协议");
  }
  if (!parsed.hostname || parsed.username || parsed.password) {
    throw new Error("代理地址不能包含账号密码");
  }
  if ((parsed.pathname && parsed.pathname !== "/") || parsed.search || parsed.hash) {
    throw new Error("代理地址仅需填写纯域名 origin，不能包含路径、查询参数或锚点");
  }
  return parsed.origin;
}

export function normalizeUpdateDownloadProxySecret(raw: unknown): string {
  if (raw === undefined || raw === null) return "";
  if (typeof raw !== "string") throw new Error("签名密钥必须为字符串");
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if (trimmed === CONFIG_SECRET_MASK_SENTINEL) {
    throw new Error("签名密钥不能为脱敏掩码");
  }
  if (trimmed.length > 512 || /[\r\n\t\s]/.test(trimmed)) {
    throw new Error("签名密钥不能包含空白字符且长度不能超过 512");
  }
  return trimmed;
}

export function normalizeUpdateDownloadProxyTtlSeconds(raw: unknown): number {
  const num = typeof raw === "number" ? raw : Number(raw);
  if (!Number.isFinite(num) || !Number.isInteger(num)) {
    throw new Error("签名有效期必须为整数秒");
  }
  if (num < MIN_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS || num > MAX_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS) {
    throw new Error(
      `签名有效期必须在 ${MIN_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS} 到 ${MAX_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS} 秒之间`,
    );
  }
  return num;
}

function parseTtlSafely(raw: unknown): number {
  const num = typeof raw === "number" ? raw : Number(raw);
  if (!Number.isFinite(num)) return DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS;
  const integer = Math.trunc(num);
  if (integer < MIN_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS || integer > MAX_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS) {
    return DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS;
  }
  return integer;
}

export const UPDATE_DOWNLOAD_PROXY_CONFIG_DEFINITIONS: readonly ConfigDefinition[] = [
  {
    key: UPDATE_DOWNLOAD_PROXY_ENABLED_KEY,
    group: "storage",
    groupLabel: "版本发布加速代理",
    label: "开启安装包下载加速代理",
    description: "开启后客户端更新弹窗将展示备用加速下载入口（仅对 R2 安装包生效）",
    type: "boolean",
    defaultValue: false,
    adminVisible: false,
    owner: "update-download-proxy",
    adminEditable: true,
    parse: (v) => parseBooleanValue(v, false),
    validate: (v) => (typeof v === "boolean" ? null : "必须为布尔值"),
  },
  {
    key: UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY,
    group: "storage",
    groupLabel: "版本发布加速代理",
    label: "加速代理服务器地址",
    description: "国外 Nginx 缓存代理的纯域名 origin（如 https://proxy.download.yixivip.top）",
    type: "string",
    defaultValue: "",
    adminVisible: false,
    owner: "update-download-proxy",
    adminEditable: true,
    parse: (v) => (typeof v === "string" ? v.trim().replace(/\/+$/, "") : ""),
    validate: (v) => {
      try {
        normalizeUpdateDownloadProxyBaseUrl(v);
        return null;
      } catch (e) {
        return e instanceof Error ? e.message : "代理地址不合法";
      }
    },
  },
  {
    key: UPDATE_DOWNLOAD_PROXY_SECRET_KEY,
    group: "storage",
    groupLabel: "版本发布加速代理",
    label: "加速代理签名密钥",
    description: "与国外 Nginx 验签脚本一致的共享密钥（仅服务端保存，不向客户端下发）",
    type: "string",
    defaultValue: "",
    adminVisible: false,
    owner: "update-download-proxy",
    adminEditable: true,
    sensitive: true,
    parse: (v) => (typeof v === "string" ? v.trim() : ""),
    validate: (v) => {
      try {
        normalizeUpdateDownloadProxySecret(v);
        return null;
      } catch (e) {
        return e instanceof Error ? e.message : "签名密钥不合法";
      }
    },
  },
  {
    key: UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY,
    group: "storage",
    groupLabel: "版本发布加速代理",
    label: "加速代理签名有效期",
    description: "单次签发备用代理下载链接的有效时长（秒）",
    type: "number",
    defaultValue: DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS,
    unit: "秒",
    min: MIN_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS,
    max: MAX_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS,
    adminVisible: false,
    owner: "update-download-proxy",
    adminEditable: true,
    parse: parseTtlSafely,
    validate: (v) => {
      try {
        normalizeUpdateDownloadProxyTtlSeconds(v);
        return null;
      } catch (e) {
        return e instanceof Error ? e.message : "签名有效期不合法";
      }
    },
  },
] as const;

export function readUpdateDownloadProxyConfig(): UpdateDownloadProxyRuntimeConfig {
  const enabled = configManager.get(UPDATE_DOWNLOAD_PROXY_ENABLED_KEY, false);
  const rawBaseUrl = configManager.get(UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY, "");
  const rawSecret = configManager.get(UPDATE_DOWNLOAD_PROXY_SECRET_KEY, "");
  const ttlSeconds = parseTtlSafely(
    configManager.get(UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY, DEFAULT_UPDATE_DOWNLOAD_PROXY_TTL_SECONDS),
  );
  let baseUrl = "";
  try {
    baseUrl = normalizeUpdateDownloadProxyBaseUrl(rawBaseUrl);
  } catch {
    baseUrl = "";
  }
  let secret = "";
  try {
    secret = normalizeUpdateDownloadProxySecret(rawSecret);
  } catch {
    secret = "";
  }
  return { enabled, baseUrl, secret, ttlSeconds };
}

export function isUpdateDownloadProxyReady(
  cfg: UpdateDownloadProxyRuntimeConfig = readUpdateDownloadProxyConfig(),
): boolean {
  return Boolean(cfg.enabled && cfg.baseUrl && cfg.secret);
}
