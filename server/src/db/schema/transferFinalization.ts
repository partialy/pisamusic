import { DatabaseError, type DbClient } from "../core/types";
import { MysqlClient } from "../core/mysqlClient";
import { SqliteClient } from "../core/sqliteClient";
import { markTransferReady } from "../installationStore";
import { assertAppliedCurrent, assertNoUnresolvedMigrations, invalidateBaseline, migrationLockTimeoutMs, readLatestLedger } from "./ledger";
import { verifyMysqlCatalog, assertReportPassed } from "./validator";
import { verifySqliteCatalog } from "./sqliteBaseline";

/** 复制结果必须独立验证，校验失败不提升 ready；目标基线留待正常启动重新建立。 */
export async function finalizeVerifiedTransfer(db:DbClient,taskId:string):Promise<void>{
  const verify=async(locked:DbClient)=>{
    const row=await readLatestLedger(locked);
    assertAppliedCurrent(row);
    await assertNoUnresolvedMigrations(locked);
    const marker=await locked.queryOne<{transfer_status:string;transfer_task_id:string|null}>("SELECT transfer_status,transfer_task_id FROM app_installation WHERE id=1");
    if(marker?.transfer_status!=="incomplete"||marker.transfer_task_id!==taskId)throw new DatabaseError("DB_TRANSFER_INCOMPLETE","目标复制任务标记不匹配");
    await invalidateBaseline(locked,row);
    const report=locked.dialect==="mysql"?await verifyMysqlCatalog(locked):await verifySqliteCatalog(locked);
    assertReportPassed(report);
    await markTransferReady(locked);
  };
  if(db instanceof MysqlClient)return db.withSchemaLock(migrationLockTimeoutMs(),verify);
  if(db instanceof SqliteClient)return db.withSchemaLock(verify);
  throw new DatabaseError("DB_SCHEMA_LOCK_REQUIRED","复制完成校验需要数据库升级锁");
}
