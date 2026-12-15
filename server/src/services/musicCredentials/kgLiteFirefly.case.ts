import test from "node:test";
import assert from "node:assert/strict";
import { ContributionLoginSessions, CONTRIBUTION_CONSENT_VERSION } from "./contributionLoginService";
import { buildCredentialRefreshRequest, refreshCookieFromReply } from "./refresh";
import { defaultRefreshSchedule } from "./credentialRefreshSchedule";
import { diagnoseCredential } from "./diagnosticUpstream";
import { migrateMusicSources, effectiveMusicSources } from "../../config/musicSources";
import type { BootstrapConfig } from "../../db/configStore";
import type { PublicUser } from "../../db/userStore";

const user = (id:string) => ({id} as PublicUser);
const root = "https://gateway.example.test/kg-lite-service/";
const cookie = "token=fixture-lite-token; userid=123; KUGOU_API_PLATFORM=lite";
const consent = {consentVersion:CONTRIBUTION_CONSENT_VERSION,consentAccepted:true};

test("KL QR and SMS reuse contribution session without exposing credentials",async()=>{
  const original=globalThis.fetch;
  let submitted=0;
  const service=new ContributionLoginSessions({
    settings:async(source)=>({baseUrl:source==="kg-lite"?root:"",sms:true,clientContributionEnabled:true}),
    signing:async()=>undefined,
    submit:async(_user,input)=>{
      submitted++;
      assert.equal((input as {source:string}).source,"kg-lite");
      assert.match((input as {cookie:string}).cookie,/token=fixture-lite-token/);
      return {id:"fixture",credentialId:"fixture",submissionId:"fixture",source:"kg-lite",decision:"approved",reason:null,enabled:true,refreshScheduled:true,revision:1,authorization:null,updatedAt:Date.now()};
    }
  });
  globalThis.fetch=async(target,request)=>{
    const url=new URL(String(target));
    assert.ok(url.href.startsWith(root));
    if(url.pathname.endsWith("/login/qr/key")) return Response.json({status:1,data:{qrcode:"fixture-key"}});
    if(url.pathname.endsWith("/login/qr/create")) return Response.json({code:200,data:{base64:"data:image/png;base64,AA=="}});
    if(url.pathname.endsWith("/login/qr/check")) return Response.json({status:1,data:{status:4,userid:123,token:"fixture-lite-token",cookie:"KUGOU_API_PLATFORM=lite"}});
    if(url.pathname.endsWith("/captcha/sent")) return Response.json({status:1},{headers:{"Set-Cookie":"token=stale; Path=/"}});
    if(url.pathname.endsWith("/login/cellphone")){
      const body=JSON.parse(String(request?.body));
      return Response.json({status:1,data:body.code==="123456"?{userid:123,token:"fixture-lite-token"}:{userid:123}});
    }
    if(url.pathname.endsWith("/user/vip/detail")){
      assert.match(new Headers(request?.headers).get("cookie")??"",/token=fixture-lite-token/);
      return Response.json({status:1,data:{userid:123}});
    }
    throw Error("Unexpected route "+url.pathname);
  };
  try {
    const caps=await service.capabilities();
    assert.deepEqual(caps.sources.find(s=>s.source==="kg-lite"),{source:"kg-lite",qr:true,sms:true,clientLogin:false,loginModes:["server_login"],clientMethods:[],remoteMethods:["qr","sms"],defaultLoginMode:"server_login"});
    const qr=await service.start(user("qr"),{source:"kg-lite",method:"qr",...consent});
    assert.equal(qr.state,"WAIT_SCAN");
    const result=await service.poll(user("qr"),qr.sessionId);
    assert.equal(result.state,"COMPLETED");
    assert.doesNotMatch(JSON.stringify(result),/fixture-lite-token|fixture-key/);
    await service.poll(user("qr"),qr.sessionId);
    assert.equal(submitted,1);
    const sms=await service.start(user("sms"),{source:"kg-lite",method:"sms",...consent});
    assert.equal((await service.sms(user("sms"),sms.sessionId,"13800000000")).state,"SMS_SENT");
    assert.equal((await service.verify(user("sms"),sms.sessionId,"000000")).state,"SMS_SENT");
    assert.equal(submitted,1);
    const done=await service.verify(user("sms"),sms.sessionId,"123456");
    assert.equal(done.state,"COMPLETED");
    assert.equal(submitted,2);
    assert.doesNotMatch(JSON.stringify(done),/fixture-lite-token|stale|13800000000/);
  }finally{globalThis.fetch=original;}
});

