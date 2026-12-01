import { randomUUID } from "node:crypto";
import { describeAction, definition, parseAction, ProtocolError, schema, supportsPlatform, type ActionResult, type ErrorCode, type Operation } from "../../src/action/protocol";
import { dialog, ipcMain, type BrowserWindow, type IpcMainEvent, type IpcMainInvokeEvent } from "electron";
import type { WebHostThemeState } from "../../src/types/sidebarMenu";
import {
  captureActionGuest,
  captureProxyGuest,
  isCachedAuthorizedProxyGuest,
  isAuthorizedActionGuest,
  executeHostSystemApi,
  fetchHostDownloadQuota,
  getMaskedHostUserProfile,
  getWebHostDarkMode,
  getWebHostTheme,
  isActiveTrustedGuest,
  prepareWebHostUrl,
  resolveTrustedH5PageUrl,
  setWebHostTheme,
  verifyHostAccessSignature,
} from "../webHost/webHostService";

let registered = false;
const failure=(code:ErrorCode,message:string):ActionResult=>({success:false,code,message});
type GuestContext = NonNullable<ReturnType<typeof captureActionGuest>>;
type PendingAction={context:GuestContext;protocol:string;claimed:boolean;resolve:(result:ActionResult)=>void;signal:AbortSignal;window:BrowserWindow};
const requests=new Map<string,PendingAction>();
let actionBusy=false;

function normalizeResult(raw:unknown):ActionResult {
  if(raw&&typeof raw==="object"){
    const r=raw as Record<string,unknown>;
    if(r.success===true&&r.code==="SUCCESS")return {success:true,code:"SUCCESS"};
    if(r.success===false&&typeof r.code==="string"&&(schema.errors as readonly string[]).includes(r.code))return failure(r.code as ErrorCode,"动作执行失败");
  }
  return failure("EXECUTION_FAILED","动作执行结果无效");
}


function assertMainWindowSender(
  event: IpcMainEvent | IpcMainInvokeEvent,
  getMainWindow: () => BrowserWindow | null,
) {
  const mainWin = getMainWindow();
  if (!mainWin || event.sender !== mainWin.webContents || event.senderFrame !== event.sender.mainFrame) {
    throw new Error("仅允许主窗口调用");
  }
  return mainWin;
}

