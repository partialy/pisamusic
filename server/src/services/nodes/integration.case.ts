import assert from "node:assert/strict";
import { test } from "node:test";
import { spawn } from "node:child_process";
import { createServer } from "node:net";
import { createServer as createHttpServer } from "node:http";
import * as dbModule from "../../db/appDb";
import * as sourceStore from "../../db/system/musicSourcesStore";
import * as nodeConfig from "./config";
import { startWorker } from "../../bootstrap/workerServer";
import { once } from "node:events";
import { setTimeout as delay } from "node:timers/promises";
import { configManager } from "../../config/configManager";
import * as installation from "../../db/installationStore";
import * as executor from "../musicLinks/executor";
import { createWorkerHttp } from "../../bootstrap/workerHttp";
import { defaults, type NodeSettings } from "./config";
import { register,saveSettings,chooseNode,probe } from "./registry";
import { publishControl,assertControl,readControl,localDispatchActive } from "./controlState";
import { withCacheMutation,takeoverMaster } from "./drain";
import { resolveMusicLink,resolveFreshMusicLink } from "../musicLinks/service";
import { MusicLinkTrace } from "../musicLinks/trace";
import { startMusicLinkCache,stopMusicLinkCache,sharedMusicCacheReady,withMusicLinkRefreshLock,readHotMusicLink,clearSharedMusicLinks,readSharedCacheValue,writeSharedCacheValue } from "../musicLinks/cache";
import type { MusicLinkRequest } from "../musicLinks/types";
const bin=process.env.MUSIC_CACHE_TEST_REDIS_BIN;
async function until(check:()=>boolean|Promise<boolean>){for(let i=0;i<200;i++){if(await check())return;await delay(25);}throw new Error("等待测试条件超时");}
async function freePort(){const s=createServer();s.listen(0,"127.0.0.1");await once(s,"listening");const a=s.address();assert.ok(a&&typeof a!=="string");const port=a.port;await new Promise<void>(resolve=>s.close(()=>resolve()));return port;}
test("隔离 Redis 与真实 HTTP：注册、鉴权、轮询、暂停排空、缓存互通及主机接管",{skip:!bin,timeout:30000},async t=>{
  const port=await freePort();
  const child=spawn(bin!,["--bind","127.0.0.1","--port",String(port),"--save","","--appendonly","no"],{stdio:["ignore","pipe","pipe"]});
  let output="";child.stdout.on("data",v=>output+=String(v));child.stderr.on("data",v=>output+=String(v));
  const previous={...process.env};
  process.env.SERVER_ROLE="master";process.env.SERVER_NODE_ID="master";process.env.INTERNAL_API_TOKEN="test-token-".repeat(4);process.env.MUSIC_LINK_REDIS_URL="redis://127.0.0.1:"+port;
  let cfg:NodeSettings=defaults();
  t.mock.method(configManager,"get",()=>cfg);
  t.mock.method(configManager,"set",async(_key:string,value:NodeSettings)=>{cfg=value;});
  t.mock.method(configManager,"isInitialized",()=>true);
  t.mock.method(installation,"readInstallation",async()=>({initialized_at:1,installation_id:"test-installation"}));
  const workers:Array<ReturnType<typeof createWorkerHttp>>=[];
  const servers:Array<ReturnType<ReturnType<typeof createWorkerHttp>["app"]["listen"]>>=[];
  const nativeFetch=globalThis.fetch;
  const addresses=new Map<string,string>();
  let unblock:(()=>void)|undefined;
  let blocked=false,executions=0,localCalls=0;
  let receivedKgLite: MusicLinkRequest | undefined;
  const request:MusicLinkRequest={source:"kg",id:"a".repeat(32),variant:"quality",value:"high"};
  const key="b".repeat(64);
  try{
    await until(()=>output.toLowerCase().includes("ready to accept connections")||child.exitCode!==null);
    assert.equal(child.exitCode,null,output);
    startMusicLinkCache();await until(sharedMusicCacheReady);
    const gate=await publishControl(false);
    for(const [id,ip] of [["w1","10.0.0.2"],["w2","10.0.0.3"]]){
      const worker=createWorkerHttp({id,masterIp:"127.0.0.1",refreshConfig:async()=>{},flush:async()=>{},
        execute:async(request,_purpose,trace)=>{
          executions++;trace?.add("upstream",{status:200});
          if(blocked)await new Promise<void>(resolve=>{unblock=resolve;});
          if(request.source==="kg-lite"){
            receivedKgLite=request;
            return {status:200,body:{node:id},effectiveQuality:"kg-lite:flac"};
          }
          return {status:200,body:{node:id}};
        },fresh:async()=>({url:"https://example.test/"+id,credentialId:undefined})});
      const server=worker.app.listen(0,"127.0.0.1");await once(server,"listening");
      const addr=server.address();assert.ok(addr&&typeof addr!=="string");
      workers.push(worker);servers.push(server);addresses.set(ip,"http://127.0.0.1:"+addr.port);
      const registration={id,name:id,ip,port:53380,modules:["music-link"],epoch:gate.epoch,protocol:1,installationId:"test-installation"};
      await assert.rejects(register(registration,"10.0.0.99"));
      await assert.rejects(register({...registration,epoch:"wrong"},ip));
      await assert.rejects(register({...registration,installationId:"wrong"},ip));
      await register(registration,ip);worker.setReady(true);
      assert.equal(cfg.workers.find(n=>n.id===id)?.enabled,false);
    }
    t.mock.method(globalThis,"fetch",(input:RequestInfo|URL,options?:RequestInit)=>{
      const url=new URL(String(input));const target=addresses.get(url.hostname);
      return nativeFetch(target?target+url.pathname:String(input),options);
    });
    const headers={"X-Internal-Token":process.env.INTERNAL_API_TOKEN!,"Content-Type":"application/json"};
    const workerUrl=addresses.get("10.0.0.2")!;
    assert.equal((await nativeFetch(workerUrl+"/internal/health")).status,403);
    assert.equal((await nativeFetch(workerUrl+"/api/admin/nodes",{headers})).status,404);
    const invalid=await nativeFetch(workerUrl+"/internal/music/link",{method:"POST",headers,body:JSON.stringify({request,purpose:"play",epoch:"old",deadline:Date.now()+10000})});
    assert.equal(invalid.status,503);
    assert.equal(executions,0);
    await saveSettings({...cfg,localEnabled:false,workers:cfg.workers.map(n=>({...n,enabled:true}))});
    for(const node of cfg.workers)assert.equal((await probe(node))?.online,true);
    await resolveMusicLink(request);assert.equal(executions,1);
    const a=await resolveMusicLink(request),b=await resolveMusicLink(request);
    assert.notEqual((a.body as {node:string}).node,(b.body as {node:string}).node);
    const trace=new MusicLinkTrace("kg","play","");
    await resolveMusicLink(request,"play",trace);
    assert.match(trace.remoteSnapshot().trace_json||"",/node_dispatch/);
    assert.match(trace.remoteSnapshot().trace_json||"",/upstream/);
    const kgLiteRequest:MusicLinkRequest={
      source:"kg-lite",id:"b".repeat(32),variant:"quality",value:"flac",
      allowFallback:false,durationMs:182000,extra:{album_id:"123"},kgLiteVip:true,
    };
    const kgLite = await resolveMusicLink(kgLiteRequest);
    assert.equal(kgLite.effectiveQuality,"kg-lite:flac");
    assert.equal(receivedKgLite?.kgLiteVip,true);
    assert.equal(receivedKgLite?.allowFallback,false);
    assert.equal(receivedKgLite?.durationMs,182000);
    assert.deepEqual(receivedKgLite?.extra,kgLiteRequest.extra);
    assert.match((await resolveFreshMusicLink(request)).url,/example.test\/w[12]/);
    workers[1].setReady(false);assert.equal((await probe(cfg.workers[1]))?.online,false);
    assert.equal((chooseNode() as {id:string}).id,"w1");
    workers[1].setReady(true);assert.equal((await probe(cfg.workers[1]))?.online,true);
    await saveSettings({...cfg,heartbeatEnabled:false});
    await assert.rejects(saveSettings({...cfg,revision:cfg.revision-1}));
    await assert.rejects(saveSettings({...cfg,workers:[]}));
    t.mock.method(executor,"executeMusicLink",async()=>{localCalls++;return {status:200,body:{node:"master"}};});
    await takeoverMaster();assert.equal(cfg.localEnabled,true);assert.ok(cfg.workers.every(n=>!n.enabled));
    assert.equal((await resolveMusicLink(request)).status,200);assert.equal(localCalls,1);
    await saveSettings({...cfg,localEnabled:false,workers:cfg.workers.map(n=>({...n,enabled:false}))});
    await assert.rejects(resolveMusicLink(request),/暂无可用取链节点/);
    await saveSettings({...cfg,workers:cfg.workers.map(n=>({...n,enabled:n.id==="w1"}))});
    blocked=true;
    const pending=resolveMusicLink(request);
    await until(()=>!!unblock);
    let cleared=false;
    const cleaning=withCacheMutation(async()=>{cleared=true;return clearSharedMusicLinks();});
    await until(async()=> (await readControl()).paused);
    await delay(100);assert.equal(cleared,false);
    await assert.rejects(resolveMusicLink(request),/维护/);
    const denied=await nativeFetch(workerUrl+"/internal/music/link",{method:"POST",headers,body:JSON.stringify({request,purpose:"play",epoch:gate.epoch,deadline:Date.now()+10000})});
    assert.equal(denied.status,503);
    blocked=false;unblock?.();await pending;await cleaning;
    assert.equal(cleared,true);assert.equal(localDispatchActive(),0);assert.equal((await readControl()).paused,false);
    await assert.rejects(assertControl(gate.epoch));
    // RPC 超时不能被解释为从机任务已结束。
    await saveSettings({...cfg,requestTimeoutMs:1000});
    blocked=true;unblock=undefined;
    const timeout=resolveMusicLink(request);
    await until(()=>!!unblock);
    await assert.rejects(timeout,/执行结果未知/);
    assert.equal(workers[0].active(),1);
    let drained=false;
    const afterTimeout=withCacheMutation(async()=>{drained=true;});
    await until(async()=>(await readControl()).paused);
    assert.equal(drained,false);
    blocked=false;(unblock as (()=>void)|undefined)?.();await afterTimeout;
    assert.equal(drained,true);
    await takeoverMaster();
    let finishLocal:(()=>void)|undefined;
    t.mock.method(executor,"executeMusicLink",async()=>{await new Promise<void>(resolve=>{finishLocal=resolve;});return {status:200,body:{}};});
    const localPending=resolveMusicLink(request);
    await until(()=>!!finishLocal);
    assert.equal(localDispatchActive(),1);
    let localDrained=false;
    const localCleaning=withCacheMutation(async()=>{localDrained=true;});
    await until(async()=>(await readControl()).paused);
    assert.equal(localDrained,false);
    finishLocal?.();await localPending;await localCleaning;
    assert.equal(localDrained,true);
    const script="const c=require(process.argv[1]); (async()=>{c.startMusicLinkCache();for(let i=0;i<100&&!c.sharedMusicCacheReady();i++)await new Promise(r=>setTimeout(r,25));await c.withMusicLinkRefreshLock(process.argv[2],async()=>{await c.writeHotMusicLink(process.argv[2],{status:200,body:{},mediaUrl:'https://example.test/a',fetchedAt:Date.now(),version:'remote'},30000)});c.stopMusicLinkCache()})().catch(e=>{console.error(e);process.exit(1)})";
    const subprocess=spawn(process.execPath,["-e",script,require.resolve("../musicLinks/cache"),key],{env:{...process.env,SERVER_ROLE:"worker"},stdio:["ignore","pipe","pipe"]});
    let errors="";subprocess.stderr.on("data",v=>errors+=String(v));const [exit]=await once(subprocess,"exit");assert.equal(exit,0,errors);
    assert.equal((await readHotMusicLink(key))?.version,"remote");
    // 所有权被其他刷新者替换后，旧任务不得覆盖缓存。
    await assert.rejects(withMusicLinkRefreshLock(key,async()=>{
      await writeSharedCacheValue("pisa:music-links:v1:lock:"+key,"new-owner",30000);
      const cache=await import("../musicLinks/cache.js");
      await cache.writeHotMusicLink(key,{status:200,body:{},mediaUrl:"https://example.test/a",fetchedAt:Date.now(),version:"stale"},30000);
    }),/刷新锁/);
    assert.equal((await readHotMusicLink(key))?.version,"remote");
    await writeSharedCacheValue("test:unrelated","keep",30000);
    await withCacheMutation(()=>clearSharedMusicLinks());assert.equal(await readHotMusicLink(key),undefined);assert.equal(await readSharedCacheValue("test:unrelated"),"keep");
    // 启动时真实 HTTP 注册被拒绝，监听关闭、数据库关闭，且 startWorker 拒绝完成。
    let registered=false,closed=false;
    const rejectingMaster=createHttpServer((req,res)=>{
      registered=req.url==="/internal/nodes/register"&&req.headers["x-internal-token"]===process.env.INTERNAL_API_TOKEN;
      req.resume();res.writeHead(409,{"content-type":"application/json"});res.end(JSON.stringify({success:false}));
    });
    rejectingMaster.listen(0,"127.0.0.1");await once(rejectingMaster,"listening");
    const masterAddress=rejectingMaster.address();assert.ok(masterAddress&&typeof masterAddress!=="string");
    const workerPort=await freePort();
    try{
      Object.assign(process.env,{SERVER_ROLE:"worker",SERVER_NODE_ID:"rejected-worker",SERVER_NODE_IP:"10.0.0.2",SERVER_MASTER_IP:"10.0.0.1",SERVER_MASTER_PORT:String(masterAddress.port),PORT:String(workerPort),SERVER_MODULES:"music-link",DB_TYPE:"MYSQL",MUSIC_CREDENTIALS_KEY:"a".repeat(64)});
      t.mock.method(nodeConfig,"privateIp",()=>"127.0.0.1");
      t.mock.method(nodeConfig,"origin",(_ip:string,p:number)=>"http://127.0.0.1:"+p);
      t.mock.method(dbModule,"initializeDatabase",async()=>({queryOne:async()=>({ok:1}),close:async()=>{closed=true;}}));
      t.mock.method(configManager,"initialize",async()=>{});
      t.mock.method(sourceStore,"readStoredMusicSources",async()=>undefined);
      await assert.rejects(startWorker(),/拒绝节点注册/);
      assert.equal(registered,true);assert.equal(closed,true);
      await assert.rejects(nativeFetch("http://127.0.0.1:"+workerPort+"/internal/health",{headers,signal:AbortSignal.timeout(1000)}));
    }finally{
      rejectingMaster.closeAllConnections();
      await new Promise<void>(resolve=>rejectingMaster.close(()=>resolve()));
    }
    stopMusicLinkCache();
    await assert.rejects(readHotMusicLink(key),/Redis/);
    await assert.rejects(withMusicLinkRefreshLock(key,async()=>{throw new Error("不应回源");}),/Redis/);
  }finally{
    unblock?.();for(const s of servers){s.closeAllConnections();await new Promise<void>(resolve=>s.close(()=>resolve()));}
    stopMusicLinkCache();if(child.exitCode===null)child.kill();
    for(const key of ["SERVER_ROLE","SERVER_NODE_ID","INTERNAL_API_TOKEN","MUSIC_LINK_REDIS_URL","SERVER_NODE_IP","SERVER_MASTER_IP","SERVER_MASTER_PORT","PORT","SERVER_MODULES","DB_TYPE","MUSIC_CREDENTIALS_KEY"]){if(previous[key]===undefined)delete process.env[key];else process.env[key]=previous[key];}
  }
});
