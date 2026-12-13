import { businessDay } from "./policy";
export type MonitorSettings={startup:boolean;daily:boolean;minute:number;notify:boolean;accounts:string[]};
export type MonitorRecord={uid:string;at:number;state:"checking"|"known"|"unknown"|"error";active?:number;trigger:"startup"|"daily"};
export type MonitorData={settings:MonitorSettings;records:MonitorRecord[]};
export const defaultMonitor=():MonitorData=>({settings:{startup:false,daily:false,minute:480,notify:false,accounts:[]},records:[]});
export function validateSettings(v:unknown):MonitorSettings{
  if(!v||typeof v!=="object")throw Error("状态检查设置无效");
  const s=v as MonitorSettings;
  if(typeof s.startup!=="boolean"||typeof s.daily!=="boolean"||typeof s.notify!=="boolean"||
    !Number.isInteger(s.minute)||s.minute<0||s.minute>=1440||!Array.isArray(s.accounts)||s.accounts.length>20||((s.startup||s.daily)&&s.accounts.length===0)||
    s.accounts.some(u=>typeof u!=="string"||!/^[1-9]\d{0,29}$/.test(u))||new Set(s.accounts).size!==s.accounts.length)throw Error("状态检查设置无效");
  return {startup:s.startup,daily:s.daily,minute:s.minute,notify:s.notify,accounts:[...s.accounts]};
}
const localDay=(at:number)=>{const d=new Date(at);return [d.getFullYear(),d.getMonth(),d.getDate()].join("-");};
export function dueAccounts(data:MonitorData,now:number,trigger:"startup"|"daily"):string[]{
  const s=data.settings,d=new Date(now);
  if(trigger==="startup"?!s.startup:!s.daily||d.getHours()*60+d.getMinutes()<s.minute)return [];
  return s.accounts.filter(uid=>!data.records.some(r=>r.uid===uid&&(
    r.at>now||businessDay(r.at)===businessDay(now)||localDay(r.at)===localDay(now))));
}
export function putRecord(data:MonitorData,record:MonitorRecord):MonitorData{
  return {...data,records:[record,...data.records.filter(r=>!(r.uid===record.uid&&r.at===record.at))].slice(0,200)};
}