export function setupWebHostIpc(getMainWindow: () => BrowserWindow | null) {
  if (registered) return;
  registered = true;

  ipcMain.on("webhost:legacy-preload-allowed",event=>{
    // This selects UI exposure only. Every data IPC still checks the independent trustedGuest policy.
    event.returnValue=event.sender.getType()==="webview"&&event.senderFrame===event.sender.mainFrame;
  });

  ipcMain.handle("webhost:prepare-page", (event, rawUrl: string) => {
    assertMainWindowSender(event, getMainWindow);
    return prepareWebHostUrl(event.sender, String(rawUrl ?? ""));
  });

  ipcMain.handle("webhost:sync-theme", (event, theme: boolean | Partial<WebHostThemeState>) => {
    assertMainWindowSender(event, getMainWindow);
    setWebHostTheme(theme);
    return true;
  });

  ipcMain.handle("webhost:resolve-h5-url", (event, routePath: string) => {
    assertMainWindowSender(event, getMainWindow);
    return resolveTrustedH5PageUrl(String(routePath ?? "/"));
  });

  ipcMain.on("webhost:verify-host-access", (event, nonce: string) => {
    if (!isActiveTrustedGuest(event) && !isCachedAuthorizedProxyGuest(event)) {
      event.returnValue = "";
      return;
    }
    event.returnValue = verifyHostAccessSignature(String(nonce ?? ""));
  });

  ipcMain.on("webhost:is-dark-mode", (event) => {
    if (!isActiveTrustedGuest(event)) {
      event.returnValue = false;
      return;
    }
    event.returnValue = getWebHostDarkMode();
  });

  ipcMain.on("webhost:get-theme", (event) => {
    if (!isActiveTrustedGuest(event)) {
      event.returnValue = null;
      return;
    }
    event.returnValue = getWebHostTheme();
  });

  ipcMain.on("webhost:set-title", (event, title: string) => {
    if (!isActiveTrustedGuest(event)) return;
    const clean = String(title ?? "").trim();
    if (!clean) return;
    getMainWindow()?.webContents.send("webhost:set-title", clean);
  });

  ipcMain.handle("webhost:action-capabilities",async event=>{
    const win=getMainWindow();
    if(!win||win.isDestroyed()||!win.isVisible())return [];
    const context=captureActionGuest(event,win.webContents);
    if(!context||!await isAuthorizedActionGuest(context))return [];
    return (Object.keys(schema.actions) as Operation[]).filter(op=>definition(op).platforms.includes("desktop"));
  });

  ipcMain.handle("webhost:execute-action",async (event,protocol:unknown):Promise<ActionResult>=>{
    const win=getMainWindow();
    if(!win||win.isDestroyed()||!win.isVisible())return failure("CONTEXT_UNAVAILABLE","没有可用窗口");
    const context=captureActionGuest(event,win.webContents);
    if(!context)return failure("UNTRUSTED_SOURCE","动作来源未授权");
    if(!context.sourceWindow.isFocused())return failure("CONTEXT_UNAVAILABLE","请在当前活动窗口操作");
    if(typeof protocol!=="string")return failure("INVALID_PROTOCOL","动作协议格式无效");
    let action:ReturnType<typeof parseAction>;
    try{action=parseAction(protocol);}catch(e){return failure(e instanceof ProtocolError?e.code:"INVALID_PROTOCOL","动作协议格式无效");}
    if(!supportsPlatform(action,"desktop"))return failure("UNSUPPORTED_PLATFORM","当前环境不支持该动作");
    if(actionBusy)return failure("BUSY","已有动作正在执行");
    actionBusy=true;
    const controller=new AbortController();
    const signal=AbortSignal.any([context.signal,controller.signal,AbortSignal.timeout(30000)]);
    const id=randomUUID();
    try{
      if(!await isAuthorizedActionGuest(context)||signal.aborted)return failure("UNTRUSTED_SOURCE","动作来源未授权");
      const target=describeAction(action);
      const {response}=await dialog.showMessageBox(context.sourceWindow,{
        type:"question",title:"网页请求执行动作",message:definition(action.operation).label,
        detail:new URL(context.url).origin+(target?"\n"+target.slice(0,500):""),
        buttons:["取消","允许"],defaultId:0,cancelId:0,signal
      });
      if(signal.aborted)return failure("CONTEXT_UNAVAILABLE","页面已切换或请求已过期");
      if(response!==1)return failure("USER_CANCELLED","已取消操作");
      if(!await isAuthorizedActionGuest(context)||signal.aborted||win.isDestroyed()||!win.isVisible())return failure("UNTRUSTED_SOURCE","动作来源未授权或已失效");
      return await new Promise<ActionResult>(resolve=>{
        const settle=(result:ActionResult)=>{requests.delete(id);signal.removeEventListener("abort",abort);resolve(result);};
        const abort=()=>settle(failure("TIMEOUT","动作请求已超时"));
        requests.set(id,{context,protocol,claimed:false,resolve:settle,signal,window:win});
        signal.addEventListener("abort",abort,{once:true});
        if(signal.aborted){abort();return;}
        win.webContents.send("webhost:dispatch-action",id);
      });
    }catch{return failure(signal.aborted?"TIMEOUT":"EXECUTION_FAILED","动作执行失败");}
    finally{controller.abort();requests.delete(id);actionBusy=false;}
  });

  // The trusted renderer receives only a one-time request ID, then claims the protocol.
  ipcMain.handle("webhost:claim-action",(event,id:unknown)=>{
    const win=assertMainWindowSender(event,getMainWindow);
    if(typeof id!=="string")return null;
    const pending=requests.get(id);
    if(!pending||pending.window!==win||pending.claimed||pending.signal.aborted||!pending.context.valid()||!win.isVisible())return null;
    pending.claimed=true;
    return pending.protocol;
  });
  ipcMain.on("webhost:action-result",(event,id:unknown,result:unknown)=>{
    try{
      const win=assertMainWindowSender(event,getMainWindow);
      if(typeof id!=="string")return;
      const pending=requests.get(id);
      if(pending?.window===win&&pending.claimed&&!pending.signal.aborted)pending.resolve(normalizeResult(result));
    }catch{/* Untrusted sender. */}
  });

  ipcMain.on("webhost:close", (event) => {
    if (!isActiveTrustedGuest(event)) return;
    getMainWindow()?.webContents.send("webhost:navigate-back");
  });

  ipcMain.on("webhost:navigate-back", (event) => {
    if (!isActiveTrustedGuest(event)) return;
    const nav = (event.sender as unknown as { navigationHistory?: { canGoBack: () => boolean; goBack: () => void } })
      .navigationHistory;
    if (nav?.canGoBack()) {
      nav.goBack();
      return;
    }
    if (typeof event.sender.canGoBack === "function" && event.sender.canGoBack()) {
      event.sender.goBack();
      return;
    }
    getMainWindow()?.webContents.send("webhost:navigate-back");
  });

  ipcMain.handle("webhost:get-user-profile", (event) => {
    if (!isActiveTrustedGuest(event)) {
      throw new Error("无权访问宿主账号信息");
    }
    return getMaskedHostUserProfile();
  });

  ipcMain.handle("webhost:fetch-download-quota", async (event) => {
    if (!isActiveTrustedGuest(event)) {
      return { ok: false, error: "无权查询下载配额" };
    }
    const context = captureProxyGuest(event);
    if (!context) return { ok: false, error: "页面状态已变更" };
    return fetchHostDownloadQuota(context);
  });

  ipcMain.handle(
    "webhost:request-system-api",
    async (event, payload: { method: string; path: string; bodyJson?: string }) => {
      const context = captureProxyGuest(event);
      if (!context) return { ok: false, httpStatus: 403, body: null, error: "无权访问宿主系统代理", errorCode: "ORIGIN_NOT_ALLOWED" };
      return executeHostSystemApi(context, {
        method: String(payload?.method ?? ""),
        path: String(payload?.path ?? ""),
        bodyJson: typeof payload?.bodyJson === "string" ? payload.bodyJson : undefined,
      });
    },
  );
}
