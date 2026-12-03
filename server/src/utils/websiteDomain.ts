import type { Request } from "express";
import { isIP } from "node:net";

const DEFAULT_WEBSITE_CANONICAL_DOMAIN = "pisamusic.partialy.cn";
const DEFAULT_WEBSITE_API_DOMAIN = "pm.hs.partialy.cn";

/** 只读取入口保留的 Host，不信任 X-Forwarded-Host 或客户端 body；直连 API 域名时仅允许从白名单识别固定官网域名。 */
export function normalizeWebsiteDomain(value: unknown): string {
  if (typeof value !== "string" || !value || /[\s/@?#\\,]/.test(value)) return "";
  let host = value.toLowerCase();
  if (host.startsWith("[")) {
    const match = /^\[([^\]]+)\](?::([0-9]{1,5}))?$/.exec(host);
    if (!match || isIP(match[1]!) !== 6 || (match[2] && Number(match[2]) > 65535)) return "";
    return `[${match[1]}]`;
  }
  const match = /^([^:]+)(?::([0-9]{1,5}))?$/.exec(host);
  if (!match || (match[2] && Number(match[2]) > 65535)) return "";
  host = match[1]!.replace(/\.$/, "");
  if (host.length > 253 || !host.split(".").every(label => /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))) return "";
  return host;
}

function extractUrlHost(value: unknown): string {
  if (typeof value !== "string" || !value) return "";
  try {
    const url = new URL(value);
    if (url.protocol !== "http:" && url.protocol !== "https:") return "";
    return normalizeWebsiteDomain(url.hostname);
  } catch {
    return "";
  }
}

export function getWebsiteDomain(req: Request): string {
  const host = normalizeWebsiteDomain(req.headers.host);
  if (!host) return "";

  const apiDomain = normalizeWebsiteDomain(process.env.WEBSITE_API_DOMAIN ?? DEFAULT_WEBSITE_API_DOMAIN);
  const canonicalDomain = normalizeWebsiteDomain(process.env.WEBSITE_CANONICAL_DOMAIN ?? DEFAULT_WEBSITE_CANONICAL_DOMAIN);

  if (apiDomain && canonicalDomain && host === apiDomain) {
    if (extractUrlHost(req.headers.origin) === canonicalDomain) return canonicalDomain;
    if (extractUrlHost(req.headers.referer ?? req.headers.referrer) === canonicalDomain) return canonicalDomain;
    const siteParam = req.query && typeof req.query === "object" ? (req.query as Record<string, unknown>).site : undefined;
    if (normalizeWebsiteDomain(siteParam) === canonicalDomain) return canonicalDomain;
  }

  return host;
}

export function normalizeWebsitePath(value: string): string {
  const path = value.split(/[?#]/, 1)[0] || "/";
  // 只保存公开页面类别，不保留动态短码、邀请参数等归因数据。
  const entry = /^\/(listen|scan|download|app-share|agreement)(?:\/|$)/.exec(path);
  return entry ? `/${entry[1]}/` : "/";
}

export function sanitizeWebsiteReferrer(value: unknown): string {
  if (typeof value !== "string") return "";
  try {
    const url = new URL(value);
    if (url.protocol !== "http:" && url.protocol !== "https:") return "";
    const path = /^\/(scan|app-share|download)(?:\/|$)/.test(url.pathname)
      ? normalizeWebsitePath(url.pathname) : url.pathname;
    return `${url.origin}${path}`.slice(0, 512);
  } catch { return ""; }
}
