import assert from "node:assert/strict";
import test from "node:test";
import express from "express";
import bcrypt from "bcryptjs";
import { once } from "node:events";
import { mkdtempSync,rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";

test("Admin 登录审计：成功/失败/无效参数、IP、分页、鉴权、无敏感凭据和回收",async()=>{
  const dir=mkdtempSync(path.join(tmpdir(),"pisa-admin-login-"));
  process.env.DB_TYPE="SQLITE";
  process.env.PISA_APP_DB_PATH=path.join(dir,"test.db");
  const {initializeDatabase}=await import("../../db/appDb.js");
  const {adminLoginRouter}=await import("./adminLoginRouter.js");
  const {adminSystemLogsRouter}=await import("./adminSystemLogsRouter.js");
  const {requireAdminJwt}=await import("../../middleware/requireAdminJwt.js");
  const {queryRawRecord}=await import("../../services/rawRecord/rawRecordService.js");
  const {cleanupAuthGuardHistory}=await import("../../services/authGuardCleanup.js");
  const db=await initializeDatabase();
  const password="fixture-only-password";
  const hash=bcrypt.hashSync(password,4);
  await db.execute("UPDATE app_installation SET initialized_at=?,transfer_status='ready' WHERE id=1",[Date.now()]);
  await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)",["audit-admin",hash,Date.now()]);
  const app=express();app.set("trust proxy",1);app.use(express.json());
  app.use("/login",adminLoginRouter);app.use("/logs",requireAdminJwt,adminSystemLogsRouter);
  const server=app.listen(0,"127.0.0.1");await once(server,"listening");
  const addr=server.address();assert.ok(addr&&typeof addr!=="string");
  const base="http://127.0.0.1:"+addr.port;
  const login=(body:object)=>fetch(base+"/login",{method:"POST",headers:{"content-type":"application/json","user-agent":"Audit Fixture Browser","x-forwarded-for":"203.0.113.20"},body:JSON.stringify(body)});
  try {
    assert.equal((await login({username:"audit-admin"})).status,400);
    assert.equal((await login({username:"audit-admin",password:"fixture-wrong-password"})).status,401);
    assert.equal((await login({username:"unknown-admin",password})).status,401);
    const success=await login({username:"audit-admin",password});
    assert.equal(success.status,200);const {data:{token}}=await success.json() as {data:{token:string}};
    assert.equal((await fetch(base+"/logs/login")).status,401);
    const headers={authorization:"Bearer "+token};
    const response=await fetch(base+"/logs/login?username=audit-admin&limit=2",{headers});
    assert.equal(response.status,200);assert.match(response.headers.get("cache-control")??"",/no-store/);
    const payload=await response.json() as {data:{list:Array<{id:string;outcome:string;clientIp:string;peerIp:string;userAgent:string}>;total:number;hasMore:boolean}};
    assert.equal(payload.data.total,3);assert.equal(payload.data.list.length,2);assert.equal(payload.data.hasMore,true);
    assert.equal(payload.data.list[0].outcome,"success");assert.equal(payload.data.list[0].clientIp,"203.0.113.20");
    assert.equal(payload.data.list[0].peerIp,"127.0.0.1");assert.equal(payload.data.list[0].userAgent,"Audit Fixture Browser");
    const failed=await (await fetch(base+"/logs/login?outcome=failure&ip=203.0.113.20",{headers})).json() as {data:{total:number}};
    assert.equal(failed.data.total,3);
    const raw=await queryRawRecord(db,"admin-login-audit",payload.data.list[0].id);assert.ok(raw);
    const serialized=JSON.stringify(await db.query("SELECT * FROM admin_login_audit_logs"));
    for(const secret of [password,hash,token,"fixture-wrong-password"])assert.equal(serialized.includes(secret),false);
    await db.execute("UPDATE admin_login_audit_logs SET created_at=? WHERE id=?",[Date.now()-91*86400000,payload.data.list[0].id]);
    await cleanupAuthGuardHistory();
    assert.equal((await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM admin_login_audit_logs"))?.total,3);
  }finally{
    await new Promise<void>(resolve=>server.close(()=>resolve()));await db.close();rmSync(dir,{recursive:true,force:true});
  }
});
