import { ipcMain } from "electron";
import { conceptVipService as service } from "../conceptVip/service";
import { conceptContribution } from "../conceptVip/contribution/client";
import { monitorView, saveMonitorSettings, removeMonitorAccount } from "../conceptVip/schedule/monitor";

let registered=false;
export function setupConceptVipIpc() {
  if(registered)return;
  registered=true;
  ipcMain.handle("concept-vip:list",()=>service.list());
  ipcMain.handle("concept-vip:qr-start",(_event,uid?:string,ticket?:string)=>service.startQr(uid,ticket));
  ipcMain.handle("concept-vip:qr-poll",(_event,id:string)=>service.pollQr(id));
  ipcMain.handle("concept-vip:qr-cancel",(_event,id?:string)=>service.cancelQr(id));
  ipcMain.handle("concept-vip:remove",(_event,uid:string)=>{if(!service.list().some(a=>a.userid===uid))throw Error("账号不存在");removeMonitorAccount(uid);return service.remove(uid);});
  ipcMain.handle("concept-vip:monitor-view",()=>monitorView());
  ipcMain.handle("concept-vip:monitor-settings",(_event,settings:unknown)=>saveMonitorSettings(settings));
  ipcMain.handle("concept-vip:vip",(_event,uid:string)=>service.vip(uid));
  ipcMain.handle("concept-vip:history",(_event,uid:string)=>service.history(uid));
  ipcMain.handle("concept-vip:verify-receipt",(_event,uid:string)=>service.verifyReceipt(uid));
  ipcMain.handle("concept-vip:bind-device",(_event,uid:string)=>service.bindDevice(uid));
  ipcMain.handle("concept-vip:contribute-status",(_event,uid:string)=>conceptContribution.status(uid));
  ipcMain.handle("concept-vip:sync-state",(_event,uid:string)=>conceptContribution.syncState(uid));
  ipcMain.handle("concept-vip:sync-revoke",(_event,id:string,accepted:boolean)=>conceptContribution.revokeSync(id,accepted===true));
  ipcMain.handle("concept-vip:sync-cancel",(_event,id:string)=>conceptContribution.cancelRevoke(id));
  ipcMain.handle("concept-vip:sync-retry",(_event,id:string)=>conceptContribution.retryRenewal(id));
  ipcMain.handle("concept-vip:contribute-prepare",(_event,uid:string,reauthorize?:boolean)=>conceptContribution.prepare(uid,reauthorize===true));
  ipcMain.handle("concept-vip:contribute-submit",(_event,id:string,accepted:boolean)=>conceptContribution.submit(id,accepted));
  ipcMain.handle("concept-vip:contribute-cancel",(_event,id:string)=>conceptContribution.cancel(id));
}
