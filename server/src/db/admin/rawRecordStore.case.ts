import assert from "node:assert/strict";
import test from "node:test";
import {openSqliteClient} from "../core/sqliteClient";
import type {DbTransaction} from "../core/types";
import {queryRawRecord} from "../../services/rawRecord/rawRecordService";
import {readRawColumns,readRawRow} from "./rawRecordStore";
import type {RawEntity} from "../../types/rawRecord";

test("SQLite 四张表：真实字段、原始状态、未知列、敏感投影及精确整数",async()=>{
 const db=openSqliteClient(":memory:");
 try{
  await db.execute("CREATE TABLE users(id TEXT PRIMARY KEY,username TEXT,display_name TEXT,password_hash TEXT,vip_enabled INTEGER,sync_version INTEGER,phone TEXT,bio TEXT,account_status TEXT,ban_expires_at INTEGER,unknown_credential TEXT,username_lower TEXT GENERATED ALWAYS AS (lower(username)) STORED)");
  await db.execute("INSERT INTO users(id,username,display_name,password_hash,vip_enabled,sync_version,phone,bio,account_status,ban_expires_at,unknown_credential) VALUES(?,?,?,?,?,9223372036854775807,?,?,?,?,?)",["shared","Example","中文","private-hash",0,null,"","banned",1,"private-new-field"]);
  await db.execute("CREATE TABLE device_info(id TEXT PRIMARY KEY,fingerprint TEXT,device_name TEXT,locked INTEGER,extra_info TEXT)");
  await db.execute("INSERT INTO device_info VALUES(?,?,?,?,?)",["shared","android-fp","Android",0,JSON.stringify({manufacturer:"Demo",cpuAbi:"arm64-v8a",authToken:"private-token",unknown:"private-extra"})]);
  await db.execute("CREATE TABLE desktop_device_info(id TEXT PRIMARY KEY,fingerprint TEXT,hostname TEXT,extra_info TEXT)");
  await db.execute("INSERT INTO desktop_device_info VALUES(?,?,?,?)",["shared","pc-fp","Desktop",'{"cpus":8,"totalMemory":1234}']);
  await db.execute("CREATE TABLE verification_code_records(id TEXT PRIMARY KEY,code TEXT,status TEXT,purpose TEXT,expires_at INTEGER,error_message TEXT)");
  await db.execute("INSERT INTO verification_code_records VALUES(?,?,?,?,?,?)",["shared","654321","sent","reset_password",1,"provider echoed 654321"]);
  const user=await queryRawRecord(db,"user","shared");assert.ok(user);
  const field=(name:string)=>user.fields.find(f=>f.name===name)!;
  assert.equal(user.fields.length,12);
  assert.equal(field("username_lower").value,"example");
  assert.equal(field("vip_enabled").value,0);
  assert.equal(field("sync_version").value,"9223372036854775807");
  assert.equal(field("sync_version").valueEncoding,"decimal-string");
  assert.equal(field("phone").value,null);assert.equal(field("bio").value,"");
  assert.equal(field("account_status").value,"banned");
  for(const name of ["password_hash","unknown_credential"]){assert.equal(field(name).visibility,"hidden");assert.equal("value" in field(name),false);}
  assert.equal(JSON.stringify(user).includes("private-hash"),false);
  assert.equal(JSON.stringify(user).includes("private-new-field"),false);
  const android=await queryRawRecord(db,"android-device","shared");const desktop=await queryRawRecord(db,"desktop-device","shared");
  assert.ok(android&&desktop);
  assert.equal(android.fields.find(f=>f.name==="fingerprint")?.value,"android-fp");
  assert.equal(desktop.fields.find(f=>f.name==="fingerprint")?.value,"pc-fp");
  const extra=android.fields.find(f=>f.name==="extra_info")!;
  assert.equal(extra.visibility,"masked");assert.deepEqual(JSON.parse(String(extra.value)),{manufacturer:"Demo",cpuAbi:"arm64-v8a"});
  assert.equal(desktop.fields.find(f=>f.name==="extra_info")?.value,'{"cpus":8,"totalMemory":1234}');
  const verification=await queryRawRecord(db,"verification-code","shared");assert.ok(verification);
  assert.equal(verification.fields.find(f=>f.name==="status")?.value,"sent");
  assert.equal(verification.fields.find(f=>f.name==="purpose")?.value,"reset_password");
  assert.equal(verification.fields.find(f=>f.name==="error_message")?.visibility,"hidden");
  assert.equal(JSON.stringify(verification).includes("654321"),false);
  const cols=await readRawColumns(db,"user");
  let sql="";const spy:DbTransaction={dialect:"sqlite",query:db.query.bind(db),execute:db.execute.bind(db),queryOne:async<T>(statement:string,params=[])=>{sql=statement;return db.queryOne<T>(statement,params);}};
  await readRawRow(spy,"user","shared",cols);assert.doesNotMatch(sql,/password_hash|unknown_credential|SELECT \*/i);
  await db.execute("ALTER TABLE users ADD COLUMN newly_added TEXT DEFAULT 'new-private-value'");
  const fresh=await queryRawRecord(db,"user","shared");assert.equal(fresh?.fields.find(f=>f.name==="newly_added")?.visibility,"hidden");
  assert.equal(JSON.stringify(fresh).includes("new-private-value"),false);
  for(const entity of ["user","android-device","desktop-device","verification-code"] as RawEntity[])assert.equal(await queryRawRecord(db,entity,"missing"),null);
  assert.equal(await queryRawRecord(db,"user","shared' OR 1=1 --"),null);
 }finally{await db.close();}
});

