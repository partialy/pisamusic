import {runIsolatedLx} from "./quickjsRuntime.ts";
import type {LxRequest} from "./quickjsRuntime.ts";
import {limits} from "../types.ts";
import {requestPublic} from "../bridge/httpBridge.ts";
type Input={preload:string;script:string;request?:LxRequest;timeoutMs:number;network?:boolean};
let used=false;
process.once("message",async (value:Input)=>{
 if(used)return;used=true;
 try{
  if(!value||typeof value.script!=="string"||Buffer.byteLength(value.script)>limits.scriptBytes||typeof value.preload!=="string"||Buffer.byteLength(value.preload)>128*1024)throw Error("INVALID_WORKER_INPUT");
  const result=await runIsolatedLx(value.preload,value.script,value.request,value.timeoutMs,value.network===true?requestPublic:undefined);
  process.send?.({ok:true,result},()=>process.disconnect?.());
 }catch(error){
  const msg=error instanceof Error?error.message:"";
  const code=/^[A-Z][A-Z0-9_]{2,50}$/.test(msg)?msg:"SCRIPT_RUNTIME_ERROR";
  process.send?.({ok:false,code},()=>process.disconnect?.());
 }
});
