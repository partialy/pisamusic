import {test} from "node:test";
import assert from "node:assert/strict";
import {ContributionLoginSessions, CONTRIBUTION_CONSENT_VERSION} from "./contributionLoginService";
import type {PublicUser} from "../../db/userStore";
const user=(id:string)=>({id} as PublicUser);
const input={source:"qq",method:"qr",consentVersion:CONTRIBUTION_CONSENT_VERSION,consentAccepted:true};
test("投稿开放开关、明确同意与输入白名单",async()=>{
 const disabled=new ContributionLoginSessions({settings:async()=>({baseUrl:"http://127.0.0.1:3102/",sms:true}),signing:async()=>undefined,submit:async()=>{throw Error("unexpected")}});
 assert.equal((await disabled.capabilities()).sources.every(s=>!s.qr&&!s.sms),true);
 await assert.rejects(disabled.start(user("a"),input),/暂未开放/);
 await assert.rejects(disabled.start(user("a"),{...input,consentAccepted:false}),/同意/);
 await assert.rejects(disabled.start(user("a"),{...input,cookie:"fixture"}),/不支持/);
});
test("服务端授权自动投稿一次，用户隔离、返回白名单及重复查询",async()=>{
 const original=globalThis.fetch; let calls=0;
 globalThis.fetch=async(input,init)=>{
  const path=new URL(String(input)).pathname;
  if(path.endsWith("/qrcode/qq"))return Response.json({code:0,data:{identifier:"private-identifier",img:"data:image/png;base64,AA=="}});
  if(path.endsWith("/status"))return Response.json({code:0,data:{event:0,done:true,credential:{musicid:12345,musickey:"fixture-private-value"}}});
  assert.match(new Headers(init?.headers).get("cookie")||"",/musicid=12345/);
  return Response.json({code:0,data:false});
 };
 const service=new ContributionLoginSessions({settings:async()=>({baseUrl:"http://127.0.0.1:3102/",sms:false,clientContributionEnabled:true}),signing:async()=>undefined,submit:async(u,input)=>{
  calls++;assert.equal(u.id,"a");const data=input as {idempotencyKey:string;cookie:string};
  assert.match(data.cookie,/fixture-private-value/);
  return {id:"fixture",credentialId:"fixture",submissionId:"fixture",source:"qq",decision:"approved",reason:null,enabled:true,refreshScheduled:true,revision:1,authorization:null,updatedAt:Date.now()};
 }});
 try{
  const session=await service.start(user("a"),input);
  assert.equal(session.state,"WAIT_SCAN");
  assert.doesNotMatch(JSON.stringify(session),/private-identifier|cookie|fixture-private-value/);
  await assert.rejects(service.poll(user("b"),session.sessionId),/不存在/);
  const result=await service.poll(user("a"),session.sessionId);
  assert.equal(result.state,"COMPLETED");assert.equal(result.result?.decision,"approved");
  assert.doesNotMatch(JSON.stringify(result),/private-identifier|cookie|fixture-private-value|qrImage/);
  await service.poll(user("a"),session.sessionId);assert.equal(calls,1);
 }finally{globalThis.fetch=original;}
});
