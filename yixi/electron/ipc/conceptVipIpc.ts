import { ipcMain } from "electron";
import { conceptVipService as service } from "../conceptVip/service";
import { conceptContribution } from "../conceptVip/contribution/client";
import { monitorView, saveMonitorSettings, removeMonitorAccount } from "../conceptVip/schedule/monitor";
import {
  cancelActiveConceptVipCheckin,
  clearTodayConceptVipLogs,
  getAutoCheckinSettings,
  getConceptVipRunState,
  getTodayConceptVipLogs,
  removeAutoCheckinAccount,
  runManualConceptVipCheckin,
  runManualTokenRefresh,
  saveAutoCheckinSettings,
} from "../conceptVip/schedule/scheduler";

let registered = false;
export function setupConceptVipIpc() {
  if (registered) return;
  registered = true;
  ipcMain.handle("concept-vip:list", () => service.list());
  ipcMain.handle("concept-vip:qr-start", (_event, uid?: string, ticket?: string) => service.startQr(uid, ticket));
  ipcMain.handle("concept-vip:qr-poll", (_event, id: string) => service.pollQr(id));
  ipcMain.handle("concept-vip:qr-cancel", (_event, id?: string) => service.cancelQr(id));
  ipcMain.handle("concept-vip:sms-send", (_event, mobile: string, uid?: string, ticket?: string) =>
    service.sendSms(mobile, uid, ticket),
  );
  ipcMain.handle("concept-vip:sms-verify", (_event, code: string, selectedUserid?: string) =>
    service.verifySms(code, selectedUserid),
  );
  ipcMain.handle("concept-vip:sms-cancel", () => service.cancelSms());
  ipcMain.handle("concept-vip:remove", (_event, uid: string) => {
    if (!service.list().some((a) => a.userid === uid)) throw Error("账号不存在");
    removeAutoCheckinAccount(uid);
    removeMonitorAccount(uid);
    return service.remove(uid);
  });
  ipcMain.handle("concept-vip:monitor-view", () => monitorView());
  ipcMain.handle("concept-vip:monitor-settings", (_event, settings: unknown) => saveMonitorSettings(settings));
  ipcMain.handle("concept-vip:vip", (_event, uid: string) => service.vip(uid));
  ipcMain.handle("concept-vip:history", (_event, uid: string) => service.history(uid));
  ipcMain.handle("concept-vip:verify-receipt", (_event, uid: string) => service.verifyReceipt(uid));
  ipcMain.handle("concept-vip:bind-device", (_event, uid: string) => service.bindDevice(uid));

  // 完整直连领取、实时日志、月历与自动调度
  ipcMain.handle("concept-vip:run-checkin", (_event, uids: string[]) => runManualConceptVipCheckin(uids));
  ipcMain.handle("concept-vip:cancel-checkin", () => cancelActiveConceptVipCheckin());
  ipcMain.handle("concept-vip:run-state", () => getConceptVipRunState());
  ipcMain.handle("concept-vip:today-records", () => service.todayRecords());
  ipcMain.handle("concept-vip:logs-today", () => getTodayConceptVipLogs());
  ipcMain.handle("concept-vip:logs-clear", () => clearTodayConceptVipLogs());
  ipcMain.handle("concept-vip:calendar-month", (_event, uid: string, month: string) =>
    service.queryMonthRecords(uid, month),
  );
  ipcMain.handle("concept-vip:calendar-sync", (_event, uid: string, month?: string) =>
    service.syncMonthRecords(uid, month),
  );
  ipcMain.handle("concept-vip:auto-settings-get", () => getAutoCheckinSettings());
  ipcMain.handle("concept-vip:auto-settings-save", (_event, settings: unknown) =>
    saveAutoCheckinSettings(settings),
  );

  // 萤火投稿与凭据同步
  ipcMain.handle("concept-vip:refresh-states", () => service.refreshStates());
  ipcMain.handle("concept-vip:refresh-token", (_event, uid: string, forceLocal = false) =>
    runManualTokenRefresh(uid, forceLocal === true),
  );
  ipcMain.handle("concept-vip:contribute-status", (_event, uid: string) => conceptContribution.status(uid));
  ipcMain.handle("concept-vip:sync-state", (_event, uid: string) => conceptContribution.syncState(uid));
  ipcMain.handle("concept-vip:sync-enable-prepare", (_event, ticket: string) =>
    conceptContribution.prepareEnableSync(ticket),
  );
  ipcMain.handle("concept-vip:sync-enable", (_event, ticket: string, accepted: boolean) =>
    conceptContribution.enableSync(ticket, accepted === true),
  );
  ipcMain.handle("concept-vip:sync-revoke", (_event, id: string, accepted: boolean) =>
    conceptContribution.revokeSync(id, accepted === true),
  );
  ipcMain.handle("concept-vip:sync-cancel", (_event, id: string) => conceptContribution.cancelRevoke(id));
  ipcMain.handle("concept-vip:sync-retry", (_event, id: string) => conceptContribution.retryRenewal(id));
  ipcMain.handle("concept-vip:contribute-prepare", (_event, uid: string, reauthorize?: boolean) =>
    conceptContribution.prepare(uid, reauthorize === true),
  );
  ipcMain.handle("concept-vip:contribute-submit", (_event, id: string, accepted: boolean) =>
    conceptContribution.submit(id, accepted),
  );
  ipcMain.handle("concept-vip:contribute-cancel", (_event, id: string) => conceptContribution.cancel(id));
}
