import { once } from "node:events";
import { initializeDatabase } from "../db/appDb";
import { readInstallation } from "../db/installationStore";
import { configManager } from "../config/configManager";
import { invalidateAppConfigCache } from "../services/appConfigCache";
import { startMusicLinkCache, stopMusicLinkCache, sharedMusicCacheReady, configureLocalMusicLinks } from "../services/musicLinks/cache";
import { readStoredMusicSources } from "../db/system/musicSourcesStore";
import { defaultMusicLinkCache } from "../config/musicSources";
import { internalToken, nodeId, origin, privateIp, NODE_PROTOCOL_VERSION } from "../services/nodes/config";
import { assertControl } from "../services/nodes/controlState";
import { createWorkerHttp } from "./workerHttp";
import { setTimeout as delay } from "node:timers/promises";

export async function startWorker() {
  if(process.env.DB_TYPE!=="MYSQL") throw new Error("从机必须使用 MySQL");
  const ip=privateIp(process.env.SERVER_NODE_IP), masterIp=privateIp(process.env.SERVER_MASTER_IP);
  const port=Number(process.env.PORT||53380), masterPort=Number(process.env.SERVER_MASTER_PORT||53380);
  const id=nodeId(process.env.SERVER_NODE_ID), master=origin(masterIp,masterPort);
  origin(ip,port);internalToken();
  if(!process.env.MUSIC_LINK_REDIS_URL) throw new Error("从机必须配置共享 Redis");
  if(process.env.SERVER_MODULES!=="music-link") throw new Error("V1 从机 SERVER_MODULES 必须为 music-link");
  if(!/^[0-9a-f]{64}$/i.test(process.env.MUSIC_CREDENTIALS_KEY||""))throw new Error("从机 MUSIC_CREDENTIALS_KEY 必须为 64 位十六进制");
  const db=await initializeDatabase({readOnlyStartup:true});
  startMusicLinkCache();
  for(let i=0;i<50&&!sharedMusicCacheReady();i++) await delay(100);
  if(!sharedMusicCacheReady()) throw new Error("共享 Redis 未就绪");
  const initialGate=await assertControl();
  const installation=await readInstallation(db);
  if(!installation?.initialized_at)throw new Error("数据库未完成安装");
  let loadedAt=0,refreshing:Promise<void>|undefined;
  async function refreshConfig(){
    if(Date.now()-loadedAt<5000)return;
    if(!refreshing)refreshing=(async()=>{
      await configManager.initialize(true);
      invalidateAppConfigCache();
      configureLocalMusicLinks((await readStoredMusicSources(db))?.linkCache??defaultMusicLinkCache());
      loadedAt=Date.now();
    })().finally(()=>{refreshing=undefined;});
    await refreshing;
  }
  await refreshConfig();
  const worker=createWorkerHttp({id,masterIp,refreshConfig,databaseReady:async()=>!!await db.queryOne("SELECT 1 AS ok")});
  const server=worker.app.listen(port,ip);
  await once(server,"listening");
  try {
    const response=await fetch(master+"/internal/nodes/register",{method:"POST",headers:{"X-Internal-Token":internalToken(),"Content-Type":"application/json"},body:JSON.stringify({id,name:process.env.SERVER_NODE_NAME||id,ip,port,modules:["music-link"],protocol:NODE_PROTOCOL_VERSION,epoch:initialGate.epoch,installationId:installation.installation_id}),redirect:"error",signal:AbortSignal.timeout(5000)});
    if(!response.ok || !(await response.json()).success) throw new Error("主机拒绝节点注册");
    worker.setReady(true);
  }catch(e){server.close();stopMusicLinkCache();await db.close();throw e;}
  const stop=()=>{worker.setReady(false);server.close(async()=>{while(worker.active()>0)await delay(50);stopMusicLinkCache();await db.close();process.exit(0);});};
  process.once("SIGTERM",stop);process.once("SIGINT",stop);
  console.info("[worker] 注册成功："+id+" "+ip+":"+port);
}
