import {getQuickJS} from "quickjs-emscripten";
import type {QuickJSHandle,QuickJSContext} from "quickjs-emscripten";
import {parseCapabilities,parseMetadata} from "../protocol.ts";
import {limits} from "../types.ts";
import type {Capability,LxPlatform,LxQuality} from "../types.ts";
import type {HttpOptions,HttpResponse} from "../bridge/httpBridge.ts";
import {parseNetworkUrl} from "../security/networkPolicy.ts";
import {callTool} from "../bridge/toolBridge.ts";

export type LxRequest={source:LxPlatform;action:"musicUrl";info:{type:LxQuality;musicInfo:Record<string,unknown>}};
export type LxRunResult={capabilities:Capability[];url?:string};
export type RequestTransport=(url:string,options:HttpOptions,signal:AbortSignal)=>Promise<HttpResponse>;
type NetworkResult={ok:true;response:HttpResponse}|{ok:false;code:string};
type Pending={controller:AbortController;done:Promise<{id:number;result:NetworkResult}>};
const safeCodes=new Set(["SECURITY_VIOLATION","INVALID_URL","INVALID_HEADERS","INVALID_METHOD","INVALID_BODY","RESPONSE_TOO_LARGE","REDIRECT_BLOCKED","UNSUPPORTED_ENCODING","HTTP_NETWORK_ERROR"]);

