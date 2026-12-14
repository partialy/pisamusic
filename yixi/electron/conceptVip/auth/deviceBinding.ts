import type { ConceptVipAccount } from "../account/store";
import { accountDeviceStore } from "../../music/native/accountDeviceStore";
export type BindingResult="bound"|"already_bound"|"busy"|"unconfirmed"|"stale";
type AccountAccess={read():ConceptVipAccount[];save(account:ConceptVipAccount,expectedRevision:string):boolean};
export class DeviceBinding {
  private readonly accounts:AccountAccess;
  private readonly register:(a:ConceptVipAccount)=>Promise<string>;
  private readonly active=new Set<string>();
  private readonly lastAttempt=new Map<string,number>();
  private readonly clock:()=>number;
  constructor(accounts:AccountAccess,register:(a:ConceptVipAccount)=>Promise<string>,clock=Date.now){
    this.accounts=accounts;this.register=register;this.clock=clock;
  }
  async ensure(uid:string):Promise<BindingResult>{
    const account=this.accounts.read().find(a=>a.userid===uid);
    if(!account)return "stale";
    if(account.dfid)return "already_bound";
    if(this.active.has(uid)||(this.clock()-(this.lastAttempt.get(uid)??-Infinity)<60000))return "busy";
    this.active.add(uid);this.lastAttempt.set(uid,this.clock());
    try{
      const dfid=await this.register(account);
      if(!/^[a-zA-Z0-9_-]{8,64}$/.test(dfid)||["undefined","null"].includes(dfid))return "unconfirmed";
      const accounts=this.accounts.read();
      if(accounts.some(a=>a.userid!==uid&&a.dfid===dfid))return "unconfirmed";
      if(accounts.find(a=>a.userid===uid)?.credentialRevision!==account.credentialRevision)return "stale";
      const device=accountDeviceStore()?.find("kg-lite",uid);
      const next=device?{...account,dfid,mid:device.mid,uuid:device.guid,extraCookieFields:{...account.extraCookieFields,KUGOU_API_GUID:device.guid,KUGOU_API_MID:device.mid}}:{...account,dfid};
      return this.accounts.save(next,account.credentialRevision)?"bound":"stale";
    }catch{return "unconfirmed";}
    finally{this.active.delete(uid);}
  }
}
