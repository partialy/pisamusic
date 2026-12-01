export type H5RecommendedOpenMode = "fullscreen_web" | "web";
export type MockUserPresetKey = "guest" | "standard" | "vip";
export type BusinessDomainReplaceTarget = "sidebar" | "announcements" | "dynamic_configs" | "discover";

export type H5PageApiCall = { method: "GET" | "POST"; path: string; query?: Record<string, string[]> };

export type H5PageManifestItem = {
  key: string;
  path: string;
  title: string;
  subtitle: string;
  category: string;
  status: "ready" | "placeholder" | string;
  recommendedOpenMode: H5RecommendedOpenMode;
  recommendedShowHeaderBar: boolean;
  supportsMockUser: boolean;
  sortOrder: number;
  /** 旧版本未声明时为 undefined，不等同于没有接口。 */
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

export type H5NavConfig = {
  enabled: boolean;
  pageSwitches: Record<string, boolean>;
  updatedAt: number;
};

export type BusinessDomainReplaceDiffItem = {
  module: BusinessDomainReplaceTarget;
  location: string;
  itemId: string;
  title: string;
  beforeUrl: string;
  afterUrl: string;
  blockedReason?: string;
};

export type BusinessDomainReplaceResult = {
  dryRun: boolean;
  oldDomain: string;
  newDomain: string;
  h5PathOnly: boolean;
  targets: BusinessDomainReplaceTarget[];
  totalMatched: number;
  blockedCount: number;
  updatedCounts: Record<BusinessDomainReplaceTarget, number>;
  savedDomain?: string;
  items: BusinessDomainReplaceDiffItem[];
};
