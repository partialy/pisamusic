import { BrowserWindow, dialog, safeStorage, session, type WebContents } from "electron";
import { randomUUID } from "node:crypto";
import { existsSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import path from "node:path";
import { getAppDataPath } from "../core/appPaths";
import { identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import { getAccountSession, getDesktopDeviceClientId, getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { emptyWebMusicStatus, type ExtraWebMusicSource, type WebMusicAccountStatus } from "../../src/types/webMusicAccount";
import { extraWebLoginSpecs,isExtraWebMusicSource,isExtraWebLoginNavigation,pickExtraMusicSession,webMusicScopeKey } from "./extraWebLoginPolicy";

const active=new Map<ExtraWebMusicSource,()=>void>();
const revisions=new Map<ExtraWebMusicSource,number>();
onAccountIdentityChanged(()=>{for(const cancel of [...active.values()])cancel();});
function requireSource(source:unknown):ExtraWebMusicSource {
  if(!isExtraWebMusicSource(source))throw new Error("不支持的网页登录音源");return source;
}
function enabled(source:ExtraWebMusicSource){return canMusicSource(source,"accountLogin",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode));}
function filePath(source:ExtraWebMusicSource){
  const account=getAccountSession();
  return path.join(getAppDataPath("web-music-sessions"),webMusicScopeKey(getDesktopDeviceClientId(),account.loggedIn?account.user.id:"",source)+".enc");
}
function canEncrypt(){return safeStorage.isEncryptionAvailable()&&(process.platform!=="linux"||safeStorage.getSelectedStorageBackend()!=="basic_text");}
function read(source:ExtraWebMusicSource):{cookie:string;userId:string}|null{
  try{
    if(!canEncrypt()||!existsSync(filePath(source)))return null;
    const data=JSON.parse(safeStorage.decryptString(readFileSync(filePath(source))));
    if(typeof data?.cookie!=="string"||typeof data?.userId!=="string")return null;
    return data;
  }catch{return null;}
}
export function getExtraWebLoginStatus(value:unknown):WebMusicAccountStatus{
  const source=requireSource(value),stored=read(source);
  return {...emptyWebMusicStatus(source),hasCookie:!!stored,userId:stored?.userId||""};
}
function save(source:ExtraWebMusicSource,data:{cookie:string;userId:string}){
  if(!canEncrypt())throw new Error("系统安全存储不可用");
  const target=filePath(source),temp=target+"."+randomUUID()+".tmp";
  try{writeFileSync(temp,safeStorage.encryptString(JSON.stringify(data)),{mode:0o600});renameSync(temp,target);}
  finally{if(existsSync(temp))unlinkSync(temp);}
}
export function clearExtraWebLogin(value:unknown){
  const source=requireSource(value);
  revisions.set(source,(revisions.get(source)||0)+1);
  active.get(source)?.();
  if(existsSync(filePath(source)))unlinkSync(filePath(source));
  return emptyWebMusicStatus(source);
}
export async function openExtraWebLogin(value:unknown):Promise<{saved:boolean}&WebMusicAccountStatus>{
  const source=requireSource(value),spec=extraWebLoginSpecs[source];
  if(!enabled(source))throw new Error("该音源网页登录未启用");
  if(!canEncrypt())throw new Error("系统安全存储不可用");
  if(active.has(source))throw new Error("已有该音源登录窗口");
  const expected=(revisions.get(source)||0)+1,identity=identityRevision(),target=filePath(source);
  revisions.set(source,expected);
  const partition="music-web-login-"+source+"-"+randomUUID(),isolated=session.fromPartition(partition,{cache:false});
  const win=new BrowserWindow({title:spec.title+"网页登录",width:1000,height:760,minWidth:420,minHeight:560,autoHideMenuBar:true,
    webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true}});
  const windows=new Set<BrowserWindow>([win]);
  let settled=false,prompting=false,timer:ReturnType<typeof setTimeout>|undefined;
  return new Promise(resolve=>{
    const sameIdentity=()=>identityRevision()===identity&&filePath(source)===target&&revisions.get(source)===expected;
    const current=()=>!settled&&sameIdentity()&&enabled(source);
    const finish=(saved:boolean)=>{
      if(settled)return;settled=true;if(timer)clearTimeout(timer);
      isolated.cookies.removeListener("changed",changed);active.delete(source);
      for(const child of windows)if(!child.isDestroyed())child.destroy();
      void isolated.clearStorageData().catch(()=>{});
      resolve({saved:saved&&sameIdentity(),...(sameIdentity()?getExtraWebLoginStatus(source):emptyWebMusicStatus(source))});
    };
    const collect=async()=>pickExtraMusicSession(source,(await Promise.all(spec.origins.map(url=>isolated.cookies.get({url})))).flat());
    const inspect=async()=>{
      if(!current()||prompting||win.isDestroyed())return;prompting=true;
      try{
        const candidate=await collect();if(!candidate||!current())return;
        const result=await dialog.showMessageBox(win,{type:"question",title:spec.title+"登录",message:"是否保存本次网页登录凭据？",detail:"凭据仅在本机按当前账号及音源加密保存；尚无独立服务校验时不会标记为已登录。",buttons:["保存","取消"],defaultId:0,cancelId:1});
        if(!current())return;if(result.response!==0){finish(false);return;}
        const latest=await collect();if(!current()||!latest||latest.cookie!==candidate.cookie){finish(false);return;}
        save(source,latest);finish(true);
      }catch{finish(false);}finally{prompting=false;}
    };
    const changed=()=>{if(settled||prompting)return;if(timer)clearTimeout(timer);timer=setTimeout(()=>void inspect(),800);};
    function secure(contents:WebContents){
      contents.on("will-navigate",(event,url)=>{if(!isExtraWebLoginNavigation(source,url))event.preventDefault();});
      contents.on("will-redirect",(event,url)=>{if(!isExtraWebLoginNavigation(source,url))event.preventDefault();});
      contents.setWindowOpenHandler(({url})=>isExtraWebLoginNavigation(source,url)?{action:"allow",overrideBrowserWindowOptions:{autoHideMenuBar:true,webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true}}}:{action:"deny"});
      contents.on("did-create-window",child=>{windows.add(child);secure(child.webContents);child.on("closed",()=>windows.delete(child));});
      contents.on("did-finish-load",changed);
    }
    active.set(source,()=>finish(false));isolated.setPermissionRequestHandler((_c,_p,callback)=>callback(false));isolated.setPermissionCheckHandler(()=>false);
    secure(win.webContents);isolated.cookies.on("changed",changed);win.on("closed",()=>finish(false));win.loadURL(spec.url).catch(()=>finish(false));
  });
}
