import { object } from "./response";
import { businessDay } from "../schedule/policy";

export type HistoryRecord={date:string;received:boolean};
export type HistoryView={state:"known"|"unknown";month:string;records:HistoryRecord[];checkedAt:number};

/** The upstream history schema is not documented. Only explicit receipt flags count.
 * Never infer a claim from an arbitrary timestamp or a current membership expiry. */
export function readHistory(raw:unknown,now:number):HistoryView{
  const today=businessDay(now),month=today.slice(0,7);
  const result:HistoryView={state:"unknown",month,records:[],checkedAt:now};
  const envelope=object(raw);
  if(!envelope||![1,"1"].includes(envelope.status as never)||
    (envelope.error_code!=null&&![0,"0"].includes(envelope.error_code as never)))return result;
  const data=envelope.data;
  const rows=new Map<string,boolean>(), conflicts=new Set<string>();
  let visited=0;
  function visit(value:unknown,depth:number){
    if(depth>6||++visited>2000)return;
    if(Array.isArray(value)){for(const row of value)visit(row,depth+1);return;}
    const row=object(value);if(!row)return;
    const flags=["is_receive","received","is_get"].filter(k=>k in row).map(k=>row[k]);
    const parsed=flags.map(v=>[true,1,"1","true"].includes(v as never)?true:[false,0,"0","false"].includes(v as never)?false:null);
    const dates=["date","day","receive_time","receive_date"].flatMap(k=>{
      const value=row[k];
      if(typeof value!=="string"||!/^\d{4}-\d{2}-\d{2}(?:[ T]\d{2}:\d{2}:\d{2})?$/.test(value))return [];
      const date=value.slice(0,10),time=Date.parse(date+"T00:00:00Z");
      return Number.isFinite(time)&&new Date(time).toISOString().slice(0,10)===date&&date.startsWith(month+"-")&&date<=today?[date]:[];
    });
    if(parsed.length&&parsed.every(v=>v!==null&&v===parsed[0])&&dates.length&&dates.every(v=>v===dates[0])){
      const day=dates[0],flag=parsed[0]!;
      if(rows.has(day)&&rows.get(day)!==flag)conflicts.add(day);
      rows.set(day,flag);
    }
    for(const value of Object.values(row))if(value&&typeof value==="object")visit(value,depth+1);
  }
  visit(data,0);
  result.records=[...rows].filter(([date])=>!conflicts.has(date)).sort(([a],[b])=>a.localeCompare(b)).map(([date,received])=>({date,received}));
  if(result.records.length)result.state="known";
  return result;
}
