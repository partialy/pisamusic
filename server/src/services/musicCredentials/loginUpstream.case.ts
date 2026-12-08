import { test } from "node:test";
import assert from "node:assert/strict";
import { createQr, pollQr, sendSms, captureSetCookies, cookieHeader, qqCredential, type UpstreamSession, type LoginSource } from "./loginUpstream";
const session=(source:LoginSource):UpstreamSession=>({source,base:new URL("https://example.invalid/"),jar:new Map(),state:"READY"});
const png="data:image/png;base64,AA==";
function reply(body:unknown,cookies:string[]=[]){const h=new Headers({"Content-Type":"application/json"});for(const c of cookies)h.append("Set-Cookie",c);return new Response(JSON.stringify(body),{headers:h})}
test("KG/WY QR 创建、轮询、隔离及状态映射",async()=>{
 for(const source of ["kg","wy"] as const){
  const a=session(source),b=session(source);
  const fake:typeof fetch=async(input,init)=>{
   const url=new URL(String(input));const path=url.pathname;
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
 const a=session("kg");captureSetCookies(a,["token=fixture=a; Path=/; HttpOnly","device=abc; Path=/"]);assert.equal(cookieHeader(a),"token=fixture=a; device=abc");captureSetCookies(a,["token=; Max-Age=0"]);assert.equal(cookieHeader(a),"device=abc");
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
