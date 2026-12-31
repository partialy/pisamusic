import { safeStorage } from "electron";
import { randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { getAppDataPath } from "../../core/appPaths";
import { buildCookie, mergeExtras, stableDeviceField } from "./cookie";
import { accountDeviceStore } from "../../music/native/accountDeviceStore";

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
export type KlAccountScope = "auto" | "personal";
function filePath(scope: KlAccountScope = "auto") { return join(getAppDataPath(scope === "personal" ? "kl-personal" : "concept-vip"), "accounts-v1.enc"); }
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
export function readAccounts(scope: KlAccountScope = "auto"): ConceptVipAccount[] {
  const target = filePath(scope);
  if (!existsSync(target)) return [];
  assertEncryption();
  let data: unknown;
  try { data = JSON.parse(safeStorage.decryptString(readFileSync(target))); }
  catch { throw new Error("概念会员凭据无法解密或读取"); }
  if (!Array.isArray(data) || !data.every(valid) || new Set(data.map(a => a.userid)).size !== data.length) {
    throw new Error("概念会员凭据存储格式错误");
  }
  for(const a of data) rememberBinding(a);
  return data.map(a => {
    const known=accountDeviceStore()?.find("kg-lite",a.userid);
    return known?{...a,dfid:known.dfid,mid:known.mid,uuid:known.guid,
      extraCookieFields:{...a.extraCookieFields,KUGOU_API_GUID:known.guid,KUGOU_API_MID:known.mid}}:a;
  });
}
function rememberBinding(a:ConceptVipAccount) {
  const guid=a.extraCookieFields?.KUGOU_API_GUID,mid=a.extraCookieFields?.KUGOU_API_MID??a.mid;
  if(a.dfid&&guid&&mid)accountDeviceStore()?.adopt("kg-lite",a.userid,{guid,mid,dfid:a.dfid});
}
function writeAccounts(accounts: ConceptVipAccount[], scope: KlAccountScope = "auto") {
  assertEncryption();
  const target = filePath(scope), temp = target + "." + randomUUID() + ".tmp";
  mkdirSync(dirname(target), { recursive: true });
  try {
    writeFileSync(temp, safeStorage.encryptString(JSON.stringify(accounts)), { mode: 0o600, flag: "wx" });
    renameSync(temp, target);
  } finally { if (existsSync(temp)) unlinkSync(temp); }
}
export function migratePersonalAccounts(isExpired?: (userid: string) => boolean): {
  kept: ConceptVipAccount | null;
  droppedUserIds: string[];
} {
  const all = readAccounts("personal");
  if (all.length <= 1) {
    return { kept: all[0] ?? null, droppedUserIds: [] };
  }
  const preferred = isExpired ? all.find(a => !isExpired(a.userid)) ?? all[0] : all[0];
  const droppedUserIds = all.filter(a => a.userid !== preferred.userid).map(a => a.userid);
  writeAccounts([preferred], "personal");
  return { kept: preferred, droppedUserIds };
}

export function commitAccount(candidate: ConceptVipAccount, expectedRevision?: string, scope: KlAccountScope = "auto"): ConceptVipAccount | undefined {
  if (!valid(candidate)) throw new Error("概念会员账号信息不完整");
  const all = readAccounts(scope);
  const current = scope === "personal" ? all[0] : all.find(a => a.userid === candidate.userid);
  if (expectedRevision !== undefined && current?.credentialRevision !== expectedRevision) return undefined;
  if (scope === "auto" && current?.credentialRevision !== expectedRevision) return undefined;
  if(!accountDeviceStore()?.find("kg-lite",candidate.userid))readAccounts(scope==="auto"?"personal":"auto");
  const known=accountDeviceStore()?.find("kg-lite",candidate.userid);
  const sameUser = current?.userid === candidate.userid ? current : undefined;
  const next = known ? {...candidate,dfid:known.dfid,mid:known.mid,uuid:known.guid,
    extraCookieFields:{...sameUser?.extraCookieFields,...candidate.extraCookieFields,KUGOU_API_GUID:known.guid,KUGOU_API_MID:known.mid},credentialRevision:randomUUID()}
    : { ...candidate, dfid: stableDeviceField(sameUser?.dfid, candidate.dfid),
    mid: stableDeviceField(sameUser?.mid, candidate.mid), uuid: stableDeviceField(sameUser?.uuid, candidate.uuid),
    extraCookieFields: mergeExtras(sameUser?.extraCookieFields, candidate.extraCookieFields), credentialRevision: randomUUID() };
  if (!valid(next)) throw new Error("概念会员账号信息不完整");
  if (scope === "personal") {
    const personalNext = { ...next, autoCheckinEnabled: false };
    rememberBinding(personalNext);
    writeAccounts([personalNext], scope);
    return personalNext;
  }
  if (next.dfid && all.some(a=>a.userid!==next.userid&&a.dfid===next.dfid)) throw new Error("设备绑定与其他账号冲突");
  rememberBinding(next);
  writeAccounts([...all.filter(a => a.userid !== next.userid), next],scope);
  return next;
}
export function updateAccount(candidate: ConceptVipAccount, expectedRevision?: string, scope: KlAccountScope = "auto"): boolean {
  return !!commitAccount(candidate,expectedRevision,scope);
}
export function removeAccount(userid: string, expectedRevision: string, scope: KlAccountScope = "auto"): boolean {
  const all = readAccounts(scope);
  if (!all.some(a => a.userid === userid && a.credentialRevision === expectedRevision)) return false;
  writeAccounts(all.filter(a => a.userid !== userid),scope);
  return true;
}
/** 仅清理 KLAUTO (auto) 作用域本地加密凭据，严禁触碰 personal 作用域。 */
export function clearAutoAccounts(): string[] {
  let removedUids: string[] = [];
  try {
    removedUids = readAccounts("auto").map((a) => a.userid);
  } catch {
    removedUids = [];
  }
  const target = filePath("auto");
  if (existsSync(target)) {
    try { unlinkSync(target); } catch {}
  }
  return removedUids;
}
export function publicAccounts(scope: KlAccountScope = "auto") {
  return readAccounts(scope).map(({userid, nickname, dfid, autoCheckinEnabled}) => ({
    userid, nickname, hasDeviceBinding: Boolean(dfid), autoCheckinEnabled,
  }));
}
/** Local explicit import; source/target revisions are checked at the synchronous commit boundary. */
export function importKlAccount(scope: KlAccountScope, userid: string, sourceRevision: string, targetRevision: string | null): boolean {
  const other = scope === "personal" ? "auto" : "personal";
  const incoming = readAccounts(other).find(a => a.userid === userid && a.credentialRevision === sourceRevision);
  if (!incoming) return false;
  const all = readAccounts(scope);
  if (scope === "personal") {
    const current = all[0];
    if ((current?.credentialRevision ?? null) !== targetRevision) return false;
    const next = { ...incoming, autoCheckinEnabled: false, credentialRevision: randomUUID() };
    if (!valid(next)) throw Error("概念会员账号信息不完整");
    rememberBinding(next);
    writeAccounts([next], scope);
    return true;
  }
  const current = all.find(a => a.userid === userid);
  if ((current?.credentialRevision ?? null) !== targetRevision) return false;
  const next = {...incoming, autoCheckinEnabled: current?.autoCheckinEnabled ?? false, credentialRevision:randomUUID()};
  if (!valid(next) || (next.dfid && all.some(a=>a.userid!==userid&&a.dfid===next.dfid))) throw Error("设备绑定冲突");
  writeAccounts([...all.filter(a=>a.userid!==userid),next],scope);
  return true;
}
