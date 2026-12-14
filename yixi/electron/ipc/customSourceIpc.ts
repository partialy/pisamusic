import {dialog,ipcMain} from "electron";
import type {BrowserWindow,IpcMainInvokeEvent} from "electron";
import {writeFile} from "node:fs/promises";
import {configureCustomSourceService,getCustomSourceService} from "../customSource/serviceRegistry";
import {isMode} from "../customSource/types.ts";

const idPattern=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function id(value:unknown):string{
 if(typeof value!=="string"||!idPattern.test(value))throw Error("INVALID_ID");
 return value;
}
function optionalId(value:unknown){return value==null?undefined:id(value);}
let registered=false;
/** 仅主窗口主 Frame；提供管理接口，不暴露任意 JS、路径读取或播放取链。 */
export function setupCustomSourceIpc(getWindow:()=>BrowserWindow|null,workerPath:string){
 if(registered)return;registered=true;
 configureCustomSourceService(workerPath);
 const get=()=>{const service=getCustomSourceService();if(!service)throw Error("RUNTIME_UNAVAILABLE");return service;};
 function assert(event:IpcMainInvokeEvent){
  const window=getWindow();
  if(!window||window.isDestroyed()||event.sender!==window.webContents||event.senderFrame!==window.webContents.mainFrame)throw Error("ACCESS_DENIED");
  return window;
 }
 const bind=(name:string,fn:(window:BrowserWindow,...args:unknown[])=>unknown)=>ipcMain.handle("custom-source:"+name,(event,...args)=>fn(assert(event),...args));
 const changed=(window:BrowserWindow)=>{const state=get().manager.snapshot();if(!window.isDestroyed())window.webContents.send("custom-source:changed",state.revision);return state;};
 bind("list",()=>get().manager.snapshot());
 bind("configure",(window,enabled,mode)=>{
  if(typeof enabled!=="boolean"||!isMode(mode))throw Error("INVALID_SETTINGS");
  get().manager.configure(enabled,mode);return changed(window);
 });
 bind("configure-download",(window,mode)=>{
  if(!isMode(mode))throw Error("INVALID_SETTINGS");
  get().manager.configureDownload(mode);return changed(window);
 });
 bind("set-enabled",(window,value,enabled)=>{
  if(typeof enabled!=="boolean")throw Error("INVALID_SETTINGS");
  get().manager.setEnabled(id(value),enabled);return changed(window);
 });
 bind("reorder",(window,values)=>{
  if(!Array.isArray(values)||values.length>50)throw Error("INVALID_ORDER");
  get().manager.reorder(values.map(id));return changed(window);
 });
 bind("preview-file",async(window,updateId)=>{
  const target=optionalId(updateId);
  const selection=await dialog.showOpenDialog(window,{properties:["openFile"],filters:[{name:"JavaScript",extensions:["js"]}]});
  if(selection.canceled||selection.filePaths.length!==1)return null;
  return get().manager.previewFile(selection.filePaths[0],target);
 });
 bind("preview-url",(_window,url,updateId)=>{
  if(typeof url!=="string"||url.length>8192)throw Error("INVALID_URL");
  return get().manager.previewUrl(url,optionalId(updateId));
 });
 bind("check-update",(_window,value)=>get().manager.checkUpdate(id(value)));
 bind("preview-rollback",(_window,value)=>get().manager.previewRollback(id(value)));
 bind("confirm",async(window,token)=>{const result=await get().manager.confirmImport(id(token));changed(window);return result;});
 bind("cancel",(_window,token)=>get().manager.cancel(id(token)));
 bind("delete",(window,value)=>{get().manager.delete(id(value));return changed(window);});
 bind("read-code",(_window,value)=>get().manager.readCode(id(value)));
 bind("test",(_window,value)=>get().test(id(value)));
 bind("export",async(window,value)=>{
  const key=id(value),code=get().manager.readCode(key);
  const selection=await dialog.showSaveDialog(window,{defaultPath:"custom-source.js",filters:[{name:"JavaScript",extensions:["js"]}]});
  if(selection.canceled||!selection.filePath)return false;
  await writeFile(selection.filePath,code,{encoding:"utf8"});return true;
 });
}
