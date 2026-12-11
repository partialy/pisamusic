import "dotenv/config";
import { DatabaseSync } from "node:sqlite";
import fs from "node:fs";
import { initializeDatabase } from "../db/appDb";
import { createDatabase, readDatabaseConfig } from "../db/core/createDatabase";
import { SqliteClient } from "../db/core/sqliteClient";
import type { DbClient } from "../db/core/types";
import { schemaStatus } from "./schemaStatusService";
import { verifyCurrentSchema } from "./schemaVerificationService";
import { safeError } from "./mysqlTarget";

async function main() {
  const [command, ...args] = process.argv.slice(2);
  if (!["version","verify","migrate"].includes(command??"")) throw new Error("用法：db:version / db:verify / db:migrate --confirm-stopped");
  const config=readDatabaseConfig();
  let db:DbClient|undefined;
  try {
    if(command==="migrate") {
      if(!args.includes("--confirm-stopped")) throw new Error("请先停止使用目标库的服务并完成备份，再指定 --confirm-stopped");
      db=await initializeDatabase();
      console.log(JSON.stringify(await schemaStatus(db),null,2));
      return;
    }
    // 诊断不得创建或修改 SQLite 文件。
    if(config.type==="SQLITE") {
      if(!fs.existsSync(config.path)) throw new Error("数据库文件不存在");
      db=new SqliteClient(new DatabaseSync(config.path,{readOnly:true}));
    } else db=await createDatabase(config);
    if(command==="version") {console.log(JSON.stringify(await schemaStatus(db),null,2));return;}
    const report=await verifyCurrentSchema(db);
    console.log(JSON.stringify(report,null,2));
    if(!report.passed)process.exitCode=1;
  } finally {await db?.close();}
}
void main().catch(error=>{console.error("[schema-cli]",safeError(error));process.exitCode=1;});
