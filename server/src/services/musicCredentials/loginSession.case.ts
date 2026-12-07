import { test } from "node:test";
import assert from "node:assert/strict";
import { startLogin, getLogin, cancelLogin, loginOwner } from "./loginSession";
test("登录会话只暴露白名单 DTO，隔离管理员，取消后不可续接",async()=>{
 const original=globalThis.fetch;

 globalThis.fetch=async(input)=>{
  const p=new URL(String(input)).pathname;
  if(p.endsWith("/key"))return new Response(JSON.stringify({status:1,data:{qrcode:"private-key"}}),{headers:{"Set-Cookie":"device=private-value; Path=/"}});
  if(p.endsWith("/create"))return Response.json({code:200,data:{base64:"data:image/png;base64,AA=="}});
  return Response.json({status:1,data:{status:1}});
 };
 const owner=loginOwner("test-admin","Bearer fixture");
 try{
  const result=await startLogin(owner,{source:"kg",method:"qr"},async()=>({baseUrl:"http://127.0.0.1:13100/",sms:false}));
  assert.equal(result.state,"WAIT_SCAN");
  assert.doesNotMatch(JSON.stringify(result),/private-key|private-value|cookie|credential/i);
  await assert.rejects(getLogin(loginOwner("test-admin","Bearer another"),result.sessionId),/不存在/);
  assert.equal((await getLogin(owner,result.sessionId)).state,"WAIT_SCAN");
  assert.equal(cancelLogin(owner,result.sessionId).canceled,true);
  await assert.rejects(getLogin(owner,result.sessionId),/不存在/);
 }finally{globalThis.fetch=original;}
});
