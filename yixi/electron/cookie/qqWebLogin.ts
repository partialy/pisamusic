import { BrowserWindow, dialog, safeStorage, session, type WebContents } from "electron";
import { createHash, randomUUID } from "node:crypto";
import { existsSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import path from "node:path";
import { getAppDataPath } from "../core/appPaths";
import { identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import { getAccountSession, getDesktopDeviceClientId, getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { QQ_WEB_LOGIN_URL, isQqLoginNavigation, pickQqMusicSession } from "./qqWebLoginPolicy";

type QqSession = { cookie: string; userId: string };
type QqStatus = { hasCookie: boolean; userId: string };
let login: { cancel: () => void } | null = null;
let revision = 0;
onAccountIdentityChanged(() => { revision++; login?.cancel(); });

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
    return data;
  } catch { return null; }
}
export function getQqWebLoginStatus(): QqStatus {
  const data = readQqMusicSession();
  return { hasCookie: Boolean(data), userId: data?.userId ?? "" };
}
function save(data: QqSession) {
  if (!canEncrypt()) throw new Error("系统安全存储不可用");
  const target = filePath(), temp = target + "." + randomUUID() + ".tmp";
  try {
    writeFileSync(temp, safeStorage.encryptString(JSON.stringify(data)), { mode: 0o600 });
    renameSync(temp, target);
  } finally {
    if (existsSync(temp)) unlinkSync(temp);
  }
}
export function clearQqWebLogin(): QqStatus {
  revision++;
  login?.cancel();
  if (existsSync(filePath())) unlinkSync(filePath());
  return { hasCookie: false, userId: "" };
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
      resolve({ saved, ...getQqWebLoginStatus() });
    };
    const inspect = async () => {
      if (!current() || prompting || win.isDestroyed()) return;
      prompting = true;
      try {
        const candidate = pickQqMusicSession(await loginSession.cookies.get({ url: QQ_WEB_LOGIN_URL }));
        if (!candidate || !current()) return;
        const result = await dialog.showMessageBox(win, {
          type: "question", title: "QQ 音乐登录", message: "是否保存本次 QQ 音乐登录？",
          detail: "凭据只在本机加密保存，用于个人歌单。", buttons: ["保存", "取消"], defaultId: 0, cancelId: 1,
        });
        if (!current()) return;
        if (result.response !== 0) { finish(false); return; }
        const latest = pickQqMusicSession(await loginSession.cookies.get({ url: QQ_WEB_LOGIN_URL }));
        if (!current() || !latest || latest.cookie !== candidate.cookie) { finish(false); return; }
        save(latest);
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
