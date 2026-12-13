import assert from "node:assert/strict";
import test from "node:test";
import express from "express";
import jwt from "jsonwebtoken";
import {once} from "node:events";
import {mkdtempSync,rmSync} from "node:fs";
import {tmpdir} from "node:os";
import path from "node:path";

test("原始记录 HTTP：真实管理员鉴权、加密、白名单、404、审计和 no-store",async()=>{
 const dir=mkdtempSync(path.join(tmpdir(),"pisa-raw-records-"));
 process.env.DB_TYPE="SQLITE";
 process.env.PISA_APP_DB_PATH=path.join(dir,"test.db");
 const {initializeDatabase}=await import("../db/appDb.js");
 const {readInstallation}=await import("../db/installationStore.js");
 const {getAdminJwtSecret,requireAdminJwt}=await import("../middleware/requireAdminJwt.js");
 const {getUserJwtSecret}=await import("../middleware/requireUserJwt.js");
 const {encryptionMiddleware,setPlaintextPaths}=await import("../middleware/encryption.js");
 const {decrypt,randomFullKey}=await import("../crypto/aesGcm.js");
 const {adminRawRecordsRouter,rawRecordNoStore}=await import("./adminRawRecords.js");
 const db=await initializeDatabase();
 const {registry}=await import("../services/rawRecord/rawRecordRegistry.js");
 const {queryRawRecord}=await import("../services/rawRecord/rawRecordService.js");
 for(const [entity,definition] of Object.entries(registry)){
  const pk=definition.primaryKey??"id";
  const columns=await db.query<{name:string;pk:number}>("PRAGMA table_info("+definition.table+")");
  assert.deepEqual(columns.filter(c=>c.pk>0).map(c=>c.name),[pk],entity+" primary key");
  assert.equal(await queryRawRecord(db,entity as keyof typeof registry,"raw-v2-missing"),null,entity+" missing");
 }
 await db.execute("INSERT INTO cloud_music_tracks(uuid,title,created_at,updated_at) VALUES(?,?,?,?)",["raw-cloud","测试歌曲",1,1]);
 const cloud=await queryRawRecord(db,"cloud-track","raw-cloud");
 assert.equal(cloud?.primaryKey,"uuid");
 assert.equal(cloud?.fields.find(f=>f.name==="title")?.value,"测试歌曲");
 assert.equal(cloud?.fields.find(f=>f.name==="metadata_json")?.visibility,"visible");
 await db.execute("UPDATE app_installation SET initialized_at=?,transfer_status='ready' WHERE id=1",[Date.now()]);
 const installation=await readInstallation();assert.ok(installation);
 await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)",["raw-test-admin","fixture",1]);
 await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",["raw-user","raw@example.test","raw-user","not-for-response","","default",1,1]);
 const token=jwt.sign({sub:"raw-test-admin",installationId:installation.installation_id},getAdminJwtSecret(),{expiresIn:"1h"});
 const wrongInstallation=jwt.sign({sub:"raw-test-admin",installationId:"wrong"},getAdminJwtSecret(),{expiresIn:"1h"});
 const userToken=jwt.sign({sub:"raw-user",installationId:installation.installation_id},getUserJwtSecret(),{expiresIn:"1h"});
 const app=express();app.use(express.json());setPlaintextPaths([]);app.use(encryptionMiddleware());
 app.use("/api/admin/raw-records",rawRecordNoStore,requireAdminJwt,adminRawRecordsRouter);
 const server=app.listen(0,"127.0.0.1");await once(server,"listening");const address=server.address();assert.ok(address&&typeof address!=="string");
 const base="http://127.0.0.1:"+address.port+"/api/admin/raw-records/";
 const entries:string[]=[];const original=console.info;console.info=(value:unknown)=>{entries.push(String(value));};
 const request=async(suffix:string,auth?:string)=>{
  const r=await fetch(base+suffix,{headers:{"x-pm-random":randomFullKey(),"x-pm-enc-ver":"1",...(auth?{Authorization:"Bearer "+auth}:{})}});
  const body=await r.json() as {encData?:string};
  const data=body.encData?JSON.parse(decrypt(r.headers.get("x-pm-random")!,body.encData)):body;
  return {status:r.status,cache:r.headers.get("cache-control"),encrypted:!!body.encData,data};
 };
 try{
  for(const auth of [undefined,wrongInstallation,userToken]){const r=await request("user/raw-user",auth);assert.equal(r.status,401);assert.equal(r.cache,"no-store");}
  const r=await request("user/raw-user",token);assert.equal(r.status,200);assert.equal(r.cache,"no-store");assert.equal(r.encrypted,true);
  assert.equal(r.data.data.table,"users");assert.equal(r.data.data.fields.find((f:{name:string})=>f.name==="password_hash").value,undefined);
  assert.equal(JSON.stringify(r.data).includes("not-for-response"),false);
  const cloudResponse=await request("cloud-track/raw-cloud",token);
  assert.equal(cloudResponse.status,200);
  assert.equal(cloudResponse.data.data.primaryKey,"uuid");
  assert.equal(cloudResponse.data.data.fields.find((f:{name:string})=>f.name==="title").value,"测试歌曲");
  assert.equal((await request("user/missing",token)).status,404);
  for(const suffix of ["admin_users/raw-user","user/raw-user?sql=1","user/"+encodeURIComponent("raw-user' OR 1=1")])assert.equal((await request(suffix,token)).status,400);
  assert.ok(entries.some(s=>s.includes('"result":"success"')&&s.includes('"actor":"raw-test-admin"')));
  assert.ok(entries.some(s=>s.includes('"result":"not_found"')));assert.ok(entries.some(s=>s.includes('"result":"rejected"')));
  assert.equal(entries.some(s=>s.includes("not-for-response")||s.includes("raw@example.test")),false);
 }finally{
  console.info=original;await new Promise<void>(resolve=>server.close(()=>resolve()));await db.close();
  rmSync(dir,{recursive:true,force:true});
 }
});
