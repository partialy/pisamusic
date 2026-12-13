import { randomUUID } from "node:crypto";
import { readSharedCacheValue, writeSharedControlValue } from "../musicLinks/cache";
import { MusicLinkError } from "../musicLinks/types";
const KEY="pisa:nodes:v1:control";
export type ControlState={epoch:string;paused:boolean};
let busy=false,localActive=0;
export function controlBusy(){return busy;}
export function setControlBusy(value:boolean){busy=value;}
export function localDispatchActive(){return localActive;}
export function enterDispatch(){
  if(busy)throw new MusicLinkError(503,"取链正在维护，请稍后重试");
  localActive++;
  let ended=false;
  return ()=>{if(!ended){ended=true;localActive--;}};
}
export async function readControl():Promise<ControlState>{
  const raw=await readSharedCacheValue(KEY);
  if(typeof raw!=="string")throw new MusicLinkError(503,"集群控制状态不可用");
  try{
    const data=JSON.parse(raw);
    if(typeof data.epoch==="string"&&typeof data.paused==="boolean")return data;
  }catch{}
  throw new MusicLinkError(503,"集群控制状态无效");
}
export async function publishControl(paused:boolean):Promise<ControlState>{
  const value={epoch:randomUUID(),paused};
  await writeSharedControlValue(KEY,JSON.stringify(value));
  return value;
}
export async function assertControl(epoch?:string){
  const current=await readControl();
  if(current.paused || (epoch!==undefined&&epoch!==current.epoch))throw new MusicLinkError(503,"取链已暂停或请求已失效");
  return current;
}
