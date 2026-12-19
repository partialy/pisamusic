import { publicAccountSession } from "../account/accountLibraryContext";
import { getAppShare } from "../system/appShareService";
import { getExtraQuotaHistory, getCheckinHistory, getCheckinStatus, submitCheckin } from "../system/checkinClient";
import { redeemCode, getRedeemRule, getRedemptionHistory } from "../system/redemptionClient";
import { getLoginPageNotice } from "../system/loginNoticeService";
import { ipcMain } from "electron";
import {
  getAnnouncements,
  getSidebarMenu,
  markAnnouncementRead,
  getAboutInfo,
  changeAccountPassword,
  getAppVersion,
  clearAccountSession,
  getBootstrap,
  getRuntimeEndpointsCached,
  getRuntimeEndpointsFresh,
  waitForStartupServiceState,
  refreshDesktopStartupFromUi,
  refreshUserPermissions,
  loginAccountByCode,
  loginAccountByPassword,
  refreshAccountSession,
  registerAccount,
  resetAccountPassword,
  sendAccountEmailCode,
  sendAccountPhoneResetCode,
  sendProfileContactCode,
  submitFeedback,
  listMyFeedback,
  getMyFeedbackDetail,
  getFeedbackFormConfig,
  markFeedbackRepliesRead,
  takeStartupUnreadFeedbackReplies,
  uploadAccountAvatar,
  updateAccountProfile,
} from "../system/systemClient";
import { closeListenTogetherSocket } from "../listenTogether/listenTogetherService";
import { closeImSocket } from "../im/imSocketManager";
import { onAccountLogout } from "../sync/syncService";
import { getListeningManager } from "../listening";
import { getDirectMessageManager } from "../directMessage/directMessageService";
import type { FeedbackPayload, FeedbackRepliesMarkReadPayload } from "../system/types";
import { uploadClientLogs } from "../clientLogs/service";
import { currentAuthAttempt } from "../account/accountIdentity";

let registered = false;

