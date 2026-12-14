// 仅在隔离 JS Runtime 中执行。宿主持有返回的分发接口。
(function (host, info, env, version) {
  "use strict";
  const events = Object.freeze({inited:"inited",request:"request",updateAlert:"updateAlert"});
  // Scripts commonly use console for debugging. Never forward script text or arguments to host logs.
  if(typeof globalThis.console==="undefined"){
    const noop=()=>{};
    Object.defineProperty(globalThis,"console",{value:Object.freeze({log:noop,debug:noop,info:noop,warn:noop,error:noop,group:noop,groupCollapsed:noop,groupEnd:noop}),writable:false,configurable:false});
  }
  const callbacks=new Map();
  const parse=JSON.parse.bind(JSON), stringify=JSON.stringify.bind(JSON);
  let handler, initialized=false, updateSent=false, nextRequest=0;
  const toBytes=value=>{
    if(value instanceof ArrayBuffer)return Array.from(new Uint8Array(value));
    if(ArrayBuffer.isView(value))return Array.from(new Uint8Array(value.buffer,value.byteOffset,value.byteLength));
    if(Array.isArray(value))return value;
    if(value && value.type==="Buffer" && Array.isArray(value.data))return value.data;
    throw Error("INVALID_BYTES");
  };
  const invoke=(name,args)=>parse(host.tool(name,stringify(args)));
  const from=(value,encoding)=>Uint8Array.from(invoke("buffer.from",[typeof value==="string"?value:toBytes(value),encoding||"utf8"]));
  const utils=typeof host.tool==="function"?Object.freeze({
    buffer:Object.freeze({
      from,
      bufToString:(value,encoding)=>invoke("buffer.toString",[toBytes(value),encoding||"utf8"])
    }),
    crypto:Object.freeze({
      md5:value=>invoke("crypto.md5",[typeof value==="string"?value:toBytes(value)]),
      randomBytes:n=>Uint8Array.from(invoke("crypto.randomBytes",[n])),
      aesEncrypt:(value,mode,key,iv)=>Uint8Array.from(invoke("crypto.aesEncrypt",[toBytes(value),mode,toBytes(key),iv==null?null:toBytes(iv)])),
      rsaEncrypt:(value,key)=>Uint8Array.from(invoke("crypto.rsaEncrypt",[toBytes(value),key]))
    }),
    zlib:Object.freeze({
      inflate:async value=>Uint8Array.from(invoke("zlib.inflate",[toBytes(value)])),
      deflate:async value=>Uint8Array.from(invoke("zlib.deflate",[toBytes(value)]))
    })
  }):host.utils;
  const timers=new Map();let timerId=0;
  if(typeof host.startTimer==="function"){
    Object.defineProperty(globalThis,"setTimeout",{configurable:false,writable:false,value:(fn,ms=0,...args)=>{
      if(typeof fn!=="function"||timers.size>=16)throw Error("TIMER_LIMIT");
      const id=--timerId;
      timers.set(id,()=>fn(...args));
      try{host.startTimer(id,Number(ms)||0);}catch(e){timers.delete(id);throw e;}
      return id;
    }});
    Object.defineProperty(globalThis,"clearTimeout",{configurable:false,writable:false,value:id=>{
      if(timers.delete(id))host.cancelRequest(id);
    }});
  }
  const lx=Object.freeze({
    env,version,currentScriptInfo:Object.freeze(info),EVENT_NAMES:events,
    on(event,fn){
      if(event!==events.request||typeof fn!=="function"||handler)throw Error("INVALID_HANDLER");
      handler=fn;
    },
    send(event,data){
      if(event===events.inited){
        if(initialized||!handler)throw Error("INVALID_INIT");
        host.emit(event,stringify(data));initialized=true;
      }else if(event===events.updateAlert){
        if(updateSent)throw Error("DUPLICATE_UPDATE_ALERT");
        updateSent=true;host.emit(event,stringify(data));
      }else throw Error("INVALID_EVENT");
    },
    request(url,options,callback){
      if(typeof options==="function"){callback=options;options={};}
      if(typeof callback!=="function"||typeof url!=="string")throw Error("INVALID_REQUEST");
      if(callbacks.size>=4)throw Error("HTTP_BUSY");
      const id=++nextRequest;
      callbacks.set(id,callback);
      try{host.startRequest(id,url,stringify(options||{}));}
      catch(error){callbacks.delete(id);throw error;}
      return ()=>{
        if(callbacks.delete(id))host.cancelRequest(id);
      };
    },
    utils
  });
  Object.defineProperty(globalThis,"lx",{value:lx,writable:false,configurable:false});
  return Object.freeze({
    dispatch(payload){
      if(!initialized||!handler)return Promise.reject(Error("NOT_INITIALIZED"));
      return Promise.resolve().then(()=>handler(parse(payload)));
    },
    deliver(id,payload){
      if(id<0){const fn=timers.get(id);if(fn){timers.delete(id);fn();}return;}
      const callback=callbacks.get(id);
      if(!callback)return;
      callbacks.delete(id);
      const result=parse(payload);
      if(result.ok)callback(null,result.response,result.response.body);
      else callback(Error(result.code),null,null);
    }
  });
})
