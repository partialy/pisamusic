import test from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../core/sqliteClient";
import { MysqlClient } from "../core/mysqlClient";
import type { DbClient } from "../core/types";
import { CREATE_SQL, initSchema } from "../appDb";
import { APP_SHARE_TRACKING_SQL } from "../appShareTrackingSchema";
import { initializeSqliteSchemaMetadata, prepareDatabaseSchema } from "./runner";
import { prepareSqliteStartup } from "./sqliteStartup";
import { sqliteExpectedFingerprint, verifySqliteCatalog } from "./sqliteBaseline";
import { mysqlExpectedFingerprint } from "./validator";
import { readLatestLedger, VALIDATION_REVISION } from "./ledger";
import { SCHEMA_VERSION, schemaFingerprint, schemaFingerprintV38, schemaFingerprintV41, schemaFingerprintV42, schemaFingerprintV43, schemaFingerprintV44, schemaFingerprintV45, schemaFingerprintV46, schemaFingerprintV49, schemaFingerprintV50 } from "./version";
import { mysqlMigrationRegistry, runMysqlMigrations, type MigrationRow } from "./mysqlMigrationRegistry";
import { schemaFingerprintV52, schemaFingerprintV55, schemaFingerprintV57, schemaFingerprintV58 } from "./version";
import { MYSQL_TABLES_V57, MYSQL_TABLES_V58 } from "./mysql/tables";
import { WEBSITE_DOWNLOAD_RECORDS_SQL } from "./websiteDownloadPlatformV56";

process.env.DB_STARTUP_VALIDATION="FAST";
const fp=sqliteExpectedFingerprint(CREATE_SQL,APP_SHARE_TRACKING_SQL);
async function fixture() {
  const raw=new DatabaseSync(":memory:"); raw.exec("PRAGMA foreign_keys=ON");
  const db=new SqliteClient(raw);
  const boot=()=>db.withSchemaLock(tx=>prepareSqliteStartup(tx,fp,async()=>{initSchema(raw);await initializeSqliteSchemaMetadata(tx);}));
  await boot();return {db,boot};
}
test("SQLite fresh baseline and FAST use only three read queries",async()=>{
  const {db}=await fixture();
  try{
    const row=await readLatestLedger(db);assert.equal(row?.version,SCHEMA_VERSION);assert.equal(row?.validation_revision,VALIDATION_REVISION);
    const seen:string[]=[];
    await db.withSchemaLock(tx=>prepareSqliteStartup({...tx,queryOne:async(sql,p)=>{seen.push(sql);return tx.queryOne(sql,p);},query:async(sql,p)=>{seen.push(sql);return tx.query(sql,p);},execute:async(sql,p)=>{seen.push(sql);return tx.execute(sql,p);}},fp,async()=>{throw Error("unexpected legacy bootstrap");}));
    assert.equal(seen.length,3);assert.ok(!seen.some(sql=>/PRAGMA|CREATE|UPDATE|sqlite_master|INFORMATION_SCHEMA/i.test(sql)));
  }finally{await db.close();}
});

test("SQLite V57 依次升级 V58 和 V59 并保留原发布和下载权限数据", async () => {
  const { db, boot } = await fixture();
  try {
    await db.execute("ALTER TABLE release_info DROP COLUMN min_supported_version");
    await db.execute("ALTER TABLE update_history DROP COLUMN min_supported_version");
    await db.execute("ALTER TABLE user_permissions DROP COLUMN play_mode");
    await db.execute("ALTER TABLE user_permissions DROP COLUMN module_modes_json");
    await db.execute("INSERT INTO user_permissions (user_id, download_mode, updated_at) VALUES('legacy', 'deny', 1)");
    await db.execute(
      "INSERT OR REPLACE INTO release_info(platform,latest_version,update_time,force_update,download_url,official_url,update_content,platform_label,file_size_text,available,updated_at) VALUES('android','3.9.0','2027-01-01',1,'https://example.test/app.apk','https://example.test','更新','Android','',1,1)",
    );
    await db.execute("UPDATE schema_migrations SET version=57,fingerprint=?,validation_revision=NULL", [schemaFingerprintV57]);
    await boot();
    const release = await db.queryOne<{ force_update: number; min_supported_version: string | null }>(
      "SELECT force_update,min_supported_version FROM release_info WHERE platform='android'",
    );
    assert.equal(release?.force_update, 1);
    assert.equal(release?.min_supported_version, null);
    assert.deepEqual({ ...await db.queryOne<Record<string, unknown>>(
      "SELECT download_mode, play_mode, module_modes_json FROM user_permissions WHERE user_id='legacy'",
    ) }, {
      download_mode: "deny", play_mode: "inherit", module_modes_json: "{}",
    });
    assert.deepEqual(
      (await db.query<{ version: number; fingerprint: string }>("SELECT version, fingerprint FROM schema_migrations ORDER BY version"))
        .map(({ version, fingerprint }) => [version, fingerprint]),
      [[57, schemaFingerprintV57], [58, schemaFingerprintV58], [59, schemaFingerprint]],
    );
    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
  } finally {
    await db.close();
  }
});

