import {planCandidates,terminalErrors} from "./routingPolicy.ts";
import type {Candidate} from "./routingPolicy.ts";
import {modeFor} from "./types.ts";
import type {Registry,LxPlatform,LxQuality,ResourcePurpose} from "./types.ts";
import {parseNetworkUrl} from "./security/networkPolicy.ts";

export type ResolveInput={source:LxPlatform|undefined;quality:LxQuality|undefined;musicInfo:Record<string,unknown>;purpose?:ResourcePurpose};
export type ResourceQuotaAccounting="local_exempt"|"builtin_managed";
export type ResolvedResource={url:string;provider:Candidate;revision:number;quotaAccounting:ResourceQuotaAccounting};
export type Attempt={provider:Candidate;outcome:"success"|"failed"|"skipped";code?:string;elapsedMs:number};
type Dependencies={
 snapshot:()=>Registry;
 // 可信宿主的本地资源访问策略；不申请或扣减 Server 代理配额。
 authorizeExternal:(input:ResolveInput)=>boolean|Promise<boolean>;
 builtin:(input:ResolveInput,signal:AbortSignal)=>Promise<string>;
 custom:(candidate:Extract<Candidate,{kind:"custom"}>,input:ResolveInput,signal:AbortSignal,timeoutMs:number)=>Promise<string>;
 onAttempt?:(attempt:Attempt)=>void;
};
const knownCodes=new Set([...terminalErrors,"SERVER_PROXY_QUOTA_EXHAUSTED","SOURCE_UNSUPPORTED","QUALITY_UNSUPPORTED","METADATA_INCOMPLETE","SCRIPT_TIMEOUT","SCRIPT_RUNTIME_ERROR","HTTP_NETWORK_ERROR","INVALID_MEDIA_URL","SECURITY_VIOLATION","NO_RESOURCE","RUNTIME_BUSY","RUNTIME_EXITED","RUNTIME_START_FAILED","BRIDGE_UNAVAILABLE","SCRIPT_INTEGRITY","ROUTE_CHANGED"]);
function codeOf(error:unknown){const code=error instanceof Error?error.message:"";return knownCodes.has(code)?code:"SCRIPT_RUNTIME_ERROR";}
async function bounded<T>(parent:AbortSignal|undefined,ms:number,fn:(signal:AbortSignal)=>Promise<T>):Promise<T>{
 if(parent?.aborted)throw Error("CANCELLED");
 if(ms<=0)throw Error("SCRIPT_TIMEOUT");
 const controller=new AbortController();
 const cancel=()=>controller.abort(Error("CANCELLED"));
 parent?.addEventListener("abort",cancel,{once:true});
 if(parent?.aborted)cancel();
 const timer=setTimeout(()=>controller.abort(Error("SCRIPT_TIMEOUT")),ms);
 let abort:()=>void=()=>{};
 try{
  return await Promise.race([
   new Promise<never>((_,reject)=>{abort=()=>reject(controller.signal.reason);controller.signal.addEventListener("abort",abort,{once:true});if(controller.signal.aborted)abort();}),
   Promise.resolve().then(()=>{if(controller.signal.aborted)throw controller.signal.reason;return fn(controller.signal)})
  ]);
 }finally{clearTimeout(timer);parent?.removeEventListener("abort",cancel);controller.signal.removeEventListener("abort",abort);controller.abort();}
}
export class ResourceProviderRouter{
 private readonly deps:Dependencies;
 constructor(deps:Dependencies){this.deps=deps;}
 private stillEnabled(candidate:Extract<Candidate,{kind:"custom"}>,purpose:ResourcePurpose):boolean{
  const current=this.deps.snapshot();
  return current.enabled&&modeFor(current,purpose)!=="builtin"&&current.scripts.some(s=>s.id===candidate.id&&s.sha256===candidate.sha256&&s.enabled);
 }
 async resolve(input:ResolveInput,signal?:AbortSignal,totalMs=20000):Promise<ResolvedResource>{
  if(signal?.aborted)throw Error("CANCELLED");
  const start=performance.now(),budget=Math.min(20000,Math.max(1,totalMs));
  const remaining=()=>Math.max(0,budget-(performance.now()-start));
  const snapshot=this.deps.snapshot();
  const authorized=snapshot.enabled&&modeFor(snapshot,input.purpose??"play")!=="builtin"&&!!input.source
   ?await bounded(signal,remaining(),async()=>this.deps.authorizeExternal(input)):false;
  const candidates=planCandidates(snapshot,input.source,input.quality,authorized,input.purpose);
  if(!candidates.length)throw Error(!authorized?"AUTHORIZATION_REQUIRED":"NO_RESOURCE");
  let proxyQuotaDenied=false;
  for(const provider of candidates){
   if(signal?.aborted)throw Error("CANCELLED");
   if(remaining()<=0)throw Error("SCRIPT_TIMEOUT");
   const began=performance.now();
   const report=(outcome:Attempt["outcome"],code?:string)=>{try{this.deps.onAttempt?.({provider,outcome,code,elapsedMs:Math.round(performance.now()-began)});}catch{/* 不影响解析 */}};
   try{
    let url:string;
    if(provider.kind==="custom"){
     if(!this.stillEnabled(provider,input.purpose??"play")){report("skipped","ROUTE_CHANGED");continue;}
     if(!await bounded(signal,remaining(),async()=>this.deps.authorizeExternal(input)))throw Error("AUTHORIZATION_REQUIRED");
     const timeout=Math.min(8000,remaining());
     url=await bounded(signal,timeout,s=>this.deps.custom(provider,input,s,timeout));
     if(!this.stillEnabled(provider,input.purpose??"play"))throw Error("ROUTE_CHANGED");
     if(!await bounded(signal,remaining(),async()=>this.deps.authorizeExternal(input)))throw Error("AUTHORIZATION_REQUIRED");
     url=parseNetworkUrl(url).href;
    }else{
     url=await bounded(signal,remaining(),s=>this.deps.builtin(input,s));
     if(typeof url!=="string"||!url||url==="error")throw Error("NO_RESOURCE");
    }
    if(signal?.aborted)throw Error("CANCELLED");
    report("success");return {url,provider,revision:snapshot.revision,quotaAccounting:provider.kind==="custom"?"local_exempt":"builtin_managed"};
   }catch(error){
    const code=codeOf(error);report("failed",code);
    if(signal?.aborted)throw Error("CANCELLED");
    if(provider.kind==="builtin"&&code==="SERVER_PROXY_QUOTA_EXHAUSTED"){proxyQuotaDenied=true;continue;}
    if(terminalErrors.has(code)||code==="SERVER_PROXY_QUOTA_EXHAUSTED")throw Error(code);
    // 路由失效不能交付旧结果；允许继续遍历原快照中仍有效的候选。
   }
  }
  throw Error(remaining()<=0?"SCRIPT_TIMEOUT":proxyQuotaDenied?"SERVER_PROXY_QUOTA_EXHAUSTED":"NO_RESOURCE");
 }
}
