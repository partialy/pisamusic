/** 只使用显式指定的本机 MySQL 5.7，随机隔离库；绝不读取或写入 URL 指定的业务库。 */
const assert=require("node:assert/strict");
const {randomBytes}=require("node:crypto");
const mysql=require("mysql2/promise");
const {readDatabaseConfig}=require("../dist/db/core/config");
const {MysqlClient}=require("../dist/db/core/mysqlClient");
const {queryRawRecord}=require("../dist/services/rawRecord/rawRecordService");
async function main(){
 if(!process.env.PISA_MYSQL_TEST_URL)throw Error("请设置 PISA_MYSQL_TEST_URL（仅本机隔离测试）");
 const config=readDatabaseConfig({...process.env,DB_TYPE:"MYSQL",MYSQL_URL:process.env.PISA_MYSQL_TEST_URL});
 assert.equal(config.type,"MYSQL");assert.ok(["127.0.0.1","localhost","::1","[::1]"].includes(config.host),"仅允许本机");
 const name="pm_raw_record_verify_"+randomBytes(6).toString("hex");
 const conn=await mysql.createConnection({host:config.host,port:config.port,user:config.user,password:config.password,connectTimeout:5000});
 let db,created=false;
 try{
  const [version]=await conn.query("SELECT VERSION() AS version");assert.match(version[0].version,/^5\.7\./);
  await conn.query("CREATE DATABASE "+name+" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");created=true;
  db=new MysqlClient({...config,database:name});
  await db.execute("CREATE TABLE users(id VARCHAR(191) PRIMARY KEY,username VARCHAR(191),password_hash TEXT,sync_version BIGINT,phone VARCHAR(191),vip_enabled INT,username_lower VARCHAR(191) GENERATED ALWAYS AS (lower(username)) STORED,new_secret TEXT)");
  await db.execute("INSERT INTO users(id,username,password_hash,sync_version,phone,vip_enabled,new_secret) VALUES('shared','Demo','fixture-hash',9223372036854775807,NULL,0,'fixture-unknown')");
  await db.execute("CREATE TABLE device_info(id VARCHAR(191) PRIMARY KEY,fingerprint VARCHAR(191),locked INT,extra_info TEXT)");
  await db.execute("INSERT INTO device_info VALUES(?,?,?,?)",["shared","android",0,'{"certModel":"Test","unknown":"hidden-fixture"}']);
  await db.execute("CREATE TABLE desktop_device_info(id VARCHAR(191) PRIMARY KEY,fingerprint VARCHAR(191),extra_info TEXT)");
  await db.execute("INSERT INTO desktop_device_info VALUES(?,?,?)",["shared","desktop",'{"cpus":8}']);
  await db.execute("CREATE TABLE verification_code_records(id VARCHAR(191) PRIMARY KEY,code TEXT,status TEXT,expires_at BIGINT)");
  await db.execute("INSERT INTO verification_code_records VALUES(?,?,?,?)",["shared","654321","sent",1]);
  const user=await queryRawRecord(db,"user","shared");assert.ok(user);
  const field=(name)=>user.fields.find(f=>f.name===name);
  assert.equal(user.dialect,"mysql");assert.equal(field("username_lower").value,"demo");assert.equal(field("sync_version").value,"9223372036854775807");assert.match(field("sync_version").type,/bigint/i);
  assert.equal(field("phone").value,null);assert.equal(field("vip_enabled").value,0);
  assert.equal(field("password_hash").visibility,"hidden");assert.equal(field("new_secret").visibility,"hidden");
  assert.equal(JSON.stringify(user).includes("fixture-hash"),false);assert.equal(JSON.stringify(user).includes("fixture-unknown"),false);
  const android=await queryRawRecord(db,"android-device","shared");const desktop=await queryRawRecord(db,"desktop-device","shared");
  assert.equal(android.fields.find(f=>f.name==="fingerprint").value,"android");assert.equal(desktop.fields.find(f=>f.name==="fingerprint").value,"desktop");
  assert.deepEqual(JSON.parse(android.fields.find(f=>f.name==="extra_info").value),{certModel:"Test"});
  const verification=await queryRawRecord(db,"verification-code","shared");
  assert.equal(verification.fields.find(f=>f.name==="status").value,"sent");assert.equal(JSON.stringify(verification).includes("654321"),false);
  assert.equal(await queryRawRecord(db,"user","missing"),null);
  console.log("MYSQL_RAW_RECORDS_REGRESSION_OK");
 }finally{
  await db?.close();if(created)await conn.query("DROP DATABASE "+name);await conn.end();
 }
}
main().catch(error=>{console.error(error.message);process.exitCode=1;});
