import { app, Notification, powerMonitor, net } from "electron";
import { existsSync,readFileSync,writeFileSync,renameSync,unlinkSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { join } from "node:path";
import { getAppDataPath } from "../../core/appPaths";
import { conceptVipService } from "../service";
import { defaultMonitor, validateSettings, dueAccounts, putRecord, type MonitorData, type MonitorRecord } from "./monitorPolicy";
const path=()=>join(getAppDataPath("concept-vip"),"status-monitor.json");
function read():MonitorData{
  const target=path();
  if(!existsSync(target))return defaultMonitor();
  const d=JSON.parse(readFileSync(target,"utf8")) as MonitorData;
  const settings=validateSettings(d.settings);
  if(!Array.isArray(d.records)||d.records.length>200||d.records.some(r=>!r||typeof r.uid!=="string"||!/^[1-9]\d{0,29}$/.test(r.uid)||
    !Number.isSafeInteger(r.at)||r.at<=0||!["checking","known","unknown","error"].includes(r.state)||
    !["startup","daily"].includes(r.trigger)||(r.active!==undefined&&(!Number.isSafeInteger(r.active)||r.active<0))))throw Error("状态检查记录损坏");
  return {settings,records:d.records.map(r=>({uid:r.uid,at:r.at,state:r.state,trigger:r.trigger,active:r.active}))};
}
function save(data:MonitorData){
  const target=path(),tmp=target+"."+randomUUID()+".tmp";
  try{writeFileSync(tmp,JSON.stringify(data),{flag:"wx",mode:0o600});renameSync(tmp,target);}
  finally{if(existsSync(tmp))unlinkSync(tmp);}
}
let timer:ReturnType<typeof setInterval>|undefined,running=false,started=false,stopping=false,version=0,startupPending=false,startupUntil=0;
export function monitorView(){const d=read();return {...d,records:d.records.map(r=>r.state==="checking"?{...r,state:"unknown" as const}:r)};}
export function saveMonitorSettings(raw:unknown){
  const s=validateSettings(raw),uids=new Set(conceptVipService.list().filter(a=>a.hasDeviceBinding).map(a=>a.userid));
  if(s.accounts.some(uid=>!uids.has(uid)))throw Error("请选择已绑定设备的本地账号");
  const d=read();version++;save({...d,settings:s});if(!s.startup)startupPending=false;return monitorView();
}
export function removeMonitorAccount(uid:string){
  const d=read(),accounts=d.settings.accounts.filter(u=>u!==uid);version++;
  save({settings:{...d.settings,accounts,startup:d.settings.startup&&accounts.length>0,daily:d.settings.daily&&accounts.length>0},records:d.records.filter(r=>r.uid!==uid)});
  if(!accounts.length)startupPending=false;
}
async function run(trigger:"startup"|"daily"){
  if(running||stopping||!net.isOnline())return false;
  running=true;
  try{
    const initial=read(),epoch=version,now=Date.now(),selected=dueAccounts(initial,now,trigger);
    if(!selected.length)return true;
    const available=new Set(conceptVipService.list().filter(a=>a.hasDeviceBinding).map(a=>a.userid));
    let checked=0,unknown=0;
    for(const uid of selected){
      if(stopping||epoch!==version||!net.isOnline())break;
      const data=read();
      if(!available.has(uid)||!dueAccounts(data,Date.now(),trigger).includes(uid))continue;
      const record:MonitorRecord={uid,at:Date.now(),state:"checking",trigger};
      save(putRecord(data,record));
      let result:MonitorRecord;
      try{const v=await conceptVipService.vip(uid);result=v.state==="known"?{...record,state:"known",active:v.entries.filter(e=>e.active).length}:{...record,state:"unknown"};}
      catch{result={...record,state:"error"};}
      if(stopping||epoch!==version)break;
      const latest=read();if(!latest.settings.accounts.includes(uid))continue;
      save(putRecord(latest,result));checked++;if(result.state!=="known")unknown++;
    }
    if(checked&&epoch===version&&!stopping&&read().settings.notify&&Notification.isSupported()){
      new Notification({title:"KLAUTO 状态检查",body:`已检查 ${checked} 个账号，${unknown} 个状态未确认。此任务不领取会员。`}).show();
    }
    return true;
  }catch{return true;/* Fail closed on damaged storage or unavailable credentials. */}
  finally{running=false;}
}
async function tick(){
  if(stopping||running)return;
  if(startupPending){
    if(Date.now()>=startupUntil)startupPending=false;
    else if(await run("startup"))startupPending=false;
  }
  await run("daily");
}
const daily=()=>{void tick();};
export function startConceptMonitor(){
  if(started)return;started=true;stopping=false;
  startupPending=true;startupUntil=Date.now()+60*60_000;daily();
  timer=setInterval(daily,60_000);timer.unref?.();
  powerMonitor.on("resume",daily);
  app.once("before-quit",()=>{stopping=true;if(timer)clearInterval(timer);powerMonitor.removeListener("resume",daily);});
}
