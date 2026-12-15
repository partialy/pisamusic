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

test("全局模式控制 KG/KL 本地能力并限制远程会话", async () => {
  const onlyLocal = new ContributionLoginSessions({
    settings: async () => ({ baseUrl: "http://127.0.0.1:3102/", sms: true, clientContributionEnabled: true }),
    signing: async () => undefined,
    submit: async () => { throw Error("unexpected"); },
    globalMode: async () => "client_login",
  });
  const caps = await onlyLocal.capabilities();
  assert.equal(caps.loginMode, "client_login");
  const kg = caps.sources.find(s => s.source === "kg")!;
  const kl = caps.sources.find(s => s.source === "kg-lite")!;
  const wy = caps.sources.find(s => s.source === "wy")!;
  const qq = caps.sources.find(s => s.source === "qq")!;
  assert.equal(kg.clientLogin, true);
  assert.equal(kl.clientLogin, true);
  assert.equal(wy.clientLogin, true);
  assert.equal(qq.clientLogin, true);
  assert.deepEqual(kg.clientMethods, ["qr", "sms"]);
  assert.deepEqual(kl.clientMethods, ["qr", "sms"]);
  assert.deepEqual(wy.clientMethods, ["qr", "sms"]);
  assert.deepEqual(qq.clientMethods, ["qr", "sms"]);
  assert.deepEqual(kg.remoteMethods, []);
  await assert.rejects(onlyLocal.start(user("a"), { ...input, source: "kg" }), /暂未开放/);
});

test("远程短信登录支持 KG 34175 多账号选择并校验候选白名单", async () => {
  const original = globalThis.fetch;
  globalThis.fetch = async (url, init) => {
    const path = new URL(String(url)).pathname;
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (path.endsWith("/captcha/sent")) return Response.json({ status: 1, error_code: 0 });
    if (path.endsWith("/login/cellphone")) {
      if (!body.userid) {
        return Response.json({
          status: 0,
          error_code: 34175,
          data: { userid_list: [{ userid: "1001", nickname: "主号" }, { userid: "1002", nickname: "小号" }] },
        });
      }
      return Response.json({
        status: 1,
        error_code: 0,
        data: { userid: Number(body.userid), token: "tok-" + body.userid, t1: "t1" },
      });
    }
    return Response.json({ status: 1, error_code: 0, data: { userid: 1002 } });
  };
  const service = new ContributionLoginSessions({
    settings: async () => ({ baseUrl: "http://127.0.0.1:3100/", sms: true, clientContributionEnabled: true }),
    signing: async () => undefined,
    submit: async (_u, submitInput) => {
      const data = submitInput as { cookie: string };
      assert.match(data.cookie, /userid=1002/);
      return { id: "sub-1", credentialId: "cred-1", submissionId: "sub-1", source: "kg", decision: "approved", reason: null, enabled: true, refreshScheduled: true, revision: 1, authorization: null, updatedAt: Date.now() };
    },
  });
  try {
    const s = await service.start(user("u1"), { source: "kg", method: "sms", consentVersion: CONTRIBUTION_CONSENT_VERSION, consentAccepted: true });
    const sent = await service.sms(user("u1"), s.sessionId, "13800000000");
    assert.equal(sent.state, "SMS_SENT");
    const selecting = await service.verify(user("u1"), s.sessionId, "123456");
    assert.equal(selecting.state, "SELECT_ACCOUNT");
    assert.deepEqual(selecting.candidates, [{ userid: "1001", nickname: "主号" }, { userid: "1002", nickname: "小号" }]);
    await assert.rejects(service.verify(user("u1"), s.sessionId, "", "9999"), /有效/);
    const done = await service.verify(user("u1"), s.sessionId, undefined, "1002");
    assert.equal(done.state, "COMPLETED");
  } finally {
    globalThis.fetch = original;
  }
});
