import { publicAccounts, readAccounts, removeAccount, updateAccount } from "./account/store";
import { ConceptVipDirectClient, deviceFromGuid } from "./api/directClient";
import { readVip } from "./api/response";
import { ConceptVipQrLogin } from "./auth/qrLogin";

const client = new ConceptVipDirectClient();
const qr = new ConceptVipQrLogin({read:readAccounts,save:updateAccount},client);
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
  pollQr(id:string) {
    if(typeof id!=="string" || id.length>64) throw new Error("登录会话无效");
    return qr.poll(id);
  },
  cancelQr(id?:string) { qr.cancel(id); },
  remove(userid:string) {
    const a=account(userid);
    if(!removeAccount(userid,a.credentialRevision)) throw new Error("账号已变更");
    return publicAccounts();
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
