import { ipcMain } from "electron";
import { conceptVipService as service } from "../conceptVip/service";

let registered=false;
export function setupConceptVipIpc() {
  if(registered)return;
  registered=true;
  ipcMain.handle("concept-vip:list",()=>service.list());
  ipcMain.handle("concept-vip:qr-start",(_event,uid?:string)=>service.startQr(uid));
  ipcMain.handle("concept-vip:qr-poll",(_event,id:string)=>service.pollQr(id));
  ipcMain.handle("concept-vip:qr-cancel",(_event,id?:string)=>service.cancelQr(id));
  ipcMain.handle("concept-vip:remove",(_event,uid:string)=>service.remove(uid));
  ipcMain.handle("concept-vip:vip",(_event,uid:string)=>service.vip(uid));
  ipcMain.handle("concept-vip:bind-device",(_event,uid:string)=>service.bindDevice(uid));
}
