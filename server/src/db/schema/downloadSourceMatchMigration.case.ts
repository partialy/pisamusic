import test from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { createHash } from "node:crypto";
import { CREATE_SQL, initializeDatabase } from "../appDb";
import { MYSQL_TABLES_V38, MYSQL_TABLES } from "./mysql/tables";
import { MYSQL_ARCHIVE_TABLES, SCHEMA_VERSION, validateRecoveryTable } from "./runner";
import { downloadSourceMatchTable } from "./downloadSourceMatchSchema";
import type { DbClient } from "../core/types";

test("SQLite v38 增量建立下载匹配缓存，不改历史授权", async () => {
  const root=mkdtempSync(path.join(tmpdir(),"pisa-download-match-"));
  const file=path.join(root,"fixture.db");
  process.env.DB_TYPE="SQLITE";process.env.PISA_APP_DB_PATH=file;
  const raw=new DatabaseSync(file);
  raw.exec(CREATE_SQL);
  raw.exec("DROP TABLE download_source_match_cache");
  raw.exec("CREATE TABLE IF NOT EXISTS schema_migrations(version INTEGER PRIMARY KEY,fingerprint TEXT NOT NULL,status TEXT NOT NULL,started_at INTEGER NOT NULL,completed_at INTEGER)");
  const fingerprint=createHash("sha256").update(JSON.stringify({tables:MYSQL_TABLES_V38,archives:MYSQL_ARCHIVE_TABLES})).digest("hex");
  raw.prepare("INSERT INTO schema_migrations VALUES(38,?,'applied',1,1)").run(fingerprint);
  raw.prepare("INSERT INTO music_download_plans(plan_key,manifest_json,issued_json,created_at) VALUES(?,?,?,?)").run("a".repeat(64),"{}","{}",1);
  raw.close();
  const db=await initializeDatabase();
  try {
    assert.equal((await db.queryOne<{version:number}>("SELECT MAX(version) version FROM schema_migrations"))?.version,SCHEMA_VERSION);
    assert.ok(await db.queryOne("SELECT name FROM sqlite_master WHERE type='table' AND name='download_source_match_cache'"));
    assert.ok(await db.queryOne("SELECT plan_key FROM music_download_plans WHERE plan_key=?",["a".repeat(64)]));
  } finally {await db.close();rmSync(root,{recursive:true,force:true});}
});

test("MySQL v38 描述符冻结且 v39 缓存 DDL 通过恢复校验",async()=>{
  const table=downloadSourceMatchTable;
  assert.ok(!MYSQL_TABLES_V38.some(t=>t.name===table.name));
  assert.ok(MYSQL_TABLES.some(t=>t.name===table.name));
  const indexes=[{name:"PRIMARY",column:"cache_key",position:1,nonUnique:0,prefix:null},{name:"idx_dsm_expiry",column:"expires_at",position:1,nonUnique:1,prefix:null}];
  const fake={query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?table.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:"NO",extra:""})):indexes,queryOne:async()=>({engine:"InnoDB"})} as unknown as DbClient;
  await validateRecoveryTable(fake,table.name,table.createSql);
});
