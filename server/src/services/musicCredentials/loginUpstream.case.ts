import { test } from "node:test";
import assert from "node:assert/strict";
import { createQr, pollQr, captureSetCookies, cookieHeader, qqCredential, type UpstreamSession, type LoginSource } from "./loginUpstream";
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
