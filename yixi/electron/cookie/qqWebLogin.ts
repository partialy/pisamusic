import { BrowserWindow, dialog, safeStorage, session, type WebContents } from "electron";
import { createHash, randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import path from "node:path";
import { getAppDataPath } from "../core/appPaths";
import { identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import { getAccountSession, getDesktopDeviceClientId, getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { QQ_WEB_LOGIN_URL, isQqLoginNavigation, pickQqMusicSession,qqCookiePairs } from "./qqWebLoginPolicy";
import { fetchQqPlaylistCandidates,qqAccountBaseUrl,validateQqAccount } from "./qqAccountClient";
import { getAppDatabase } from "../database";
import type { CommonPlaylist } from "../../src/types/song";
import { emptyWebMusicStatus,type QqWebStatus,type QqRefreshResult } from "../../src/types/webMusicAccount";

type QqSession = { cookie: string; userId: string; status?:QqWebStatus };
type QqStatus = QqWebStatus;
let login: { cancel: () => void } | null = null;
let revision = 0;
const qqSessionListeners = new Set<() => void>();
export function onQqSessionChanged(listener: () => void) {
  qqSessionListeners.add(listener);
  return () => { qqSessionListeners.delete(listener); };
}
function notifyQqSessionChanged() {
  qqSessionListeners.forEach((listener) => {
    try { listener(); } catch { /* ignore */ }
  });
}
onAccountIdentityChanged(() => { revision++; login?.cancel(); notifyQqSessionChanged(); });

function filePath() {
  const account = getAccountSession();
  const scope = createHash("sha256").update(JSON.stringify([getDesktopDeviceClientId(), account.loggedIn ? account.user.id : ""])).digest("hex");
  return path.join(getAppDataPath("qq-sessions"), scope + ".enc");
}
function canEncrypt() {
  return safeStorage.isEncryptionAvailable() &&
    (process.platform !== "linux" || safeStorage.getSelectedStorageBackend() !== "basic_text");
}
function enabled() {
  return canMusicSource("qq", "accountLogin", getCachedBootstrapSync(), Boolean(getStartupServiceState().localMode));
}
/** Main process only; deliberately absent from generic Cookie/debug/export IPC. */
export function readQqMusicSession(): QqSession | null {
  try {
    if (!canEncrypt() || !existsSync(filePath())) return null;
    const data = JSON.parse(safeStorage.decryptString(readFileSync(filePath())));
    if (typeof data?.cookie !== "string" || typeof data?.userId !== "string") return null;
    const parsed=pickQqMusicSession([...qqCookiePairs(data.cookie)].map(([name,value])=>({name,value})));
    if(!parsed||parsed.userId!==data.userId)return null;
    return {...parsed,status:data.status};
  } catch { return null; }
}
export function getQqWebLoginStatus(): QqStatus {
  const data=readQqMusicSession();if(!data)return emptyWebMusicStatus("qq");
  const previous=data.status;
  const status={...emptyWebMusicStatus("qq"),hasCookie:true,userId:data.userId};
  if(previous?.userId===data.userId&&["valid","expired","unchecked"].includes(previous.validity)){
    status.validity=previous.validity;status.nickname=typeof previous.nickname==="string"?previous.nickname:"";
    status.avatar=typeof previous.avatar==="string"?previous.avatar:"";
    status.isVip=previous.validity==="valid"&&typeof previous.isVip==="boolean"?previous.isVip:null;
    status.checkedAt=Number.isFinite(previous.checkedAt)?previous.checkedAt:0;
    if(previous.vipExpiresAt&&previous.vipExpiresAt>Date.now())status.vipExpiresAt=previous.vipExpiresAt;
    else if(previous.vipExpiresAt&&status.isVip)status.isVip=null;
  }
  return status;
}

function playlistCacheKey() {
  return "main:qq-playlist-candidates:" + path.basename(filePath(), ".enc");
}

function playlistSessionKey(userId: string) {
  return createHash("sha256").update(JSON.stringify([identityRevision(), revision, userId])).digest("hex");
}

export function currentQqPlaylistSessionKey() {
  const data = readQqMusicSession();
  return enabled() && data ? playlistSessionKey(data.userId) : null;
}

export async function getQqPlaylistCandidates(refresh = false) {
  const data = readQqMusicSession();
  if (!data || !enabled()) {
    if (refresh) throw new Error("QQ 音乐账号未登录或歌单服务未启用");
    return { sessionKey: null, items: null };
  }
  const expected = revision;
  const identity = identityRevision();
  const sessionKey = playlistSessionKey(data.userId);
  const key = playlistCacheKey();
  const db = getAppDatabase();
  if (!refresh) {
    const cached = db.getSetting<{ userId: string; items: CommonPlaylist[] }>(key)?.value;
    return { sessionKey, items: cached?.userId === data.userId && Array.isArray(cached.items) ? cached.items : null };
  }
  const check = () => {
    if (revision !== expected || identityRevision() !== identity || readQqMusicSession()?.cookie !== data.cookie || !enabled()) {
      throw new Error("QQ 账号已变化，请重新拉取歌单");
    }
  };
  const items = await fetchQqPlaylistCandidates(data, check);
  check();
  db.setSetting(key, { userId: data.userId, items });
  return { sessionKey, items };
}
let refreshInFlight:{revision:number;identity:number;cookie:string;task:Promise<QqRefreshResult>}|null=null;
export async function refreshQqWebLogin(renew=true):Promise<QqRefreshResult>{
 const data=readQqMusicSession(),previous=getQqWebLoginStatus();
 if(!data)return {source:"qq",success:false,refreshed:false,status:previous,message:"QQ 音乐暂未登录"};
 const expected=revision,identity=identityRevision(),target=filePath();
 if(refreshInFlight?.revision===expected&&refreshInFlight.identity===identity&&refreshInFlight.cookie===data.cookie)return refreshInFlight.task;
 const check=()=>{if(revision!==expected||identityRevision()!==identity||filePath()!==target||readQqMusicSession()?.cookie!==data.cookie)throw new Error("QQ 账号已变化");};
 const task=(async():Promise<QqRefreshResult>=>{
  try{
   if(!qqAccountBaseUrl())throw new Error("QQ 账号服务未启用");
   const result=await validateQqAccount(data,previous,renew,check);check();
   save({...result.session,status:result.status});
   return {source:"qq",success:result.status.validity==="valid",refreshed:result.refreshed,status:result.status,lastRefreshAt:new Date().toISOString(),
    message:result.status.validity==="valid"?(result.refreshed?"QQ 音乐凭据刷新成功":"QQ 音乐登录有效"):result.status.validity==="expired"?"QQ 音乐登录已过期，请重新登录":"QQ 音乐登录暂无法校验，凭据已保留"};
  }catch{
   const status={...previous,validity:"unchecked" as const,isVip:null,vipExpiresAt:undefined,checkedAt:Date.now()};
   try{check();save({...data,status});}catch{return {source:"qq",success:false,refreshed:false,status:emptyWebMusicStatus("qq"),message:"QQ 账号已变化"};}
   return {source:"qq",success:false,refreshed:false,status,message:"QQ 音乐暂无法校验，凭据已保留"};
  }
 })().finally(()=>{if(refreshInFlight?.task===task)refreshInFlight=null;});
 refreshInFlight={revision:expected,identity,cookie:data.cookie,task};return task;
}
export async function loadQqWebLoginStatus(){
 const status=getQqWebLoginStatus();
 if(status.hasCookie&&!status.checkedAt&&enabled()&&qqAccountBaseUrl())return (await refreshQqWebLogin(false)).status;
 return status;
}
function save(data: QqSession) {
  if (!canEncrypt()) throw new Error("系统安全存储不可用");
  const target = filePath(), temp = target + "." + randomUUID() + ".tmp";
  const previous = readQqMusicSession();
  if (previous && previous.userId !== data.userId) getAppDatabase().deleteSetting(playlistCacheKey());
  mkdirSync(path.dirname(target), { recursive: true });
  try {
    writeFileSync(temp, safeStorage.encryptString(JSON.stringify(data)), { mode: 0o600 });
    renameSync(temp, target);
    notifyQqSessionChanged();
  } finally {
    if (existsSync(temp)) unlinkSync(temp);
  }
}

export function isQqWechatSession(): boolean {
  const s = readQqMusicSession();
  if (!s) return false;
  const pairs = qqCookiePairs(s.cookie);
  const key = pairs.get("musickey") || pairs.get("qm_keyst") || pairs.get("qqmusic_key") || "";
  return pairs.get("login_type") === "2" || key.startsWith("W_X");
}

export async function saveQqWebLoginFromProxy(userId: string, cookie: string): Promise<QqStatus> {
  if (!canEncrypt()) throw new Error("系统安全存储不可用");
  const parsed = pickQqMusicSession([...qqCookiePairs(cookie)].map(([name, value]) => ({ name, value })));
  if (!parsed || parsed.userId !== userId) {
    throw new Error("QQ 登录凭据格式无效");
  }
  revision++;
  save({
    cookie: parsed.cookie,
    userId: parsed.userId,
    status: { ...emptyWebMusicStatus("qq"), hasCookie: true, userId: parsed.userId, validity: "valid", checkedAt: Date.now() },
  });
  return (await refreshQqWebLogin(false)).status;
}
export function clearQqWebLogin(): QqStatus {
  revision++;
  login?.cancel();
  if (existsSync(filePath())) unlinkSync(filePath());
  getAppDatabase().deleteSetting(playlistCacheKey());
  notifyQqSessionChanged();
  return emptyWebMusicStatus("qq");
}
export async function openQqWebLogin(): Promise<{ saved: boolean } & QqStatus> {
  if (!enabled()) throw new Error("QQ 音乐登录未启用");
  if (!canEncrypt()) throw new Error("系统安全存储不可用");
  if (login) throw new Error("已有 QQ 音乐登录窗口");
  const expected = ++revision, identity = identityRevision();
  const partition = "qq-web-login-" + randomUUID();
  const loginSession = session.fromPartition(partition, { cache: false });
  const windows = new Set<BrowserWindow>();
  let settled = false, prompting = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const win = new BrowserWindow({
    title: "QQ 音乐网页登录", width: 1000, height: 760, minWidth: 420, minHeight: 560,
    autoHideMenuBar: true, webPreferences: { partition, nodeIntegration: false, contextIsolation: true, sandbox: true },
  });
  windows.add(win);
  return new Promise(resolve => {
    const current = () => !settled && revision === expected && identityRevision() === identity && enabled();
    const finish = (saved: boolean) => {
      if (settled) return;
      settled = true;
      if (timer) clearTimeout(timer);
      loginSession.cookies.removeListener("changed", changed);
      login = null;
      for (const child of windows) if (!child.isDestroyed()) child.destroy();
      void loginSession.clearStorageData().catch(() => {});
      if(saved){void refreshQqWebLogin(false).then(result=>resolve({saved:identityRevision()===identity&&revision===expected,...(identityRevision()===identity&&revision===expected?result.status:emptyWebMusicStatus("qq"))}));}
      else resolve({ saved:false, ...(identityRevision()===identity&&revision===expected?getQqWebLoginStatus():emptyWebMusicStatus("qq")) });
    };
    const collect = async () => pickQqMusicSession((await Promise.all([QQ_WEB_LOGIN_URL,"https://c.y.qq.com/","https://u.y.qq.com/"].map(url=>loginSession.cookies.get({url})))).flat());
    const inspect = async () => {
      if (!current() || prompting || win.isDestroyed()) return;
      prompting = true;
      try {
        const candidate = await collect();
        if (!candidate || !current()) return;
        const result = await dialog.showMessageBox(win, {
          type: "question", title: "QQ 音乐登录", message: "是否保存本次 QQ 音乐登录？",
          detail: "凭据只在本机加密保存，用于个人歌单。", buttons: ["保存", "取消"], defaultId: 0, cancelId: 1,
        });
        if (!current()) return;
        if (result.response !== 0) { finish(false); return; }
        const latest = await collect();
        if (!current() || !latest || latest.cookie !== candidate.cookie) { finish(false); return; }
        save({...latest,status:{...emptyWebMusicStatus("qq"),hasCookie:true,userId:latest.userId}});
        finish(true);
      } catch {
        if (!win.isDestroyed()) void dialog.showMessageBox(win, { type: "error", message: "无法保存 QQ 音乐登录，请重试" });
        finish(false);
      } finally { prompting = false; }
    };
    const changed = () => {
      if (settled || prompting) return;
      if (timer) clearTimeout(timer);
      timer = setTimeout(() => { void inspect(); }, 800);
    };
    function secureContents(contents: WebContents) {
      contents.on("will-navigate", (event, url) => { if (!isQqLoginNavigation(url)) event.preventDefault(); });
      contents.on("will-redirect", (event, url) => { if (!isQqLoginNavigation(url)) event.preventDefault(); });
      contents.setWindowOpenHandler(({ url }) => isQqLoginNavigation(url) ? {
        action: "allow",
        overrideBrowserWindowOptions: { autoHideMenuBar: true, webPreferences: { partition, sandbox: true, contextIsolation: true, nodeIntegration: false } },
      } : { action: "deny" });
      contents.on("did-create-window", child => {
        windows.add(child); secureContents(child.webContents);
        child.on("closed", () => windows.delete(child));
      });
      contents.on("did-finish-load", changed);
    }
    login = { cancel: () => finish(false) };
    loginSession.setPermissionRequestHandler((_contents, _permission, callback) => callback(false));
    loginSession.setPermissionCheckHandler(() => false);
    secureContents(win.webContents);
    loginSession.cookies.on("changed", changed);
    win.on("closed", () => finish(false));
    win.loadURL(QQ_WEB_LOGIN_URL).catch(() => finish(false));
  });
}
