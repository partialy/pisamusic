import { fetchWithAuth, parseJson } from "./client";
import type {
  AdminPreviewTokenResult,
  BusinessDomainReplaceResult,
  BusinessDomainReplaceTarget,
  BusinessPagesManifestResult,
  H5NavConfig,
  MockUserPresetKey,
} from "../types/businessPages";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetchWithAuth(`/api/admin/business-pages${path}`, init);
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    throw new Error(body.msg || `HTTP ${res.status}`);
  }
  return body.data;
}

export function fetchBusinessDomainConfig(signal?: AbortSignal): Promise<{ domain: string }> {
  return request("/config", { signal });
}

export function saveBusinessDomainConfig(domain: string): Promise<{ domain: string; updatedAt: number }> {
  return request("/config", {
    method: "PUT",
    body: JSON.stringify({ domain }),
  });
}

export function fetchBusinessPagesNavConfig(signal?: AbortSignal): Promise<H5NavConfig> {
  return request("/nav", { signal });
}

export function saveBusinessPagesNavConfig(payload: {
  enabled: boolean;
  pageSwitches: Record<string, boolean>;
}): Promise<H5NavConfig> {
  return request("/nav", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

export function fetchBusinessPagesManifest(
  options?: { domain?: string },
  signal?: AbortSignal,
): Promise<BusinessPagesManifestResult> {
  const qs = options?.domain ? `?domain=${encodeURIComponent(options.domain)}` : "";
  return request(`/manifest${qs}`, { signal });
}

export function issueAdminPreviewToken(signal?: AbortSignal): Promise<AdminPreviewTokenResult> {
  return request("/preview-token", {
    method: "POST",
    signal,
  });
}

export function previewBusinessDomainReplace(payload: {
  oldDomain: string;
  newDomain: string;
  targets: BusinessDomainReplaceTarget[];
  h5PathOnly: boolean;
}): Promise<BusinessDomainReplaceResult> {
  return request("/replace-domain/preview", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export function applyBusinessDomainReplace(payload: {
  oldDomain: string;
  newDomain: string;
  targets: BusinessDomainReplaceTarget[];
  h5PathOnly: boolean;
  alsoSaveDomain: boolean;
}): Promise<BusinessDomainReplaceResult> {
  return request("/replace-domain/apply", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

/** 根据业务域名与 H5 路由路径生成供客户端直接访问的完整 HashRouter URL。 */
export function buildH5BusinessUrl(origin: string, routePath: string): string {
  const cleanOrigin = origin.trim().replace(/\/+$/, "");
  const normalizedRoute = routePath.startsWith("/") ? routePath : `/${routePath}`;
  return `${cleanOrigin}/h5/#${normalizedRoute}`;
}

/** 构造 Admin 后台 iframe 专用授权预览地址（通过后端校验且附带实时预览参数）。 */
export function buildAdminPreviewIframeUrl(
  origin: string,
  routePath: string,
  previewToken: string,
  options: {
    theme: "light" | "dark";
    nativeHeader: boolean;
    mockUserPreset: MockUserPresetKey;
    platform?: "mobile" | "pc";
  },
): string {
  const cleanOrigin = origin.trim().replace(/\/+$/, "");
  const normalizedRoute = routePath.startsWith("/") ? routePath : `/${routePath}`;
  const params = new URLSearchParams({
    previewType: "admin",
    previewToken,
    theme: options.theme,
    nativeHeader: options.nativeHeader ? "1" : "0",
    previewUser: options.mockUserPreset,
    platform: options.platform === "pc" ? "pc" : "mobile",
  });
  return `${cleanOrigin}/h5/?${params.toString()}#${normalizedRoute}`;
}