test("SQLite 从已应用的 dev V58 升级 V59，保留 Android 最低版本", async () => {
  const { db, boot } = await fixture();
  try {
    await db.execute("ALTER TABLE user_permissions DROP COLUMN play_mode");
    await db.execute("ALTER TABLE user_permissions DROP COLUMN module_modes_json");
    await db.execute("INSERT INTO user_permissions (user_id, download_mode, updated_at) VALUES('legacy', 'allow', 1)");
    await db.execute(
      "INSERT OR REPLACE INTO release_info(platform,latest_version,update_time,force_update,download_url,official_url,update_content,platform_label,file_size_text,available,updated_at,min_supported_version) VALUES('android','3.9.1','2027-01-01',0,'https://example.test/app.apk','https://example.test','更新','Android','',1,1,'3.9.0')",
    );
    await db.execute("UPDATE schema_migrations SET version=58,fingerprint=?,validation_revision=NULL", [schemaFingerprintV58]);
    await boot();
    assert.equal((await db.queryOne<{ min_supported_version: string }>(
      "SELECT min_supported_version FROM release_info WHERE platform='android'",
    ))?.min_supported_version, "3.9.0");
    assert.deepEqual({ ...await db.queryOne<Record<string, unknown>>(
      "SELECT download_mode, play_mode, module_modes_json FROM user_permissions WHERE user_id='legacy'",
    ) }, {
      download_mode: "allow", play_mode: "inherit", module_modes_json: "{}",
    });
    assert.equal((await readLatestLedger(db))?.fingerprint, schemaFingerprint);
  } finally {
    await db.close();
  }
});

test("SQLite V55 官网下载统计升级保留旧记录并支持 iOS、Mac", async () => {
  const { db, boot } = await fixture();
  try {
    await db.execute("DROP TABLE download_records");
    for (const sql of WEBSITE_DOWNLOAD_RECORDS_SQL.replace(", 'ios', 'mac'", "").split(";")) {
      if (sql.trim()) await db.execute(sql);
    }
    const insert = "INSERT INTO download_records(id, download_day, platform, created_at) VALUES (?, '2026-12-30', ?, 1)";
    await db.execute(insert, ["old-android", "android"]);
    await db.execute("UPDATE schema_migrations SET version=55,fingerprint=?,validation_revision=NULL", [schemaFingerprintV55]);
    await boot();
    await db.execute(insert, ["new-ios", "ios"]);
    await db.execute(insert, ["new-mac", "mac"]);
    const rows = await db.query<{ platform: string }>("SELECT platform FROM download_records ORDER BY platform");
    assert.deepEqual(rows.map(({ platform }) => platform), ["android", "ios", "mac"]);
    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
  } finally {
    await db.close();
  }
});
test("SQLite V38 to V42 records pending versions and rejects incomplete copy",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("ALTER TABLE listening_fragments DROP COLUMN cover_url");
    await db.execute("ALTER TABLE user_track_stats DROP COLUMN cover_url");
    await db.execute("ALTER TABLE user_track_stats DROP COLUMN cover_updated_at");
    await db.execute("DROP TABLE im_user_mutes");
    await db.execute("DROP TABLE im_messages");
    await db.execute("DROP TABLE im_conversation_members");
    await db.execute("DROP TABLE im_conversations");
    await db.execute("DROP TABLE im_author_channel_profiles");
    await db.execute("DROP TABLE im_settings");
    await db.execute("DROP TABLE user_daily_activity");
    await db.execute("DROP TABLE admin_login_audit_logs");
    await db.execute("DROP TABLE download_source_match_cache");
    await db.execute("UPDATE schema_migrations SET version=38,fingerprint=?,validation_revision=NULL",[schemaFingerprintV38]);
    await boot();
    assert.deepEqual(
      (await db.query<{version:number}>("SELECT version FROM schema_migrations ORDER BY version")).map(x=>x.version),
      Array.from({ length: SCHEMA_VERSION - 37 }, (_, i) => 38 + i),
    );
    assert.ok((await verifySqliteCatalog(db)).passed);
    await db.execute("UPDATE app_installation SET transfer_status='incomplete' WHERE id=1");
    await assert.rejects(boot(),(e:{code?:string})=>e.code==="DB_TRANSFER_INCOMPLETE");
  }finally{await db.close();}
});
test("SQLite validation catches missing fields; failed upgrade rolls back ledger and DDL",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("ALTER TABLE listening_fragments DROP COLUMN cover_url");
    const report=await verifySqliteCatalog(db);
    assert.ok(!report.passed&&report.issues.some(i=>i.code==="MISSING_COLUMN"&&i.object==="cover_url"));
    await db.execute("UPDATE schema_migrations SET version=38,fingerprint=?,validation_revision=NULL",[schemaFingerprintV38]);
    await db.execute("DROP TABLE download_source_match_cache");
    await db.execute("DROP TABLE user_track_stats");
    await assert.rejects(boot());
    assert.equal((await readLatestLedger(db))?.version,38);
    assert.equal(await db.queryOne("SELECT name FROM sqlite_master WHERE name='download_source_match_cache'"),null);
  }finally{await db.close();}
});
test("SQLite newer schema refuses startup before mutation",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("UPDATE schema_migrations SET version=?",[SCHEMA_VERSION+1]);
    await assert.rejects(boot(),(e:{code?:string})=>e.code==="DB_SCHEMA_TOO_NEW");
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION+1);
  }finally{await db.close();}
});
test("SQLite V52 upgrades to V53 and keeps existing lyric fonts", async () => {
  const { db, boot } = await fixture();
  try {
    await db.execute("DROP TABLE lyric_font_submissions");
    await db.execute("UPDATE schema_migrations SET version=52,fingerprint=?", [schemaFingerprintV52]);
    await db.execute(`INSERT INTO lyric_fonts VALUES ('old-font','旧字体','','','','','file','sha',16,'ttf','','',0,'',1,0,1,1)`);
    await boot();
    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
    assert.equal((await db.queryOne<{ id: string }>("SELECT id FROM lyric_fonts"))?.id, "old-font");
    assert.deepEqual(await db.query("SELECT id FROM lyric_font_submissions"), []);
  } finally { await db.close(); }
});
test("SQLite transfer creates required indexes and does not trust an incomplete target",async()=>{
  const db=new SqliteClient(new DatabaseSync(":memory:"));
  try{
    await prepareDatabaseSchema(db,"test-transfer");
    assert.equal((await db.queryOne<{transfer_status:string}>("SELECT transfer_status FROM app_installation WHERE id=1"))?.transfer_status,"incomplete");
    assert.ok((await verifySqliteCatalog(db)).passed);
    assert.ok(!(await readLatestLedger(db))?.validation_revision);
  }finally{await db.close();}
});
test("MySQL registry is complete; current version performs zero history reads",async()=>{
  const fake={dialect:"mysql",queryOne:async()=>{throw Error("unexpected query");}} as unknown as DbClient;
  const registry=mysqlMigrationRegistry(fake,async()=>{});
  assert.deepEqual(registry.map(r=>r.version),Array.from({length:SCHEMA_VERSION-2},(_,i)=>i+3));
  await runMysqlMigrations(fake,{version:SCHEMA_VERSION,fingerprint:schemaFingerprint,status:"applied"},registry);
});

