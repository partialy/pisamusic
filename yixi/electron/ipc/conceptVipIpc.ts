import { ipcMain } from "electron";
import { assertKlAutoLivePermission } from "../system/systemClient";
import { conceptVipService as service } from "../conceptVip/service";
import { personalKlService, checkedKlScope, klImportChoices, transferKlAccount, getPersonalKlAccountProfile, clearPersonalKlAccount } from "../conceptVip/personalAccountService";
const scoped = (scope: unknown = "auto") => checkedKlScope(scope) === "personal" ? personalKlService : service;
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
  ipcMain.handle("concept-vip:list", (_event, scope?: unknown) => scoped(scope).list());
  ipcMain.handle("concept-vip:import-choices", (_event, scope: unknown) => klImportChoices(checkedKlScope(scope)));
  ipcMain.handle("concept-vip:import-account", async (_event, scope: unknown, uid: string, from: string, to: string|null) => {
    const target=checkedKlScope(scope);
    if(target==="auto"){
      await assertKlAutoLivePermission();
      if(getConceptVipRunState().running)throw Error("KLAUTO 正在运行，请结束后导入");
    }
    return transferKlAccount(target,uid,from,to);
  });
  ipcMain.handle("concept-vip:qr-start", async (_event, uid?: string, scope?: unknown) => {
    if (checkedKlScope(scope) === "auto") await assertKlAutoLivePermission();
    return scoped(scope).startQr(uid);
  });
  ipcMain.handle("concept-vip:qr-poll", (_event, id: string, scope?: unknown) => scoped(scope).pollQr(id));
  ipcMain.handle("concept-vip:qr-cancel", (_event, id?: string, scope?: unknown) => scoped(scope).cancelQr(id));
  ipcMain.handle("concept-vip:sms-send", async (_event, mobile: string, uid?: string, scope?: unknown) => {
    if (checkedKlScope(scope) === "auto") await assertKlAutoLivePermission();
    return scoped(scope).sendSms(mobile, uid);
  });
  ipcMain.handle("concept-vip:sms-verify", (_event, code: string, selectedUserid?: string, scope?: unknown) =>
    scoped(scope).verifySms(code, selectedUserid),
  );
  ipcMain.handle("concept-vip:sms-cancel", (_event, scope?: unknown) => scoped(scope).cancelSms());
  ipcMain.handle("concept-vip:remove", (_event, uid: string, scope: unknown = "auto") => {
    if(checkedKlScope(scope)==="personal")return personalKlService.remove(uid);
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
  ipcMain.handle("concept-vip:run-checkin", async (_event, uids: string[]) => {
    await assertKlAutoLivePermission();
    return runManualConceptVipCheckin(uids);
  });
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
  ipcMain.handle("concept-vip:auto-settings-save", async (_event, settings: unknown) => {
    await assertKlAutoLivePermission();
    return saveAutoCheckinSettings(settings);
  });

  // 本地 Token 续票状态与手动刷新
  ipcMain.handle("concept-vip:refresh-states", () => service.refreshStates());
  ipcMain.handle("concept-vip:refresh-token", (_event, uid: string) => runManualTokenRefresh(uid));
  ipcMain.handle("concept-vip:personal-profile", () => getPersonalKlAccountProfile());
  ipcMain.handle("concept-vip:personal-clear", () => clearPersonalKlAccount());
}
