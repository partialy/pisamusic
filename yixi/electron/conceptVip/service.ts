import { publicAccounts, readAccounts, removeAccount, updateAccount } from "./account/store";
import { ConceptVipDirectClient, deviceFromGuid } from "./api/directClient";
import { readVip } from "./api/response";
import { readHistory } from "./api/history";
import { ConceptVipQrLogin } from "./auth/qrLogin";
import { DeviceBinding } from "./auth/deviceBinding";
import { requestDeviceRegistration } from "./auth/deviceRegistration";

const client = new ConceptVipDirectClient();
const qr = new ConceptVipQrLogin({read:readAccounts,save:updateAccount},client);
const binding = new DeviceBinding({read:readAccounts,save:updateAccount},requestDeviceRegistration);
function account(userid: unknown) {
  if (typeof userid !== "string" || !/^[1-9]\d{0,29}$/.test(userid)) throw new Error("账号标识无效");
  const value = readAccounts().find(a=>a.userid===userid);
  if (!value) throw new Error("账号不存在");
  return value;
}
export const conceptVipService = {
  list: publicAccounts,
  startQr(target?:string) {
    if (target !== undefined) account(target);
    return qr.start(target);
  },
  async pollQr(id:string) {
    if(typeof id!=="string" || id.length>64) throw new Error("登录会话无效");
    const result=await qr.poll(id);
    if(result.state==="completed" && result.userid && !result.hasDeviceBinding){
      const bound=await binding.ensure(result.userid);
      return {...result,hasDeviceBinding:bound==="bound"||bound==="already_bound"};
    }
    return result;
  },
  bindDevice(userid:string) { account(userid);return binding.ensure(userid); },
  cancelQr(id?:string) { qr.cancel(id); },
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