test("MySQL 按 V57 或 dev V58 账本执行对应的 V59 升级链（模拟连接）", async () => {
  for (const startingVersion of [57, 58]) {
    const startingTables = startingVersion === 57 ? MYSQL_TABLES_V57 : MYSQL_TABLES_V58;
    const columns = new Map(startingTables.map((table) => [
      table.name, new Set(table.columns.map(({ name }) => name)),
    ]));
    let row: MigrationRow = {
      version: startingVersion,
      fingerprint: startingVersion === 57 ? schemaFingerprintV57 : schemaFingerprintV58,
      status: "applied",
    };
    const applied: Array<[number, string]> = [];
    const validated: string[] = [];
    const fake = {
      dialect: "mysql",
      async queryOne(sql: string) {
        if (sql.includes("ORDER BY version DESC")) return row;
        assert.match(sql, /WHERE version=\?/);
        return null;
      },
      async query(sql: string, [table]: string[] = []) {
        assert.match(sql, /INFORMATION_SCHEMA\.COLUMNS/);
        const names = columns.get(table ?? "user_permissions");
        assert.ok(names);
        return [...names].map((name) => ({ name, nullable: "NO" }));
      },
      async execute(sql: string, args: Array<string | number> = []) {
        const add = /^ALTER TABLE `([^\x60]+)` ADD COLUMN `([^\x60]+)`/.exec(sql);
        if (sql.startsWith("INSERT INTO schema_migrations")) {
          row = { version: Number(args[0]), fingerprint: String(args[1]), status: "applying" };
        } else if (add) {
          assert.ok(!columns.get(add[1])?.has(add[2]));
          columns.get(add[1])?.add(add[2]);
        } else if (sql.includes("SET status='applied'")) {
          row.status = "applied";
          applied.push([Number(row.version), row.fingerprint]);
        } else {
          assert.match(sql, /(?:UPDATE `user_permissions`|MODIFY COLUMN `module_modes_json`)/);
        }
        return { affectedRows: 1 };
      },
    } as unknown as DbClient;
    const registry = mysqlMigrationRegistry(fake, async (_db, name, sql) => {
      validated.push(name);
      assert.match(sql, name === "user_permissions" ? /module_modes_json/ : /min_supported_version/);
    });
    await runMysqlMigrations(fake, row, registry);
    assert.deepEqual(applied, startingVersion === 57
      ? [[58, schemaFingerprintV58], [59, schemaFingerprint]]
      : [[59, schemaFingerprint]]);
    assert.deepEqual(validated, startingVersion === 57 ? ["release_info", "update_history", "user_permissions"] : ["user_permissions"]);
  }
});
test("MySQL registry runs only pending versions and stops on failure",async()=>{
  let row:MigrationRow={version:38,fingerprint:"old",status:"applied"};
  const calls:number[]=[];
  const db={dialect:"mysql",queryOne:async()=>row} as unknown as DbClient;
  const pending=Array.from({length:SCHEMA_VERSION-38},(_,i)=>39+i);
  const registry=pending.map(version=>({version,up:async()=>{calls.push(version);row={version,fingerprint:"new",status:"applied"};}}));
  await runMysqlMigrations(db,row,registry);assert.deepEqual(calls,pending);
  calls.length=0;row={version:38,fingerprint:"old",status:"applied"};
  await assert.rejects(runMysqlMigrations(db,row,[{version:39,up:async()=>{calls.push(39);throw Error("DDL failed");}},...registry.slice(1)]));
  assert.deepEqual(calls,[39]);
  await assert.rejects(runMysqlMigrations(db,row,[registry[0]]),(e:{code?:string})=>e.code==="DB_SCHEMA_MIGRATION_MISSING");
});
test("MySQL trusted FAST skips all business metadata queries (mock connection)",async()=>{
  const client=new MysqlClient({type:"MYSQL",host:"127.0.0.1",port:1,user:"fixture",password:"",database:"fixture",connectionLimit:1,connectTimeout:100});
  const queries:string[]=[];
  const fake={dialect:"mysql",queryOne:async(sql:string)=>{
    queries.push(sql);
    if(sql.includes("VERSION()"))return {version:"5.7.39"};
    if(sql.includes("SELECT * FROM schema_migrations"))return {version:SCHEMA_VERSION,fingerprint:schemaFingerprint,status:"applied",validation_revision:VALIDATION_REVISION,verified_at:1,verified_fingerprint:mysqlExpectedFingerprint};
    if(sql.includes("app_installation"))return {transfer_status:"ready"};
    if(sql.includes("status <>"))return null;
    throw Error("unexpected query "+sql);
  },query:async()=>{throw Error("unexpected metadata scan");},execute:async()=>{throw Error("unexpected write");}} as unknown as DbClient;
  client.withSchemaLock=async(_timeout,work)=>work(fake);
  try{await prepareDatabaseSchema(client);assert.equal(queries.length,4);}finally{await client.close();}
});

