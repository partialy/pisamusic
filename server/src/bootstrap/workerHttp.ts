import express from "express";
import { sharedMusicCacheReady } from "../services/musicLinks/cache";
import { flushMusicLinkStats } from "../services/musicLinks/stats";
import { requireInternalToken } from "../services/nodes/auth";
import { assertControl,readControl } from "../services/nodes/controlState";
import { executeMusicLink,executeFreshMusicLink } from "../services/musicLinks/executor";
import { parseLinkRequest } from "../services/musicLinks/adapter";
import { LINK_SOURCES, MusicLinkError } from "../services/musicLinks/types";
import { MusicLinkTrace } from "../services/musicLinks/trace";
import { ok,fail } from "../types/response";

export function createWorkerHttp(options:{
  id:string;masterIp:string;refreshConfig:()=>Promise<void>;databaseReady?:()=>Promise<boolean>;
  execute?:typeof executeMusicLink;fresh?:typeof executeFreshMusicLink;flush?:typeof flushMusicLinkStats;
}){
  const execute=options.execute??executeMusicLink,freshExecute=options.fresh??executeFreshMusicLink,flush=options.flush??flushMusicLinkStats;
  let ready=false,active=0;
  const app=express();
  app.use("/internal",(req,res,next)=>{
    if(req.socket.remoteAddress?.replace(/^::ffff:/,"")!==options.masterIp){res.status(403).json(fail("仅允许主机访问",403));return;}
    next();
  },requireInternalToken,express.json({limit:"64kb"}));
  app.get("/internal/health",async(_req,res)=>{
    active++;
    const gate=await readControl().catch(()=>undefined);
    let mysqlReady:boolean|null=null;
    try{
      if(ready&&gate&&!gate.paused)mysqlReady=await (options.databaseReady?.()??Promise.resolve(true)).catch(()=>false);
    }finally{active--;}
    res.set("Cache-Control","no-store");
    res.json(ok({nodeId:options.id,role:"worker",protocol:1,modules:["music-link"],ready:ready&&sharedMusicCacheReady()&&!!gate&&!gate.paused&&mysqlReady===true,redisReady:sharedMusicCacheReady(),mysqlReady,active,epoch:gate?.epoch,paused:gate?.paused??true}));
  });
  app.post(["/internal/music/link","/internal/music/link/fresh"],async(req,res)=>{
    if(!ready||!sharedMusicCacheReady()){res.status(503).json({...fail("从机未就绪",503),data:{nodeId:options.id}});return;}
    active++;
    let trace:MusicLinkTrace|undefined,admitted=false;
    try{
      const {request,purpose,contribution,credentialId,deadline,epoch}=req.body||{};
      if(!request||!LINK_SOURCES.includes(request.source)||request.source==="cloud"||!["quality","br","level"].includes(request.variant)||!["play","download"].includes(purpose)||typeof epoch!=="string"||typeof deadline!=="number"||!Number.isFinite(deadline)||deadline<=Date.now()||deadline>Date.now()+50000)throw new MusicLinkError(400,"内部取链参数无效");
      // 先占用 active 再校验 epoch，避免暂停与任务准入竞态。
      await assertControl(epoch);
      admitted=true;
      await options.refreshConfig();
      const parsed=parseLinkRequest(request.source,request.id,request.value,request.variant,{
        realIp:request.realIp,extra:request.extra,allowFallback:request.allowFallback,durationMs:request.durationMs,
      });
      if(parsed.source==="kg-lite")parsed.kgLiteVip=request.kgLiteVip===true;
      if(Date.now()>=deadline)throw new MusicLinkError(504,"内部取链请求已超时");
      trace=new MusicLinkTrace(parsed.source,purpose,"");
      const result=req.path.endsWith("/fresh")?await freshExecute(parsed,typeof credentialId==="string"?credentialId:undefined):await execute(parsed,purpose,trace,contribution&&typeof contribution==="object"?{durationMs:typeof contribution.durationMs==="number"?contribution.durationMs:null}:undefined);
      res.json(ok({result,trace:trace.remoteSnapshot(),nodeId:options.id}));
    }catch(e){const status=e instanceof MusicLinkError?e.status:502;res.status(status).json({...fail(e instanceof MusicLinkError?e.message:"从机取链失败",status),data:{trace:trace?.remoteSnapshot(),nodeId:options.id}});}
    finally{
      try{if(admitted)await flush();}finally{active--;}
    }
  });
  return {app,setReady:(value:boolean)=>{ready=value;},active:()=>active};
}
