import {CustomSourceWorkerManager} from "./workerManager.ts";
import type {LxRequest,LxRunResult} from "./quickjsRuntime.ts";
type State={failures:number;until:number};
type Entry={controller:AbortController;key:string};
type Runner=Pick<CustomSourceWorkerManager,"run">;
const recoverable=new Set(["SCRIPT_TIMEOUT","SCRIPT_RUNTIME_ERROR","HTTP_NETWORK_ERROR","RUNTIME_EXITED","RUNTIME_START_FAILED","BRIDGE_UNAVAILABLE","INVALID_MEDIA_URL","NO_RESOURCE"]);
/** 一次一 Runtime；有界并发及排队，按脚本版本熔断，不复用脚本全局状态。 */
export class RuntimeScheduler{
 private readonly worker:Runner;
 private readonly tasks=new Set<Entry>();
 private readonly breaker=new Map<string,State>();
 private readonly queue:Array<()=>void>=[];
 private readonly capacity:number;
 private inUse=0;
 constructor(worker:Runner,capacity=3){this.worker=worker;this.capacity=Math.max(1,Math.min(3,Math.floor(capacity)));}
 private async acquire(signal:AbortSignal):Promise<void>{
  if(signal.aborted)throw signal.reason??Error("CANCELLED");
  if(this.inUse<this.capacity&&this.queue.length===0){this.inUse++;return;}
  if(this.queue.length>=16)throw Error("RUNTIME_BUSY");
  await new Promise<void>((resolve,reject)=>{
   const remove=()=>{const i=this.queue.indexOf(wake);if(i>=0)this.queue.splice(i,1);signal.removeEventListener("abort",abort);};
   const wake=()=>{remove();this.inUse++;resolve();};
   const abort=()=>{remove();reject(signal.reason??Error("CANCELLED"));};
   this.queue.push(wake);signal.addEventListener("abort",abort,{once:true});if(signal.aborted)abort();
  });
 }
 private release(){this.inUse--;if(this.inUse<this.capacity)this.queue[0]?.();}
 cancelKey(key:string){for(const item of this.tasks)if(item.key===key)item.controller.abort(Error("CANCELLED"));}
 private checkCircuit(key:string){
  const now=Date.now();for(const [k,s] of this.breaker)if(s.until>0&&s.until<=now)this.breaker.delete(k);
  if((this.breaker.get(key)?.until??0)>now)throw Error("CIRCUIT_OPEN");
 }
 async run(key:string,script:string,request?:LxRequest,parent?:AbortSignal,timeoutMs=8000,network=false):Promise<LxRunResult>{
  const controller=new AbortController(),entry={controller,key};
  const abort=()=>controller.abort(Error("CANCELLED"));
  parent?.addEventListener("abort",abort,{once:true});if(parent?.aborted)abort();
  const start=performance.now(),budget=Math.min(8000,Math.max(1,timeoutMs));
  const timer=setTimeout(()=>controller.abort(Error("SCRIPT_TIMEOUT")),budget);
  this.tasks.add(entry);
  try{
   this.checkCircuit(key);await this.acquire(controller.signal);
   try{
    if(controller.signal.aborted)throw controller.signal.reason;
    this.checkCircuit(key);
    const result=await this.worker.run(script,request,controller.signal,Math.max(1,budget-(performance.now()-start)),network);
    this.breaker.delete(key);return result;
   }catch(error){
    const code=controller.signal.aborted?(controller.signal.reason as Error)?.message:error instanceof Error?error.message:"SCRIPT_RUNTIME_ERROR";
    if(recoverable.has(code)){
     const failures=(this.breaker.get(key)?.failures??0)+1;
     if(this.breaker.size>=200&&!this.breaker.has(key))this.breaker.delete(this.breaker.keys().next().value!);
     this.breaker.set(key,{failures,until:failures>=3?Date.now()+60000:0});
    }
    throw Error(code||"SCRIPT_RUNTIME_ERROR");
   }finally{this.release();}
  }finally{this.tasks.delete(entry);clearTimeout(timer);parent?.removeEventListener("abort",abort);}
 }
}