test("SQLite detects wrong expression index and unregistered unique constraint",async()=>{
  const {db}=await fixture();
  try{
    await db.execute("DROP INDEX ux_users_username_lower");
    await db.execute("CREATE UNIQUE INDEX ux_users_username_lower ON users (UPPER(username))");
    await db.execute("CREATE UNIQUE INDEX ux_unexpected_display_name ON users(display_name)");
    const report=await verifySqliteCatalog(db);
    assert.ok(!report.passed);
    assert.ok(report.issues.some(i=>i.object==="ux_users_username_lower"&&i.code==="INDEX_MISMATCH"));
    assert.ok(report.issues.some(i=>i.object==="ux_unexpected_display_name"&&i.code==="EXTRA_UNIQUE_INDEX"));
  }finally{await db.close();}
});
test("SQLite transfer finalization refuses wrong task or damaged structure and only then marks ready",async()=>{
  const {finalizeVerifiedTransfer}=await import("./transferFinalization.js");
  const db=new SqliteClient(new DatabaseSync(":memory:"));
  try{
    await prepareDatabaseSchema(db,"transfer-v2-test");
    const marker=()=>db.queryOne<{transfer_status:string}>("SELECT transfer_status FROM app_installation WHERE id=1");
    await assert.rejects(finalizeVerifiedTransfer(db,"wrong-task"),(e:{code?:string})=>e.code==="DB_TRANSFER_INCOMPLETE");
    await db.execute("DROP INDEX idx_dsm_expiry");
    await assert.rejects(finalizeVerifiedTransfer(db,"transfer-v2-test"),(e:{code?:string})=>e.code==="DB_SCHEMA_VALIDATION_FAILED");
    assert.equal((await marker())?.transfer_status,"incomplete");
    await db.execute("CREATE INDEX idx_dsm_expiry ON download_source_match_cache(expires_at)");
    await finalizeVerifiedTransfer(db,"transfer-v2-test");
    assert.equal((await marker())?.transfer_status,"ready");
    assert.ok(!(await readLatestLedger(db))?.validation_revision);
    await prepareDatabaseSchema(db);
    assert.equal((await readLatestLedger(db))?.validation_revision,VALIDATION_REVISION);
  }finally{await db.close();}
});
test("MySQL batch catalog catches wrong defaults, generated expression, and additional unique constraint",async()=>{
  const {mysqlValidationDefinitions,mysqlDdlDefinitions,mysqlExpectedDefault,verifyMysqlCatalog}=await import("./validator.js");
  const columns=mysqlValidationDefinitions.flatMap(table=>table.columns.map(col=>{
    const definition=mysqlDdlDefinitions(table.createSql).find(d=>d.startsWith("`"+col.name+"` ")||d.startsWith(col.name+" "));
    assert.ok(definition,table.name+"."+col.name+" missing definition");
    const generated=/GENERATED\s+ALWAYS\s+AS\s*\((.*)\)\s+(STORED|VIRTUAL)\b/is.exec(definition);
    return {tableName:table.name,name:col.name,type:col.type,nullable:col.nullable?"YES":"NO",extra:generated?generated[2]+" GENERATED":/AUTO_INCREMENT/i.test(definition)?"auto_increment":"",generation:generated?.[1]??"",defaultValue:mysqlExpectedDefault(definition)};
  }));
  const indexes=mysqlValidationDefinitions.flatMap(table=>{
    const defs=[{name:"PRIMARY",fields:[...table.primaryKey],unique:true},...[...table.createSql.matchAll(/(UNIQUE KEY|KEY)\s+`([^`]+)`\s*\(([^)]+)\)/g)].map(m=>({name:m[2],fields:[...m[3].matchAll(/`([^`]+)`/g)].map(c=>c[1]),unique:m[1]==="UNIQUE KEY"}))];
    return defs.flatMap(d=>d.fields.map((column,i)=>({tableName:table.name,name:d.name,column,position:i+1,nonUnique:d.unique?0:1,prefix:null})));
  });
  const foreign=mysqlValidationDefinitions.flatMap(table=>table.foreignSql.flatMap(ddl=>{
    const m=/CONSTRAINT\s+`([^`]+)`\s+FOREIGN KEY\s*\(([^)]+)\)\s+REFERENCES\s+`([^`]+)`\s*\(([^)]+)\)/i.exec(ddl);
    assert.ok(m);
    const cols=[...m[2].matchAll(/`([^`]+)`/g)].map(c=>c[1]),refs=[...m[4].matchAll(/`([^`]+)`/g)].map(c=>c[1]);
    return cols.map((column,i)=>({tableName:table.name,name:m[1],column,refTable:m[3],refColumn:refs[i],position:i+1,deleteRule:/ON DELETE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(ddl)?.[1]??"RESTRICT",updateRule:/ON UPDATE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(ddl)?.[1]??"RESTRICT"}));
  }));
  const tables=mysqlValidationDefinitions.map(table=>({name:table.name,engine:"InnoDB"}));
  let catalogQueries = 0;
  const db = {
    dialect: "mysql",
    query: async (sql: string) => {
      if (sql.includes("TABLE_NAME='schema_migrations'")) return ["validation_revision", "verified_at", "verified_fingerprint"].map(name => ({ name }));
      assert.match(sql, /INFORMATION_SCHEMA\.(?:KEY_COLUMN_USAGE|COLUMNS|STATISTICS|TABLES) /);
      assert.ok(!sql.includes("TABLE_NAME=?"), "启动不应再逐表扫描");
      catalogQueries++;
      return sql.includes("KEY_COLUMN_USAGE") ? foreign : sql.includes("INFORMATION_SCHEMA.COLUMNS") ? columns : sql.includes("INFORMATION_SCHEMA.STATISTICS") ? indexes : tables;
    },
  } as unknown as DbClient;
  const currentKind = columns.find(c => c.tableName === "cloud_music_assets" && c.name === "current_kind")!;
  currentKind.generation = "(case when ((`is_current` = 1) and isnull(`deleted_at`)) then `kind` else NULL end)";
  const openUser = columns.find(c => c.tableName === "listen_together_room_members" && c.name === "open_user_id")!;
  openUser.generation = "(case when isnull(`left_at`) then `user_id` else NULL end)";
  const healthy=await verifyMysqlCatalog(db);
  assert.deepEqual(healthy.issues.filter(i=>i.severity==="error"),[]);

  const client = new MysqlClient({type:"MYSQL",host:"127.0.0.1",port:1,user:"fixture",password:"",database:"fixture",connectionLimit:1,connectTimeout:100});
  const writes: string[] = [];
  client.withSchemaLock = async (_timeout, work) => work({
    ...db,
    queryOne: async (sql: string) => {
      if (sql.includes("VERSION()")) return {version:"5.7.39"};
      if (sql.includes("SELECT * FROM schema_migrations")) return {version:SCHEMA_VERSION,fingerprint:schemaFingerprint,status:"applied"};
      if (sql.includes("app_installation")) return {transfer_status:"ready"};
      if (sql.includes("status <>")) return null;
      throw Error("unexpected query " + sql);
    },
    execute: async (sql: string) => { writes.push(sql); return { affectedRows: 1 }; },
  } as DbClient);
  catalogQueries = 0;
  try {
    await prepareDatabaseSchema(client);
    assert.equal(catalogQueries, 4);
    assert.equal(writes.length, 1);
    assert.match(writes[0], /^UPDATE schema_migrations SET validation_revision=\?/);

    columns.push({tableName:"users",name:"unexpected_nullable",type:"BIGINT",nullable:"YES",extra:"",generation:"",defaultValue:null});
    await assert.rejects(prepareDatabaseSchema(client), /users\.unexpected_nullable/);
    assert.equal(writes.length, 1);
    columns.pop();
  } finally { await client.close(); }
  const defaultCol=columns.find(c=>c.tableName==="users"&&c.name==="username_change_count")!;
  defaultCol.defaultValue="999";
  const generated=columns.find(c=>c.tableName==="users"&&c.name==="username_lower")!;
  generated.generation="CASE WHEN username IS NOT NULL THEN UPPER(username) ELSE NULL END";
  currentKind.generation = currentKind.generation.replace("isnull(`deleted_at`)", "`deleted_at` is not null");
  openUser.extra = "VIRTUAL GENERATED";
  indexes.push({tableName:"users",name:"ux_bad",column:"display_name",position:1,nonUnique:0,prefix:null});
  indexes.push({tableName:"site_visit_records",name:"ux_site_visit_day_visitor",column:"id",position:1,nonUnique:1,prefix:null});
  const report=await verifyMysqlCatalog(db);
  assert.ok(!report.passed);
  for(const code of ["DEFAULT_MISMATCH","GENERATED_MISMATCH","EXTRA_UNIQUE_INDEX"])assert.ok(report.issues.some(i=>i.code===code),code);
  for (const col of [currentKind, openUser]) assert.ok(report.issues.some(i => i.table === col.tableName && i.object === col.name && i.code === "GENERATED_MISMATCH"));
  assert.ok(report.issues.some(i => i.object === "ux_site_visit_day_visitor" && i.severity === "error"));
});

