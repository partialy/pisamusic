import { safeStorage } from "electron";
import { randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { getAppDataPath } from "../../core/appPaths";
import { buildCookie, mergeExtras, stableDeviceField } from "./cookie";

export interface ConceptVipAccount {
  userid: string;
  token: string;
  dfid?: string;
  mid?: string;
  uuid?: string;
  nickname: string;
  extraCookieFields?: Record<string, string>;
  autoCheckinEnabled: boolean;
  credentialRevision: string;
}
function assertEncryption() {
  if (!safeStorage.isEncryptionAvailable() ||
    (process.platform === "linux" && safeStorage.getSelectedStorageBackend() === "basic_text")) {
    throw new Error("系统安全存储不可用");
  }
}
function filePath() { return join(getAppDataPath("concept-vip"), "accounts-v1.enc"); }
function valid(value: unknown): value is ConceptVipAccount {
  if (!value || typeof value !== "object") return false;
  const a = value as ConceptVipAccount;
  try { buildCookie(a); } catch { return false; }
  return typeof a.userid === "string" && /^[1-9]\d{0,29}$/.test(a.userid)
    && typeof a.token === "string" && !!a.token.trim()
    && typeof a.nickname === "string" && typeof a.autoCheckinEnabled === "boolean"
    && typeof a.credentialRevision === "string" && !!a.credentialRevision
    && [a.dfid, a.mid, a.uuid].every(v => v === undefined || typeof v === "string");
}
/** Main-process only, intentionally independent of Pisa account identity. */
export function readAccounts(): ConceptVipAccount[] {
  const target = filePath();
  if (!existsSync(target)) return [];
  assertEncryption();
  let data: unknown;
  try { data = JSON.parse(safeStorage.decryptString(readFileSync(target))); }
  catch { throw new Error("概念会员凭据无法解密或读取"); }
  if (!Array.isArray(data) || !data.every(valid) || new Set(data.map(a => a.userid)).size !== data.length) {
    throw new Error("概念会员凭据存储格式错误");
  }
  return data;
}
function writeAccounts(accounts: ConceptVipAccount[]) {
  assertEncryption();
  const target = filePath(), temp = target + "." + randomUUID() + ".tmp";
  mkdirSync(dirname(target), { recursive: true });
  try {
    writeFileSync(temp, safeStorage.encryptString(JSON.stringify(accounts)), { mode: 0o600, flag: "wx" });
    renameSync(temp, target);
  } finally { if (existsSync(temp)) unlinkSync(temp); }
}
export function commitAccount(candidate: ConceptVipAccount, expectedRevision?: string): ConceptVipAccount | undefined {
  if (!valid(candidate)) throw new Error("概念会员账号信息不完整");
  const all = readAccounts(), current = all.find(a => a.userid === candidate.userid);
  if (current?.credentialRevision !== expectedRevision) return undefined;
  const next = { ...candidate, dfid: stableDeviceField(current?.dfid, candidate.dfid),
    mid: stableDeviceField(current?.mid, candidate.mid), uuid: stableDeviceField(current?.uuid, candidate.uuid),
    extraCookieFields: mergeExtras(current?.extraCookieFields, candidate.extraCookieFields), credentialRevision: randomUUID() };
  if (!valid(next)) throw new Error("概念会员账号信息不完整");
  if (next.dfid && all.some(a=>a.userid!==next.userid&&a.dfid===next.dfid)) throw new Error("设备绑定与其他账号冲突");
  writeAccounts([...all.filter(a => a.userid !== next.userid), next]);
  return next;
}
export function updateAccount(candidate: ConceptVipAccount, expectedRevision?: string): boolean {
  return !!commitAccount(candidate,expectedRevision);
}
export function removeAccount(userid: string, expectedRevision: string): boolean {
  const all = readAccounts();
  if (!all.some(a => a.userid === userid && a.credentialRevision === expectedRevision)) return false;
  writeAccounts(all.filter(a => a.userid !== userid));
  return true;
}
export function publicAccounts() {
  return readAccounts().map(({userid, nickname, dfid, autoCheckinEnabled}) => ({
    userid, nickname, hasDeviceBinding: Boolean(dfid), autoCheckinEnabled,
  }));
}
