import { createHmac, randomUUID, timingSafeEqual } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { configManager } from "../config/configManager";
import { readAdminUser } from "../db/configStore";
import { readInstallation } from "../db/installationStore";
import { getAdminJwtSecret } from "../middleware/requireAdminJwt";
import { parsePageApiCalls, type H5PageApiCall } from "./businessPageApiMetadata";

export const BUSINESS_DOMAIN_CONFIG_KEY = "businessPages.domain";
export const BUSINESS_NAV_CONFIG_KEY = "businessPages.nav";
const PREVIEW_TOKEN_TTL_MS = 15 * 60 * 1000;
const NAV_PAGE_KEY_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;
const MAX_NAV_SWITCH_ENTRIES = 100;

export class BusinessPagesValidationError extends Error {}

export type H5NavConfig = {
  enabled: boolean;
  pageSwitches: Record<string, boolean>;
  updatedAt: number;
};

export type H5PageManifestItem = {
  key: string;
  path: string;
  title: string;
  subtitle: string;
  category: string;
  status: string;
  recommendedOpenMode: "fullscreen_web" | "web";
  recommendedShowHeaderBar: boolean;
  supportsMockUser: boolean;
  sortOrder: number;
  apiCalls?: H5PageApiCall[];
};

export type BusinessPagesManifestResult = {
  domain: string;
  effectiveOrigin: string;
  source: "remote" | "local_artifact";
  remoteError?: string;
  fetchedAt: number;
  schemaVersion: number;
  basePath: string;
  apiCalls?: H5PageApiCall[];
  pages: H5PageManifestItem[];
};

export type AdminPreviewTokenResult = {
  token: string;
  type: "admin";
  expiresAt: number;
};

export type VerifyPreviewTokenResult = {
  valid: boolean;
  type: "admin";
  expiresAt?: number;
  reason?: string;
};

type SignedPreviewPayload = {
  t: "admin";
  sub: string;
  iat: number;
  exp: number;
  jti: string;
};

/** 校验并规范化纯 origin 格式的 H5 业务域名，空串表示清空配置。 */
export function normalizeBusinessDomainOrigin(raw: unknown, allowEmpty = true): string {
  if (raw === undefined || raw === null) {
    if (allowEmpty) return "";
    throw new BusinessPagesValidationError("业务域名不能为空");
  }
  if (typeof raw !== "string") {
    throw new BusinessPagesValidationError("业务域名必须是字符串");
  }
  const trimmed = raw.trim().replace(/\/+$/, "");
  if (!trimmed) {
    if (allowEmpty) return "";
    throw new BusinessPagesValidationError("业务域名不能为空");
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new BusinessPagesValidationError("业务域名格式无效，请输入类似 https://pm.example.com 的纯域名");
  }
  if ((parsed.protocol !== "http:" && parsed.protocol !== "https:") || parsed.username || parsed.password) {
    throw new BusinessPagesValidationError("业务域名仅支持 http:// 或 https://，且不能包含账号密码");
  }
  if ((parsed.pathname && parsed.pathname !== "/") || parsed.search || parsed.hash) {
    throw new BusinessPagesValidationError("业务域名必须是纯 origin，不能包含路径、查询参数或锚点");
  }
  return parsed.origin;
}

export function readBusinessDomain(): string {
  const raw = configManager.get<string>(BUSINESS_DOMAIN_CONFIG_KEY, "");
  try {
    return normalizeBusinessDomainOrigin(raw, true);
  } catch {
    return "";
  }
}

export function isDiscoverBusinessH5Url(url: string): boolean {
  try {
    const page = new URL(url);
    const origin = readBusinessDomain() || "https://pisamusic.partialy.cn";
    return !page.username && !page.password && page.origin === origin
      && (page.pathname === "/h5" || page.pathname.startsWith("/h5/"));
  } catch {
    return false;
  }
}

export async function saveBusinessDomain(rawDomain: unknown): Promise<{ domain: string; updatedAt: number }> {
  const normalized = normalizeBusinessDomainOrigin(rawDomain, true);
  await configManager.setMany([{ key: BUSINESS_DOMAIN_CONFIG_KEY, value: normalized }]);
  return {
    domain: normalized,
    updatedAt: Date.now(),
  };
}

/** 读取并容错规范化 H5 右上角导航配置。 */
export function readH5NavConfig(): H5NavConfig {
  const raw = configManager.get<unknown>(BUSINESS_NAV_CONFIG_KEY, {});
  const obj = raw && typeof raw === "object" && !Array.isArray(raw) ? (raw as Record<string, unknown>) : {};
  const enabled = typeof obj.enabled === "boolean" ? obj.enabled : true;
  const pageSwitches: Record<string, boolean> = {};
  if (obj.pageSwitches && typeof obj.pageSwitches === "object" && !Array.isArray(obj.pageSwitches)) {
    for (const [key, val] of Object.entries(obj.pageSwitches as Record<string, unknown>)) {
      const trimmed = key.trim();
      if (NAV_PAGE_KEY_PATTERN.test(trimmed) && typeof val === "boolean") {
        pageSwitches[trimmed] = val;
      }
      if (Object.keys(pageSwitches).length >= MAX_NAV_SWITCH_ENTRIES) break;
    }
  }
  const updatedAt =
    typeof obj.updatedAt === "number" && Number.isFinite(obj.updatedAt) && obj.updatedAt >= 0
      ? Math.trunc(obj.updatedAt)
      : 0;
  return { enabled, pageSwitches, updatedAt };
}