test("SQLite historical V28 baseline is upgraded without fabricating historical records",async()=>{
  const {schemaFingerprintV28}=await import("./version.js");
  const {db}=await fixture();
  try{
    await db.execute("DROP INDEX ux_users_username_lower");
    await db.execute("ALTER TABLE users DROP COLUMN username_change_count");
    await db.execute("ALTER TABLE users DROP COLUMN username_change_day");
    await db.execute("ALTER TABLE listening_fragments DROP COLUMN cover_url");
    await db.execute("ALTER TABLE user_track_stats DROP COLUMN cover_url");
    await db.execute("ALTER TABLE user_track_stats DROP COLUMN cover_updated_at");
    await db.execute("DROP TABLE download_source_match_cache");
    await db.execute("UPDATE schema_migrations SET version=28,fingerprint=?,validation_revision=NULL",[schemaFingerprintV28]);
    await prepareDatabaseSchema(db);
    const versions=(await db.query<{version:number}>("SELECT version FROM schema_migrations ORDER BY version")).map(r=>r.version);
    assert.deepEqual(versions,[28,SCHEMA_VERSION]);
    assert.equal((await readLatestLedger(db))?.validation_revision,VALIDATION_REVISION);
  }finally{await db.close();}
});
test("SQLite FULL failure invalidates baseline and next FAST cannot bypass structural drift",async()=>{
  const {db}=await fixture();
  try{
    await db.execute("DROP INDEX idx_dsm_expiry");
    process.env.DB_STARTUP_VALIDATION="FULL";
    await assert.rejects(prepareDatabaseSchema(db),(e:{code?:string})=>e.code==="DB_SCHEMA_VALIDATION_FAILED");
    assert.equal((await readLatestLedger(db))?.validation_revision,null);
    process.env.DB_STARTUP_VALIDATION="FAST";
    await assert.rejects(prepareDatabaseSchema(db),(e:{code?:string})=>e.code==="DB_SCHEMA_VALIDATION_FAILED");
    await db.execute("CREATE INDEX idx_dsm_expiry ON download_source_match_cache(expires_at)");
    await prepareDatabaseSchema(db);
    assert.equal((await readLatestLedger(db))?.validation_revision,VALIDATION_REVISION);
  }finally{process.env.DB_STARTUP_VALIDATION="FAST";await db.close();}
});
test("SQLite historical failed ledger blocks even with latest trusted baseline",async()=>{
  const {db}=await fixture();
  try{
    await db.execute("INSERT INTO schema_migrations(version,fingerprint,status,started_at) VALUES(28,'historical','failed',1)");
    await assert.rejects(prepareDatabaseSchema(db),(e:{code?:string})=>e.code==="DB_SCHEMA_NOT_READY");
  }finally{await db.close();}
});

