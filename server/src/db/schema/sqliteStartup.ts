import type { DbClient } from "../core/types";
import { DatabaseError } from "../core/types";
import { IM_SQL } from "./imSchema";
import { upgradeSqliteImSettingsV46 } from "./imSettingsV46Migration";
import { upgradeSqliteImV47 } from "./imV47Migration";
import { upgradeSqlitePmDocV48 } from "./pmDocV48Migration";
import { schemaFingerprintV50, schemaFingerprintV52, schemaFingerprintV53, schemaFingerprintV54, schemaFingerprintV55, schemaFingerprintV56, schemaFingerprintV57, schemaFingerprintV58 } from "./version";
import { upgradeSqliteAndroidUpdatePolicyV58 } from "./androidUpdatePolicyV58Migration";
import { upgradeSqliteWebsiteDownloadPlatforms } from "./websiteDownloadPlatformV56";
import { upgradeSqliteMusicCredentialDiagnosticV57 } from "./musicCredentialDiagnosticV57Migration";
import { upgradeSqliteUserPermissionV59 } from "./userPermissionV59Migration";
import { NOTIFICATION_SQL } from "./notificationSchema";
import { LYRIC_FONT_SQL, LYRIC_FONT_SUBMISSION_SQL } from "./lyricFontSchema";
import { upgradeSqliteNotificationActionStateV51 } from "./notificationActionStateV51Migration";
import { upgradeSqliteMusicLinkLogsV50 } from "./musicLinkLogsV50Migration";
import { upgradeSqliteUpdateHistoryV54 } from "./updateHistoryV54Migration";
import { upgradeSqliteUpdateHistoryV55 } from "./updateHistoryV55Migration";
import { USER_DAILY_ACTIVITY_SQL } from "./userDailyActivitySchema";
import { CREDENTIAL_AUTHORIZATION_SQL } from "./credentialAuthorizationSchema";
import { KG_CREDENTIAL_DEVICE_SQL } from "./kgCredentialDeviceSchema";
import { ADMIN_LOGIN_AUDIT_SQL } from "./adminLoginAuditSchema";
import { DOWNLOAD_SOURCE_MATCH_SQL } from "./downloadSourceMatchSchema";
import { upgradeSqliteFaqV2 } from './faqV2Migration';
import { upgradeSqliteListeningCovers } from "./listeningCoverMigration";
import { SCHEMA_VERSION, schemaFingerprint, schemaFingerprintV38, schemaFingerprintV39, schemaFingerprintV40, schemaFingerprintV41, schemaFingerprintV42, schemaFingerprintV43, schemaFingerprintV44, schemaFingerprintV45, schemaFingerprintV46, schemaFingerprintV47, schemaFingerprintV48, schemaFingerprintV49, schemaFingerprintV51 } from "./version";
import { assertAppliedCurrent, assertNoUnresolvedMigrations, assertReadyMarker, assertVersionBounds, hasTrustedBaseline, readLatestLedger, recordVerifiedBaseline, startupValidationMode } from "./ledger";
import { verifySqliteCatalog } from "./sqliteBaseline";
import { assertReportPassed } from "./validator";
import { recordSchemaAdmission } from "./admissionTelemetry";

