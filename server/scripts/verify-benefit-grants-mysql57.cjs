/** 仅连接显式指定的本机测试 MySQL，随机创建隔离库；不读取或写入 URL 指定的业务库。 */
const assert=require("node:assert/strict");
const {createHash,randomBytes}=require("node:crypto");
const mysql=require("mysql2/promise");
const {readDatabaseConfig}=require("../dist/db/core/config");
const {MysqlClient}=require("../dist/db/core/mysqlClient");
const {MYSQL_TABLES_V34}=require("../dist/db/schema/mysql/tables");
const {MYSQL_ARCHIVE_TABLES,prepareDatabaseSchema,SCHEMA_VERSION}=require("../dist/db/schema/runner");
const {ensureInstallationSchema}=require("../dist/db/installationStore");
const {initializeDatabase}=require("../dist/db/appDb");
const {previewGrant,submitGrant,retryGrant,getGrantSummary}=require("../dist/services/benefitGrants/service");
const {claimGrantBatch,readBatch}=require("../dist/db/userBenefitGrantStore");
const {processGrantUser}=require("../dist/services/benefitGrants/worker");
const {adminExtraLedger,adminExtraLedgerReconcile}=require("../dist/services/extraQuotaLedgerService");
async function main(){
 if(!process.env.PISA_MYSQL_TEST_URL)throw new Error("请先配置 PISA_MYSQL_TEST_URL（仅本机隔离验收连接，禁止使用生产连接）");
 const config=readDatabaseConfig({...process.env,DB_TYPE:"MYSQL",MYSQL_URL:process.env.PISA_MYSQL_TEST_URL});
 assert.equal(config.type,"MYSQL");
 assert.ok(["127.0.0.1","localhost","::1","[::1]"].includes(config.host),"仅允许本机 MySQL");
 const prefix="pm_benefit_verify_"+randomBytes(6).toString("hex");
 const names=[prefix+"_old",prefix+"_fresh"],created=[];
 const conn=await mysql.createConnection({host:config.host,port:config.port,user:config.user,password:config.password,connectTimeout:5000});
 let raw,db,fresh;
 try{
  const [version]=await conn.query("SELECT VERSION() version");assert.ok(version[0].version.startsWith("5.7."));
  console.log("MySQL",version[0].version);
  for(const name of names){await conn.query("CREATE DATABASE "+name+" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");created.push(name);}
  raw=new MysqlClient({...config,database:names[0]});
  await raw.execute("CREATE TABLE schema_migrations (version BIGINT NOT NULL PRIMARY KEY,fingerprint VARCHAR(64) NOT NULL,status VARCHAR(16) NOT NULL,task_id VARCHAR(191) NOT NULL,created_objects_json LONGTEXT NOT NULL,started_at BIGINT NOT NULL,completed_at BIGINT NULL,error_code VARCHAR(64) NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC");
  for(const table of [...MYSQL_TABLES_V34,...MYSQL_ARCHIVE_TABLES])await raw.execute(table.createSql);
  for(const table of MYSQL_TABLES_V34)for(const ddl of table.foreignSql)await raw.execute(ddl);
  await ensureInstallationSchema(raw);
  const fingerprint=createHash("sha256").update(JSON.stringify({tables:MYSQL_TABLES_V34,archives:MYSQL_ARCHIVE_TABLES})).digest("hex");
  await raw.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at,completed_at) VALUES(34,?,'applied','fixture-v34','[]',1,1)",[fingerprint]);
  await raw.execute("INSERT INTO song_download_vip_tiers(level,name,updated_at) VALUES(1,'VIP 1',1)");
  await raw.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES('u1','u1@example.invalid','u1','hash','','default',1,1)");
  await raw.execute("INSERT INTO song_download_extra_logs VALUES('legacy','user','u1',10,10,'register_gift','u1','',1)");
  await raw.execute("INSERT INTO song_download_quota_states(subject_type,subject_key,override_enabled,extra_balance,day_key,day_used,week_key,week_used,month_key,month_used,total_used,updated_at) VALUES('user','u1',0,10,'',0,'',0,'',0,0,1)");
  await prepareDatabaseSchema(raw);
  assert.equal(Number((await raw.queryOne("SELECT MAX(version) v FROM schema_migrations")).v),SCHEMA_VERSION);
  for(const v of [35,36,37])assert.equal((await raw.queryOne("SELECT status FROM schema_migrations WHERE version=?",[v])).status,"applied");
  assert.equal(Number((await raw.queryOne("SELECT delta FROM song_download_extra_logs WHERE id='legacy'")).delta),10);
  await raw.close();raw=null;
  console.log("PASS v34 -> v35 -> v36 -> v37; historical row preserved");
  fresh=new MysqlClient({...config,database:names[1]});await prepareDatabaseSchema(fresh);
  assert.equal(Number((await fresh.queryOne("SELECT MAX(version) v FROM schema_migrations")).v),SCHEMA_VERSION);await fresh.close();fresh=null;
  console.log("PASS fresh current schema and recovery validation");
  const url=new URL(process.env.PISA_MYSQL_TEST_URL);url.pathname="/"+names[0];process.env.DB_TYPE="MYSQL";process.env.MYSQL_URL=url.toString();
  db=await initializeDatabase();
  const input={userIds:["u1","u2"],benefits:[{type:"vip",vipLevel:1,mode:"duration_days",durationDays:7},{type:"extra_downloads",amount:100}],remark:"isolated test"};
  const p=await previewGrant(input,"test-admin");const req={...input,requestId:p.requestId,previewToken:p.previewToken};
  const grants=await Promise.all([submitGrant(req,"test-admin"),submitGrant(req,"test-admin")]);assert.equal(grants[0].id,grants[1].id);
  const claims=await Promise.all([claimGrantBatch(db,"worker-a"),claimGrantBatch(db,"worker-b")]);assert.equal(claims.filter(Boolean).length,1);
  const first=claims.find(Boolean);assert.equal(await processGrantUser(db,first),true);
  const oldVip=await db.queryOne("SELECT vip_expires_at FROM users WHERE id='u1'");
  await db.execute("UPDATE user_benefit_grant_batches SET lease_until=0 WHERE id=?",[first.id]);
  const recovered=await claimGrantBatch(db,"worker-c");assert.ok(recovered);assert.equal(await processGrantUser(db,first),false);
  while(await processGrantUser(db,recovered)){}
  assert.equal((await readBatch(db,first.id)).status,"partial_failed");
  await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES('u2','u2@example.invalid','u2','hash','','default',1,1)");
  await retryGrant(first.id,"test-admin");const retried=await claimGrantBatch(db,"worker-d");assert.ok(retried);
  while(await processGrantUser(db,retried)){}
  assert.equal((await readBatch(db,first.id)).status,"succeeded");
  assert.deepEqual(await db.queryOne("SELECT vip_expires_at FROM users WHERE id='u1'"),oldVip);
  assert.equal((await adminExtraLedger({sourceType:"benefit_grant"})).total,2);
  assert.equal((await adminExtraLedgerReconcile({})).total,0);
  assert.equal((await getGrantSummary({})).extraDownloadTotal,200);
  console.log("PASS MySQL combined grant, concurrent submission/claim, lease fencing, retry and ledger reconciliation");
  // 触发安全整数上限错误：VIP 写入必须与失败的次数一起回滚。
  await db.execute("UPDATE song_download_quota_states SET extra_balance=? WHERE subject_key='u2'",[Number.MAX_SAFE_INTEGER]);
  const before=await db.queryOne("SELECT vip_expires_at FROM users WHERE id='u2'");
  const failing={...input,userIds:["u2"],remark:"rollback"};
  const p2=await previewGrant(failing,"test-admin");
  const b2=await submitGrant({...failing,requestId:p2.requestId,previewToken:p2.previewToken},"test-admin");
  const c2=await claimGrantBatch(db,"worker-e");assert.ok(c2);
  while(await processGrantUser(db,c2)){}
  assert.equal((await readBatch(db,b2.id)).status,"failed");
  assert.deepEqual(await db.queryOne("SELECT vip_expires_at FROM users WHERE id='u2'"),before);
  assert.equal((await adminExtraLedger({sourceType:"benefit_grant"})).total,2);
  console.log("PASS MySQL atomic rollback after VIP update");
  console.log("MYSQL_BENEFIT_REGRESSION_OK");
 }finally{
  await db?.close();await raw?.close();await fresh?.close();
  for(const name of created)await conn.query("DROP DATABASE "+name);
  await conn.end();
 }
}
main().catch(error=>{console.error("MYSQL_BENEFIT_VERIFY_FAILED",error.code||error.message);process.exitCode=1;});