test("SQLite V41 -> V42 creates admin audit table and preserves existing administrators",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE admin_login_audit_logs");
    await db.execute("UPDATE schema_migrations SET version=41,fingerprint=?,validation_revision=NULL",[schemaFingerprintV41]);
    await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)",["migration-fixture","fixture",1]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    assert.equal((await db.queryOne<{username:string}>("SELECT username FROM admin_users WHERE username=?",["migration-fixture"]))?.username,"migration-fixture");
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V42 -> V43 adds per-credential device binding without modifying existing credentials",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE music_credential_sync_receipts");
    await db.execute("DROP TABLE music_credential_authorizations");
    await db.execute("DROP TABLE music_credential_devices");
    await db.execute("UPDATE schema_migrations SET version=42,fingerprint=?,validation_revision=NULL",[schemaFingerprintV42]);
    await db.execute("INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",["legacy-kg","kg","legacy","encrypted-fixture",1,"healthy",0,1,0,0,0,1,1]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    assert.equal((await db.queryOne<{cookie_encrypted:string}>("SELECT cookie_encrypted FROM music_source_credentials WHERE id=?",["legacy-kg"]))?.cookie_encrypted,"encrypted-fixture");
    assert.equal(Number((await db.queryOne<{total:number}>("SELECT COUNT(*) total FROM music_credential_devices"))?.total),0);
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V43 -> V44 adds user_daily_activity table without modifying existing users",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE im_user_mutes");
    await db.execute("DROP TABLE im_messages");
    await db.execute("DROP TABLE im_conversation_members");
    await db.execute("DROP TABLE im_conversations");
    await db.execute("DROP TABLE im_author_channel_profiles");
    await db.execute("DROP TABLE im_settings");
    await db.execute("DROP TABLE user_daily_activity");
    await db.execute("UPDATE schema_migrations SET version=43,fingerprint=?,validation_revision=NULL",[schemaFingerprintV43]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    assert.equal(Number((await db.queryOne<{total:number}>("SELECT COUNT(*) total FROM user_daily_activity"))?.total),0);
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V44 -> V45 adds contact-author IM tables without modifying existing data",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE im_user_mutes");
    await db.execute("DROP TABLE im_messages");
    await db.execute("DROP TABLE im_conversation_members");
    await db.execute("DROP TABLE im_conversations");
    await db.execute("DROP TABLE im_author_channel_profiles");
    await db.execute("DROP TABLE im_settings");
    await db.execute("UPDATE schema_migrations SET version=44,fingerprint=?,validation_revision=NULL",[schemaFingerprintV44]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    for (const table of ["im_settings","im_author_channel_profiles","im_conversations","im_conversation_members","im_messages","im_user_mutes"]) {
      assert.equal(Number((await db.queryOne<{total:number}>(`SELECT COUNT(*) total FROM ${table}`))?.total),0);
    }
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V45 -> V46 adds persistent WS and system notification columns to im_settings without losing existing row",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE im_settings");
    await db.execute(`CREATE TABLE im_settings (
      id INTEGER NOT NULL, enabled INTEGER NOT NULL DEFAULT 0, author_user_id TEXT DEFAULT NULL,
      config_revision INTEGER NOT NULL DEFAULT 1, author_epoch INTEGER NOT NULL DEFAULT 0,
      profile_revision INTEGER NOT NULL DEFAULT 1, official_nickname_override TEXT DEFAULT NULL,
      official_avatar_file_id TEXT DEFAULT NULL, auto_release_enabled INTEGER NOT NULL DEFAULT 1,
      release_delay_seconds INTEGER NOT NULL DEFAULT 120, max_text_length INTEGER NOT NULL DEFAULT 2000,
      send_per_minute INTEGER NOT NULL DEFAULT 20, updated_by TEXT NOT NULL DEFAULT '',
      updated_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (id)
    )`);
    await db.execute("INSERT INTO im_settings (id, enabled, author_user_id, config_revision, author_epoch) VALUES (1, 1, 'u_author', 3, 2)");
    await db.execute("UPDATE schema_migrations SET version=45,fingerprint=?,validation_revision=NULL",[schemaFingerprintV45]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    const row = await db.queryOne<{
      enabled: number;
      author_user_id: string;
      author_persistent_ws_enabled: number;
      system_notification_enabled: number;
      system_notification_style: string;
      system_notification_badge_enabled: number;
      system_notification_hide_content: number;
    }>("SELECT enabled, author_user_id, author_persistent_ws_enabled, system_notification_enabled, system_notification_style, system_notification_badge_enabled, system_notification_hide_content FROM im_settings WHERE id = 1");
    assert.equal(row?.enabled, 1);
    assert.equal(row?.author_user_id, "u_author");
    assert.equal(row?.author_persistent_ws_enabled, 0);
    assert.equal(row?.system_notification_enabled, 1);
    assert.equal(row?.system_notification_style, "heads_up");
    assert.equal(row?.system_notification_badge_enabled, 1);
    assert.equal(row?.system_notification_hide_content, 0);
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V46 -> V47 adds attachment policy and message moderation/payload columns without losing rows",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE im_settings");
    await db.execute(`CREATE TABLE im_settings (
      id INTEGER NOT NULL, enabled INTEGER NOT NULL DEFAULT 0, author_user_id TEXT DEFAULT NULL,
      config_revision INTEGER NOT NULL DEFAULT 1, author_epoch INTEGER NOT NULL DEFAULT 0,
      profile_revision INTEGER NOT NULL DEFAULT 1, official_nickname_override TEXT DEFAULT NULL,
      official_avatar_file_id TEXT DEFAULT NULL, auto_release_enabled INTEGER NOT NULL DEFAULT 1,
      release_delay_seconds INTEGER NOT NULL DEFAULT 120, max_text_length INTEGER NOT NULL DEFAULT 2000,
      send_per_minute INTEGER NOT NULL DEFAULT 20, updated_by TEXT NOT NULL DEFAULT '',
      updated_at INTEGER NOT NULL DEFAULT 0,
      author_persistent_ws_enabled INTEGER NOT NULL DEFAULT 0,
      system_notification_enabled INTEGER NOT NULL DEFAULT 1,
      system_notification_style TEXT NOT NULL DEFAULT 'heads_up',
      system_notification_badge_enabled INTEGER NOT NULL DEFAULT 1,
      system_notification_hide_content INTEGER NOT NULL DEFAULT 0,
      PRIMARY KEY (id)
    )`);
    await db.execute("DROP TABLE im_messages");
    await db.execute(`CREATE TABLE im_messages (
      id TEXT NOT NULL, conversation_id TEXT NOT NULL, seq INTEGER NOT NULL,
      sender_user_id TEXT NOT NULL, client_message_id TEXT NOT NULL,
      message_type TEXT NOT NULL DEFAULT 'text', content TEXT NOT NULL,
      sender_origin TEXT NOT NULL DEFAULT 'pm', admin_operator_id TEXT DEFAULT NULL,
      admin_operator_username TEXT DEFAULT NULL, created_at INTEGER NOT NULL,
      PRIMARY KEY (id)
    )`);
    await db.execute("CREATE UNIQUE INDEX ux_im_messages_conv_seq ON im_messages (conversation_id, seq)");
    await db.execute("CREATE UNIQUE INDEX ux_im_messages_idempotency ON im_messages (conversation_id, sender_user_id, client_message_id)");
    await db.execute("CREATE INDEX idx_im_messages_sender_created ON im_messages (sender_user_id, created_at)");
    await db.execute("INSERT INTO im_settings (id, enabled, author_user_id, config_revision, author_epoch) VALUES (1, 1, 'u_author', 4, 1)");
    await db.execute("INSERT INTO im_messages (id, conversation_id, seq, sender_user_id, client_message_id, message_type, content, created_at) VALUES ('m1', 'c1', 1, 'u1', 'cid1', 'text', 'hello', 1000)");
    await db.execute("UPDATE schema_migrations SET version=46,fingerprint=?,validation_revision=NULL",[schemaFingerprintV46]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    const sRow = await db.queryOne<{
      image_max_size_bytes: number;
      file_max_size_bytes: number;
      attachment_filter_mode: string;
      attachment_filter_types_json: string | null;
    }>("SELECT image_max_size_bytes, file_max_size_bytes, attachment_filter_mode, attachment_filter_types_json FROM im_settings WHERE id = 1");
    assert.equal(sRow?.image_max_size_bytes, 10485760);
    assert.equal(sRow?.file_max_size_bytes, 1073741824);
    assert.equal(sRow?.attachment_filter_mode, "blacklist");
    assert.equal(sRow?.attachment_filter_types_json, null);
    const mRow = await db.queryOne<{
      content: string;
      payload_json: string | null;
      visibility: string;
      moderated_by: string | null;
      moderated_at: number;
    }>("SELECT content, payload_json, visibility, moderated_by, moderated_at FROM im_messages WHERE id = 'm1'");
    assert.equal(mRow?.content, "hello");
    assert.equal(mRow?.payload_json, null);
    assert.equal(mRow?.visibility, "visible");
    assert.equal(mRow?.moderated_by, null);
    assert.equal(mRow?.moderated_at, 0);
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V49 -> V50 adds credential_id to music_link_logs without losing existing rows",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("ALTER TABLE music_link_logs DROP COLUMN credential_id");
    await db.execute("INSERT INTO music_link_logs(id,created_at,source,purpose,status) VALUES('log-v49',1000,'kg','play','success')");
    await db.execute("UPDATE schema_migrations SET version=49,fingerprint=?,validation_revision=NULL",[schemaFingerprintV49]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    const row = await db.queryOne<{ id: string; credential_id: string | null }>("SELECT id,credential_id FROM music_link_logs WHERE id='log-v49'");
    assert.equal(row?.id, "log-v49");
    assert.equal(row?.credential_id, null);
    assert.ok((await verifySqliteCatalog(db)).passed);
  }finally{await db.close();}
});

