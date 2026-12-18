import { randomUUID } from "node:crypto";
import { getKgLiteServiceBaseUrl } from "../../src/musicQuality/musicSourceRuntime";
import { getCachedBootstrapSync } from "../system/systemClient";
import { buildUrl, requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { buildCookie } from "./account/cookie";
import { readAccounts, publicAccounts, commitAccount, updateAccount, removeAccount, importKlAccount, migratePersonalAccounts, type KlAccountScope, type ConceptVipAccount } from "./account/store";
import { ConceptVipQrLogin } from "./auth/qrLogin";
import { ConceptVipSmsLogin } from "./auth/smsLogin";
import { DeviceBinding } from "./auth/deviceBinding";
import { requestDeviceRegistration } from "./auth/deviceRegistration";
import { accountDeviceStore } from "../music/native/accountDeviceStore";
import { createRefreshStore } from "./auth/refreshStore";
import { getAppDataPath } from "../core/appPaths";

const scope = "personal" as const;
const read = () => readAccounts(scope);
const commit = (a: ConceptVipAccount, revision?: string) => commitAccount(a, revision, scope);
const save = (a: ConceptVipAccount, revision?: string) => updateAccount(a, revision, scope);
const qr = new ConceptVipQrLogin({read,save,commit});
const sms = new ConceptVipSmsLogin({read,commit});
const binding = new DeviceBinding({read,save},requestDeviceRegistration);
const personalRefresh = createRefreshStore(getAppDataPath("kl-personal"));
const autoRefresh = createRefreshStore(getAppDataPath("concept-vip"));
const refresh = (s: KlAccountScope) => s === "personal" ? personalRefresh : autoRefresh;
const other = (s: KlAccountScope): KlAccountScope => s === "personal" ? "auto" : "personal";
let personalMigrated = false;

function ensurePersonalSingleSlot(): ConceptVipAccount | null {
  if (!personalMigrated) {
    personalMigrated = true;
    const { kept, droppedUserIds } = migratePersonalAccounts(
      userid => personalRefresh.read(userid)?.needsRelogin === true,
    );
    for (const uid of droppedUserIds) {
      personalRefresh.remove(uid);
    }
    return kept;
  }
  return read()[0] ?? null;
}

export function checkedKlScope(value: unknown): KlAccountScope {
  if (value !== "auto" && value !== "personal") throw Error("账号库无效");
  return value;
}
export function klImportChoices(scope: KlAccountScope) {
  if (scope === "personal") {
    const current = ensurePersonalSingleSlot();
    return readAccounts("auto")
      .filter(a => !autoRefresh.read(a.userid)?.needsRelogin)
      .map(a => ({
        userid: a.userid,
        nickname: a.nickname,
        sourceRevision: a.credentialRevision,
        targetRevision: current?.credentialRevision ?? null,
      }));
  }
  const current = new Map(readAccounts(scope).map(a=>[a.userid,a]));
  return readAccounts(other(scope)).filter(a=>!refresh(other(scope)).read(a.userid)?.needsRelogin).map(a=>({
    userid:a.userid,nickname:a.nickname,sourceRevision:a.credentialRevision,targetRevision:current.get(a.userid)?.credentialRevision??null,
  }));
}
export async function transferKlAccount(scope: KlAccountScope, userid: string, sourceRevision: string, targetRevision: string|null): Promise<boolean> {
  if(typeof userid!=="string"||!(/^[1-9]\d{0,29}$/).test(userid)||typeof sourceRevision!=="string"||sourceRevision.length>128||
    (targetRevision!==null&&(typeof targetRevision!=="string"||targetRevision.length>128)))throw Error("账号标识无效");
  if(refresh(other(scope)).read(userid)?.needsRelogin)return false;
  const incoming=readAccounts(other(scope)).find(a=>a.userid===userid&&a.credentialRevision===sourceRevision);
  if(!incoming)return false;
  if(!accountDeviceStore()?.find("kg-lite",userid))await requestDeviceRegistration(incoming);
  // Registration does not change either credential revision; import reads the canonical tuple.
  if(refresh(other(scope)).read(userid)?.needsRelogin)return false;
  const previousPersonalUid = scope === "personal" ? ensurePersonalSingleSlot()?.userid : undefined;
  const ok=importKlAccount(scope,userid,sourceRevision,targetRevision);
  if(ok) {
    if (previousPersonalUid && previousPersonalUid !== userid) {
      personalRefresh.remove(previousPersonalUid);
    }
    refresh(scope).clearRelogin(userid);
  }
  return ok;
}
export function getPersonalKlAccount(): ConceptVipAccount | null {
  return ensurePersonalSingleSlot();
}
export function listPersonalKlAccounts() {
  ensurePersonalSingleSlot();
  return publicAccounts(scope).map(a=>({...a,expired:personalRefresh.read(a.userid)?.needsRelogin===true}));
}
export function clearPersonalKlAccount(): boolean {
  const account = ensurePersonalSingleSlot();
  if (!account) return false;
  const ok = removeAccount(account.userid, account.credentialRevision, scope);
  if (ok) personalRefresh.remove(account.userid);
  return ok;
}
export async function savePersonalKlAccountFromCookie(cookieHeaderStr: string, fallbackNickname = ""): Promise<ConceptVipAccount> {
  const map = new Map<string, string>();
  for (const part of cookieHeaderStr.split(";")) {
    const idx = part.indexOf("=");
    if (idx > 0) map.set(part.slice(0, idx).trim(), part.slice(idx + 1).trim());
  }
  const userid = map.get("userid") ?? "";
  const token = map.get("token") ?? "";
  if (!/^[1-9]\d{0,29}$/.test(userid) || !token) {
    throw Error("KL 登录凭据不完整");
  }
  const extraKeys = ["KUGOU_API_GUID", "KUGOU_API_MID", "t1", "vip_type", "vip_token"];
  const extraCookieFields: Record<string, string> = {};
  for (const [k, v] of map) {
    if (extraKeys.includes(k) || !["userid", "token", "dfid", "mid", "uuid"].includes(k)) {
      extraCookieFields[k] = v;
    }
  }
  const previous = ensurePersonalSingleSlot();
  const saved = commit({
    userid,
    token,
    dfid: map.get("dfid"),
    mid: map.get("mid") ?? map.get("KUGOU_API_MID"),
    uuid: map.get("uuid") ?? map.get("KUGOU_API_GUID"),
    nickname: fallbackNickname || userid,
    extraCookieFields,
    autoCheckinEnabled: false,
    credentialRevision: previous?.credentialRevision ?? "",
  });
  if (!saved) throw Error("保存 KL 三方账号失败");
  if (previous && previous.userid !== userid) {
    personalRefresh.remove(previous.userid);
  }
  personalRefresh.clearRelogin(userid);
  return saved;
}
export type PersonalKlProfileResult = {
  hasCookie: boolean;
  validity: "valid" | "expired" | "unchecked";
  userId: string;
  nickname: string;
  avatar: string;
  isVip: boolean | null;
  checkedAt: number;
};
function normalizeHttps(raw: unknown): string {
  if (typeof raw !== "string") return "";
  const s = raw.trim();
  if (!s) return "";
  return s.startsWith("http://") ? `https://${s.slice(7)}` : s;
}
function parseKlVipFlag(vipReply: Record<string, unknown> | null): boolean | null {
  if (!vipReply) return null;
  const data = (vipReply.data && typeof vipReply.data === "object" ? vipReply.data : vipReply) as Record<string, unknown>;
  const rawFlag = data.is_vip;
  const flag = rawFlag === 1 || rawFlag === "1" || rawFlag === true ? true : rawFlag === 0 || rawFlag === "0" || rawFlag === false ? false : null;
  if (flag === null) return null;
  const endRaw = data.vip_end_time;
  if (typeof endRaw === "string" && endRaw.trim() && endRaw.trim() !== "0") {
    const parsed = Date.parse(endRaw.replace(" ", "T") + "+08:00");
    if (Number.isFinite(parsed)) {
      if (parsed <= Date.now()) return false;
      return flag;
    }
  }
  return flag;
}
export async function getPersonalKlAccountProfile(): Promise<PersonalKlProfileResult> {
  const account = ensurePersonalSingleSlot();
  const checkedAt = Date.now();
  if (!account) {
    return { hasCookie: false, validity: "unchecked", userId: "", nickname: "", avatar: "", isVip: null, checkedAt };
  }
  const baseUrl = getKgLiteServiceBaseUrl(getCachedBootstrapSync());
  const expiredAlready = personalRefresh.read(account.userid)?.needsRelogin === true;
  if (!baseUrl) {
    return {
      hasCookie: true,
      validity: expiredAlready ? "expired" : "unchecked",
      userId: account.userid,
      nickname: account.nickname,
      avatar: "",
      isVip: null,
      checkedAt,
    };
  }
  const cookie = buildCookie(account, "kg-lite");
  const infoPromise = requestSignedGatewayWithCookie<Record<string, unknown>>(
    buildUrl(baseUrl, "/user/info", { timestamp: Date.now(), pisa_login_nonce: randomUUID() }),
    { cookie, bypassCache: true, privateRequest: true },
  );
  const vipPromise = requestSignedGatewayWithCookie<Record<string, unknown>>(
    buildUrl(baseUrl, "/user/vip/detail", { timestamp: Date.now(), pisa_login_nonce: randomUUID() }),
    { cookie, bypassCache: true, privateRequest: true },
  ).catch(err => err as { status?: number });

  try {
    const [infoRes, vipRes] = await Promise.all([infoPromise, vipPromise]);
    const infoRoot = (infoRes.data && typeof infoRes.data === "object" ? infoRes.data : {}) as Record<string, unknown>;
    const infoErrCode = Number(infoRoot.error_code ?? 0);
    if (infoErrCode === 20017) {
      personalRefresh.recordAuthExpired(account.userid, checkedAt);
      return { hasCookie: true, validity: "expired", userId: account.userid, nickname: account.nickname, avatar: "", isVip: null, checkedAt };
    }
    const infoData = (infoRoot.data && typeof infoRoot.data === "object" ? infoRoot.data : infoRoot) as Record<string, unknown>;
    const respUid = String(infoData.userid ?? "");
    if (Number(infoRoot.status) !== 1 || infoErrCode !== 0 || (respUid && respUid !== account.userid)) {
      return { hasCookie: true, validity: expiredAlready ? "expired" : "unchecked", userId: account.userid, nickname: account.nickname, avatar: "", isVip: null, checkedAt };
    }
    const nickname = (typeof infoData.nickname === "string" && infoData.nickname.trim()) || (typeof infoData.username === "string" && infoData.username.trim()) || account.nickname;
    const avatar = normalizeHttps(infoData.pic);
    personalRefresh.clearRelogin(account.userid);
    let isVip: boolean | null = null;
    if (vipRes && "data" in vipRes) {
      const vipRoot = (vipRes.data && typeof vipRes.data === "object" ? vipRes.data : {}) as Record<string, unknown>;
      if (Number(vipRoot.error_code ?? 0) !== 20017) {
        isVip = parseKlVipFlag(vipRoot);
      }
    }
    return { hasCookie: true, validity: "valid", userId: account.userid, nickname, avatar, isVip, checkedAt };
  } catch (error) {
    const status = (error as { status?: number } | null)?.status;
    if (status === 502) {
      personalRefresh.recordAuthExpired(account.userid, checkedAt);
      return { hasCookie: true, validity: "expired", userId: account.userid, nickname: account.nickname, avatar: "", isVip: null, checkedAt };
    }
    return { hasCookie: true, validity: expiredAlready ? "expired" : "unchecked", userId: account.userid, nickname: account.nickname, avatar: "", isVip: null, checkedAt };
  }
}
export const personalKlService = {
  list: listPersonalKlAccounts,
  startQr: (target?: string) => qr.start(target),
  async pollQr(id:string) {
    if(typeof id!=="string"||id.length>64)throw Error("登录会话无效");
    const {committedRevision:_,...result}=await qr.poll(id);
    if(result.state==="completed"&&result.userid){
      personalRefresh.clearRelogin(result.userid);
      if(!result.hasDeviceBinding){
        const status=await binding.ensure(result.userid);
        return {...result,hasDeviceBinding:status==="bound"||status==="already_bound"};
      }
    }
    return result;
  },
  cancelQr: (id?:string) => qr.cancel(id),
  sendSms: (mobile:string,target?:string) => sms.send(mobile,target),
  async verifySms(code:string,selectedUserid?:string){
    const result=await sms.verify(code,selectedUserid);
    if(result.state!=="completed")return result;
    const {committedRevision:_,...pub}=result;
    personalRefresh.clearRelogin(pub.userid);
    if(!pub.hasDeviceBinding){
      const status=await binding.ensure(pub.userid);
      return {...pub,hasDeviceBinding:status==="bound"||status==="already_bound"};
    }
    return pub;
  },
  cancelSms: () => sms.cancel(),
  remove(userid:string){
    const account=read().find(a=>a.userid===userid);
    if(!account||!removeAccount(userid,account.credentialRevision,scope))throw Error("账号已变化");
    personalRefresh.remove(userid);
    return listPersonalKlAccounts();
  },
};
export function isPersonalKlExpired(userid:string):boolean { return personalRefresh.read(userid)?.needsRelogin===true; }
