import { ipcMain } from "electron";
import { openExtraWebLogin,getExtraWebLoginStatus,clearExtraWebLogin } from "../cookie/extraWebLogin";
import { openQqWebLogin, loadQqWebLoginStatus, refreshQqWebLogin, clearQqWebLogin, getQqPlaylistCandidates } from "../cookie/qqWebLogin";
import {
  clearUserCookie,
  listMyCookieContributions,
  withdrawCookieContribution,
  exportCookieJsonFiles,
  getCookieAccountProfile,
  getCookieDebugUserInfo,
  getCookieUserPlaylists,
  getUserCookie,
  getWyCloudSongs,
  kgCheckQrLogin,
  kgCancelLocalLogin,
  kgLoginWithCode,
  kgSendCaptcha,
  kgStartQrLogin,
  refreshCookieAccount,
  getCookieRefreshState,
  setCookieAutoRefresh,
  refreshAllCookieAccounts,
  wyOpenLoginWindow,
  thirdPartyLoginStart,
  thirdPartyLoginPoll,
  thirdPartyLoginSendSms,
  thirdPartyLoginVerifySms,
  thirdPartyLoginCancel,
} from "../cookie/cookieService";
import type { CookieSource, WyLoginWindowMode } from "../cookie/types";
import type { UnifiedLoginMethod, UnifiedLoginSource } from "../login/unifiedLoginService";

let registered = false;

export function setupCookieIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("cookie:extra-web-login", (_event,source:unknown) => openExtraWebLogin(source));
  ipcMain.handle("cookie:extra-web-status", (_event,source:unknown) => getExtraWebLoginStatus(source));
  ipcMain.handle("cookie:extra-web-clear", (_event,source:unknown) => clearExtraWebLogin(source));
  ipcMain.handle("cookie:qq-web-login", () => openQqWebLogin());
  ipcMain.handle("cookie:qq-web-status", () => loadQqWebLoginStatus());
  ipcMain.handle("cookie:qq-web-refresh", () => refreshQqWebLogin());
  ipcMain.handle("cookie:qq-web-clear", () => clearQqWebLogin());
  ipcMain.handle("cookie:qq-playlist-candidates", (_event, refresh: unknown) => getQqPlaylistCandidates(refresh === true));
  ipcMain.handle("cookie:contributions", (_event, offset:number) => listMyCookieContributions(offset));
  ipcMain.handle("cookie:withdraw-contribution", (_event, id:string,userId:string) => withdrawCookieContribution(id,userId));
  ipcMain.handle("cookie:get-cookie", (_event, source: CookieSource) => getUserCookie(source));
  ipcMain.handle("cookie:clear-cookie", (_event, source: CookieSource) => clearUserCookie(source));
  ipcMain.handle("cookie:kg-send-captcha", (_event, payload: { mobile: string }) =>
    kgSendCaptcha(payload)
  );
  ipcMain.handle("cookie:kg-login-with-code", (_event, payload: { mobile: string; code: string; selectedUserid?:string }) =>
    kgLoginWithCode(payload)
  );
  ipcMain.handle("cookie:kg-cancel-local-login", () => kgCancelLocalLogin());
  ipcMain.handle("cookie:kg-start-qr-login", () => kgStartQrLogin());
  ipcMain.handle("cookie:kg-check-qr-login", (_event, payload: { loginId: string }) =>
    kgCheckQrLogin(payload)
  );
  ipcMain.handle("cookie:wy-open-login-window", (_event, payload: { mode: WyLoginWindowMode }) =>
    wyOpenLoginWindow(payload)
  );
  ipcMain.handle("cookie:account-profile", (_event, payload: { source: CookieSource }) =>
    getCookieAccountProfile(payload)
  );
  ipcMain.handle("cookie:refresh-account", (_event, payload: { source: CookieSource }) =>
    refreshCookieAccount(payload)
  );
  ipcMain.handle("cookie:refresh-state", () => getCookieRefreshState());
  ipcMain.handle("cookie:set-auto-refresh", (_event, enabled: boolean) =>
    setCookieAutoRefresh(Boolean(enabled))
  );
  ipcMain.handle("cookie:refresh-all", () => refreshAllCookieAccounts());
  ipcMain.handle("cookie:debug-user-info", (_event, source: CookieSource) =>
    getCookieDebugUserInfo(source)
  );
  ipcMain.handle("cookie:export-files", () => exportCookieJsonFiles());
  ipcMain.handle(
    "cookie:user-playlists",
    (
      _event,
      payload: {
        source: CookieSource;
        page?: number;
        pageSize?: number;
        uid?: string | number;
        offset?: number;
      }
    ) => getCookieUserPlaylists(payload)
  );
  ipcMain.handle(
    "cookie:wy-cloud-songs",
    (_event, payload: { page?: number; pageSize?: number; offset?: number }) =>
      getWyCloudSongs(payload)
  );
  ipcMain.handle(
    "third-party-login:start",
    (_event, payload: { source: UnifiedLoginSource; method: UnifiedLoginMethod }) =>
      thirdPartyLoginStart(payload),
  );
  ipcMain.handle("third-party-login:poll", (_event, sessionId: string) => thirdPartyLoginPoll(sessionId));
  ipcMain.handle(
    "third-party-login:send-sms",
    (_event, payload: { sessionId: string; phone: string }) =>
      thirdPartyLoginSendSms(payload.sessionId, payload.phone),
  );
  ipcMain.handle(
    "third-party-login:verify-sms",
    (_event, payload: { sessionId: string; code: string; selectedUserid?: string }) =>
      thirdPartyLoginVerifySms(payload.sessionId, payload.code, payload.selectedUserid),
  );
  ipcMain.handle("third-party-login:cancel", (_event, sessionId: string) => thirdPartyLoginCancel(sessionId));
}
