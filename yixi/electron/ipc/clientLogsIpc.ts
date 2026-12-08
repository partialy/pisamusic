import { ipcMain,dialog } from "electron";
import { writeFile } from "node:fs/promises";
import type { ClientLogQuery } from "../../src/types/clientLogs";
import { getClientLogStats,listClientLogs,clearClientLogs,uploadClientLogs } from "../clientLogs/service";
let registered=false;
export function setupClientLogsIpc(){
 if(registered)return;registered=true;
 ipcMain.handle("client-logs:stats",()=>getClientLogStats());
 ipcMain.handle("client-logs:list",(_event,query:ClientLogQuery)=>listClientLogs(query));
 ipcMain.handle("client-logs:upload",()=>uploadClientLogs("manual"));
 ipcMain.handle("client-logs:clear",()=>clearClientLogs());
 ipcMain.handle("client-logs:export",async()=>{
  const page=listClientLogs({limit:100});
  const result=await dialog.showSaveDialog({title:"导出最近100条脱敏诊断日志",defaultPath:"pisa-client-logs.json",filters:[{name:"JSON",extensions:["json"]}]});
  if(result.canceled||!result.filePath)return false;
  await writeFile(result.filePath,JSON.stringify(page.list,null,2),"utf8");return true;
 });
}
