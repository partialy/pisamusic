// 仅在受限 JS Runtime 中运行；宿主注入同步注册、异步调用桥。
(function (host, info, env, version) {
  "use strict";
  const events = Object.freeze({inited:"inited",request:"request",updateAlert:"updateAlert"});
  let handler, initialized=false;
  const lx = Object.freeze({
    env, version, currentScriptInfo:Object.freeze(info), EVENT_NAMES:events,
    on(event, fn) {
      if(event!==events.request || typeof fn!=="function" || handler) throw Error("INVALID_HANDLER");
      handler=fn;
    },
    send(event, data) {
      if(event===events.inited) {
        if(initialized || !handler) throw Error("INVALID_INIT");
        host.emit(event, JSON.stringify(data)); initialized=true;
      } else if(event===events.updateAlert) host.emit(event, JSON.stringify(data));
      else throw Error("INVALID_EVENT");
    },
    request(url, options, callback) {
      if(typeof options==="function"){callback=options;options={};}
      if(typeof callback!=="function") throw Error("INVALID_CALLBACK");
      return host.request(url, options||{}, callback);
    },
    utils:host.utils
  });
  Object.defineProperty(globalThis,"lx",{value:lx,writable:false,configurable:false});
  // 由宿主保留引用，不向脚本暴露调用入口。
  return Object.freeze({dispatch(payload){
    if(!initialized || !handler) return Promise.reject(Error("NOT_INITIALIZED"));
    return Promise.resolve().then(()=>handler(JSON.parse(payload)));
  }});
})
