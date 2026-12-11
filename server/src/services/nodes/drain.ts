import { setTimeout as delay } from "node:timers/promises";
import { callWorker,settings,takeoverLocal,waitRegistryIdle } from "./registry";
import { role } from "./config";
import { controlBusy,localDispatchActive,publishControl,setControlBusy,readControl } from "./controlState";
import { isMaintenanceMode,trackBusinessRequest } from "../../operations/maintenance";
let serial=Promise.resolve();
function exclusive<T>(fn:()=>Promise<T>):Promise<T>{
  const next=serial.then(fn);serial=next.then(()=>{},()=>{});return next;
}
/** 暂停后所有旧 epoch 的请求均失效；不依据心跳开关判断排空。 */
async function drain(){
  const gate=await publishControl(true);
  await waitRegistryIdle();
  const deadline=Date.now()+55000;
  const nodes=settings().workers;
  while(Date.now()<deadline){
    if(localDispatchActive()===0){
      const results=await Promise.all(nodes.map(async n=>{
        try{
          const r=await callWorker(n,"/internal/health",undefined,Math.min(2000,Math.max(200,deadline-Date.now())));
          if(r.status!==200||r.data?.data?.nodeId!==n.id||r.data.data.epoch!==gate.epoch||r.data.data.paused!==true)return "unreachable";
          return r.data.data.active===0?"idle":"active";
        }catch{return "unreachable";}
      }));
      if(results.includes("unreachable"))throw new Error("存在无法确认排空的从机；请恢复连接，或先停机并在节点管理中移除");
      if(results.every(r=>r==="idle")&&localDispatchActive()===0)return;
    }
    await delay(250);
  }
  throw new Error("未能确认所有从机已排空，请检查节点连接或确认从机已停止");
}
export async function initializeNodeControl(maintenance:boolean){
  if(role()!=="master")return;
  // 每次主机启动生成新 epoch，拒绝上一进程延迟到达的请求。
  setControlBusy(true);
  await publishControl(maintenance);
  setControlBusy(maintenance);
}
export async function pauseNodesForMaintenance(){
  if(role()!=="master")return;
  await exclusive(async()=>{setControlBusy(true);await drain();});
}
export async function resumeNodesAfterMaintenance(){
  if(role()!=="master")return;
  await exclusive(async()=>{await publishControl(false);setControlBusy(false);});
}
export async function takeoverMaster(){
  return exclusive(async()=>{
    if(isMaintenanceMode())throw new Error("系统维护中");
    const result=await takeoverLocal();
    // Redis 重启或上次清理后的恢复命令失败时，可显式恢复本机调度。
    const gate=await readControl().catch(()=>undefined);
    if(!gate||gate.paused)await publishControl(false);
    return result;
  });
}
export async function withCacheMutation<T>(fn:()=>Promise<T>):Promise<T>{
  if(role()!=="master")return fn();
  if(isMaintenanceMode()||controlBusy())throw new Error("节点正在维护，请稍后重试");
  const release=trackBusinessRequest();
  try{return await exclusive(async()=>{
    if(isMaintenanceMode()||controlBusy())throw new Error("节点正在维护，请稍后重试");
    setControlBusy(true);
    try{await drain();return await fn();}
    finally{if(!isMaintenanceMode()){try{await publishControl(false);}finally{setControlBusy(false);}}}
  });}finally{release();}
}