const incremental = [
  { version: 39, previousFingerprint: schemaFingerprintV38, fingerprint: schemaFingerprintV39, up: async (db: DbClient) => {
    for (const sql of DOWNLOAD_SOURCE_MATCH_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 40, previousFingerprint: schemaFingerprintV39, fingerprint: schemaFingerprintV40, up: upgradeSqliteListeningCovers },
  { version: 41, previousFingerprint: schemaFingerprintV40, fingerprint: schemaFingerprintV41, up: upgradeSqliteFaqV2 },
  { version: 42, previousFingerprint: schemaFingerprintV41, fingerprint: schemaFingerprintV42, up: async (db: DbClient) => {
    for (const sql of ADMIN_LOGIN_AUDIT_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 43, previousFingerprint: schemaFingerprintV42, fingerprint: schemaFingerprintV43, up: async (db: DbClient) => {
    for (const sql of (KG_CREDENTIAL_DEVICE_SQL+CREDENTIAL_AUTHORIZATION_SQL).split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 44, previousFingerprint: schemaFingerprintV43, fingerprint: schemaFingerprintV44, up: async (db: DbClient) => {
    for (const sql of USER_DAILY_ACTIVITY_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 45, previousFingerprint: schemaFingerprintV44, fingerprint: schemaFingerprintV45, up: async (db: DbClient) => {
    for (const sql of IM_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 46, previousFingerprint: schemaFingerprintV45, fingerprint: schemaFingerprintV46, up: upgradeSqliteImSettingsV46 },
  { version: 47, previousFingerprint: schemaFingerprintV46, fingerprint: schemaFingerprintV47, up: upgradeSqliteImV47 },
  { version: 48, previousFingerprint: schemaFingerprintV47, fingerprint: schemaFingerprintV48, up: upgradeSqlitePmDocV48 },
  { version: 49, previousFingerprint: schemaFingerprintV48, fingerprint: schemaFingerprintV49, up: async (db: DbClient) => {
    for (const sql of NOTIFICATION_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } },
  { version: 50, previousFingerprint: schemaFingerprintV49, fingerprint: schemaFingerprintV50, up: upgradeSqliteMusicLinkLogsV50 },
  { version: 51, previousFingerprint: schemaFingerprintV50, fingerprint: schemaFingerprintV51, up: upgradeSqliteNotificationActionStateV51 },
  { version: 52, previousFingerprint: schemaFingerprintV51, fingerprint: schemaFingerprintV52, up: async (db: DbClient) => {
    await db.execute(LYRIC_FONT_SQL);
  } },
  { version: 53, previousFingerprint: schemaFingerprintV52, fingerprint: schemaFingerprintV53, up: async (db: DbClient) => {
    // 兼容曾以 V52 空库基线初始化的 SQLite 实例。
    await db.execute(LYRIC_FONT_SQL);
    await db.execute(LYRIC_FONT_SUBMISSION_SQL);
  } },
  { version: 54, previousFingerprint: schemaFingerprintV53, fingerprint: schemaFingerprintV54, up: upgradeSqliteUpdateHistoryV54 },
  { version: 55, previousFingerprint: schemaFingerprintV54, fingerprint: schemaFingerprintV55, up: upgradeSqliteUpdateHistoryV55 },
  { version: 56, previousFingerprint: schemaFingerprintV55, fingerprint: schemaFingerprintV56, up: upgradeSqliteWebsiteDownloadPlatforms },
  { version: 57, previousFingerprint: schemaFingerprintV56, fingerprint: schemaFingerprintV57, up: upgradeSqliteMusicCredentialDiagnosticV57 },
  { version: 58, previousFingerprint: schemaFingerprintV57, fingerprint: schemaFingerprintV58, up: upgradeSqliteAndroidUpdatePolicyV58 },
  { version: 59, previousFingerprint: schemaFingerprintV58, fingerprint: schemaFingerprint, up: upgradeSqliteUserPermissionV59 },
];

/** 所有动作均由调用方持有 SQLite 跨进程写锁，失败整体回滚。 */
export async function prepareSqliteStartup(db: DbClient, expectedFingerprint: string, legacyBootstrap: () => Promise<void>, readOnly = false): Promise<void> {
  const admissionStart = Date.now();
  const mode = startupValidationMode();
  let row = await readLatestLedger(db);
  assertVersionBounds(row);
  if (row?.status && row.status !== "applied") throw new DatabaseError("DB_SCHEMA_NOT_READY", "SQLite 迁移账本存在未完成状态");
  if (row && Number(row.version) === SCHEMA_VERSION) {
    assertAppliedCurrent(row);
    await assertReadyMarker(db);
    await assertNoUnresolvedMigrations(db);
    if (mode === "FAST" && hasTrustedBaseline(row, expectedFingerprint)) {
      recordSchemaAdmission({mode:"FAST",dialect:"sqlite",durationMs:Date.now()-admissionStart,at:Date.now()});
      console.info("[schema] SQLite V" + SCHEMA_VERSION + " 可信基线有效，FAST 跳过历史迁移及完整校验");
      return;
    }
  } else {
    if (readOnly) throw new DatabaseError("DB_SCHEMA_NOT_READY", "只读启动禁止升级数据库");
    const installation = await db.queryOne("SELECT name FROM sqlite_master WHERE type='table' AND name='app_installation'");
    if (installation) await assertReadyMarker(db);
    if (row) await assertNoUnresolvedMigrations(db);
    if (row && Number(row.version) >= 38) {
      for (let version = Number(row.version)+1; version <= SCHEMA_VERSION; version++) {
        const migration = incremental.find(item => item.version===version);
        if (!migration) throw new DatabaseError("DB_SCHEMA_MIGRATION_MISSING", "缺少 SQLite v" + version + " 升级脚本");
        if (row.fingerprint!==migration.previousFingerprint) throw new DatabaseError("DB_SCHEMA_FINGERPRINT_MISMATCH", "SQLite 前置版本指纹不匹配");
        const start=Date.now();
        console.info("[schema] SQLite 开始升级 V" + (version-1) + " -> V" + version);
        await migration.up(db);
        await db.execute("INSERT INTO schema_migrations(version,fingerprint,status,started_at,completed_at) VALUES(?,?,'applied',?,?)", [version,migration.fingerprint,start,Date.now()]);
        row=await readLatestLedger(db);
        if (!row || Number(row.version)!==version) throw new DatabaseError("DB_SCHEMA_NOT_READY","SQLite 迁移未登记完成");
        console.info("[schema] SQLite V" + version + " 升级完成");
      }
    } else {
      // 旧 SQLite 账本可能只有跳跃式基线，保留历史兼容，不伪造逐版本流水。
      if (!row) {
        const tables=await db.query<{name:string}>("SELECT name FROM sqlite_master WHERE type=\x27table\x27 AND name NOT LIKE \x27sqlite_%\x27");
        const business=tables.filter(t=>t.name!=="schema_migrations"&&t.name!=="app_installation");
        if (business.length&&!business.some(t=>["device_info","app_settings","users"].includes(t.name))) throw new DatabaseError("DB_SCHEMA_RECOVERY","无法识别的历史 SQLite 数据库，禁止自动认领");
      }
      console.info("[schema] SQLite 建库或历史兼容基线");
      await legacyBootstrap();
    }
  }
  assertAppliedCurrent(await readLatestLedger(db));
  await assertReadyMarker(db);
  const report=await verifySqliteCatalog(db);
  assertReportPassed(report);
  if (!readOnly) await recordVerifiedBaseline(db,expectedFingerprint);
  recordSchemaAdmission({mode:"FULL",dialect:"sqlite",durationMs:Date.now()-admissionStart,at:Date.now()});
  console.info("[schema] SQLite V" + SCHEMA_VERSION + " 完整校验通过（" + report.durationMs + " ms）");
}
