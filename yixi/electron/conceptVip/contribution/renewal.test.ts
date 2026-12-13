import {describe,it,expect} from "vitest";
import {ContributionFlow,type JournalEntry,type Owner,type SubmissionJournal} from "./flow";
import {SyncRejected,captureRenewal,makePending,pendingBody} from "./renewal";
import {readSyncState} from "./syncState";
import type {ConceptVipAccount} from "../account/store";

const owner:Owner={id:"pisa",generation:1,origin:"https://example.test"};
const initial:ConceptVipAccount={userid:"123",token:"fixture-old",dfid:"fixture-dfid",nickname:"",credentialRevision:"r1",autoCheckinEnabled:false};
const cap={sources:[{source:"kg-lite",clientLogin:true}],consentVersion:"v1",consentText:"fixture"};
function server(revision=7,active=true){return {credentialId:"original",source:"kg-lite",revision,enabled:true,autoSync:active,refreshOwner:active?"client":"server",authorization:{loginMode:"client_login"}};}
function fixture(){
  let journal:JournalEntry|undefined, current={...initial}, actor={...owner}, state=server();
  let behavior:"success"|"lost"|"reject"="success", posts:unknown[]=[], revocations:unknown[]=[];
  const store:SubmissionJournal={
    hasAnyContribution:()=>!!journal,
    read:()=>journal,
    replace:(_o,_u,expected,entry)=>{if(journal?.id!==expected)return false;journal=entry;return true;}
  };
  const f=new ContributionFlow(()=>actor,()=>current,async(_o,path,method,body)=>{
    if(path==="/login/capabilities")return cap;
    if(path.startsWith("/submissions/")||path==="/contribute")return {decision:"approved",credentialId:"original",revision:7,enabled:true};
    if(path.endsWith("/sync-state"))return state;
    if(path.endsWith("/sync-consent")&&method==="PUT"){
      revocations.push(body);
      const enabled = (body as {enabled?:boolean})?.enabled === true;
      state=server(state.revision+1,enabled);
      return state;
    }
    if(path.endsWith("/sync")){
      posts.push(body);
      const nextRev=(body as {expectedRevision:number}).expectedRevision+1;
      if(behavior==="reject")throw new SyncRejected();
      if(behavior==="lost"){state=server(nextRev);throw Error("response lost");}
      state=server(nextRev);
      return {...state,appliedRevision:nextRev,replayed:posts.length>1};
    }
    throw Error("unexpected route");
  },()=>100,store);
  return {f,posts,revocations,get journal(){return journal;},renew:()=>{current={...current,token:"fixture-new",credentialRevision:"r2"};},setBehavior:(v:typeof behavior)=>{behavior=v;},switchOwner:()=>{actor={...actor,generation:2};},setState:(v:typeof state)=>{state=v;}};
}
async function setup(){
  const x=fixture(),c=await x.f.prepare("123");await x.f.submit(c.id,true);
  return x;
}
describe("authorized renewal sync",()=>{
  it("requires server consent and a same-account, same-DFID update",()=>{
    expect(captureRenewal(owner,initial,"j",readSyncState(server(7,false),"original"),100)).toBeNull();
    const c=captureRenewal(owner,initial,"j",readSyncState(server(),"original"),100)!;
    expect(makePending(c,owner,initial,{...initial,token:"new",dfid:"another-dfid",credentialRevision:"r2"},100)).toBeNull();
    expect(makePending(c,owner,initial,{...initial,credentialRevision:"r2"},100)).toBeNull();
    const a={...initial,token:"new",credentialRevision:"r2"};
    const p=makePending(c,owner,initial,a,100)!;
    expect(p.expectedRevision).toBe(7);
    expect(pendingBody(p,a).cookie).toContain("token=new");
    expect(()=>pendingBody(p,{...a,token:"different"})).toThrow();
  });
  it("persists the original version and key before upload and replays exactly after a lost response",async()=>{
    const x=await setup(),v=await x.f.syncState("123");
    const context=await x.f.beginRenewal("123",v!.revokeTicket!);
    x.renew();x.setBehavior("lost");
    expect(await x.f.finishRenewal(context,"r2")).toBe("unconfirmed");
    expect(x.journal?.pendingSync?.expectedRevision).toBe(7);
    expect(JSON.stringify(x.journal)).not.toContain("fixture-new");
    const next=await x.f.syncState("123");expect(next?.pendingSync).toBe(true);
    x.setBehavior("success");
    expect(await x.f.retryRenewal(next!.revokeTicket!)).toBe("synced");
    expect(x.posts[1]).toEqual(x.posts[0]);
    expect(x.journal?.pendingSync).toBeUndefined();
  });
  it("stops a rejected sync and refuses to replay it",async()=>{
    const x=await setup(),v=await x.f.syncState("123");
    const context=await x.f.beginRenewal("123",v!.revokeTicket!);
    x.renew();x.setBehavior("reject");
    expect(await x.f.finishRenewal(context,"r2")).toBe("conflict");
    const next=await x.f.syncState("123");expect(next?.pendingConflict).toBe(true);
    expect(await x.f.retryRenewal(next!.revokeTicket!)).toBe("conflict");
    expect(x.posts).toHaveLength(1);
  });
  it("does not send credentials after the Pisa account changes",async()=>{
    const x=await setup(),v=await x.f.syncState("123"),c=await x.f.beginRenewal("123",v!.revokeTicket!);
    x.renew();x.switchOwner();
    expect(await x.f.finishRenewal(c,"r2")).toBe("skipped");expect(x.posts).toHaveLength(0);
  });
  it("revokes only with explicit consent and the viewed revision",async()=>{
    const x=await setup(),v=await x.f.syncState("123");
    await expect(x.f.revokeSync(v!.revokeTicket!,false)).rejects.toThrow();
    expect(x.revocations).toHaveLength(0);
    expect((await x.f.revokeSync(v!.revokeTicket!,true)).autoSync).toBe(false);
    expect(x.revocations[0]).toEqual({expectedRevision:7,enabled:false});
    expect((await x.f.syncState("123"))?.revokeTicket).toBeUndefined();
  });
  it("marks a pending sync blocked when server authorization was revoked elsewhere",async()=>{
    const x=await setup(),v=await x.f.syncState("123");
    const c=await x.f.beginRenewal("123",v!.revokeTicket!);
    x.renew();x.setBehavior("lost");
    expect(await x.f.finishRenewal(c,"r2")).toBe("unconfirmed");
    x.setState(server(9,false));
    const next=await x.f.syncState("123");
    expect(next?.pendingConflict).toBe(true);
    expect(next?.revokeTicket).toBeUndefined();
    expect(x.journal?.pendingSync?.blocked).toBe(true);
    expect((await x.f.prepare("123",true)).updating).toBe(true);
    expect(x.posts).toHaveLength(1);
  });
  it("rejects a stale authorization snapshot before QR login",async()=>{
    const x=await setup(),v=await x.f.syncState("123");
    x.setState(server(8));
    await expect(x.f.beginRenewal("123",v!.revokeTicket!)).rejects.toThrow();
    expect(x.posts).toHaveLength(0);
  });
  it("supports enabling client sync via sync-consent and avoids server-owned refresh",async()=>{
    const x=fixture();
    expect((await x.f.beginAutoRenewal("123")).status).toBe("not_contributed");
    const c=await x.f.prepare("123");await x.f.submit(c.id,true);
    x.setState(server(7,false));
    expect((await x.f.beginAutoRenewal("123")).status).toBe("server_owned");

    const v=await x.f.syncState("123");
    const consent=await x.f.prepareEnableSync(v!.enableTicket!);
    expect(consent.consentText).toBe("fixture");
    const enabled=await x.f.enableSync(v!.enableTicket!,true);
    expect(enabled.autoSync).toBe(true);
    expect(enabled.refreshOwner).toBe("client");

    const pre=await x.f.beginAutoRenewal("123");
    expect(pre.status).toBe("ready");
    if(pre.status==="ready"){
      x.renew();
      expect(await x.f.finishRenewal(pre.context,"r2")).toBe("synced");
    }
  });
});
