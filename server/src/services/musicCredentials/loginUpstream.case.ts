import { test } from "node:test";
import assert from "node:assert/strict";
import { createQr, pollQr, sendSms, verifySms, captureSetCookies, cookieHeader, qqCredential, type UpstreamSession, type LoginSource } from "./loginUpstream";
const session=(source:LoginSource):UpstreamSession=>({source,base:new URL("https://example.invalid/"),jar:new Map(),state:"READY"});
const png="data:image/png;base64,AA==";
function reply(body:unknown,cookies:string[]=[]){const h=new Headers({"Content-Type":"application/json"});for(const c of cookies)h.append("Set-Cookie",c);return new Response(JSON.stringify(body),{headers:h})}
test("KG/WY QR 创建、轮询、隔离及状态映射",async()=>{
 for(const source of ["kg","wy"] as const){
  const a=session(source),b=session(source);
  const fake:typeof fetch=async(input,init)=>{
   const url=new URL(String(input));const path=url.pathname;
   assert.ok(url.searchParams.get("pisa_login_nonce"));
   assert.ok(url.searchParams.get("timestamp"));
   assert.equal(new Headers(init?.headers).get("x-apicache-bypass"), "1");
   if(path.endsWith("/key"))return reply(source==="kg"?{status:1,data:{qrcode:"fixture-key"}}:{code:200,data:{unikey:"fixture-key"}},["device=fixture; Path=/"]);
   assert.equal(new Headers(init?.headers).get("Cookie"),"device=fixture");
   assert.equal(url.searchParams.get("key"),"fixture-key");
   if(path.endsWith("/create"))return reply({code:200,data:source==="kg"?{base64:png}:{qrimg:png}});
   return reply(source==="kg"?{status:1,data:{status:2}}:{code:802,cookie:""});
  };
  await createQr(a,fake);assert.equal(a.state,"WAIT_SCAN");assert.equal(a.image,png);assert.equal(b.jar.size,0);
  await pollQr(a,fake);assert.equal(a.state,"WAIT_CONFIRM");
 }
});
test("QQ 结构化凭据只保留于服务端并完成状态校验",async()=>{
 const a=session("qq");const fake:typeof fetch=async(input,init)=>{
 const path=new URL(String(input)).pathname;
 if(path==="/login/qrcode/qq")return reply({code:0,data:{identifier:"fixture-key",img:png}});
 if(path.endsWith("/status"))return reply({code:0,data:{event:0,done:true,credential:{musicid:12345,musickey:"fixture-key-value",loginType:2}}});
 assert.match(new Headers(init?.headers).get("Cookie")||"",/musicid=12345/);return reply({code:0,data:false});
 };
 await createQr(a,fake);await pollQr(a,fake);assert.equal(a.state,"AUTHORIZED");assert.equal(a.key,undefined);assert.equal(a.image,undefined);assert.equal(a.account,"12345");assert.equal(a.jar.get("login_type"),"1");
 const wx=session("qq");qqCredential(wx,{musicid:12345,musickey:"W_Xfixture"});assert.equal(wx.jar.get("login_type"),"2");
});
test("Set-Cookie 更新不混入属性，过期删除",()=>{
 const a=session("kg");
 captureSetCookies(a,["token=fixture=a; Path=/; HttpOnly","device=abc; Path=/", "vip_token=; Path=/"]);
 assert.equal(cookieHeader(a),"token=fixture=a; device=abc; vip_token=");
 captureSetCookies(a,["token=; Max-Age=0","device=new; Max-Age=bad; Expires=Wed, 21 Oct 2015 07:28:00 GMT"]);
 assert.equal(cookieHeader(a),"vip_token=");
});

