import { getAdminPreviewState } from "./previewBridge";

type ActionHostChannel = {
  postMessage?: (message:string)=>void;
  addEventListener?: (type:"message",listener:(event:MessageEvent<string>)=>void)=>void;
  executeAction?: (callbackId:string,protocol:string)=>Promise<unknown>;
  getActionCapabilities?: ()=>Promise<unknown>;
};

declare global {
  interface Window { PisaActionHost?:ActionHostChannel }
}

let androidChannel:ActionHostChannel|undefined;
const pending=new Map<string,(payload:unknown)=>void>();
let sequence=0;

function getChannel():ActionHostChannel|undefined {
  if(typeof window==="undefined"||window.top!==window||getAdminPreviewState().authorized)return;
  return window.PisaActionHost;
}

function androidRequest(channel:ActionHostChannel,method:string,protocol?:string):Promise<unknown>{
  if(androidChannel!==channel){
    androidChannel=channel;
    channel.addEventListener!("message",event=>{
      if(channel!==androidChannel)return;
      try{
        const data=JSON.parse(event.data) as {id?:string;payload?:unknown};
        if(typeof data.id==="string")pending.get(data.id)?.(data.payload);
      }catch{/* Unrecognized message. */}
    });
  }
  const id="action_"+Date.now()+"_"+(++sequence);
  return new Promise((resolve,reject)=>{
    const finish=(payload:unknown)=>{window.clearTimeout(timer);pending.delete(id);resolve(payload);};
    const timer=window.setTimeout(()=>{pending.delete(id);resolve({success:false,code:"TIMEOUT",message:"动作执行超时"});},35000);
    pending.set(id,finish);
    try{channel.postMessage!(JSON.stringify({id,method,...(protocol!==undefined?{protocol}:{})}));}
    catch(error){window.clearTimeout(timer);pending.delete(id);reject(error);}
  });
}

export function hasActionHost():boolean{
  const channel=getChannel();
  return !!(channel&&(channel.executeAction||(channel.postMessage&&channel.addEventListener)));
}

export async function requestActionHost(protocol:string):Promise<unknown>{
  const channel=getChannel();
  if(!channel)return {success:false,code:"HOST_UNAVAILABLE",message:"当前页面不支持原生动作"};
  if(!navigator.userActivation?.isActive)return {success:false,code:"PERMISSION_DENIED",message:"请通过点击触发此动作"};
  if(channel.executeAction)return channel.executeAction("action_"+(++sequence),protocol);
  if(channel.postMessage&&channel.addEventListener)return androidRequest(channel,"executeAction",protocol);
  return {success:false,code:"HOST_UNAVAILABLE",message:"当前页面不支持原生动作"};
}

export async function getActionHostCapabilities():Promise<unknown>{
  const channel=getChannel();
  if(channel?.getActionCapabilities)return channel.getActionCapabilities();
  if(channel?.postMessage&&channel.addEventListener)return androidRequest(channel,"getActionCapabilities");
  return [];
}
