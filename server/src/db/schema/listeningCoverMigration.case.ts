import assert from "node:assert/strict";
import { test } from "node:test";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../core/sqliteClient";
import { MYSQL_TABLES, MYSQL_TABLES_V39 } from "./mysql/tables";
import { upgradeSqliteListeningCovers, listeningCoverTables } from "./listeningCoverMigration";
import { validateRecoveryTable } from "./runner";
import type { DbClient } from "../core/types";

test("旧听歌记录增量迁移保留统计并可重复运行", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec("CREATE TABLE listening_fragments (event_id TEXT PRIMARY KEY, payload_json TEXT); CREATE TABLE user_track_stats (song_id TEXT PRIMARY KEY, listened_ms INTEGER); INSERT INTO listening_fragments VALUES ('old','{}'); INSERT INTO user_track_stats VALUES ('song',60000)");
    await upgradeSqliteListeningCovers(db);
    await upgradeSqliteListeningCovers(db);
    const row = await db.queryOne<{listened_ms:number;cover_url:string|null;cover_updated_at:number|null}>("SELECT * FROM user_track_stats");
    assert.equal(row?.listened_ms,60000);
    assert.equal(row?.cover_url,null);
    assert.equal(row?.cover_updated_at,null);
    assert.equal((await db.queryOne<{payload_json:string}>("SELECT payload_json FROM listening_fragments"))?.payload_json,"{}");
  } finally { await db.close(); }
});

test("冻结 v39 指纹描述符，新 MySQL 列通过恢复校验", async () => {
  for (const name of listeningCoverTables) {
    const old=MYSQL_TABLES_V39.find(t=>t.name===name)!;
    const table=MYSQL_TABLES.find(t=>t.name===name)!;
    assert.ok(!old.columns.some(c=>c.name==="cover_url"));
    assert.ok(table.columns.some(c=>c.name==="cover_url"&&c.nullable));
    const indexes=[...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)];
    const rows=indexes.flatMap(m=>[...m[4].matchAll(/`([^`]+)`/g)].map((c,i)=>({name:m[1]==="PRIMARY KEY"?"PRIMARY":m[2]??m[3],column:c[1],position:i+1,nonUnique:/^(PRIMARY|UNIQUE)/.test(m[1])?0:1,prefix:null})));
    const fake={query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?table.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:c.nullable?"YES":"NO",extra:""})):rows,queryOne:async()=>({engine:"InnoDB"})} as unknown as DbClient;
    await validateRecoveryTable(fake,name,table.createSql);
  }
});