test("SQLite V50 -> V51 adds notification action state & lock tables and backfills safely by cycle",async()=>{
  const {db,boot}=await fixture();
  try{
    await db.execute("DROP TABLE notification_action_states");
    await db.execute("DROP TABLE action_execution_locks");
    const doc = (credId: string, nid: string) => JSON.stringify({
      schemaVersion: 1,
      blocks: [
        { type: "paragraph", inlines: [{ type: "text", text: "20028" }] },
        { type: "action_bar", actions: [{ label: "重新校验并启用", binding: { default: `pm://action/appeal_20028?credentialId=${credId}&notificationId=${nid}` } }] },
      ],
    });
    // 第一轮已通过，第二轮未处理，第三轮有新通知使第二轮失效、第三轮保持待执行
    await db.execute("INSERT INTO user_notifications(id,user_id,category,template_code,title,summary,body_doc_json,tone,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
      ["n1","u1","system","firefly_credential_20028","t","s",doc("c1","n1"),"amber",1000]);
    await db.execute("INSERT INTO music_credential_validation_logs(id,credential_id,user_id,source,trigger_type,result,created_at) VALUES(?,?,?,?,?,?,?)",
      ["l1","c1","u1","kg","appeal_20028","passed",2000]);
    await db.execute("INSERT INTO user_notifications(id,user_id,category,template_code,title,summary,body_doc_json,tone,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
      ["n2","u1","system","firefly_credential_20028","t","s",doc("c1","n2"),"amber",10000]);
    await db.execute("INSERT INTO user_notifications(id,user_id,category,template_code,title,summary,body_doc_json,tone,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
      ["n3","u1","system","firefly_credential_20028","t","s",doc("c1","n3"),"amber",20000]);
    await db.execute("UPDATE schema_migrations SET version=50,fingerprint=?,validation_revision=NULL",[schemaFingerprintV50]);
    await boot();
    assert.equal((await readLatestLedger(db))?.version,SCHEMA_VERSION);
    assert.ok((await verifySqliteCatalog(db)).passed);
    const s1 = await db.queryOne<{status:string;completed_at:number|null}>("SELECT status,completed_at FROM notification_action_states WHERE notification_id='n1' AND action_key='appeal_20028:c1'");
    const s2 = await db.queryOne<{status:string;completed_at:number|null}>("SELECT status,completed_at FROM notification_action_states WHERE notification_id='n2' AND action_key='appeal_20028:c1'");
    const s3 = await db.queryOne<{status:string}>("SELECT status FROM notification_action_states WHERE notification_id='n3' AND action_key='appeal_20028:c1'");
    assert.equal(s1?.status,"completed");
    assert.equal(Number(s1?.completed_at),2000);
    assert.equal(s2?.status,"expired");
    assert.equal(s3,null);
  }finally{await db.close();}
});
