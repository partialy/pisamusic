import { isIP } from "node:net";
export const NODE_PROTOCOL_VERSION = 2;
export type NodeRole = "standalone" | "master" | "worker";
export type WorkerNode = { id: string; name: string; ip: string; port: number; enabled: boolean; modules: string[] };
export type NodeSettings = { localEnabled: boolean; heartbeatEnabled: boolean; intervalMs: number; probeTimeoutMs: number; requestTimeoutMs: number; workers: WorkerNode[]; revision: number };
export const defaults = (): NodeSettings => ({localEnabled:true,heartbeatEnabled:true,intervalMs:10000,probeTimeoutMs:2000,requestTimeoutMs:20000,workers:[],revision:0});
export function role(): NodeRole {
  const value=process.env.SERVER_ROLE || "standalone";
  if(value!=="standalone" && value!=="master" && value!=="worker") throw new Error("SERVER_ROLE 无效");
  return value;
}
export function privateIp(value: unknown): string {
  if(typeof value!=="string" || isIP(value)!==4) throw new Error("必须填写组网 IPv4 地址");
  const [a,b]=value.split(".").map(Number);
  if(!(a===10 || a===172 && b>=16 && b<=31 || a===192 && b===168 || a===100 && b>=64 && b<=127)) throw new Error("仅允许私有或组网 IPv4 地址");
  return value;
}
function integer(v:unknown,min:number,max:number):number {
  if(typeof v!=="number" || !Number.isInteger(v) || v<min || v>max) throw new Error("数值超出允许范围");
  return v;
}
function bool(v:unknown):boolean { if(typeof v!=="boolean") throw new Error("开关值无效"); return v; }
export function nodeId(v:unknown):string { if(typeof v!=="string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(v)) throw new Error("节点 ID 无效");return v; }
export function workerNode(v:any):WorkerNode {
  if(!v || !Array.isArray(v.modules) || v.modules.length!==1 || v.modules[0]!=="music-link") throw new Error("节点功能无效");
  const id=nodeId(v.id);
  if(typeof v.name!=="string" || !v.name.trim() || v.name.length>80) throw new Error("节点名称无效");
  return {id,name:v.name.trim(),ip:privateIp(v.ip),port:integer(v.port,1,65535),enabled:bool(v.enabled),modules:["music-link"]};
}
export function parseSettings(v:any):NodeSettings {
  if(!v || !Array.isArray(v.workers) || v.workers.length>32) throw new Error("节点列表无效");
  const workers:WorkerNode[]=v.workers.map(workerNode);
  if(new Set(workers.map(n=>n.id)).size!==workers.length || new Set(workers.map(n=>n.ip+":"+n.port)).size!==workers.length) throw new Error("节点 ID 或地址重复");
  return {localEnabled:bool(v.localEnabled),heartbeatEnabled:bool(v.heartbeatEnabled),intervalMs:integer(v.intervalMs,1000,300000),probeTimeoutMs:integer(v.probeTimeoutMs,200,30000),requestTimeoutMs:integer(v.requestTimeoutMs,1000,45000),workers,revision:integer(v.revision,0,Number.MAX_SAFE_INTEGER)};
}
export function origin(ip:string,port:number) { return "http://"+privateIp(ip)+":"+integer(port,1,65535); }
export function internalToken():string {
  const token=process.env.INTERNAL_API_TOKEN || "";
  if(token.length<32) throw new Error("INTERNAL_API_TOKEN 至少 32 字符");
  return token;
}