/** 仅在专用子进程调用；默认无网络，必须由可信宿主显式注入网络 Bridge。 */
export async function runIsolatedLx(preload:string,script:string,request?:LxRequest,timeoutMs=2000,transport?:RequestTransport):Promise<LxRunResult>{
 if(Buffer.byteLength(script,"utf8")>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
 const metadata=parseMetadata(script);
 const module=await getQuickJS();
 const rt=module.newRuntime();
 rt.setMemoryLimit(32*1024*1024);rt.setMaxStackSize(1024*1024);
 const deadline=performance.now()+Math.min(8000,Math.max(1,timeoutMs));
 let sliceDeadline=deadline;
 rt.setInterruptHandler(()=>performance.now()>=Math.min(deadline,sliceDeadline));
 const vm=rt.newContext();
 let capabilities:Capability[]|undefined;
 const pending=new Map<number,Pending>();
 let httpCount=0,toolCount=0,timerCount=0;
 const resetSlice=()=>{sliceDeadline=Math.min(deadline,performance.now()+2000)};
 const timedOut=()=>performance.now()>=Math.min(deadline,sliceDeadline);
 const take=(r:ReturnType<QuickJSContext["evalCode"]>):QuickJSHandle=>{
  if(r.error){r.error.dispose();throw Error(timedOut()?"SCRIPT_TIMEOUT":"SCRIPT_RUNTIME_ERROR");}
  return r.value;
 };
 const handles:QuickJSHandle[]=[];
 const own=(h:QuickJSHandle)=>{handles.push(h);return h};
 const evaluate=(code:string,name?:string)=>{resetSlice();return take(vm.evalCode(code,name));};
 const call=(fn:QuickJSHandle,self:QuickJSHandle,...args:QuickJSHandle[])=>{resetSlice();return take(vm.callFunction(fn,self,...args));};
 let deliver:QuickJSHandle|undefined,api:QuickJSHandle|undefined;
 try{
  const factory=own(evaluate(preload));
  const host=own(vm.newObject());
  const emit=own(vm.newFunction("emit",(name,data)=>{
   if(vm.typeof(name)!=="string"||vm.typeof(data)!=="string")throw Error("INVALID_EVENT");
   const event=vm.getString(name),raw=vm.getString(data);
   if(raw.length>65536)throw Error("INVALID_EVENT");
   if(event==="inited"){
    if(capabilities)throw Error("INVALID_CAPABILITY");
    capabilities=parseCapabilities(JSON.parse(raw));
   }
   return vm.undefined;
  }));
  const start=own(vm.newFunction("startRequest",(key,url,options)=>{
   if(!transport)throw Error("BRIDGE_UNAVAILABLE");
   if(vm.typeof(key)!=="number"||vm.typeof(url)!=="string"||vm.typeof(options)!=="string")throw Error("INVALID_REQUEST");
   const id=vm.getNumber(key),raw=vm.getString(url),opts=vm.getString(options);
   if(!Number.isSafeInteger(id)||id<1||pending.has(id)||Array.from(pending.keys()).filter(k=>k>0).length>=4||++httpCount>32||raw.length>8192||opts.length>1024*1024+65536)throw Error("HTTP_BUSY");
   const parsed=JSON.parse(opts);
   if(!parsed||typeof parsed!=="object"||Array.isArray(parsed)||Object.keys(parsed).some(k=>!["method","headers","body","timeout","form"].includes(k)))throw Error("INVALID_REQUEST");
   const controller=new AbortController();
   const done=Promise.resolve().then(()=>transport(raw,parsed,controller.signal)).then(
    response=>({id,result:{ok:true,response} as const}),
    error=>({id,result:{ok:false,code:error instanceof Error&&safeCodes.has(error.message)?error.message:"HTTP_NETWORK_ERROR"} as const})
   );
   pending.set(id,{controller,done});return vm.undefined;
  }));
  const cancel=own(vm.newFunction("cancelRequest",key=>{
   const id=vm.getNumber(key);pending.get(id)?.controller.abort();pending.delete(id);return vm.undefined;
  }));
  const tool=own(vm.newFunction("tool",(name,args)=>{
   if(++toolCount>128||vm.typeof(name)!=="string"||vm.typeof(args)!=="string")throw Error("TOOL_LIMIT");
   const raw=vm.getString(args);if(raw.length>5*1024*1024)throw Error("TOOL_LIMIT");
   const values=JSON.parse(raw);if(!Array.isArray(values))throw Error("INVALID_TOOL");
   return vm.newString(JSON.stringify(callTool(vm.getString(name),values)));
  }));
  const startTimer=own(vm.newFunction("startTimer",(key,delay)=>{
   const id=vm.getNumber(key),ms=vm.getNumber(delay);
   if(!Number.isSafeInteger(id)||id>=0||pending.has(id)||++timerCount>128||Array.from(pending.keys()).filter(k=>k<0).length>=16||!Number.isFinite(ms))throw Error("TIMER_LIMIT");
   const controller=new AbortController();
   const done=new Promise<{id:number;result:NetworkResult}>(resolve=>{
    const timer=setTimeout(()=>resolve({id,result:{ok:false,code:"TIMER"}}),Math.max(0,Math.min(8000,ms)));
    controller.signal.addEventListener("abort",()=>{clearTimeout(timer);resolve({id,result:{ok:false,code:"CANCELLED"}})},{once:true});
   });
   pending.set(id,{controller,done});return vm.undefined;
  }));
  vm.setProp(host,"tool",tool);vm.setProp(host,"startTimer",startTimer);
  const utils=own(vm.newObject());
  vm.setProp(host,"emit",emit);vm.setProp(host,"startRequest",start);vm.setProp(host,"cancelRequest",cancel);vm.setProp(host,"utils",utils);
  const info=own(evaluate("("+JSON.stringify({...metadata,rawScript:script})+")"));
  const env=own(vm.newString("desktop")),version=own(vm.newString("0.0.0-preview"));
  api=own(call(factory,vm.undefined,host,info,env,version));
  deliver=own(vm.getProp(api,"deliver"));
  evaluate(script,"source.js").dispose();
  function pump(){
   for(let i=0;i<10000;i++){
    if(performance.now()>=deadline)throw Error("SCRIPT_TIMEOUT");
    resetSlice();const result=rt.executePendingJobs(1);
    if(result.error){result.error.dispose();throw Error(timedOut()?"SCRIPT_TIMEOUT":"SCRIPT_RUNTIME_ERROR");}
    if(result.value===0)return;
   }
   throw Error("SCRIPT_TIMEOUT");
  }
  async function nextNetwork(){
   if(!pending.size)throw Error("BRIDGE_UNAVAILABLE");
   let timer:ReturnType<typeof setTimeout>|undefined;
   try{
    const done=await Promise.race([
     ...Array.from(pending.values(),p=>p.done),
     new Promise<never>((_,reject)=>{timer=setTimeout(()=>reject(Error("SCRIPT_TIMEOUT")),Math.max(1,deadline-performance.now()))})
    ]);
    if(!pending.delete(done.id))return;
    const id=vm.newNumber(done.id),payload=vm.newString(JSON.stringify(done.result));
    try{call(deliver!,api!,id,payload).dispose();}finally{id.dispose();payload.dispose();}
   }finally{if(timer)clearTimeout(timer);}
  }
  pump();
  while(!capabilities&&pending.size){await nextNetwork();pump();}
  if(!capabilities)throw Error("NOT_INITIALIZED");
  if(!request)return {capabilities};
  if(!capabilities.some(c=>c.source===request.source&&c.qualities.includes(request.info.type)))throw Error("SOURCE_UNSUPPORTED");
  const dispatch=own(vm.getProp(api,"dispatch"));
  const input=JSON.stringify(request);if(input.length>65536)throw Error("INVALID_REQUEST");
  const payload=own(vm.newString(input)),promise=own(call(dispatch,api,payload));
  for(;;){
   pump();
   const state=vm.getPromiseState(promise);
   if(state.type==="pending"){await nextNetwork();continue;}
   if(state.type==="rejected"){state.error.dispose();throw Error("SCRIPT_RUNTIME_ERROR");}
   const value=state.value;
   try{
    if(vm.typeof(value)!=="string")throw Error("INVALID_MEDIA_URL");
    const url=parseNetworkUrl(vm.getString(value));
    // 这里只校验 URL；媒体数据实际连接仍须在正式播放器接入时验证。
    return {capabilities,url:url.href};
   }finally{if(value!==promise)value.dispose();}
  }
 }finally{
  for(const p of pending.values())p.controller.abort();
  pending.clear();
  for(const h of handles.reverse())h.dispose();
  vm.dispose();rt.dispose();
 }
}