test("酷狗扫码和短信保留设备及未知 Cookie，登录响应头覆盖 JSON 中的同名值", async () => {
  for (const method of ["qr", "sms"] as const) {
    const target = session("kg");
    const fake: typeof fetch = async (input, init) => {
      const path = new URL(String(input)).pathname;
      if (path === "/login/qr/key" || path === "/captcha/sent") {
        return reply({ status: 1, data: { qrcode: "fixture-key" } }, [
          "KUGOU_API_GUID=device; Path=/", "old_challenge=obsolete; Path=/",
        ]);
      }
      if (path === "/login/qr/create") return reply({ code: 200, data: { base64: png } });
      if (path === "/login/qr/check" || path === "/login/cellphone") {
        return reply({
          status: 1, error_code: 0, cookie: "extra_body=x=y; Path=/; blank=",
          data: { status: 4, token: "body-token", userid: 12, t1: "known-body-field", nickname: "fixture" },
        }, [
          "token=header-token; Path=/; HttpOnly", "userid=12; Path=/", "extra_header=a=b; Path=/",
          "old_challenge=; Max-Age=0; Path=/",
        ]);
      }
      assert.equal(path, "/user/vip/detail");
      const cookie = new Headers(init?.headers).get("Cookie") ?? "";
      assert.match(cookie, /token=header-token(?:;|$)/);
      assert.match(cookie, /extra_body=x=y(?:;|$)/);
      return reply({ status: 1, data: { userid: 12 } }, ["checked=1; Path=/"]);
    };
    if (method === "qr") {
      await createQr(target, fake);
      await pollQr(target, fake);
    } else {
      await sendSms(target, "13800000000", fake);
      await verifySms(target, "0001", fake);
    }
    assert.equal(target.state, "AUTHORIZED");
    assert.deepEqual(Object.fromEntries(target.jar), {
      KUGOU_API_GUID: "device", token: "header-token", userid: "12", t1: "known-body-field",
      extra_body: "x=y", blank: "", extra_header: "a=b", checked: "1",
    });
  }
});

test("网关登录请求签名覆盖查询及 POST 正文，且每次请求重新签名", async () => {
  const a = session("kg");
  a.base = new URL("https://gateway.example.invalid/music-service/kg/");
  a.signing = { secret: "fixture-signing-key", as: "fixture" };
  const nonces = new Set<string>();
  const fake: typeof fetch = async (input, init) => {
    const url = new URL(String(input)), h = new Headers(init?.headers);
    assert.equal(url.searchParams.has("res-dec"), false);
    assert.equal(h.get("res-dec"), "1");
    assert.equal(h.get("x-apicache-bypass"), "1");
    assert.ok(h.get("s")); assert.ok(h.get("t")); assert.ok(h.get("n"));
    nonces.add(h.get("n")!);
    if (url.pathname.endsWith("/key")) return reply({status:1,data:{qrcode:"fixture-key"}});
    if (url.pathname.endsWith("/create")) {
      assert.equal(url.searchParams.get("key"), "fixture-key");
      return reply({code:200,data:{base64:png}});
    }
    if (url.pathname.endsWith("/captcha/sent")) {
      assert.equal(init?.method, "POST");
      assert.equal(init?.body, JSON.stringify({mobile:"13800000000"}));
      return reply({status:1});
    }
    return reply({status:1,data:{status:1}});
  };
  await createQr(a, fake); await pollQr(a, fake);

  await sendSms(a, "13800000000", fake);
  assert.equal(nonces.size, 4);
});
test("直连不发送网关签名，上游 401 仅返回安全的阶段与状态", async () => {
  const a = session("kg");
  await assert.rejects(createQr(a, async (_input, init) => {
    const h = new Headers(init?.headers);
    for (const key of ["s","t","n","res-dec"]) assert.equal(h.has(key), false);
    return new Response("fixture-private-upstream-body", {status:401});
  }), error => {
    assert.ok(error instanceof Error);
    assert.match(error.message, /login\/qr\/key.*HTTP 401/);
    assert.doesNotMatch(error.message, /fixture-private-upstream-body/);
    return true;
  });
});

test("KG 短信 34175 进入 SELECT_ACCOUNT，选定 userid 后完成授权并清零敏感字段", async () => {
  const s = session("kg");
  const fake: typeof fetch = async (input, init) => {
    const path = new URL(String(input)).pathname;
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (path === "/captcha/sent") return reply({ status: 1, error_code: 0 });
    if (path === "/login/cellphone") {
      if (!body.userid) {
        return reply({
          status: 0,
          error_code: 34175,
          data: { userid_list: [{ userid: 201, nickname: "A号" }, { userid: "202", nickname: "B号" }, { userid: "bad" }] },
        });
      }
      assert.equal(body.userid, "202");
      return reply({ status: 1, error_code: 0, data: { userid: 202, token: "tok202", t1: "x" } });
    }
    return reply({ status: 1, error_code: 0, data: { userid: 202 } });
  };
  await sendSms(s, "13800000000", fake);
  await verifySms(s, "654321", fake);
  assert.equal(s.state, "SELECT_ACCOUNT");
  assert.deepEqual(s.candidates, [{ userid: "201", nickname: "A号" }, { userid: "202", nickname: "B号" }]);
  await verifySms(s, s.lastCode!, fake, "202");
  assert.equal(s.state, "AUTHORIZED");
  assert.equal(s.account, "202");
  assert.equal(s.lastCode, undefined);
  assert.equal(s.candidates, undefined);
  assert.equal(s.phone, undefined);
});
