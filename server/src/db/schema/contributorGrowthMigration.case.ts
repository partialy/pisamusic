import test from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {createHash} from "node:crypto";
import {CREATE_SQL,initializeDatabase} from "../appDb";
import {MYSQL_TABLES_V36,MYSQL_TABLES} from "./mysql/tables";
import {MYSQL_ARCHIVE_TABLES,SCHEMA_VERSION,validateRecoveryTable} from "./runner";
import {contributorGrowthTables} from "./contributorGrowthSchema";
import {beijingDay,DAY_MS} from "../system/credentialContributionPolicyStore";
import {readContributorGrowth} from "../musicContributorGrowthStore";
import {getGrowthSettings,saveGrowthSettings,getGrowthAudit,getGrowthOverview,getGrowthLogs} from "../../services/musicCredentials/contributorGrowthAdminService";
import type {DbClient} from "../core/types";

test("V36 SQLite upgrade preserves historical reward ledger and initializes growth, admin changes are audited atomically",async()=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-growth-migration-")),file=path.join(root,"fixture.db");
 process.env.DB_TYPE="SQLITE";process.env.PISA_APP_DB_PATH=file;
 const now=Date.now(),user="legacy-u",credential="legacy-c",raw=new DatabaseSync(file);
 raw.exec(CREATE_SQL);
 for(const table of contributorGrowthTables)raw.exec("DROP TABLE "+table.name);
 raw.exec("CREATE TABLE IF NOT EXISTS schema_migrations(version INTEGER PRIMARY KEY,fingerprint TEXT NOT NULL,status TEXT NOT NULL,started_at INTEGER NOT NULL,completed_at INTEGER)");
 const fingerprint=createHash("sha256").update(JSON.stringify({tables:MYSQL_TABLES_V36,archives:MYSQL_ARCHIVE_TABLES})).digest("hex");
 raw.prepare("INSERT INTO schema_migrations VALUES(36,?,'applied',1,1)").run(fingerprint);
 raw.prepare("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)").run(user,"legacy@example.invalid",user,"hash","","default",now,now);
 raw.prepare("INSERT INTO music_contributors VALUES(?,?,?,?,?,?)").run(user,now,1,1,27,now);
 raw.prepare("INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)").run(credential,"kg","test","synthetic",1,"healthy",0,1,0,0,0,now,now,user,credential);
 for(const [day,count] of [[beijingDay(now-DAY_MS),150],[beijingDay(now),3]] as const)raw.prepare("INSERT INTO music_credential_daily_stats VALUES(?,?,?,?,?,?)").run(credential,day,user,"kg",count,now);
 raw.close();
 const db=await initializeDatabase();
 try{
  assert.equal(SCHEMA_VERSION,40);
  assert.equal((await db.queryOne<{version:number}>("SELECT MAX(version) version FROM schema_migrations"))?.version,SCHEMA_VERSION);
  assert.equal((await readContributorGrowth(db,user))?.growthValue,150);
  assert.equal((await readContributorGrowth(db,user))?.totalDownloadsEarned,27);
  const before=await getGrowthSettings();
  const after=await saveGrowthSettings({ratioBps:2500,levels:before.levels},"test-admin");
  assert.equal(after.currentRatioBps,10000);assert.equal(after.pendingRatioBps,2500);
  assert.equal((await getGrowthAudit({})).total,1);
  await assert.rejects(saveGrowthSettings({ratioBps:-1,levels:before.levels},"test-admin"));
  assert.equal((await getGrowthAudit({})).total,1);
  assert.equal((await getGrowthSettings()).pendingRatioBps,2500);
  assert.equal((await getGrowthOverview()).growthValue,150);
  assert.equal((await getGrowthOverview()).pendingGrowthValue,3);
  assert.equal((await getGrowthLogs({status:"pending",userId:user})).total,1);
 }finally{await db.close();fs.rmSync(root,{recursive:true,force:true});}
});

test("V36 descriptor excludes growth tables and V37 MySQL DDL matches recovery validation",async()=>{
 for(const table of contributorGrowthTables){
  assert.equal(MYSQL_TABLES_V36.some(t=>t.name===table.name),false);
  assert.equal(MYSQL_TABLES.some(t=>t.name===table.name),true);
  const definitions=[...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)];
  const indexRows=definitions.flatMap(m=>[...m[4].matchAll(/`([^`]+)`/g)].map((c,i)=>({name:m[1]==="PRIMARY KEY"?"PRIMARY":m[2]??m[3],column:c[1],position:i+1,nonUnique:/^(PRIMARY|UNIQUE)/.test(m[1])?0:1,prefix:null})));
  const fake={query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?table.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:c.nullable?"YES":"NO",extra:""})):indexRows,queryOne:async()=>({engine:"InnoDB"})} as unknown as DbClient;
  await validateRecoveryTable(fake,table.name,table.createSql);
 }
});

import { userDeviceAuditTables } from "./userDeviceAuditSchema";
import { MYSQL_TABLES_V37 } from "./mysql/tables";

test("V37 descriptor excludes account audit tables and V38 MySQL DDL matches recovery validation",async()=>{
 for(const table of userDeviceAuditTables){
  assert.equal(MYSQL_TABLES_V37.some(t=>t.name===table.name),false);
  assert.equal(MYSQL_TABLES.some(t=>t.name===table.name),true);
  const definitions=[...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)];
  const indexRows=definitions.flatMap(m=>[...m[4].matchAll(/`([^`]+)`/g)].map((c,i)=>({name:m[1]==="PRIMARY KEY"?"PRIMARY":m[2]??m[3],column:c[1],position:i+1,nonUnique:/^(PRIMARY|UNIQUE)/.test(m[1])?0:1,prefix:null})));
  const fake={query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?table.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:c.nullable?"YES":"NO",extra:""})):indexRows,queryOne:async()=>({engine:"InnoDB"})} as unknown as DbClient;
  await validateRecoveryTable(fake,table.name,table.createSql);
 }
});
