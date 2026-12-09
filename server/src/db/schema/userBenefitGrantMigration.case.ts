import test from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {createHash} from "node:crypto";
import {CREATE_SQL,initializeDatabase} from "../appDb";
import {MYSQL_TABLES_V34,MYSQL_TABLES_V35,MYSQL_TABLES} from "./mysql/tables";
import {MYSQL_ARCHIVE_TABLES,SCHEMA_VERSION,validateRecoveryTable} from "./runner";
import {userBenefitGrantTables} from "./userBenefitGrantSchema";
import type {DbClient} from "../core/types";
test("SQLite v35 原账本保留并增量建立 v36 权益表",async()=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-benefit-migration-"));
 const file=path.join(root,"fixture.db");
 process.env.DB_TYPE="SQLITE";process.env.PISA_APP_DB_PATH=file;
 const raw=new DatabaseSync(file);
 raw.exec(CREATE_SQL);
 raw.exec("DROP TABLE user_benefit_grant_records; DROP TABLE user_benefit_grant_batches;");
 raw.exec("CREATE TABLE IF NOT EXISTS schema_migrations(version INTEGER PRIMARY KEY,fingerprint TEXT NOT NULL,status TEXT NOT NULL,started_at INTEGER NOT NULL,completed_at INTEGER)");
 const fingerprint=createHash("sha256").update(JSON.stringify({tables:MYSQL_TABLES_V35,archives:MYSQL_ARCHIVE_TABLES})).digest("hex");
 raw.prepare("INSERT INTO schema_migrations VALUES(35,?,'applied',1,1)").run(fingerprint);
 raw.exec("INSERT INTO song_download_extra_logs VALUES ('legacy','user','legacy-user',10,10,'register_gift','legacy-user','',1)");
 raw.close();
 const db=await initializeDatabase();
 try{
 assert.equal(SCHEMA_VERSION,37);
 assert.equal((await db.queryOne<{version:number}>("SELECT MAX(version) version FROM schema_migrations"))?.version,SCHEMA_VERSION);
 assert.equal((await db.queryOne<{delta:number}>("SELECT delta FROM song_download_extra_logs WHERE id='legacy'"))?.delta,10);
 for(const table of userBenefitGrantTables){assert.ok(await db.queryOne("SELECT name FROM sqlite_master WHERE type='table' AND name=?",[table.name]));assert.equal((await db.queryOne<{n:number}>("SELECT COUNT(*) n FROM "+table.name))?.n,0);}
 }finally{await db.close();fs.rmSync(root,{recursive:true,force:true});}
});
test("v34/v35 描述符冻结，v36 MySQL DDL 通过恢复校验",async()=>{
 assert.equal(MYSQL_TABLES_V34.some(t=>t.name==="song_download_extra_log_meta"),false);
 assert.equal(MYSQL_TABLES_V35.some(t=>t.name==="song_download_extra_log_meta"),true);
 for(const table of userBenefitGrantTables){
 assert.equal(MYSQL_TABLES_V35.some(t=>t.name===table.name),false);assert.equal(MYSQL_TABLES.some(t=>t.name===table.name),true);
 const definitions=[...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)];
 const indexRows=definitions.flatMap(m=>[...m[4].matchAll(/`([^`]+)`/g)].map((c,i)=>({name:m[1]==="PRIMARY KEY"?"PRIMARY":m[2]??m[3],column:c[1],position:i+1,nonUnique:/^(PRIMARY|UNIQUE)/.test(m[1])?0:1,prefix:null})));
 const fake={query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?table.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:c.nullable?"YES":"NO",extra:""})):indexRows,queryOne:async()=>({engine:"InnoDB"})} as unknown as DbClient;
 await validateRecoveryTable(fake,table.name,table.createSql);
 }
});
