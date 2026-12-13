import { enterDispatch,assertControl } from "../nodes/controlState";
import { role } from "../nodes/config";
import { executeMusicLink, executeFreshMusicLink } from "./executor";
import { chooseNode,callWorker,markOffline,settings } from "../nodes/registry";
import { MusicLinkError,RemoteMusicLinkUncertainError, type MusicLinkRequest,type LinkPurpose } from "./types";
import type { MusicLinkTrace } from "./trace";
import { isMaintenanceMode,trackBusinessRequest } from "../../operations/maintenance";
export { extractMediaUrl,warmPersistentMusicLinks,startMusicLinkCleanup } from "./executor";
export { MusicLinkError } from "./types";
type Remote<T>={result:T;trace?:MusicLinkTrace["row"];nodeId:string};
async function dispatch<T>(request:MusicLinkRequest,purpose:LinkPurpose,local:()=>Promise<T>,trace?:MusicLinkTrace,contribution?:{durationMs?:number|null},fresh=false,credentialId?:string,deadline?:number):Promise<T>{
  if(isMaintenanceMode())throw new MusicLinkError(503,"服务维护中");
  const leave=enterDispatch();
  try{
  const gate=role()==="master"?await assertControl():undefined;
  const node=request.source==="cloud"?"local":chooseNode();
  if(!node)throw new MusicLinkError(503,"暂无可用取链节点");
  if(node==="local"){trace?.add("node_dispatch",{nodeId:process.env.SERVER_NODE_ID||"standalone",mode:"local"});return await local();}
  const release=trackBusinessRequest(),started=Date.now();
  try{
    const budget=Math.min(settings().requestTimeoutMs,deadline===undefined?Infinity:deadline-Date.now());
    if(budget<=0)throw new MusicLinkError(504,"取链已超时");
    let response;
    try{response=await callWorker(node,fresh?"/internal/music/link/fresh":"/internal/music/link",{request,purpose,contribution,credentialId,epoch:gate?.epoch,deadline:Date.now()+budget},budget);}
    catch{markOffline(node.id);throw new RemoteMusicLinkUncertainError();}
    const payload=response.data?.data as Remote<T>|undefined;
    if(payload?.nodeId!==node.id){markOffline(node.id);throw new RemoteMusicLinkUncertainError();}
    if(payload.trace && trace)trace.mergeRemote(payload.trace);
    if(response.status!==200||!response.data.success)throw new MusicLinkError(response.status>=400&&response.status<=599?response.status:502,response.data.msg||"从机取链失败");
    return payload.result;
  }finally{trace?.add("node_dispatch",{nodeId:node.id,mode:"remote",durationMs:Date.now()-started});release();}
  }finally{leave();}
}
export function resolveMusicLink(request:MusicLinkRequest,purpose:LinkPurpose="play",trace?:MusicLinkTrace,contribution?:{durationMs?:number|null},deadline?:number){
  return dispatch(request,purpose,()=>executeMusicLink(request,purpose,trace,contribution),trace,contribution,false,undefined,deadline);
}
export function resolveFreshMusicLink(request:MusicLinkRequest,credentialId?:string){
  return dispatch(request,"play",()=>executeFreshMusicLink(request,credentialId),undefined,undefined,true,credentialId);
}