test("MySQL 5.7 查询契约：元数据作用域、生成列、参数化及精确投影",async()=>{
 const calls:Array<{sql:string;params:readonly unknown[]}>=[];
 const db:DbTransaction={
  dialect:"mysql",execute:async()=>{throw Error("禁止写入");},
  query:async<T>(sql:string,params=[])=>{calls.push({sql,params});return [{name:"id",type:"varchar(191)"},{name:"username_lower",type:"varchar(191)"},{name:"sync_version",type:"bigint(20)"},{name:"password_hash",type:"longtext"},{name:"future_secret",type:"text"}] as T[];},
  queryOne:async<T>(sql:string,params=[])=>{calls.push({sql,params});return {id:"u1",username_lower:"demo",sync_version:"9007199254740993"} as T;}
 };
 const result=await queryRawRecord(db,"user","u1");assert.ok(result);
 assert.match(calls[0]!.sql,/TABLE_SCHEMA=DATABASE\(\).*TABLE_NAME=\?/);assert.deepEqual(calls[0]!.params,["users"]);
 assert.match(calls[1]!.sql,/CAST\(`sync_version` AS CHAR\)/);assert.doesNotMatch(calls[1]!.sql,/password_hash|future_secret/);
 assert.deepEqual(calls[1]!.params,["u1"]);assert.equal(result.fields.find(f=>f.name==="sync_version")?.value,"9007199254740993");
});

test("V2 非 id 主键和敏感 JSON 不进入 SQL 投影",async()=>{
 const db=openSqliteClient(":memory:");
 try{
  await db.execute("CREATE TABLE app_share_visits(event_id TEXT PRIMARY KEY,share_record_id TEXT,code TEXT,received_at INTEGER,user_agent TEXT,future_secret TEXT)");
  await db.execute("INSERT INTO app_share_visits VALUES(?,?,?,?,?,?)",["evt-1","share-1","private-code",123,"private-agent","private-future"]);
  const record=await queryRawRecord(db,"app-share-visit","evt-1");
  assert.ok(record);assert.equal(record.primaryKey,"event_id");
  assert.equal(record.fields.find(f=>f.name==="share_record_id")?.value,"share-1");
  for(const name of ["code","user_agent","future_secret"]){
   const field:import("../../types/rawRecord").RawField=record.fields.find(f=>f.name===name)!;
   assert.equal(field.visibility,"hidden");assert.equal("value" in field,false);
  }
  let sql="";const spy:DbTransaction={dialect:"sqlite",query:db.query.bind(db),execute:db.execute.bind(db),queryOne:async<T>(statement:string,params=[])=>{sql=statement;return db.queryOne<T>(statement,params);}};
  await readRawRow(spy,"app-share-visit","evt-1",await readRawColumns(db,"app-share-visit"));
  assert.match(sql,/WHERE `event_id`=\?/);assert.doesNotMatch(sql,/private|user_agent|future_secret|`code`|SELECT \*/i);
 }finally{await db.close();}
});

test("音源凭据仅返回安全账号元数据，不查询加密 Cookie 或账号指纹",async()=>{
 const db=openSqliteClient(":memory:");
 try{
  await db.execute("CREATE TABLE music_source_credentials(id TEXT PRIMARY KEY,source TEXT,name TEXT,cookie_encrypted TEXT,account_fingerprint TEXT,request_count INTEGER)");
  await db.execute("INSERT INTO music_source_credentials VALUES(?,?,?,?,?,?)",["demo-account","kg","测试账号","synthetic-encrypted","synthetic-fingerprint",7]);
  const row=await queryRawRecord(db,"music-credential","demo-account");
  assert.ok(row);
  assert.equal(row.fields.find(f=>f.name==="request_count")?.value,7);
  for(const name of ["cookie_encrypted","account_fingerprint"]){
   const field:import("../../types/rawRecord").RawField=row.fields.find(f=>f.name===name)!;
   assert.equal(field.visibility,"hidden");assert.equal("value" in field,false);
  }
  let sql="";const spy:DbTransaction={dialect:"sqlite",query:db.query.bind(db),execute:db.execute.bind(db),queryOne:async<T>(statement:string,params=[])=>{sql=statement;return db.queryOne<T>(statement,params);}};
  await readRawRow(spy,"music-credential","demo-account",await readRawColumns(db,"music-credential"));
  assert.doesNotMatch(sql,/cookie_encrypted|account_fingerprint|SELECT \*/i);
 }finally{await db.close();}
});