test("KL membership and refresh use independent endpoint and reject wrong identity",async()=>{
  const sources=migrateMusicSources({msBaseUrl:"https://gateway.example.test/music-service/"},{enabledSources:[]});
  sources.sources["kg-lite"].enabled=true;
  sources.sources["kg-lite"].serviceBaseUrl=root;
  const bootstrap={version:"test",updatedAt:0,musicService:{enabledSources:[]},musicSources:effectiveMusicSources(sources),endpoints:{kgBaseUrl:"https://gateway.example.test/kg-service/"},gatewaySign:{secret:"fixture-secret",as:"fixture-as"}} as BootstrapConfig;
  const result=await diagnoseCredential("kg-lite","membership",cookie,bootstrap,{fetcher:async(target)=>{
    const url=new URL(String(target));
    assert.ok(url.href.startsWith(root));
    if(url.pathname.endsWith("/user/vip/detail"))return Response.json({status:1,data:{userid:123,is_vip:0,busi_vip:[{busi_type:"concept",product_type:"svip",is_vip:1,vip_end_time:Date.now()+86400000}]}});
    return Response.json({status:1,data:{userid:123}});
  }});
  assert.equal(result.profile?.accountId,"123");
  assert.equal(result.profile?.isVip,true);
  for (const response of [Response.json({data:{errmsg:"params invalid"},status:0,error_code:20017},{status:502}),new Response("Bad Gateway",{status:502})]) {
    const expired=await diagnoseCredential("kg-lite","membership",cookie,bootstrap,{fetcher:async()=>response});
    assert.equal(expired.status,"expired");
    assert.equal(expired.httpStatus,502);
  }
  const now=Date.now();
  for (const [name, products, expected] of [
    ["普通会员有效但 KL 均失效",[{busi_type:"concept",product_type:"svip",is_vip:0,vip_end_time:now-1000},{busi_type:"concept",product_type:"tvip",is_vip:0,vip_end_time:now-1000}],false],
    ["缺失 KL 产品",undefined,null],
    ["状态与时间矛盾",[{busi_type:"concept",product_type:"svip",is_vip:1,vip_end_time:now-1000}],null],
    ["只有其他业务有效",[{busi_type:"main",product_type:"svip",is_vip:1,vip_end_time:now+10000}],null],
  ] as const) {
    const outcome=await diagnoseCredential("kg-lite","membership",cookie,bootstrap,{fetcher:async target=>Response.json({status:1,data:{userid:123,is_vip:1,vip_end_time:now+86400000,busi_vip:products}})});
    assert.equal(outcome.profile?.isVip,expected,name);
  }
  const mismatch=await diagnoseCredential("kg-lite","membership",cookie,bootstrap,{fetcher:async()=>Response.json({status:1,data:{userid:456,is_vip:1}})});
  assert.equal(mismatch.status,"invalid");
  const request=buildCredentialRefreshRequest("kg-lite",cookie,new URL(root),{wyOs:"android",wyAppver:"9.6.22"});
  assert.equal(request.target.pathname,"/kg-lite-service/login/token");
  assert.match(request.cookie,/KUGOU_API_PLATFORM=lite/);
  assert.deepEqual(defaultRefreshSchedule("kg-lite"),defaultRefreshSchedule("kg"));
  assert.match(refreshCookieFromReply("kg-lite",cookie,{status:200,body:{status:1,data:{userid:123,token:"new-fixture"}},setCookies:[]}),/token=new-fixture/);
  assert.throws(()=>refreshCookieFromReply("kg-lite",cookie,{status:200,body:{status:1,data:{userid:456,token:"wrong-fixture"}},setCookies:[]}));
});

