import {createHash} from "node:crypto";
import {withCustomSourceDiagnostic} from "./diagnostics.ts";
import {ScriptStore} from "./scriptStore.ts";
import {CustomSourceManager} from "./manager.ts";
import {CustomSourceWorkerManager} from "./runtime/workerManager.ts";
import {RuntimeScheduler} from "./runtime/runtimeScheduler.ts";
import {modeFor} from "./types.ts";
import type {ResourcePurpose} from "./types.ts";
import type {LxRequest} from "./runtime/quickjsRuntime.ts";

/** 可信主进程管理层；不开放通用 JS 执行，也不接管现有播放。 */
export function createCustomSourceService(root:string,preload:string,workerPath:string){
 const store=new ScriptStore(root);
 const scheduler=new RuntimeScheduler(new CustomSourceWorkerManager(preload,workerPath));
 const hash=(script:string)=>createHash("sha256").update(script,"utf8").digest("hex");
 const manager=new CustomSourceManager(store,async script=>withCustomSourceDiagnostic("script_init",async()=>(await scheduler.run("validate:"+hash(script),script,undefined,undefined,8000,true)).capabilities,hash(script)),undefined,(previous,next)=>{
  const changed=new Map(next.scripts.map(s=>[s.id,s]));
  for(const row of previous.scripts){
   const current=changed.get(row.id);
   if(!current||current.sha256!==row.sha256||(row.enabled&&!current.enabled)||(previous.enabled&&!next.enabled)||(previous.playbackMode!=="builtin"&&next.playbackMode==="builtin")||(modeFor(previous,"download")!=="builtin"&&modeFor(next,"download")==="builtin")){
    scheduler.cancelKey(row.id+":"+row.sha256);
   }
  }
 });
 async function test(id:string){
  const record=store.snapshot().scripts.find(s=>s.id===id);if(!record)throw Error("SCRIPT_NOT_FOUND");
  const code=store.readCode(id);
  return withCustomSourceDiagnostic("script_test",async()=>(await scheduler.run(id+":"+record.sha256,code,undefined,undefined,8000,true)).capabilities,record.sha256);
 }
 // 仅可信业务层可调用；校验本地资源访问权限，不预检或扣减 Server 代理配额。
 async function resolveAuthorized(id:string,sha256:string,request:LxRequest,signal:AbortSignal,timeoutMs:number,authorized:()=>Promise<boolean>,purpose:ResourcePurpose="play"){
  if(!await authorized())throw Error("AUTHORIZATION_REQUIRED");
  const current=()=>{const state=store.snapshot();return state.enabled&&modeFor(state,purpose)!=="builtin"&&state.scripts.some(s=>s.id===id&&s.sha256===sha256&&s.enabled&&s.capabilities.some(c=>c.source===request.source&&c.qualities.includes(request.info.type)));};
  if(!current())throw Error("ROUTE_CHANGED");
  const result=await withCustomSourceDiagnostic("script_resolve",()=>scheduler.run(id+":"+sha256,store.readCode(id),request,signal,timeoutMs,true),sha256,request.source);
  if(!current())throw Error("ROUTE_CHANGED");
  if(!await authorized())throw Error("AUTHORIZATION_REQUIRED");
  if(signal.aborted)throw Error("CANCELLED");
  if(!result.url)throw Error("NO_RESOURCE");
  return result.url;
 }
 return {manager,test,resolveAuthorized};
}
