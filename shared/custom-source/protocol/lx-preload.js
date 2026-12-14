// 仅在隔离 JS Runtime 中执行。宿主持有返回的分发接口。
(function (host, info, env, version) {
  "use strict";
  const events = Object.freeze({inited:"inited",request:"request",updateAlert:"updateAlert"});
  const callbacks=new Map();
  const parse=JSON.parse.bind(JSON), stringify=JSON.stringify.bind(JSON);
  let handler, initialized=false, updateSent=false, nextRequest=0;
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
    utils:host.utils
  });
  Object.defineProperty(globalThis,"lx",{value:lx,writable:false,configurable:false});
  return Object.freeze({
    dispatch(payload){
      if(!initialized||!handler)return Promise.reject(Error("NOT_INITIALIZED"));
      return Promise.resolve().then(()=>handler(parse(payload)));
    },
    deliver(id,payload){
      const callback=callbacks.get(id);
      if(!callback)return;
      callbacks.delete(id);
      const result=parse(payload);
      if(result.ok)callback(null,result.response,result.response.body);
      else callback(Error(result.code),null,null);
    }
  });
})
