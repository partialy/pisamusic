/** 真实 MySQL 5.7 专项；只使用显式本机测试连接，随机创建独立库。 */
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import mysql from "mysql2/promise";
import { readDatabaseConfig } from "../core/config";
import { MysqlClient } from "../core/mysqlClient";
import { MYSQL_TABLES_V28, MYSQL_TABLES_V58 } from "./mysql/tables";
import { MYSQL_ARCHIVE_TABLES, prepareDatabaseSchema } from "./runner";
import { ensureInstallationSchema } from "../installationStore";
import { SCHEMA_VERSION, schemaFingerprintV28, schemaFingerprintV58 } from "./version";
import type { SchemaTable } from "./types";
import { readLatestLedger, VALIDATION_REVISION } from "./ledger";
import { verifyMysqlCatalog } from "./validator";
import { finalizeVerifiedTransfer } from "./transferFinalization";

async function seedHistoricalSchema(db: MysqlClient, tables: readonly SchemaTable[], version: number, fingerprint: string) {
  await db.execute("CREATE TABLE schema_migrations (version BIGINT NOT NULL PRIMARY KEY,fingerprint VARCHAR(64) NOT NULL,status VARCHAR(16) NOT NULL,task_id VARCHAR(191) NOT NULL,created_objects_json LONGTEXT NOT NULL,started_at BIGINT NOT NULL,completed_at BIGINT NULL,error_code VARCHAR(64) NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC");
  for (const table of [...tables, ...MYSQL_ARCHIVE_TABLES]) await db.execute(table.createSql);
  for (const table of tables) for (const ddl of table.foreignSql) await db.execute(ddl);
  await ensureInstallationSchema(db);
  await db.execute(
    "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at,completed_at) VALUES(?,?,'applied',?,'[]',1,1)",
    [version, fingerprint, `fixture-v${version}`],
  );
}

async function main(){
  if(!process.env.PISA_MYSQL_TEST_URL)throw new Error("请配置本机隔离 PISA_MYSQL_TEST_URL；不允许自动使用 MYSQL_URL");
  const config=readDatabaseConfig({...process.env,DB_TYPE:"MYSQL",MYSQL_URL:process.env.PISA_MYSQL_TEST_URL});
  assert.equal(config.type,"MYSQL");
  assert.ok(["127.0.0.1","localhost","::1","[::1]"].includes(config.host),"仅允许本机测试数据库");
  const connection=await mysql.createConnection({host:config.host,port:config.port,user:config.user,password:config.password,connectTimeout:5000});
  const name="pisa_schema_v2_"+randomBytes(8).toString("hex");
  const created:string[]=[];
  const clients:MysqlClient[]=[];
  const create=async(suffix:string)=>{
    const database=name+"_"+suffix;
    await connection.query("CREATE DATABASE "+database+" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
    created.push(database);
    const db=new MysqlClient({...config,database,connectionLimit:4});
    clients.push(db);return db;
  };
  try{
    const [versions]=await connection.query<mysql.RowDataPacket[]>("SELECT VERSION() AS version");
    assert.match(String(versions[0]?.version),/^5\.7\./);
    process.env.DB_STARTUP_VALIDATION="FAST";
    const fresh=await create("fresh");
    // 同一空库两个实例同时启动，只有一个执行初始化 DDL。
    const contender=new MysqlClient({...config,database:created[0],connectionLimit:4});
    clients.push(contender);
    await Promise.all([prepareDatabaseSchema(fresh),prepareDatabaseSchema(contender)]);
    const a=await readLatestLedger(fresh);
    assert.equal(Number(a?.version),SCHEMA_VERSION);
    assert.equal(Number(a?.validation_revision),VALIDATION_REVISION);
    assert.ok((await verifyMysqlCatalog(fresh)).passed);
    const start=Date.now();
    await prepareDatabaseSchema(fresh);
    assert.equal(Number((await readLatestLedger(fresh))?.verified_at),Number(a?.verified_at));
    console.info("PASS MySQL fresh + concurrent initialization + FAST",Date.now()-start,"ms");
    const old=await create("v28");
    await seedHistoricalSchema(old, MYSQL_TABLES_V28, 28, schemaFingerprintV28);
    await prepareDatabaseSchema(old);
    const rows=await old.query<{version:number;status:string}>("SELECT version,status FROM schema_migrations ORDER BY version");
    assert.deepEqual(rows.map(r=>Number(r.version)),Array.from({length:SCHEMA_VERSION-27},(_,i)=>28+i));
    assert.ok(rows.every(r=>r.status==="applied"));
    assert.ok((await verifyMysqlCatalog(old)).passed);
    console.info("PASS MySQL V28 -> V"+SCHEMA_VERSION);
    const previous=await create("v58");
    await seedHistoricalSchema(previous, MYSQL_TABLES_V58, 58, schemaFingerprintV58);
    await previous.execute("INSERT INTO user_permissions (user_id, download_mode, updated_at) VALUES('legacy','deny',1)");
    await prepareDatabaseSchema(previous);
    assert.deepEqual({ ...await previous.queryOne<Record<string, unknown>>(
      "SELECT download_mode, play_mode, module_modes_json FROM user_permissions WHERE user_id='legacy'",
    ) }, {
      download_mode: "deny", play_mode: "inherit", module_modes_json: "{}",
    });
    assert.ok((await verifyMysqlCatalog(previous)).passed);
    console.info("PASS MySQL dev V58 -> V"+SCHEMA_VERSION);
    const transfer=await create("transfer");
    await prepareDatabaseSchema(transfer,"fixture-copy");
    await assert.rejects(finalizeVerifiedTransfer(transfer,"other-task"));
    await finalizeVerifiedTransfer(transfer,"fixture-copy");
    await prepareDatabaseSchema(transfer);
    assert.equal(Number((await readLatestLedger(transfer))?.validation_revision),VALIDATION_REVISION);
    console.info("PASS MySQL transfer finalization");
  }finally{
    await Promise.allSettled(clients.map(db=>db.close()));
    try{for(const database of created)await connection.query("DROP DATABASE "+database);}finally{await connection.end();}
  }
}
void main().catch(error=>{console.error(error);process.exitCode=1;});
