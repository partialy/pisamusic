import { buildAction, parseAction, ProtocolError, schema, type ActionParams, type ActionResult, type Operation } from "../shared/pmAction/protocol";
import { requestHostAction } from "./hostBridge";
import { getActionHostCapabilities } from "./actionHostBridge";

async function execute(protocol:string):Promise<ActionResult>{
  try{parseAction(protocol);}catch(e){return {success:false,code:e instanceof ProtocolError?e.code:"INVALID_PROTOCOL",message:"动作协议格式无效"};}
  try{
    const raw=await requestHostAction(protocol);
    if(raw&&typeof raw==="object"){
      const r=raw as Record<string,unknown>;
      if(r.success===true&&r.code==="SUCCESS")return {success:true,code:"SUCCESS"};
      if(r.success===false&&typeof r.code==="string"&&(schema.errors as readonly string[]).includes(r.code)&&typeof r.message==="string")return r as ActionResult;
    }
    return {success:false,code:"EXECUTION_FAILED",message:"动作执行结果无效"};
  }catch{return {success:false,code:"EXECUTION_FAILED",message:"动作请求失败"};}
}
async function invoke<O extends Operation>(operation:O,params:ActionParams<O>):Promise<ActionResult>{
  try{return await execute(buildAction(operation,params));}catch(e){return {success:false,code:e instanceof ProtocolError?e.code:"INVALID_PARAMS",message:"动作参数无效"};}
}
export const pmAction={
  execute,invoke,
  openPage:(page:ActionParams<"open_page">["page"])=>invoke("open_page",{page}),
  openDialog:(dialog:ActionParams<"open_dialog">["dialog"])=>invoke("open_dialog",{dialog}),
  openUrl:(params:ActionParams<"open_url">)=>invoke("open_url",params),
  copyText:(text:string)=>invoke("copy_text",{text}),
  openLogin:()=>invoke("open_login",{}),
  search:(params:ActionParams<"search">)=>invoke("search",params),
  openPlaylist:(params:ActionParams<"open_playlist">)=>invoke("open_playlist",params),
  playbackControl:(command:ActionParams<"playback_control">["command"])=>invoke("playback_control",{command}),
  setTheme:(theme:ActionParams<"set_theme">["theme"])=>invoke("set_theme",{theme}),
  async getCapabilities():Promise<string[]>{
    try{const raw=await getActionHostCapabilities();const result=typeof raw==="string"?JSON.parse(raw):raw;return Array.isArray(result)?result.filter((s):s is string=>typeof s==="string"):[];}catch{return [];}
  },
};

/** Only actual top-level user clicks can request an action link. Direct script navigations remain blocked by native hosts. */
export function installPmActionLinks(){
  if(window.top!==window)return;
  document.addEventListener("click",event=>{
    const anchor=event.target instanceof Element?event.target.closest("a[href]"):null;
    const uri=anchor?.getAttribute("href");
    if(!uri?.startsWith("pm://action/"))return;
    event.preventDefault();
    if(!event.isTrusted||!navigator.userActivation?.isActive)return;
    void execute(uri).then(result=>window.dispatchEvent(new CustomEvent("pmActionResult",{detail:result})));
  },true);
}
