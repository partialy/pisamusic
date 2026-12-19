import {fork} from "node:child_process";
import {fileURLToPath} from "node:url";
import type {LxRequest,LxRunResult} from "./quickjsRuntime.ts";
import {limits} from "../types.ts";
type Reply={ok:true;result:LxRunResult}|{ok:false;code:string};

/** 一个请求一个子进程；目前仅开发/测试入口，正式 Electron 打包仍需校验。 */
export class CustomSourceWorkerManager{
 private active=0;
 private readonly workerPath:string;
 private readonly preload:string;
 constructor(preload:string,workerPath=fileURLToPath(new URL("./worker.ts",import.meta.url))){
  this.preload=preload;this.workerPath=workerPath;
 }
 async run(script:string,request?:LxRequest,signal?:AbortSignal,timeoutMs=8000,network=false):Promise<LxRunResult>{
  if(signal?.aborted)throw Error("CANCELLED");
  if(Buffer.byteLength(script)>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
  if(this.active>=3)throw Error("RUNTIME_BUSY");
  this.active++;
  try{return await new Promise<LxRunResult>((resolve,reject)=>{
   const ts=this.workerPath.endsWith(".ts");
   const child=fork(this.workerPath,[],{
    execArgv:[...(ts?["--experimental-strip-types"]:[]),"--max-old-space-size=96"],
    env:{...Object.fromEntries(["SystemRoot","WINDIR","TEMP","TMP","PATH"].flatMap(k=>process.env[k]?[[k,process.env[k]]]:[])),ELECTRON_RUN_AS_NODE:"1"},
    stdio:["ignore","ignore","ignore","ipc"],serialization:"json",windowsHide:true
   });
   let finished=false;
   const finish=(error?:Error,result?:LxRunResult)=>{
    if(finished)return;finished=true;clearTimeout(timer);signal?.removeEventListener("abort",abort);
    if(child.connected)child.disconnect();
    if(!child.killed)child.kill();
    error?reject(error):resolve(result!);
   };
   const abort=()=>finish(Error("CANCELLED"));
   const timer=setTimeout(()=>finish(Error("SCRIPT_TIMEOUT")),Math.min(8000,Math.max(1,timeoutMs)));
   child.once("error",()=>finish(Error("RUNTIME_START_FAILED")));
   child.once("exit",()=>finish(Error("RUNTIME_EXITED")));
   child.once("message",(reply:Reply)=>reply?.ok===true?finish(undefined,reply.result):finish(Error(reply?.ok===false?reply.code:"INVALID_WORKER_REPLY")));
   signal?.addEventListener("abort",abort,{once:true});
   if(signal?.aborted){abort();return;}
   child.send({preload:this.preload,script,request,timeoutMs:Math.min(8000,timeoutMs),network},err=>{if(err)finish(Error("RUNTIME_START_FAILED"))});
  })}finally{this.active--}
 }
}
