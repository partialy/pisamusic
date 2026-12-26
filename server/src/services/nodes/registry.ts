import { controlBusy,readControl } from "./controlState";
import { readInstallation } from "../../db/installationStore";
import { configManager } from "../../config/configManager";
import { defaults, parseSettings, workerNode, origin, internalToken, role, NODE_PROTOCOL_VERSION, type NodeSettings, type WorkerNode } from "./config";
import type { ConfigJsonValue } from "../../config/configTypes";
import { isMaintenanceMode } from "../../operations/maintenance";
type Health = { online: boolean; checkedAt: number; latencyMs: number; active?:number; mysqlReady?:boolean; redisReady?:boolean; reason?: string };
const health=new Map<string,Health>();
let serial=Promise.resolve(), cursor=0, timer:ReturnType<typeof setTimeout>|undefined, running=false;
export function settings():NodeSettings { return configManager.get("nodes.deployment",defaults()); }
export function waitRegistryIdle(){return serial;}
export function view() { const config=settings(); return {...config,role:role(),workers:config.workers.map(n=>({...n,health:health.get(n.id)??null}))}; }
function mutate(fn:(old:NodeSettings)=>NodeSettings):Promise<NodeSettings> {
  const result=serial.then(async()=>{if(controlBusy()||isMaintenanceMode())throw new Error("节点正在维护");const old=settings();const next=parseSettings({...fn(old),revision:old.revision+1});await configManager.set("nodes.deployment",next as unknown as ConfigJsonValue);return next;});
  serial=result.then(()=>{},()=>{});return result;
}
export async function register(raw:unknown, peer:string) {
  if(role()!=="master" || !configManager.isInitialized() || isMaintenanceMode() || controlBusy()) throw new Error("主机尚未就绪");
  const node=workerNode({...raw as object,enabled:false});
  const registration=raw as {epoch?:unknown;installationId?:unknown;protocol?:unknown};
  const [gate,installation]=await Promise.all([readControl(),readInstallation()]);
  if(gate.paused||registration.epoch!==gate.epoch||registration.protocol!==NODE_PROTOCOL_VERSION||!installation?.initialized_at||registration.installationId!==installation.installation_id)throw new Error("节点共享服务或协议不匹配");
  if(peer.replace(/^::ffff:/,"")!==node.ip) throw new Error("注册 IP 与连接地址不一致");
  if(node.id===(process.env.SERVER_NODE_ID||"master")) throw new Error("节点 ID 与主机重复");
  await mutate(old=>{
    const existing=old.workers.find(n=>n.id===node.id);
    if(existing && (existing.ip!==node.ip || existing.port!==node.port)) throw new Error("节点 ID 已绑定其他地址");
    return {...old,workers:existing?old.workers: [...old.workers,node]};
  });
  health.set(node.id,{online:true,checkedAt:Date.now(),latencyMs:0,active:0});
}
export async function saveSettings(raw:unknown) {
  const proposed=parseSettings(raw);
  const confirmed=new Set((raw as {confirmedStoppedIds?:unknown})?.confirmedStoppedIds instanceof Array?(raw as {confirmedStoppedIds:string[]}).confirmedStoppedIds:[]);
  return mutate(old=>{
    if(proposed.revision!==old.revision) throw new Error("配置已变化，请刷新后重试");
    for(const prior of old.workers)if(!proposed.workers.some(n=>n.id===prior.id)&&(prior.enabled||!confirmed.has(prior.id)))throw new Error("移除前必须停用节点并确认从机进程已停止");
    const workers=proposed.workers.map(n=>{
      const prior=old.workers.find(w=>w.id===n.id);
      if(!prior || prior.ip!==n.ip || prior.port!==n.port) throw new Error("只允许管理已注册节点");
      return n;
    });
    return {...proposed,workers};
  });
}
export async function takeoverLocal(){
  return mutate(old=>({...old,localEnabled:true,workers:old.workers.map(n=>({...n,enabled:false}))}));
}
export async function callWorker(node:WorkerNode,path:string,body?:unknown,timeoutMs=settings().requestTimeoutMs) {
  const response=await fetch(origin(node.ip,node.port)+path,{method:body===undefined?"GET":"POST",headers:{"X-Internal-Token":internalToken(),"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body),redirect:"error",signal:AbortSignal.timeout(timeoutMs)});
  return {status:response.status,data:await response.json()};
}
export async function probe(node:WorkerNode) {
  const start=Date.now();
  try {
    const result=await callWorker(node,"/internal/health",undefined,settings().probeTimeoutMs);
    const data=result.data?.data;
    const gate=await readControl();
    if(result.status!==200 || data?.nodeId!==node.id || data?.protocol!==NODE_PROTOCOL_VERSION || data?.epoch!==gate.epoch || !data.modules?.includes("music-link")) throw new Error("节点身份或协议不匹配");
    if(data.ready!==true){
      health.set(node.id,{online:false,checkedAt:Date.now(),latencyMs:Date.now()-start,active:typeof data.active==="number"?data.active:undefined,mysqlReady:data.mysqlReady===true,redisReady:data.redisReady===true,reason:"节点未就绪"});
      return health.get(node.id);
    }
    health.set(node.id,{online:true,checkedAt:Date.now(),latencyMs:Date.now()-start,active:typeof data.active==="number"?data.active:undefined,mysqlReady:data.mysqlReady===true,redisReady:data.redisReady===true});
  } catch {health.set(node.id,{online:false,checkedAt:Date.now(),latencyMs:Date.now()-start,reason:"探测失败"});}
  return health.get(node.id);
}
export function startNodeHealth() {
  if(running||role()!=="master") return;running=true;
  const tick=async()=>{timer=undefined;if(!running)return;try{const cfg=settings();if(cfg.heartbeatEnabled&&!isMaintenanceMode()&&!controlBusy()) await Promise.all(cfg.workers.map(probe));}finally{if(running){timer=setTimeout(()=>void tick(),settings().heartbeatEnabled?settings().intervalMs:1000);timer.unref();}}};
  const unsubscribe=configManager.subscribe(keys=>{if(keys.includes("nodes.deployment")&&timer){clearTimeout(timer);timer=setTimeout(()=>void tick(),0);timer.unref();}});
  void tick();
  return ()=>{running=false;clearTimeout(timer);unsubscribe();};
}
export function chooseNode():WorkerNode|"local"|undefined {
  if(role()!=="master") return "local";
  const cfg=settings();
  const nodes:Array<WorkerNode|"local">=[...(cfg.localEnabled?["local" as const]:[]),...cfg.workers.filter(n=>n.enabled&&(!cfg.heartbeatEnabled||health.get(n.id)?.online===true))];
  return nodes.length?nodes[cursor++%nodes.length]:undefined;
}
export function markOffline(id:string) {health.set(id,{online:false,checkedAt:Date.now(),latencyMs:0,reason:"请求失败"});}