export function setupSystemIpc(onReconnected: () => void = () => {}) {
  if (registered) return;
  registered = true;

  ipcMain.handle("system:get-app-version", () => {
    return getAppVersion();
  });

  ipcMain.handle("system:get-bootstrap", () => {
    return getBootstrap();
  });

  ipcMain.handle("system:get-login-page-notice", () => getLoginPageNotice());

  ipcMain.handle("system:get-startup-service-state", () => {
    return waitForStartupServiceState();
  });

  ipcMain.handle("system:refresh-user-permissions", async () => {
    return refreshUserPermissions();
  });

  ipcMain.handle("system:refresh-desktop-startup", async (_event, reconnect?: boolean) => {
    const res = await refreshDesktopStartupFromUi(reconnect === true);
    if (res.refreshed) {
      const current = publicAccountSession();
      if (current.loggedIn) void getListeningManager().onAccountSessionReady(current.user.id);
      else getListeningManager().onAccountLogout();
      getDirectMessageManager().onAccountSessionChanged();
      if (reconnect === true) onReconnected();
    }
    return res;
  });

  ipcMain.handle("system:get-runtime-endpoints", (_event, fresh?: boolean) => {
    return fresh ? getRuntimeEndpointsFresh() : getRuntimeEndpointsCached();
  });

  ipcMain.handle(
    "system:get-announcements",
    (_event, options?: { forceRefresh?: boolean }) => {
      return getAnnouncements(options);
    },
  );

  ipcMain.handle(
    "system:get-sidebar-menu",
    (_event, options?: { forceRefresh?: boolean }) => {
      return getSidebarMenu(options);
    },
  );

  ipcMain.handle("system:mark-announcement-read", (_event, id: string) => {
    return markAnnouncementRead(id);
  });

  ipcMain.handle("system:get-about-info", () => {
    return getAboutInfo();
  });

  ipcMain.handle("system:get-app-share", () => getAppShare());

  ipcMain.handle("system:submit-feedback", async (_event, payload: FeedbackPayload) => {
    const attempt=currentAuthAttempt();
    let diagnosticStatus:"not_requested"|"uploaded"|"empty"|"failed"="not_requested";
    let diagnosticBatchId:string|undefined;
    if(payload.includeDiagnosticLogs===true){
      try{const result=await uploadClientLogs("manual",true);diagnosticStatus=result.acceptedCount+result.duplicateCount>0?"uploaded":result.rejectedCount>0?"failed":"empty";if(diagnosticStatus==="uploaded")diagnosticBatchId=result.batchId??undefined;}
      catch{diagnosticStatus="failed";}
    }
    if(attempt!==currentAuthAttempt())throw new Error("账号状态已变化，请重新提交反馈");
    const result=await submitFeedback({...payload,device:{...payload.device,diagnosticBatchId,diagnosticStatus}});
    return {...result,diagnosticStatus};
  });

  ipcMain.handle(
    "system:list-feedback",
    (_event, payload?: { offset?: number; limit?: number }) => {
      return listMyFeedback(payload);
    },
  );

  ipcMain.handle("system:get-feedback-detail", (_event, id: string) => {
    return getMyFeedbackDetail(id);
  });

  ipcMain.handle("system:get-feedback-form", () => getFeedbackFormConfig());

  ipcMain.handle("system:mark-feedback-replies-read", (_event, payload: FeedbackRepliesMarkReadPayload) => {
    if (!payload?.ids?.length || payload.all) throw new Error("请选择要标记已读的反馈");
    return markFeedbackRepliesRead(payload);
  });

  ipcMain.handle(
    "system:take-unread-feedback-replies",
    (_event, consume?: boolean, fresh?: boolean) => takeStartupUnreadFeedbackReplies(Boolean(consume), Boolean(fresh)),
  );

  ipcMain.handle("account:session", () => publicAccountSession());
  ipcMain.handle("account:upload-avatar", async (_event, data?: ArrayBuffer) => {
    const result = await uploadAccountAvatar(data);
    return { canceled: result.canceled, session: publicAccountSession() };
  });
  ipcMain.handle("account:refresh", async (_event, options?: { forceNetwork?: boolean }) => {
    try {
      const session = await refreshAccountSession(options);
      if (session?.user?.id) {
        void getListeningManager().onAccountSessionReady(session.user.id);
      } else {
        getListeningManager().onAccountLogout();
      }
      getDirectMessageManager().onAccountSessionChanged();
      return publicAccountSession();
    } catch (error) {
      const current = publicAccountSession();
      if (current.loggedIn) void getListeningManager().onAccountSessionReady(current.user.id);
      else getListeningManager().onAccountLogout();
      getDirectMessageManager().onAccountSessionChanged();
      throw error;
    }
  });
  ipcMain.handle("account:logout", async () => {
    getListeningManager().onAccountLogout();
    // 退出账号前先断开一起听与 IM socket，避免旧账号连接残留
    closeListenTogetherSocket();
    closeImSocket();
    clearAccountSession();
    getDirectMessageManager().onAccountSessionChanged();
    onAccountLogout();
    return publicAccountSession();
  });
  ipcMain.handle("account:send-email-code", (_event, payload: { email: string; purpose: "register" | "login" | "reset_password" }) =>
    sendAccountEmailCode(payload)
  );
  ipcMain.handle("account:send-phone-reset-code", (_event, payload: { phone: string }) =>
    sendAccountPhoneResetCode(payload.phone)
  );
  ipcMain.handle("account:login-password", async (_event, payload: { identifier: string; password: string }) => {
    const session = await loginAccountByPassword(payload);
    if (session?.user?.id) {
      void getListeningManager().onAccountSessionReady(session.user.id);
    }
    getDirectMessageManager().onAccountSessionChanged();
    return publicAccountSession();
  });
  ipcMain.handle("account:login-code", async (_event, payload: { email: string; code: string }) => {
    const session = await loginAccountByCode(payload);
    if (session?.user?.id) {
      void getListeningManager().onAccountSessionReady(session.user.id);
    }
    getDirectMessageManager().onAccountSessionChanged();
    return publicAccountSession();
  });
  ipcMain.handle("account:register", async (_event, payload: { email: string; username: string; password: string; code: string }) => {
    const session = await registerAccount(payload);
    if (session?.user?.id) {
      void getListeningManager().onAccountSessionReady(session.user.id);
    }
    getDirectMessageManager().onAccountSessionChanged();
    return publicAccountSession();
  });
  ipcMain.handle("account:profile-email-code", (_event, payload: { email: string }) =>
    sendProfileContactCode("email", payload.email)
  );
  ipcMain.handle("account:profile-phone-code", (_event, payload: { phone: string }) =>
    sendProfileContactCode("phone", payload.phone)
  );
  ipcMain.handle(
    "account:update-profile",
    (_event, payload: Parameters<typeof updateAccountProfile>[0]) =>
      updateAccountProfile(payload).then(() => publicAccountSession())
  );
  ipcMain.handle("account:change-password", (_event, payload: { currentPassword: string; newPassword: string }) =>
    changeAccountPassword(payload)
  );
  ipcMain.handle("account:reset-password", (_event, payload: Parameters<typeof resetAccountPassword>[0]) =>
    resetAccountPassword(payload)
  );

  ipcMain.handle("redemption:redeem", (_event, code: unknown) => redeemCode(code));
  ipcMain.handle("redemption:rule", () => getRedeemRule());
  ipcMain.handle("redemption:history", (_event, payload?: { offset?: unknown; limit?: unknown }) =>
    getRedemptionHistory(payload?.offset, payload?.limit));
  ipcMain.handle("checkin:extra-logs", (_event, payload?: { offset?: number; limit?: number }) => getExtraQuotaHistory(payload?.offset, payload?.limit));
  ipcMain.handle("checkin:get-status", () => getCheckinStatus());
  ipcMain.handle("checkin:submit", () => submitCheckin());
  ipcMain.handle("checkin:get-history", (_event, payload?: { offset?: number; limit?: number }) =>
    getCheckinHistory(payload?.offset ?? 0, payload?.limit ?? 20)
  );
}
