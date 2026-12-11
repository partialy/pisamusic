import type { DbClient } from "../db/core/types";
import { verifyMysqlCatalog, type SchemaReport } from "../db/schema/validator";
import { verifySqliteCatalog } from "../db/schema/sqliteBaseline";
import { readLatestLedger, assertAppliedCurrent, assertNoUnresolvedMigrations, assertReadyMarker } from "../db/schema/ledger";

/** 只读诊断，不授予、撤销可信标记，不自动修复。 */
export async function verifyCurrentSchema(db:DbClient):Promise<SchemaReport> {
  await assertReadyMarker(db);
  assertAppliedCurrent(await readLatestLedger(db));
  await assertNoUnresolvedMigrations(db);
  return db.dialect==="mysql"?verifyMysqlCatalog(db):verifySqliteCatalog(db);
}
