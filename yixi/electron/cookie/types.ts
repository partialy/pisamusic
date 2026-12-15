export type CookieSource = "kg" | "wy";
export type CookieLoginValidity = "valid" | "expired" | "unchecked";

export type CookieEntry = {
  name: string;
  value: string;
  path: string;
  expires: string;
};

export type CookieFileData = {
  cookies: CookieEntry[];
};

export type CookieAccountProfile = {
  source: CookieSource;
  loggedIn: boolean;
  hasCookie: boolean;
  validity: CookieLoginValidity;
  userId: string;
  nickname: string;
  avatar: string;
  isVip: boolean | null;
  expiresAt: string;
  raw?: unknown;
};

export type CookieRefreshResult = {
  source: CookieSource;
  success: boolean;
  refreshed: boolean;
  message: string;
  profile?: CookieAccountProfile;
  lastRefreshAt?: string;
};

export type CookieAutoRefreshState = {
  autoRefresh: boolean;
  refreshing: boolean;
  lastAttemptAt: number;
  lastSucceeded: boolean | null;
  lastFailedSources: (CookieSource | "qq")[];
};

export type CookieBatchRefreshResult = {
  skipped: boolean;
  succeeded: boolean;
  failedSources: (CookieSource | "qq")[];
  results: (CookieRefreshResult | import("../../src/types/webMusicAccount").QqRefreshResult)[];
  state: CookieAutoRefreshState;
};

export type KgQrLoginSnapshot = {
  loginId: string;
  qrcodeImg: string;
  qrUrl?:string;
};

export type KgQrLoginStatus = {
  status: "waiting" | "confirming" | "expired" | "success" | "failed";
  message?: string;
  nickname?: string;
  avatar?: string;
  saved: boolean;
};

export type WyLoginWindowMode = "pc" | "mobile";

export type WyLoginWindowResult = {
  saved: boolean;
  hasMusicU: boolean;
};

export type CookieDebugApiResult = {
  source: CookieSource;
  endpoint: string;
  httpStatus: number;
  ok: boolean;
  cookieHeaderForNextRequest: string;
  body: unknown;
};

export type CookieFileExportResult = {
  exported: boolean;
  directory: string | null;
  exportedFiles: string[];
  skippedFiles: string[];
};
