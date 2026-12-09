import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {once} from "node:events";
import {createServer} from "node:http";
import express from "express";
import jwt from "jsonwebtoken";
import {initializeDatabase} from "../../db/appDb";
import {upsertAdminUser} from "../../db/admin/adminUserStore";
import {readInstallation} from "../../db/installationStore";
import {getAdminJwtSecret,requireAdminJwt} from "../../middleware/requireAdminJwt";
import {adminUsersRouter} from "../../routes/adminUsers";
import {BenefitGrantWorker} from "./worker";
test("Admin 权益 HTTP：鉴权、能力目录、预览、提交、进度及标准分页",async()=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-benefit-http-"));
 process.env.DB_TYPE="SQLITE";process.env.PISA_APP_DB_PATH=path.join(root,"fixture.db");
 const db=await initializeDatabase();
 const worker=new BenefitGrantWorker(db);
 const app=express();app.use(express.json());app.use("/api/admin/users",requireAdminJwt,adminUsersRouter);
 const server=createServer(app);server.listen(0,"127.0.0.1");
 try{
 await once(server,"listening");const a=server.address();assert.ok(a&&typeof a!=="string");
 await db.execute("UPDATE app_installation SET initialized_at=? WHERE id=1",[Date.now()]);
 await upsertAdminUser({username:"test-admin",passwordHash:"unused"});
 const installation=await readInstallation(db);
 const token=jwt.sign({sub:"test-admin",installationId:installation?.installation_id},getAdminJwtSecret());
 await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES('u1','u1@example.invalid','u1','hash','','default',1,1)");
 const base="http://127.0.0.1:"+a.port+"/api/admin/users/benefits";
 async function call(route:string,body?:unknown,authed=true){
 const res=await fetch(base+route,{method:body===undefined?"GET":"POST",headers:{"content-type":"application/json",...(authed?{authorization:"Bearer "+token}:{})},body:body===undefined?undefined:JSON.stringify(body)});
 return {status:res.status,cache:res.headers.get("cache-control"),body:await res.json()};
 }
 assert.equal((await call("/types",undefined,false)).status,401);
 const types=await call("/types");assert.equal(types.status,200);assert.equal(types.cache,"private, no-store");assert.equal(types.body.data.find((x:{type:string})=>x.type==="notification").enabled,false);
 const input={userIds:["u1"],benefits:[{type:"extra_downloads",amount:7}],remark:"HTTP 测试"};
 assert.equal((await call("/preview",{...input,remark:""})).status,400);
 const preview=await call("/preview",input);assert.equal(preview.body.success,true);
 const request={...input,requestId:preview.body.data.requestId,previewToken:preview.body.data.previewToken};
 const created=await call("/batches",request);assert.equal(created.body.data.status,"pending");
 assert.equal((await call("/batches",request)).body.data.id,created.body.data.id);
 assert.equal((await call("/batches",{...request,remark:"other"})).status,409);
 worker.start();
 const id=created.body.data.id;
 let detail=await call("/batches/"+id);
 for(let i=0;i<100&&detail.body.data.status!=="succeeded";i++){await new Promise(r=>setTimeout(r,50));detail=await call("/batches/"+id);}
 assert.equal(detail.body.data.status,"succeeded");
 const list=await call("/batches?offset=0&limit=1");
 assert.deepEqual(Object.keys(list.body.data).sort(),["hasMore","limit","list","offset","total"]);
 assert.equal(list.body.data.total,1);
 const records=await call("/batches/"+id+"/records");assert.equal(records.body.data.list[0].result.extra_downloads.amount,7);
 assert.equal((await call("/records/"+records.body.data.list[0].id)).body.data.userId,"u1");
 assert.equal((await call("/summary")).body.data.extraDownloadTotal,7);
 assert.equal((await call("/batches/"+id+"/retry",{})).status,409);
 assert.equal((await call("/batches/unknown")).status,404);
 }finally{
 await worker.stop();await new Promise<void>(resolve=>server.close(()=>resolve()));await db.close();fs.rmSync(root,{recursive:true,force:true});
 }
});