/** 校验并持久化 H5 右上角导航配置。 */
export async function saveH5NavConfig(raw: unknown): Promise<H5NavConfig> {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    throw new BusinessPagesValidationError("导航配置请求体必须是 JSON 对象");
  }
  const obj = raw as Record<string, unknown>;
  if (typeof obj.enabled !== "boolean") {
    throw new BusinessPagesValidationError("enabled 必须是布尔值");
  }
  if (!obj.pageSwitches || typeof obj.pageSwitches !== "object" || Array.isArray(obj.pageSwitches)) {
    throw new BusinessPagesValidationError("pageSwitches 必须是键值对对象");
  }

  const entries = Object.entries(obj.pageSwitches as Record<string, unknown>);
  if (entries.length > MAX_NAV_SWITCH_ENTRIES) {
    throw new BusinessPagesValidationError(`页面开关数量不能超过 ${MAX_NAV_SWITCH_ENTRIES} 项`);
  }

  const pageSwitches: Record<string, boolean> = {};
  for (const [key, val] of entries) {
    const trimmed = key.trim();
    if (!NAV_PAGE_KEY_PATTERN.test(trimmed)) {
      throw new BusinessPagesValidationError(`页面标识 ${key} 格式不合法`);
    }
    if (typeof val !== "boolean") {
      throw new BusinessPagesValidationError(`页面 ${trimmed} 的开关状态必须是布尔值`);
    }
    pageSwitches[trimmed] = val;
  }

  const next: H5NavConfig = {
    enabled: obj.enabled,
    pageSwitches,
    updatedAt: Date.now(),
  };
  await configManager.setMany([{ key: BUSINESS_NAV_CONFIG_KEY, value: next }]);
  return next;
}

function parseManifestJson(raw: unknown): {
  schemaVersion: number;
  basePath: string;
  apiCalls?: H5PageApiCall[];
  pages: H5PageManifestItem[];
} {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    throw new Error("页面清单格式不正确");
  }
  const obj = raw as Record<string, unknown>;
  const rawPages = Array.isArray(obj.pages) ? obj.pages : null;
  if (!rawPages) {
    throw new Error("页面清单缺少 pages 数组");
  }
  const pages: H5PageManifestItem[] = rawPages
    .filter((entry): entry is Record<string, unknown> => Boolean(entry) && typeof entry === "object")
    .map((entry, idx) => ({
      key: String(entry.key ?? `page-${idx}`),
      path: String(entry.path ?? "/"),
      title: String(entry.title ?? entry.key ?? "未命名页面"),
      subtitle: String(entry.subtitle ?? ""),
      category: String(entry.category ?? "general"),
      status: String(entry.status ?? "ready"),
      recommendedOpenMode: (entry.recommendedOpenMode === "web" ? "web" : "fullscreen_web") as "fullscreen_web" | "web",
      recommendedShowHeaderBar: entry.recommendedShowHeaderBar === true,
      supportsMockUser: entry.supportsMockUser === true,
      sortOrder: typeof entry.sortOrder === "number" && Number.isFinite(entry.sortOrder) ? entry.sortOrder : idx,
      apiCalls: parsePageApiCalls(entry.apiCalls),
    }))
    .sort((a, b) => a.sortOrder - b.sortOrder);

  const topLevelApiCalls = parsePageApiCalls(obj.apiCalls);

  return {
    schemaVersion: typeof obj.schemaVersion === "number" ? obj.schemaVersion : 1,
    basePath: typeof obj.basePath === "string" && obj.basePath.startsWith("/") ? obj.basePath : "/h5",
    ...(topLevelApiCalls ? { apiCalls: topLevelApiCalls } : {}),
    pages,
  };
}

function readLocalManifestFile(): { schemaVersion: number; basePath: string; apiCalls?: H5PageApiCall[]; pages: H5PageManifestItem[] } | null {
  const candidates = [
    path.resolve(process.cwd(), "web-h5/pages-manifest.json"),
    path.resolve(__dirname, "../../web-h5/pages-manifest.json"),
  ];
  for (const candidate of candidates) {
    try {
      if (!fs.existsSync(candidate)) continue;
      const content = fs.readFileSync(candidate, "utf8");
      return parseManifestJson(JSON.parse(content));
    } catch {
      // 继续尝试下一个候选路径
    }
  }
  return null;
}

