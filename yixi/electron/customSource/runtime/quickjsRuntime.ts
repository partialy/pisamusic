import { getQuickJS } from "quickjs-emscripten";
import type { QuickJSHandle, QuickJSContextResult } from "quickjs-emscripten";
import { parseCapabilities, parseMetadata } from "../protocol.ts";
import { limits } from "../types.ts";
import type { Capability, LxPlatform, LxQuality } from "../types.ts";

export type LxRequest = {source:LxPlatform;action:"musicUrl";info:{type:LxQuality;musicInfo:Record<string,unknown>}};
export type LxRunResult = {capabilities:Capability[];url?:string};

/**
 * 第一阶段 QuickJS 执行内核：只允许无外部 I/O 的脚本。
 * 暂未接入产品入口；HTTP、Timer、Crypto 等 Bridge 必须经安全评审后开放。
 * 调用方后续必须放在独立工作进程，不能在 Electron 主进程直接调用。
 */
export async function runIsolatedLx(preload:string,script:string,request?:LxRequest,timeoutMs=2000):Promise<LxRunResult>{
  if(Buffer.byteLength(script,"utf8")>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
  const metadata=parseMetadata(script);
  const module=await getQuickJS();
  const rt=module.newRuntime();
  rt.setMemoryLimit(32*1024*1024);
  rt.setMaxStackSize(1024*1024);
  const deadline=performance.now()+Math.min(2000,Math.max(1,timeoutMs));
  rt.setInterruptHandler(()=>performance.now()>=deadline);
  const vm=rt.newContext();
  let capabilities:Capability[]|undefined;
  const take=(r:QuickJSContextResult<QuickJSHandle>):QuickJSHandle=>{
    if(r.error){r.error.dispose();throw Error(performance.now()>=deadline?"SCRIPT_TIMEOUT":"SCRIPT_RUNTIME_ERROR")}
    return r.value;
  };
  const handles:QuickJSHandle[]=[];
  const own=(h:QuickJSHandle)=>{handles.push(h);return h};
  try{
    const factory=own(take(vm.evalCode(preload)));
    const host=own(vm.newObject());
    const emit=own(vm.newFunction("emit",(name,data)=>{
      if(vm.typeof(name)!=="string"||vm.typeof(data)!=="string")throw Error("INVALID_EVENT");
      const event=vm.getString(name);
      if(event==="inited"){
        const raw=vm.getString(data);
        if(raw.length>65536||capabilities)throw Error("INVALID_CAPABILITY");
        capabilities=parseCapabilities(JSON.parse(raw));
      }
      return vm.undefined;
    }));
    const deny=own(vm.newFunction("request",()=>{throw Error("BRIDGE_UNAVAILABLE")}));
    const utils=own(vm.newObject());
    vm.setProp(host,"emit",emit);vm.setProp(host,"request",deny);vm.setProp(host,"utils",utils);
    const info=own(take(vm.evalCode("("+JSON.stringify({...metadata,rawScript:script})+")")));
    const env=own(vm.newString("desktop")); const version=own(vm.newString("0.0.0-preview"));
    const api=own(take(vm.callFunction(factory,vm.undefined,host,info,env,version)));
    take(vm.evalCode(script,"source.js")).dispose();
    function pump(){
      for(let i=0;i<10000;i++){
        const result=rt.executePendingJobs(1);
        if(result.error){result.error.dispose();throw Error(performance.now()>=deadline?"SCRIPT_TIMEOUT":"SCRIPT_RUNTIME_ERROR")}
        if(result.value===0)return;
        if(performance.now()>=deadline)throw Error("SCRIPT_TIMEOUT");
      }
      throw Error("SCRIPT_TIMEOUT");
    }
    pump();
    if(!capabilities)throw Error("NOT_INITIALIZED");
    if(!request)return {capabilities};
    if(!capabilities.some(c=>c.source===request.source&&c.qualities.includes(request.info.type)))throw Error("SOURCE_UNSUPPORTED");
    const dispatch=own(vm.getProp(api,"dispatch"));
    const payload=own(vm.newString(JSON.stringify(request)));
    const promise=own(take(vm.callFunction(dispatch,api,payload)));
    pump();
    const state=vm.getPromiseState(promise);
    if(state.type==="pending")throw Error("BRIDGE_UNAVAILABLE");
    if(state.type==="rejected"){state.error.dispose();throw Error("SCRIPT_RUNTIME_ERROR")}
    const value=state.value;
    try{
      if(vm.typeof(value)!=="string")throw Error("INVALID_MEDIA_URL");
      const raw=vm.getString(value);
      if(raw.length>8192)throw Error("INVALID_MEDIA_URL");
      const url=new URL(raw);
      if(!["https:","http:"].includes(url.protocol)||url.username||url.password)throw Error("INVALID_MEDIA_URL");
      // 这里只验证语法；实际媒体连接的地址安全检查尚未接入，禁止直接播放。
      return {capabilities,url:url.href};
    }finally{if(value!==promise)value.dispose()}
  }finally{
    for(const h of handles.reverse())h.dispose();
    vm.dispose();rt.dispose();
  }
}
