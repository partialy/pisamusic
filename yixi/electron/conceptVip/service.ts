import { publicAccounts, readAccounts, removeAccount, updateAccount, commitAccount } from "./account/store";
import { conceptContribution } from "./contribution/client";
import type { RenewalContext } from "./contribution/flow";
import { ConceptVipDirectClient, deviceFromGuid } from "./api/directClient";
import { readVip } from "./api/response";
import { readHistory } from "./api/history";
import { businessDay } from "./schedule/policy";
import { reconcileReceipt } from "./checkin/receipt";
import { FileClaimJournal } from "./checkin/journal";
import { getAppDataPath } from "../core/appPaths";
import { ConceptVipQrLogin } from "./auth/qrLogin";
import { DeviceBinding } from "./auth/deviceBinding";
import { requestDeviceRegistration } from "./auth/deviceRegistration";

const client = new ConceptVipDirectClient();
const qr = new ConceptVipQrLogin({read:readAccounts,save:updateAccount,commit:commitAccount},client);
let renewal: {id:string;context:RenewalContext}|undefined;
let startGeneration=0;
const binding = new DeviceBinding({read:readAccounts,save:updateAccount},requestDeviceRegistration);
function account(userid: unknown) {
  if (typeof userid !== "string" || !/^[1-9]\d{0,29}$/.test(userid)) throw new Error("账号标识无效");
  const value = readAccounts().find(a=>a.userid===userid);
  if (!value) throw new Error("账号不存在");
  return value;
}
export const conceptVipService = {
  list: publicAccounts,
  async startQr(target?:string,ticket?:string) {
    if (target !== undefined) account(target);
    const generation=++startGeneration;
    const context=ticket&&target?await conceptContribution.beginRenewal(target,ticket):undefined;
    if(ticket&&!context)throw Error("同步授权会话无效");
    if(generation!==startGeneration)throw Error("登录已取消");
    const result=await qr.start(target,context?.capture.localRevision);
    if(generation!==startGeneration){qr.cancel(result.id);throw Error("登录已取消");}
    renewal=context?{id:result.id,context}:undefined;
    return result;
  },
  async pollQr(id:string) {
    if(typeof id!=="string" || id.length>64) throw new Error("登录会话无效");
    const {committedRevision,...result}=await qr.poll(id);
    const context=renewal?.id===id?renewal.context:undefined;
    if(result.state==="expired"||result.state==="completed"){if(renewal?.id===id)renewal=undefined;}
    if(result.state==="completed"&&context&&committedRevision){
      const syncResult=await conceptContribution.finishRenewal(context,committedRevision);
      return {...result,syncResult};
    }
    if(result.state==="completed" && result.userid && !result.hasDeviceBinding){
      const bound=await binding.ensure(result.userid);
      return {...result,hasDeviceBinding:bound==="bound"||bound==="already_bound"};
    }
    return result;
  },
  bindDevice(userid:string) { account(userid);return binding.ensure(userid); },
  cancelQr(id?:string) { if(!id)startGeneration++;if(!id||renewal?.id===id)renewal=undefined;qr.cancel(id); },
  remove(userid:string) {
    const a=account(userid);
    if(!removeAccount(userid,a.credentialRevision)) throw new Error("账号已变更");
    return publicAccounts();
  },
  async history(userid:string) {
    const a=account(userid),guid=a.extraCookieFields?.KUGOU_API_GUID,mid=a.extraCookieFields?.KUGOU_API_MID || a.mid;
    if(!guid||!mid||!a.dfid)throw Error("请先完成设备绑定");
    const response=await client.get("history",{...deviceFromGuid(guid),mid,dfid:a.dfid},{credential:{userid:a.userid,token:a.token}});
    if(account(userid).credentialRevision!==a.credentialRevision)throw Error("账号已变更，请重新查询");
    return readHistory(response,Date.now());
  },
  async verifyReceipt(userid:string) {
    const before=account(userid),day=businessDay(Date.now());
    const history=await conceptVipService.history(userid);
    if(account(userid).credentialRevision!==before.credentialRevision)throw Error("账号已变更，请重新查询");
    return reconcileReceipt(userid,day,history,new FileClaimJournal(getAppDataPath("concept-vip","claims")),Date.now());
  },
  async vip(userid:string) {
    const a=account(userid);
    const guid=a.extraCookieFields?.KUGOU_API_GUID;
    const mid=a.extraCookieFields?.KUGOU_API_MID || a.mid;
    if(!guid || !mid) throw new Error("设备信息缺失，请重新登录");
    const response=await client.get("unionVip",{...deviceFromGuid(guid),mid,dfid:a.dfid},{credential:{userid:a.userid,token:a.token}});
    if(account(userid).credentialRevision!==a.credentialRevision) throw new Error("账号已变更，请重新查询");
    return readVip(response,Date.now());
  },
};
