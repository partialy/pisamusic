import {createHash} from "node:crypto";
import {ScriptStore} from "./scriptStore.ts";
import {CustomSourceManager} from "./manager.ts";
import {CustomSourceWorkerManager} from "./runtime/workerManager.ts";
import {RuntimeScheduler} from "./runtime/runtimeScheduler.ts";
import type {LxRequest} from "./runtime/quickjsRuntime.ts";

/** 可信主进程管理层；不开放通用 JS 执行，也不接管现有播放。 */
export function createCustomSourceService(root:string,preload:string,workerPath:string){
 const store=new ScriptStore(root);
 const scheduler=new RuntimeScheduler(new CustomSourceWorkerManager(preload,workerPath));
 const hash=(script:string)=>createHash("sha256").update(script,"utf8").digest("hex");
 const manager=new CustomSourceManager(store,async script=>(await scheduler.run("validate:"+hash(script),script,undefined,undefined,8000,true)).capabilities);
 async function test(id:string){
  const record=store.snapshot().scripts.find(s=>s.id===id);if(!record)throw Error("SCRIPT_NOT_FOUND");
  const code=store.readCode(id);
  return (await scheduler.run(id+":"+record.sha256,code,undefined,undefined,8000,true)).capabilities;
 }
 // 此方法不对 IPC 暴露；只有未来完成授权的 Provider 才允许调用。
 async function resolveAuthorized(id:string,sha256:string,request:LxRequest,signal:AbortSignal,timeoutMs:number,authorized:()=>Promise<boolean>){
  if(!await authorized())throw Error("AUTHORIZATION_REQUIRED");
  const current=()=>store.snapshot().scripts.find(s=>s.id===id&&s.sha256===sha256&&s.enabled);
  if(!store.snapshot().enabled||!current())throw Error("ROUTE_CHANGED");
  const result=await scheduler.run(id+":"+sha256,store.readCode(id),request,signal,timeoutMs,true);
  if(!current()||!store.snapshot().enabled||!await authorized())throw Error("ROUTE_CHANGED");
  if(!result.url)throw Error("NO_RESOURCE");
  return result.url;
 }
 return {manager,test,resolveAuthorized};
}
