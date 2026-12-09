import { BrowserWindow } from "electron";

export type AccountIdentityChangeKind = "identity" | "token-refresh";
export interface AccountIdentityChangeEvent {
  revision: number;
  kind: AccountIdentityChangeKind;
}

let revision = 0;
let authAttempt = 0;
const listeners = new Set<(event: AccountIdentityChangeEvent) => void>();
export function identityRevision() { return revision; }
export function beginAuthAttempt() { return ++authAttempt; }
export function currentAuthAttempt() { return authAttempt; }
export function onAccountIdentityChanged(listener: (event: AccountIdentityChangeEvent) => void) {
  listeners.add(listener);
  return ()=>{listeners.delete(listener);};
}
export function publishAccountIdentity(kind: AccountIdentityChangeKind = "identity") {
  revision++;
  const event: AccountIdentityChangeEvent = { revision, kind };
  listeners.forEach(listener => listener(event));
  BrowserWindow.getAllWindows().forEach(win => win.webContents.send("account:identity-changed", revision));
}
