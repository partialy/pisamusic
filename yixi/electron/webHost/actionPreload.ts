import { ActionGestureGate } from "../../src/action/hostSecurity";
import { contextBridge, ipcRenderer } from "electron";

if(process.isMainFrame){
  const gesture=new ActionGestureGate();
  const eventWindow=globalThis as unknown as {addEventListener:(type:string,listener:(event:{isTrusted:boolean;key?:string})=>void,capture:boolean)=>void};
  eventWindow.addEventListener("click",event=>{if(event.isTrusted)gesture.mark(performance.now());},true);
  eventWindow.addEventListener("keydown",event=>{if(event.isTrusted&&(event.key==="Enter"||event.key===" "))gesture.mark(performance.now());},true);
  eventWindow.addEventListener("pagehide",()=>gesture.clear(),true);
  contextBridge.exposeInMainWorld("PisaActionHost", {
    executeAction: (_callbackId:string, protocol:unknown) => {
      // This check runs in the isolated preload, not in the webpage's JS realm.
      if(typeof protocol!=="string"||protocol.length>65536)return Promise.resolve({success:false,code:"INVALID_PROTOCOL",message:"动作协议格式无效"});
      if(!gesture.consume(performance.now(),(navigator as Navigator & {userActivation?:{isActive:boolean}}).userActivation?.isActive===true))return Promise.resolve({success:false,code:"PERMISSION_DENIED",message:"请通过点击触发此动作"});
      return ipcRenderer.invoke("webhost:execute-action",protocol);
    },
    getActionCapabilities:()=>ipcRenderer.invoke("webhost:action-capabilities")
  });
}