export async function getBusinessPagesManifest(options?: {
  domainOverride?: unknown;
  fallbackOrigin?: string;
}): Promise<BusinessPagesManifestResult> {
  const savedDomain = readBusinessDomain();
  const explicitDomain =
    options?.domainOverride !== undefined && String(options.domainOverride).trim() !== ""
      ? normalizeBusinessDomainOrigin(options.domainOverride, true)
      : savedDomain;

  let remoteError: string | undefined;
  if (explicitDomain) {
    const manifestUrl = `${explicitDomain}/h5/pages-manifest.json`;
    try {
      const res = await fetch(manifestUrl, {
        signal: AbortSignal.timeout(4000),
        headers: { Accept: "application/json" },
      });
      if (!res.ok) {
        throw new Error(`HTTP ${res.status}`);
      }
      const parsed = parseManifestJson(await res.json());
      return {
        domain: savedDomain,
        effectiveOrigin: explicitDomain,
        source: "remote",
        fetchedAt: Date.now(),
        ...parsed,
      };
    } catch (err) {
      remoteError = `远程清单读取失败（${manifestUrl}）：${err instanceof Error ? err.message : "请求失败"}`;
    }
  }

  const localParsed = readLocalManifestFile();
  if (localParsed) {
    return {
      domain: savedDomain,
      effectiveOrigin: explicitDomain || options?.fallbackOrigin || "",
      source: "local_artifact",
      ...(remoteError ? { remoteError } : {}),
      fetchedAt: Date.now(),
      ...localParsed,
    };
  }

  throw new BusinessPagesValidationError(
    remoteError || "未读取到 H5 页面清单，请先执行 app-h5 构建（生成 web-h5/pages-manifest.json）或检查业务域名部署",
  );
}

function derivePreviewHmacKey(installationId: string): Buffer {
  return createHmac("sha256", getAdminJwtSecret())
    .update(`${installationId}:h5-preview-v1`)
    .digest();
}

function signPreviewPayload(payloadB64: string, key: Buffer): string {
  return createHmac("sha256", key).update(payloadB64).digest("base64url");
}

export async function createAdminPreviewSessionToken(adminUsername: string): Promise<AdminPreviewTokenResult> {
  const username = adminUsername.trim();
  if (!username) {
    throw new BusinessPagesValidationError("缺少管理员身份");
  }
  const installation = await readInstallation();
  if (!installation?.initialized_at || installation.transfer_status !== "ready") {
    throw new BusinessPagesValidationError("当前服务安装状态未就绪");
  }
  const now = Date.now();
  const payload: SignedPreviewPayload = {
    t: "admin",
    sub: username,
    iat: now,
    exp: now + PREVIEW_TOKEN_TTL_MS,
    jti: randomUUID(),
  };
  const payloadB64 = Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
  const sigB64 = signPreviewPayload(payloadB64, derivePreviewHmacKey(installation.installation_id));
  return {
    token: `${payloadB64}.${sigB64}`,
    type: "admin",
    expiresAt: payload.exp,
  };
}

export async function verifyH5PreviewToken(rawType: unknown, rawToken: unknown): Promise<VerifyPreviewTokenResult> {
  const type = typeof rawType === "string" ? rawType.trim() : "";
  const token = typeof rawToken === "string" ? rawToken.trim() : "";
  if (type !== "admin") {
    return { valid: false, type: "admin", reason: "不支持的预览类型" };
  }
  const parts = token.split(".");
  if (parts.length !== 2 || !parts[0] || !parts[1]) {
    return { valid: false, type: "admin", reason: "预览令牌格式无效" };
  }
  const [payloadB64, providedSigB64] = parts;

  try {
    const installation = await readInstallation();
    if (!installation?.initialized_at || installation.transfer_status !== "ready") {
      return { valid: false, type: "admin", reason: "当前服务安装状态未就绪" };
    }
    const expectedSigB64 = signPreviewPayload(payloadB64, derivePreviewHmacKey(installation.installation_id));
    const providedBuf = Buffer.from(providedSigB64, "utf8");
    const expectedBuf = Buffer.from(expectedSigB64, "utf8");
    if (providedBuf.length !== expectedBuf.length || !timingSafeEqual(providedBuf, expectedBuf)) {
      return { valid: false, type: "admin", reason: "预览签名校验失败" };
    }

    const decoded = JSON.parse(Buffer.from(payloadB64, "base64url").toString("utf8")) as Partial<SignedPreviewPayload>;
    if (decoded.t !== "admin" || typeof decoded.sub !== "string" || !decoded.sub.trim() || typeof decoded.exp !== "number") {
      return { valid: false, type: "admin", reason: "预览令牌载荷无效" };
    }
    if (decoded.exp <= Date.now()) {
      return { valid: false, type: "admin", reason: "预览令牌已过期" };
    }
    const adminUser = await readAdminUser(decoded.sub.trim());
    if (!adminUser) {
      return { valid: false, type: "admin", reason: "管理员账号已不存在" };
    }
    return {
      valid: true,
      type: "admin",
      expiresAt: decoded.exp,
    };
  } catch {
    return { valid: false, type: "admin", reason: "预览令牌校验异常" };
  }
}
