import type { DbClient } from "../db/core/types";
import { assertSchemaCurrent } from "../db/schema/runner";
import { assertAppliedCurrent, assertNoUnresolvedMigrations, assertReadyMarker, hasTrustedBaseline, readLatestLedger } from "../db/schema/ledger";
import { mysqlExpectedFingerprint } from "../db/schema/validator";

/** 已由迁移引擎建立可信基线的主库不再重复扫描结构。 */
export async function validateDatabaseSwitch(db: DbClient): Promise<void> {
  if (db.dialect === "mysql") {
    const row = await readLatestLedger(db);
    assertAppliedCurrent(row);
    await assertReadyMarker(db);
    await assertNoUnresolvedMigrations(db);
    if (hasTrustedBaseline(row, mysqlExpectedFingerprint)) return;
  }
  await assertSchemaCurrent(db);
}
