import { reportError } from "@/utils/errorReporter";
import electronAPI from "@/utils/electron";

export type CookieSource = "kg" | "wy";
export type CookieLoginValidity = "valid" | "expired" | "unchecked";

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
  results: (CookieRefreshResult | import("../../types/webMusicAccount").QqRefreshResult)[];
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

export function getUserCookie(source: CookieSource) {
  return invokeCookieApi("getUserCookie", { source }, () => electronAPI.getUserCookie(source));
}

export function clearUserCookie(source: CookieSource) {
  return invokeCookieApi("clearUserCookie", { source }, () => electronAPI.clearUserCookie(source));
}

export function kgSendCaptcha(mobile: string) {
  return invokeCookieApi("kgSendCaptcha", { mobile }, () => electronAPI.kgSendCaptcha({ mobile }));
}

export function kgCancelLocalLogin(){return electronAPI.kgCancelLocalLogin();}

export function kgLoginWithCode(mobile: string, code: string, selectedUserid?:string) {
  return invokeCookieApi("kgLoginWithCode", { mobile }, () =>
    electronAPI.kgLoginWithCode({ mobile, code, selectedUserid })
  );
}

export function kgStartQrLogin() {
  return invokeCookieApi("kgStartQrLogin", {}, () => electronAPI.kgStartQrLogin());
}

export function kgCheckQrLogin(loginId: string) {
  return invokeCookieApi("kgCheckQrLogin", { loginId }, () =>
    electronAPI.kgCheckQrLogin({ loginId })
  );
}

export function wyOpenLoginWindow(mode: "pc" | "mobile") {
  return invokeCookieApi("wyOpenLoginWindow", { mode }, () =>
    electronAPI.wyOpenLoginWindow({ mode })
  );
}

export function getCookieAccountProfile(source: CookieSource) {
  return invokeCookieApi("getCookieAccountProfile", { source }, () =>
    electronAPI.getCookieAccountProfile({ source })
  );
}

export function refreshCookieAccount(source: CookieSource) {
  return invokeCookieApi("refreshCookieAccount", { source }, () =>
    electronAPI.refreshCookieAccount({ source })
  );
}

export function getCookieRefreshState() {
  return invokeCookieApi("getCookieRefreshState", {}, () =>
    electronAPI.getCookieRefreshState()
  );
}

export function setCookieAutoRefresh(enabled: boolean) {
  return invokeCookieApi("setCookieAutoRefresh", { enabled }, () =>
    electronAPI.setCookieAutoRefresh(enabled)
  );
}

export function refreshAllCookieAccounts() {
  return invokeCookieApi("refreshAllCookieAccounts", {}, () =>
    electronAPI.refreshAllCookieAccounts()
  );
}

export function getCookieDebugUserInfo(source: CookieSource) {
  return invokeCookieApi("getCookieDebugUserInfo", { source }, () =>
    electronAPI.getCookieDebugUserInfo(source)
  );
}

export function exportCookieFiles() {
  return invokeCookieApi("exportCookieFiles", {}, () => electronAPI.exportCookieFiles());
}

export function getCookieUserPlaylists<T = any>(payload: {
  source: CookieSource;
  page?: number;
  pageSize?: number;
  uid?: string | number;
  offset?: number;
}) {
  return invokeCookieApi<T>("getCookieUserPlaylists", payload, () =>
    electronAPI.getCookieUserPlaylists<T>(payload)
  );
}

export function getWyCloudSongs<T = any>(payload: {
  page?: number;
  pageSize?: number;
  offset?: number;
}) {
  return invokeCookieApi<T>("getWyCloudSongs", payload, () =>
    electronAPI.getWyCloudSongs<T>(payload)
  );
}

async function invokeCookieApi<T>(
  action: string,
  payload: Record<string, unknown>,
  invoker: () => Promise<T>
) {
  try {
    return await invoker();
  } catch (error) {
    void reportError(error, {
      scope: "cookie",
      action,
      payload,
    });
    throw error;
  }
}