import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { initializeDatabase } from "../../db/appDb";
import { writeMusicSources } from "../../db/system/musicSourcesStore";
import { saveAppConfigSections } from "../../db/system/systemConfigStore";
import { invalidateAppConfigCache } from "../appConfigCache";
import { contributionDefaults, writeContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { boundRefreshTask } from "./credentialRefreshSchedule";
import { contributionLogin } from "./contributionLoginService";
import { contributeUserCredential,precheckUserCredential } from "./contributeService";
import { runSubmissionDiagnostic } from "./submissionDiagnostic";
import { readContributionValidationLogById, readContributionAdminPage } from "../../db/musicContributionAdminStore";
import { addContributionValidationLog } from "../../db/musicContributionStore";
import { listAdminCredentials,runAdminCredentialDiagnostic,getAdminCredentialDiagnosticResponse } from "./adminService";
import { saveKgLiteLoginSettings } from "./kgLiteLoginDiagnostic";
import { writeGlobalContributionLoginMode } from "../../db/system/musicCredentialLoginSettingsStore";
import { resolveKgLiteLink } from "../musicLinks/kgLite";
import { clearLocalMusicLinks } from "../musicLinks/cache";

test("KL database auto-approval, bound refresh task and origin-only reward accounting",async()=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-kl-firefly-"));
  process.env.PISA_APP_DB_PATH=path.join(dir,"test.db");
  process.env.DB_TYPE="SQLITE";
  process.env.MUSIC_CREDENTIALS_KEY="a".repeat(64);
  const db=await initializeDatabase();
  const original=globalThis.fetch;
  const account=user("kl-user");
  const expiry=Date.now()+7*86400000;
  let calls=0,registrations=0;
  try{
    const sources=migrateMusicSources({msBaseUrl:"https://gateway.example.test/music-service/"},{enabledSources:[]});
    sources.sources["kg-lite"].enabled=true;
    sources.sources["kg-lite"].serviceBaseUrl=root;
    sources.linkCache!.probeEnabled=false;
    await db.transaction(tx=>writeMusicSources(tx,sources));
    await saveAppConfigSections({bootstrap:{gatewaySign:{secret:"fixture-secret",as:"fixture-as"}}});
    invalidateAppConfigCache();
    await db.transaction(tx=>writeContributionPolicy(tx,{...contributionDefaults,autoApprove:true,recheckEnabled:true,rewardsEnabled:true,autoSources:["kg-lite"]}));
    await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
      [account.id,"kl@example.invalid","kl-test","hash","","default",Date.now(),Date.now()]);
    await saveKgLiteLoginSettings({baseUrl:root,sms:true,clientContributionEnabled:true,loginMode:"both",defaultLoginMode:"server_login"});
    await db.transaction(tx=>writeGlobalContributionLoginMode(tx,"both"));
    globalThis.fetch=async(target,request)=>{
      const url=new URL(String(target));
      assert.ok(url.href.startsWith(root));
      const sentCookie=new Headers(request?.headers).get("cookie")??"";
      if(url.pathname.endsWith("/login/qr/key"))return Response.json({status:1,data:{qrcode:"fixture-key"}});
      if(url.pathname.endsWith("/login/qr/create"))return Response.json({code:200,data:{base64:"data:image/png;base64,AA=="}});
      if(url.pathname.endsWith("/login/qr/check"))return Response.json({status:1,data:{status:4,userid:123,token:"fixture-lite-token",cookie:"KUGOU_API_PLATFORM=lite"}});
      const uid=Number(sentCookie.match(/(?:^|;\s*)userid=(\d+)/)?.[1]??123);
      if(uid===456&&url.pathname.endsWith("/user/vip/detail"))assert.match(sentCookie,/dfid=client-original-device/);
      if(url.pathname.endsWith("/user/vip/detail"))return Response.json({status:1,data:{userid:uid,is_vip:0,busi_vip:[{busi_type:"concept",product_type:"svip",is_vip:1,vip_end_time:expiry}]}});
      if(url.pathname.endsWith("/user/info"))return Response.json({status:1,data:{userid:uid,nickname:"fixture"}});
      if(url.pathname.endsWith("/register/dev")){registrations++;return Response.json({status:1,data:{dfid:"kgLiteDfid12345678901234"}}); }
      if(url.pathname.endsWith("/song/url")){
        calls++;
        assert.match(sentCookie,/token=fixture-lite-token/);
        assert.match(sentCookie,/dfid=kgLiteDfid12345678901234/);
        if(url.searchParams.get("hash")==="b".repeat(32))return Response.json({status:0,error_code:35104},{status:502});
        return Response.json({status:1,priv_status:1,extName:"mp3",bitRate:128000,fileSize:3179554,timeLength:198,q:0,url:["http://cdn.example.test/full.mp3"]});
      }
      throw Error("Unexpected route "+url.pathname);
    };
    const caps=await contributionLogin.capabilities();
    const session=await contributionLogin.start(account,{source:"kg-lite",method:"qr",consentVersion:caps.consentVersion,consentAccepted:true});
    assert.equal(session.state,"WAIT_SCAN");
    const done=await contributionLogin.poll(account,session.sessionId);
    assert.equal(done.state,"COMPLETED");
    assert.equal(done.result?.decision,"approved");
    const id=done.result?.credentialId;
    assert.ok(id);
    const store=new MusicCredentialStore(db);
    assert.equal((await store.read(id))?.source,"kg-lite");
    assert.ok((await boundRefreshTask(db,id))?.enabled);
    const log = await db.queryOne<{id:string;detail_json:string}>("SELECT id,detail_json FROM music_credential_validation_logs WHERE credential_id=? AND result='passed'",[id]);
    assert.ok(log);
    assert.doesNotMatch(log.detail_json,/busi_vip|vip_end_time/);
    const archived = await readContributionValidationLogById(db,log.id);
    assert.match(JSON.stringify(archived?.upstreamSteps),/busi_vip/);
    assert.doesNotMatch(JSON.stringify(await readContributionAdminPage(db,"validation",{})),/upstreamEncrypted|busi_vip/);
    for(const result of ["no_vip","expired","unknown"]){
      const raw = "fixture-response-" + result + "x".repeat(5000);
      await addContributionValidationLog(db,{credentialId:id,userId:account.id,source:"kg-lite",trigger:"manual_review",result,now:Date.now(),detail:{upstreamSteps:[{path:"/fixture",response:{status:502,headers:{},setCookies:[],body:raw,truncated:false}}]}});
      const failed = await db.queryOne<{id:string;detail_json:string}>("SELECT id,detail_json FROM music_credential_validation_logs WHERE credential_id=? AND result=? ORDER BY created_at DESC LIMIT 1",[id,result]);
      assert.ok(failed);assert.doesNotMatch(failed.detail_json,/fixture-response/);
      const detail=await readContributionValidationLogById(db,failed.id);
      assert.equal((detail?.upstreamSteps as {response:{body:string}}[])[0].response.body,raw);
    }
    clearLocalMusicLinks();
    const link={source:"kg-lite" as const,variant:"quality" as const,id:"a".repeat(32),value:"128",durationMs:198000};
    const opts={contribution:{durationMs:198000}};
    assert.equal((await resolveKgLiteLink(link,true,undefined,opts)).status,200);
    assert.equal((await resolveKgLiteLink(link,true,undefined,opts)).status,200);
    assert.equal(calls,1);
    await assert.rejects(resolveKgLiteLink({...link,id:"b".repeat(32)},true,undefined,opts));
    assert.equal(Number((await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM music_credential_usage_events WHERE credential_id=?",[id]))?.total),1);
    assert.equal(Number((await store.read(id))?.success_count),1);
    assert.equal(registrations,1);
    const originalCookie="userid=456; token=client-original-token; dfid=client-original-device; mid=original-mid; uuid=original-uuid; KUGOU_API_PLATFORM=lite";
    const clientBody={source:"kg-lite",loginMode:"client_login",submissionSource:"pm",clientFlow:"local_v1",cookie:originalCookie,consentVersion:caps.consentVersion,consentAccepted:true,idempotencyKey:"client-submit-1"};
    assert.equal((await precheckUserCredential(account.id,clientBody)).status,"passed");
    // 预查和提交分别限流。移动测试时钟中的提交 started 日志，不触碰真实记录。
    await db.execute("UPDATE music_credential_validation_logs SET created_at=0 WHERE trigger_type='submit' AND result='started' AND user_id=?",[account.id]);
    await assert.rejects(contributeUserCredential(account,{...clientBody,cookie:"userid=456; token=client-original-token; KUGOU_API_PLATFORM=lite",idempotencyKey:"missing-dfid"}),/设备标识/);
    await db.execute("UPDATE music_credential_validation_logs SET created_at=0 WHERE trigger_type='submit' AND result='started' AND user_id=?",[account.id]);
    const posted=await contributeUserCredential(account,clientBody);
    assert.equal(posted.decision,"approved");
    assert.equal(posted.authorization?.loginMode,"client_login");
    assert.equal(posted.authorization?.dfidOrigin,"client_provided");
    assert.equal(posted.authorization?.autoSync,false);
    const cid=posted.credentialId!;
    assert.ok(cid);
    assert.equal(posted.revision,1);
    assert.equal(posted.refreshScheduled,true);
    assert.equal((await boundRefreshTask(db,cid))?.enabled,1);
    assert.equal(registrations,1);
    assert.match((await store.readSecret(cid))!.cookie,/dfid=client-original-device/);
    const clientFilters = { source: "kg-lite", origin: "contributed", loginMode: "client_login", keyword: cid.toUpperCase(), enabled: "1" };
    const clientRows = await listAdminCredentials({ ...clientFilters, offset: "0", limit: "1" });
    assert.equal(clientRows.total,1);
    assert.equal(clientRows.list[0]?.id,cid);
    assert.equal((await listAdminCredentials({ ...clientFilters, enabled: "0" })).total, 0);
    assert.equal((await listAdminCredentials({ ...clientFilters, status: "invalid" })).total, 0);
    assert.equal((await listAdminCredentials({ ...clientFilters, keyword: "%" })).total, 0);
    const diagnosis=await runAdminCredentialDiagnostic(cid,{mode:"login"});
    const diagnosticResponse=await getAdminCredentialDiagnosticResponse(cid,String(diagnosis.checkedAt));
    assert.doesNotMatch(JSON.stringify(diagnosticResponse),/client-original-device|original-mid|original-uuid/);
    await db.transaction(tx=>writeContributionPolicy(tx,{...contributionDefaults,autoApprove:false,autoSources:["kg-lite"]}));
    await db.execute("UPDATE music_credential_validation_logs SET created_at=0 WHERE trigger_type='submit' AND result='started' AND user_id=?",[account.id]);
    const pending=await contributeUserCredential(account,{...clientBody,cookie:"userid=789; token=fixture-pending; dfid=pending-device-fixture; KUGOU_API_PLATFORM=lite",idempotencyKey:"client-pending-1"});
    assert.equal(pending.decision,"pending");
    assert.equal((await runSubmissionDiagnostic(pending.submissionId)).autoApproved,false);
    await db.transaction(tx=>writeContributionPolicy(tx,{...contributionDefaults,autoApprove:true,autoSources:["kg-lite"]}));
    assert.equal((await runSubmissionDiagnostic(pending.submissionId)).autoApproved,true);
    const approved=await db.queryOne<{credential_id:string;decision:string}>("SELECT credential_id,decision FROM music_credential_submissions WHERE id=?",[pending.submissionId]);
    assert.equal(approved?.decision,"approved");
    assert.equal(registrations,1);
  }finally{
    globalThis.fetch=original;
    clearLocalMusicLinks();
    await db.close();
    fs.rmSync(dir,{recursive:true,force:true});
  }
});
