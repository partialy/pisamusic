import { randomUUID } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { ConceptVipDirectClient, deviceFromGuid, type DirectDevice } from "../api/directClient";
import { readQrKey, readQrPoll } from "../api/response";

type AccountAccess = {
  read(): ConceptVipAccount[];
  save(account: ConceptVipAccount, expectedRevision?:string): boolean;
  commit?(account: ConceptVipAccount, expectedRevision?:string): ConceptVipAccount|undefined;
};
export type QrPublicState = { id:string; state:"waiting"|"confirming"|"expired"|"unknown"|"completed"|"cancelled"; qrUrl?:string; expiresAt:number; nextPollAt:number; userid?:string; hasDeviceBinding?:boolean };
type Session = { id:string; key:string; device:DirectDevice; target?:ConceptVipAccount; expiresAt:number; nextPollAt:number; state:QrPublicState["state"]; busy:boolean; controller:AbortController };
const POLL_MS = 5000, TTL_MS = 120000;

export class ConceptVipQrLogin {
  private session?: Session;
  private creating?: AbortController;
  private readonly accounts: AccountAccess;
  private readonly client: ConceptVipDirectClient;
  private readonly clock: () => number;
  constructor(accounts:AccountAccess,client = new ConceptVipDirectClient(),clock=Date.now){
    this.accounts=accounts;this.client=client;this.clock=clock;
  }
  private view(s:Session):QrPublicState {
    return {id:s.id,state:s.state,expiresAt:s.expiresAt,nextPollAt:s.nextPollAt,
      ...(s.state==="waiting"||s.state==="confirming"||s.state==="unknown" ? {qrUrl:"https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode="+encodeURIComponent(s.key)}:{})};
  }
  async start(targetUserid?:string,expectedRevision?:string):Promise<QrPublicState> {
    if(this.creating || this.session) throw new Error("已有登录会话，请先取消");
    const target = targetUserid ? this.accounts.read().find(a=>a.userid===targetUserid) : undefined;
    if(targetUserid && !target) throw new Error("账号不存在");
    if(expectedRevision!==undefined&&target?.credentialRevision!==expectedRevision)throw Error("本地账号已变更");
    const fields = target?.extraCookieFields;
    const device = deviceFromGuid(fields?.KUGOU_API_GUID ?? randomUUID());
    device.mid = fields?.KUGOU_API_MID ?? target?.mid ?? device.mid;
    device.dfid = target?.dfid;
    device.dev = fields?.KUGOU_API_DEV;
    const controller = new AbortController();
    this.creating = controller;
    try {
      const key = readQrKey(await this.client.get("qrKey",device,{signal:controller.signal}));
      controller.signal.throwIfAborted();
      const now=this.clock(), s:Session={id:randomUUID(),key,device,target,expiresAt:now+TTL_MS,nextPollAt:now+POLL_MS,state:"waiting",busy:false,controller};
      this.session=s;
      return this.view(s);
    } finally { if(this.creating===controller) this.creating=undefined; }
  }
  cancel(id?:string) {
    if(!id) this.creating?.abort();
    const s=this.session;
    if(s && (!id||id===s.id)){s.controller.abort(); this.session=undefined;}
  }
  async poll(id:string):Promise<QrPublicState & {committedRevision?:string}> {
    const s=this.session;
    if(!s||s.id!==id) throw new Error("登录会话已结束");
    const now=this.clock();
    if(now>=s.expiresAt){s.state="expired";this.session=undefined;return this.view(s);}
    if(s.busy || now<s.nextPollAt) return this.view(s);
    s.busy=true; s.nextPollAt=now+POLL_MS;
    try {
      const result=readQrPoll(await this.client.get("qrPoll",s.device,{qrKey:s.key,signal:s.controller.signal}));
      if(this.session!==s || s.controller.signal.aborted) throw new Error("登录已取消");
      if(this.clock()>=s.expiresAt){s.state="expired";this.session=undefined;return this.view(s);}
      if(result.state!=="authorized"){
        s.state=result.state;
        if(s.state==="expired")this.session=undefined;
        return this.view(s);
      }
      const current=this.accounts.read().find(a=>a.userid===result.userid);
      // A new-account session cannot replace an existing account. Relogin must target it explicitly.
      if((s.target && (s.target.userid!==result.userid||current?.credentialRevision!==s.target.credentialRevision)) || (!s.target && current)) {
        this.session=undefined;throw new Error("账号已存在或已变更，请从对应账号重新登录");
      }
      const candidate:ConceptVipAccount={
        userid:result.userid,token:result.token,dfid:result.dfid??s.target?.dfid,mid:s.device.mid,
        uuid:s.target?.uuid,nickname:result.nickname||s.target?.nickname||"",
        autoCheckinEnabled:s.target?.autoCheckinEnabled??false,credentialRevision:randomUUID(),
        extraCookieFields:{...result.extraCookieFields,KUGOU_API_GUID:s.device.guid,KUGOU_API_MID:s.device.mid},
      };
      const committed=this.accounts.commit?this.accounts.commit(candidate,s.target?.credentialRevision):
        this.accounts.save(candidate,s.target?.credentialRevision)?this.accounts.read().find(a=>a.userid===candidate.userid):undefined;
      if(!committed) {this.session=undefined;throw new Error("账号已变更，请重新登录");}
      s.state="completed";this.session=undefined;
      return {...this.view(s),userid:result.userid,hasDeviceBinding:Boolean(committed.dfid),committedRevision:committed.credentialRevision};
    } finally { s.busy=false; }
  }
}
