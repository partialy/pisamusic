import { ipcMain,dialog } from "electron";
import { writeFile } from "node:fs/promises";
import type { ClientLogQuery,ClientLogCategory } from "../../src/types/clientLogs";
import { getClientLogStats,listClientLogs,clearClientLogs,uploadClientLogs,getClientLogDetail,getClientLogTrace,uploadClientLogTrace,collectClientLogExport } from "../clientLogs/service";
import { createDiagnosticZip } from "../clientLogs/exportZip";
let registered=false;
export function setupClientLogsIpc(){
 if(registered)return;registered=true;
 ipcMain.handle("client-logs:stats",(_event,legacy?:boolean)=>getClientLogStats(legacy));
 ipcMain.handle("client-logs:list",(_event,query:ClientLogQuery)=>listClientLogs(query));
 ipcMain.handle("client-logs:upload",()=>uploadClientLogs("manual"));
 ipcMain.handle("client-logs:clear",(_event,category?:ClientLogCategory,legacy?:boolean)=>clearClientLogs(category,legacy));
 ipcMain.handle("client-logs:detail",(_event,id:string,legacy?:boolean)=>getClientLogDetail(id,legacy));
 ipcMain.handle("client-logs:trace",(_event,id:string,legacy?:boolean)=>getClientLogTrace(id,legacy));
 ipcMain.handle("client-logs:upload-trace",(_event,id:string)=>uploadClientLogTrace(id));
 ipcMain.handle("client-logs:export",async(_event,format:"json"|"zip"="json",query:ClientLogQuery={})=>{
  if(format!=="json"&&format!=="zip")throw new Error("不支持的导出格式");
  const snapshot=collectClientLogExport(query);
  const result=await dialog.showSaveDialog({title:"导出脱敏诊断日志（最多10000条）",defaultPath:"pisa-client-logs."+format,filters:[{name:format.toUpperCase(),extensions:[format]}]});
  if(result.canceled||!result.filePath)return false;
  if(!snapshot.isCurrent())throw new Error("账号状态已变化");
  const json=JSON.stringify(snapshot.rows,null,2);
  await writeFile(result.filePath,format==="zip"?createDiagnosticZip(json):Buffer.from(json,"utf8"));return true;
 });
}
