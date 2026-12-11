import { fetchWithAuth, parseJson } from "./client";
export type NodeHealth={online:boolean;checkedAt:number;latencyMs:number;active?:number;mysqlReady?:boolean;redisReady?:boolean;reason?:string};
export type DeploymentNode={id:string;name:string;ip:string;port:number;enabled:boolean;modules:string[];health:NodeHealth|null};
export type NodeConfig={role:string;localEnabled:boolean;heartbeatEnabled:boolean;intervalMs:number;probeTimeoutMs:number;requestTimeoutMs:number;workers:DeploymentNode[];revision:number};
async function request<T>(path="",options?:RequestInit):Promise<T>{
  const response=await fetchWithAuth("/api/admin/nodes"+path,options);
  const body=await parseJson<T>(response);
  if(!response.ok||!body.success||body.data==null)throw new Error(body.msg||"节点管理请求失败");
  return body.data;
}
export const fetchNodes=()=>request<NodeConfig>();
export const saveNodes=(config:NodeConfig,confirmedStoppedIds:string[]=[])=>request<NodeConfig>("",{method:"PUT",body:JSON.stringify({...config,confirmedStoppedIds})});
export const takeoverMaster=()=>request<NodeConfig>("/local/takeover",{method:"POST"});
export const probeNode=(id:string)=>request<NodeHealth>("/"+encodeURIComponent(id)+"/test",{method:"POST"});
