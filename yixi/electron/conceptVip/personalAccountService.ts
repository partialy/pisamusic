import { readAccounts, publicAccounts, commitAccount, updateAccount, removeAccount, importKlAccount, type KlAccountScope, type ConceptVipAccount } from "./account/store";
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
export function checkedKlScope(value: unknown): KlAccountScope {
  if (value !== "auto" && value !== "personal") throw Error("账号库无效");
  return value;
}
export function klImportChoices(scope: KlAccountScope) {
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
  const ok=importKlAccount(scope,userid,sourceRevision,targetRevision);
  if(ok)refresh(scope).clearRelogin(userid);
  return ok;
}
export function listPersonalKlAccounts() {
  return publicAccounts(scope).map(a=>({...a,expired:personalRefresh.read(a.userid)?.needsRelogin===true}));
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
