import { CLOUD_DELETION_TABLE, STORAGE_UPLOAD_TABLE } from "./storageUploadSchema";
import {
  auditedFileMigrationTablesV26, fileMigrationTableNames, fileMigrationTablesV26,
  upgradeMysqlFileMigrationAudit, upgradeMysqlFileMigrations, upgradeSqliteFileMigrationAudit,
} from "./fileMigrations";
import { upgradeMysqlStorageUploads } from "./storageUploadMigration";
import { upgradeMysqlAnnouncements, upgradeSqliteAnnouncements } from "./announcementMigration";
import { upgradeMysqlCheckin } from "./checkinMigration";
import { upgradeMysqlMusicLinkSchema } from "./musicLinkCacheMigration";
import { upgradeMysqlMusicLinkHourlyStats } from "./musicLinkHourlyStatsMigration";
import { upgradeMysqlMusicCredentials } from "./musicCredentialMigration";
import { upgradeMysqlMusicCredentialsV24, upgradeSqliteMusicCredentialsV24 } from "./musicCredentialContributeMigration";
import { upgradeMysqlSongPlayback } from "./songPlaybackMigration";
import { songPlaybackTableNames } from "./mysql/songPlayback";
import { authGuardTableNames } from './mysql/authGuard';
import { upgradeMysqlMusicLinkLogs } from './musicLinkLogsMigration';
import { upgradeMysqlAuthGuard } from './authGuardMigration';
import { faqTableNames } from "./mysql/faqItems";
import { upgradeMysqlFaqItems } from "./faqMigration";
import { upgradeMysqlScheduledTasks } from "./scheduledTaskMigration";
import { scheduledTaskTableNames } from "./mysql/scheduledTasks";
import { musicCredentialTableNames, musicCredentialTables, musicCredentialTablesV18 } from "./mysql/musicCredentials";
import { upgradeMysqlFeedback, upgradeSqliteFeedback } from "./feedbackMigration";
import { upgradeMysqlFeedbackReply } from "./feedbackReplyMigration";
import { validatePlaylistCoverSchema } from "./playlistCoverValidation";
import { validateSongDownloadSchema } from "./songDownloadValidation";
import { upgradeMysqlPlaylistCovers } from "./playlistCoverMigration";
import { upgradeMysqlSidebarMenus } from "./sidebarMenuMigration";
import { upgradeMysqlSongDownloads } from "./songDownloadMigration";
import { upgradeMysqlQuotaVipV10, upgradeSqliteQuotaVipV10 } from "./songDownloadV10Migration";
import { seedDefaultVipTier } from "./songDownloadV10Migration";
import { upgradeMysqlSync, upgradeSqliteSync } from "./syncMigration";
import { upgradeMysqlUserPermissions } from "./userPermissionMigration";
import { upgradeMysqlWebsiteAnalytics, upgradeSqliteWebsiteAnalytics } from "./websiteAnalyticsMigration";
import { ensureInstallationSchema, markTransferIncomplete } from "../installationStore";
import { createHash } from "node:crypto";
import { DatabaseError, DbClient } from "../core/types";
import { MYSQL_TABLES, MYSQL_TABLES_V27, MYSQL_TABLES_V28, MYSQL_TABLES_V29, MYSQL_TABLES_V30, MYSQL_TABLES_V31, MYSQL_TABLES_V32, MYSQL_TABLES_V33, MYSQL_TABLES_V34, MYSQL_TABLES_V35, MYSQL_TABLES_V36, MYSQL_TABLES_V37, MYSQL_TABLES_V38, MYSQL_TABLES_V39 } from "./mysql/tables";
import { upgradeMysqlUserAccount, upgradeSqliteUserAccount } from "./userAccountMigration";
import { upgradeMysqlUserProfileV29, upgradeSqliteUserProfileV29, userProfileV29SchemaVersion } from "./userAccountV29Migration";
import { DISCOVER_NATIVE_SCHEMA_VERSION, upgradeMysqlDiscoverNative, upgradeMysqlTables } from "./discoverNativeMigration";
import { contributionTables } from "./contributionSchema";
import { playbackSourceTracesTable } from "./playbackSourceTracesSchema";
import { clientLogTables } from "./clientLogsSchema";
import { discoverNativeTableNames } from "./mysql/discoverNative";
import { MYSQL_ARCHIVE_TABLES } from "./mysql/archives";
export { MYSQL_TABLES } from "./mysql/tables";
export { MYSQL_ARCHIVE_TABLES } from "./mysql/archives";
import { playerThemeTables } from "./playerThemeSchema";
import { extraQuotaLedgerMetaTable } from "./extraQuotaLedgerSchema";
import { userBenefitGrantTables } from './userBenefitGrantSchema';
import { contributorGrowthTables } from './contributorGrowthSchema';
import { migrateContributorGrowth } from './contributorGrowthMigration';
import { userDeviceAuditTables } from "./userDeviceAuditSchema";
import { downloadSourceMatchTable } from "./downloadSourceMatchSchema";
import { listeningCoverTables, upgradeMysqlListeningCovers, upgradeSqliteListeningCovers } from './listeningCoverMigration';
export const SCHEMA_VERSION = 40;
const schemaFingerprintV39 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V39, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV38 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V38, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV37 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V37, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV36 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V36, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV35 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V35, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV34 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V34, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprint = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV33 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V33, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV32 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V32, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV31 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V31, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV30 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V30, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV29 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V29, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV28 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V28, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV27 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V27, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV25 = MYSQL_TABLES_V27.filter(table => !fileMigrationTableNames.includes(table.name));
const schemaFingerprintV25 = createHash("sha256").update(JSON.stringify({ tables: tablesV25, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV26 = createHash("sha256")
  .update(JSON.stringify({ tables: [...tablesV25, ...fileMigrationTablesV26], archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintAuditedV26 = createHash("sha256")
  .update(JSON.stringify({ tables: [...tablesV25, ...auditedFileMigrationTablesV26], archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV24 = tablesV25.filter(table => table.name !== STORAGE_UPLOAD_TABLE && table.name !== CLOUD_DELETION_TABLE);
const schemaFingerprintV24 = createHash("sha256").update(JSON.stringify({ tables: tablesV24, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV23 = tablesV24.map(table => {
  if (table.name !== "music_source_credentials") return table;
  return musicCredentialTablesV18.find(item => item.name === "music_source_credentials") ?? table;
});
export const schemaFingerprintV23 = createHash("sha256").update(JSON.stringify({ tables: tablesV23, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV22 = tablesV23.filter(table => table.name !== 'music_link_logs');
export const schemaFingerprintV22 = createHash('sha256').update(JSON.stringify({ tables: tablesV22, archives: MYSQL_ARCHIVE_TABLES })).digest('hex');
const tablesV21 = tablesV22.filter(table => !authGuardTableNames.includes(table.name));
export const schemaFingerprintV21 = createHash("sha256").update(JSON.stringify({ tables: tablesV21, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV20 = tablesV21.filter(table => !faqTableNames.includes(table.name));
export const schemaFingerprintV20 = createHash("sha256").update(JSON.stringify({ tables: tablesV20, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV19 = tablesV20.filter(table => !songPlaybackTableNames.includes(table.name));
const schemaFingerprintV19 = createHash("sha256").update(JSON.stringify({ tables: tablesV19, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV18 = tablesV19.filter(table => !scheduledTaskTableNames.includes(table.name));
const schemaFingerprintV18 = createHash("sha256").update(JSON.stringify({ tables: tablesV18, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const tablesV17 = tablesV18.filter(table => !musicCredentialTableNames.includes(table.name));
const schemaFingerprintV17 = createHash("sha256").update(JSON.stringify({ tables: tablesV17, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
const schemaFingerprintV12 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_link_cache", "music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
const schemaFingerprintV13 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
const schemaFingerprintV14 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
const schemaFingerprintV16 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => table.name !== "music_link_cache_stats_hourly"), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
const ledgerSql = `CREATE TABLE schema_migrations (
 version BIGINT NOT NULL PRIMARY KEY, fingerprint VARCHAR(64) NOT NULL,
 status VARCHAR(16) NOT NULL, task_id VARCHAR(191) NOT NULL,
 created_objects_json LONGTEXT NOT NULL, started_at BIGINT NOT NULL, completed_at BIGINT NULL,
 error_code VARCHAR(64) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`;
interface MigrationRow { version: number; fingerprint: string; status: string }
async function assertMysqlVersion(client: DbClient): Promise<void> {
  const version = await client.queryOne<{ version: string }>("SELECT VERSION() AS version");
  if (!version?.version.startsWith("5.7.")) throw new DatabaseError("DB_VERSION", "当前方案仅允许 MySQL 5.7");
}
async function assertTransferReady(client: DbClient): Promise<void> {
  const table = client.dialect === "mysql"
    ? await client.queryOne("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='app_installation'")
    : await client.queryOne("SELECT name FROM sqlite_master WHERE type='table' AND name='app_installation'");
  if (!table) return;
  const marker = await client.queryOne<{transfer_status:string}>("SELECT transfer_status FROM app_installation WHERE id=1");
  if (!marker || marker.transfer_status !== "ready") throw new DatabaseError("DB_TRANSFER_INCOMPLETE", "数据库复制未完成，禁止启动业务或重新安装");
}
export async function assertSchemaCurrent(client: DbClient, allowIncompleteTransfer = false): Promise<void> {
  if (!allowIncompleteTransfer) await assertTransferReady(client);
  if (client.dialect !== "mysql") return;
  const row = await client.queryOne<MigrationRow>("SELECT version, fingerprint, status FROM schema_migrations ORDER BY version DESC LIMIT 1");
  if (!row || Number(row.version) !== SCHEMA_VERSION || row.status !== "applied") {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "MySQL Schema 未完成初始化或版本不匹配");
  }
  for (const table of [...MYSQL_TABLES.filter(table => fileMigrationTableNames.includes(table.name)), ...contributionTables, ...contributorGrowthTables, ...userDeviceAuditTables, playbackSourceTracesTable, downloadSourceMatchTable]) {
    await validateRecoveryTable(client, table.name, table.createSql);
  }
  for (const table of MYSQL_TABLES.filter(table => userBenefitGrantTables.some(t => t.name === table.name) || table.name === extraQuotaLedgerMetaTable.name || playerThemeTables.some(t => t.name === table.name) || clientLogTables.some(t => t.name === table.name) || table.name === STORAGE_UPLOAD_TABLE || table.name === CLOUD_DELETION_TABLE || table.name === 'music_link_logs' || authGuardTableNames.includes(table.name) || faqTableNames.includes(table.name) || songPlaybackTableNames.includes(table.name) || scheduledTaskTableNames.includes(table.name) || musicCredentialTableNames.includes(table.name) || (discoverNativeTableNames as readonly string[]).includes(table.name) || ["users", "feedback", "announcements", "site_visit_records", "download_records", "site_page_view_records", "playlist_cover_resources", "playlist_cover_refs", "song_download_quota_states", "song_download_batches", "song_download_records", "song_download_vip_tiers", "song_download_extra_logs", "redemption_codes", "redemption_logs", "sidebar_menu_config", "sidebar_menu_icon_uploads", "user_permissions", "user_checkin_states", "user_checkin_logs", "music_link_cache", "music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name))) {
    await validateRecoveryTable(client, table.name, table.createSql);
  }
  for (const table of MYSQL_TABLES.filter(table => listeningCoverTables.includes(table.name))) await validateRecoveryTable(client, table.name, table.createSql);
  await validatePlaylistCoverSchema(client);
  await validateSongDownloadSchema(client);
  const legacyUvIndex = await client.queryOne("SELECT INDEX_NAME FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='site_visit_records' AND INDEX_NAME='ux_site_visit_day_visitor'");
  if (legacyUvIndex) throw new DatabaseError("DB_SCHEMA_NOT_READY", "旧 UV 唯一索引尚未移除，域名统计 Schema 不完整");
}
/** 仅用于已确认的空目标库。DDL隐式提交，失败保留账本和已创建对象，绝不自动删库。 */
export async function initializeSchema(client: DbClient, taskId = "manual-initialization", transferTaskId?: string): Promise<void> {
  if (client.dialect === "sqlite") {
    if (transferTaskId) await markTransferIncomplete(client, transferTaskId);
    else await assertTransferReady(client);
    await initializeSqliteSchemaMetadata(client); return;
  }
  if (!/^[a-zA-Z0-9_-]{1,191}$/.test(taskId)) throw new DatabaseError("DB_SCHEMA_TASK", "Schema 任务标识无效");
  await assertMysqlVersion(client);
  const tables = await client.query<{ name: string }>("SELECT TABLE_NAME AS name FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE()");
  if (tables.length) throw new DatabaseError("DB_TARGET_NOT_EMPTY", "目标库必须为空；已有Schema也不能自动重新初始化");
  if (transferTaskId) await markTransferIncomplete(client, transferTaskId);
  await client.execute(ledgerSql);
  const created = ["schema_migrations"];
  await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)", [SCHEMA_VERSION, schemaFingerprint, "applying", taskId, JSON.stringify(created), Date.now()]);
  const record = () => client.execute("UPDATE schema_migrations SET created_objects_json=? WHERE version=?", [JSON.stringify(created), SCHEMA_VERSION]);
  try {
    for (const table of [...MYSQL_TABLES, ...MYSQL_ARCHIVE_TABLES]) {
      // 先登记意图；崩溃后不能将未记账对象误认为其他任务资产。
      created.push(table.name); await record();
      await client.execute(table.createSql);
    }
    for (const table of MYSQL_TABLES) for (const ddl of table.foreignSql) await client.execute(ddl);
    await seedDefaultVipTier(client);
    await ensureInstallationSchema(client);
    await client.execute("UPDATE schema_migrations SET status=?,completed_at=? WHERE version=?", ["applied", Date.now(), SCHEMA_VERSION]);
  } catch {
    await client.execute("UPDATE schema_migrations SET status=?,error_code=? WHERE version=?", ["failed", "DDL_FAILED", SCHEMA_VERSION]).catch(() => undefined);
    throw new DatabaseError("DB_SCHEMA_FAILED", "MySQL Schema 初始化失败；保留任务账本，禁止自动清理或重试覆盖");
  }
}
export const initializeMysqlSchema = initializeSchema;
/** SQLite业务结构由现有appDb先行升级，此处仅维护版本账本。 */
export async function initializeSqliteSchemaMetadata(client: DbClient): Promise<void> {
  if (client.dialect !== "sqlite") throw new DatabaseError("DB_SCHEMA_MODE", "仅适用于 SQLite");
  await client.execute("CREATE TABLE IF NOT EXISTS schema_migrations (version INTEGER PRIMARY KEY, fingerprint TEXT NOT NULL, status TEXT NOT NULL, started_at INTEGER NOT NULL, completed_at INTEGER)");
  await ensureInstallationSchema(client);
  await validatePlaylistCoverSchema(client);
  await validateSongDownloadSchema(client);
  await client.transaction(async tx => {
    const latest = await tx.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (latest && ((Number(latest.version) < 1 || Number(latest.version) > SCHEMA_VERSION) || latest.status !== "applied")) {
      throw new DatabaseError("DB_SCHEMA_NOT_READY", "SQLite Schema 账本版本不匹配");
    }
    await upgradeSqliteFileMigrationAudit(tx);
    await upgradeSqliteUserAccount(tx);
    await upgradeSqliteUserProfileV29(tx);
    await upgradeSqliteListeningCovers(tx);
    if ((!latest || Number(latest.version) < 37) && await tx.queryOne("SELECT name FROM sqlite_master WHERE type='table' AND name='music_contributor_growth'") && await tx.queryOne("SELECT user_id FROM music_contributors LIMIT 1")) await migrateContributorGrowth(tx);
    if (!latest || Number(latest.version) < SCHEMA_VERSION) await tx.execute("INSERT INTO schema_migrations(version,fingerprint,status,started_at,completed_at) VALUES(?,?,?,?,?)", [SCHEMA_VERSION, schemaFingerprint, "applied", Date.now(), Date.now()]);
  });
}


interface RecoveryLedger extends MigrationRow { task_id: string; created_objects_json: string }
interface MysqlColumn { name: string; type: string; nullable: string; extra: string }
interface MysqlIndex { name: string; column: string; position: number; nonUnique: number; prefix: number | null }
const normalizeMysqlType = (value: string) => value.toLowerCase().replace(/\b(bigint|int|integer|tinyint|smallint|mediumint)\(\d+\)/g, "$1").replace(/\binteger\b/g, "int").replace(/\s+/g, " ").trim();
const installationSql = `CREATE TABLE app_installation (
 id INTEGER PRIMARY KEY, installation_id VARCHAR(64) NOT NULL,
 initialized_at BIGINT NULL, transfer_status VARCHAR(16) NOT NULL,
 transfer_task_id VARCHAR(191) NULL, legacy_user_tokens INTEGER NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin`;
/** 仅认领与当前显式 DDL 一致的已创建对象，绝不通过 IF NOT EXISTS 掩盖结构冲突。 */
export async function validateRecoveryTable(client: DbClient, name: string, ddl: string): Promise<void> {
  const columns = await client.query<MysqlColumn>("SELECT COLUMN_NAME AS name,COLUMN_TYPE AS type,IS_NULLABLE AS nullable,EXTRA AS extra FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? ORDER BY ORDINAL_POSITION", [name]);
  const body = ddl.slice(ddl.indexOf("(") + 1, ddl.lastIndexOf(")"));
  const expected = [...body.matchAll(/(?:^|,\s*|\n\s*)`?([A-Za-z_][A-Za-z0-9_]*)`?\s+((?:BIGINT|INTEGER|INT|VARCHAR\(\d+\)|LONGTEXT|DOUBLE|DECIMAL\([\d,]+\)|TEXT)(?:[ \t]+UNSIGNED)?)(?=[ \t,\r\n]|$)[ \t]*([^\n]*?)(?=,\s*(?:\n|[A-Za-z_`])|\n|$)/gi)];
  if (!expected.length || columns.length !== expected.length) throw new DatabaseError("DB_SCHEMA_RECOVERY", `表 ${name} 字段集合不匹配，禁止自动认领`);
  for (const match of expected) {
    const column = columns.find(item => item.name === match[1]);
    const nullable = !/NOT NULL|PRIMARY KEY/i.test(match[3]!.split(/GENERATED/i)[0]!);
    if (!column || normalizeMysqlType(column.type) !== normalizeMysqlType(match[2]!) || (column.nullable === "YES") !== nullable || /auto_increment/i.test(column.extra) !== /AUTO_INCREMENT/i.test(match[3]!)) throw new DatabaseError("DB_SCHEMA_RECOVERY", `表 ${name}.${match[1]} 类型或约束不匹配`);
  }
  const indexes = await client.query<MysqlIndex>("SELECT INDEX_NAME AS name,COLUMN_NAME AS `column`,SEQ_IN_INDEX AS position,NON_UNIQUE AS nonUnique,SUB_PART AS prefix FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? ORDER BY INDEX_NAME,SEQ_IN_INDEX", [name]);
  const required = [...ddl.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)];
  for (const column of expected) if (/PRIMARY KEY/i.test(column[3]!)) required.push(["", "PRIMARY KEY", undefined, undefined, "`" + column[1] + "`"] as unknown as RegExpExecArray);
  for (const match of required) {
    const indexName = match[1] === "PRIMARY KEY" ? "PRIMARY" : (match[2] ?? match[3])!;
    const fields = [...match[4]!.matchAll(/`([^`]+)`/g)].map(item => item[1]);
    const actual = indexes.filter(item => item.name === indexName).sort((a,b)=>Number(a.position)-Number(b.position));
    if (actual.length !== fields.length || actual.some((item,i)=>item.column !== fields[i] || item.prefix !== null || Boolean(Number(item.nonUnique)) !== !/^(PRIMARY|UNIQUE)/.test(match[1]!))) throw new DatabaseError("DB_SCHEMA_RECOVERY", `表 ${name} 索引 ${indexName} 不匹配`);
  }
  const engine = await client.queryOne<{engine:string}>("SELECT ENGINE AS engine FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name]);
  if (engine?.engine.toLowerCase() !== "innodb") throw new DatabaseError("DB_SCHEMA_RECOVERY", `表 ${name} 不是 InnoDB`);
}
/** 显式复制/恢复可补建本版本中断的 DDL；普通启动仍严格拒绝半成品。 */
async function resumeTransferSchema(client: DbClient, taskId: string, tables: {name:string}[]): Promise<void> {
  const definitions = [...MYSQL_TABLES, ...MYSQL_ARCHIVE_TABLES];
  const allowed = new Set(["schema_migrations", "app_installation", ...definitions.map(table=>table.name)]);
  const existing = new Set(tables.map(table=>table.name));
  if (tables.some(table=>!allowed.has(table.name))) throw new DatabaseError("DB_SCHEMA_RECOVERY", "目标存在未受控表，禁止补建");
  // 在校验旧账本和旧任务标识之前，不更新安装标记。
  if (existing.has("app_installation")) await validateRecoveryTable(client, "app_installation", installationSql);
  const marker = existing.has("app_installation") ? await client.queryOne<{transfer_status:string;transfer_task_id:string|null}>("SELECT transfer_status,transfer_task_id FROM app_installation WHERE id=1") : null;
  if (marker && !["ready", "incomplete"].includes(marker.transfer_status)) throw new DatabaseError("DB_SCHEMA_RECOVERY", "目标安装标记无效");
  let ledger: RecoveryLedger | null = null;
  if (existing.has("schema_migrations")) {
    await validateRecoveryTable(client, "schema_migrations", ledgerSql);
    const rows = await client.query<RecoveryLedger>("SELECT version,fingerprint,status,task_id,created_objects_json FROM schema_migrations ORDER BY version DESC");
    if (rows.length > 1) throw new DatabaseError("DB_SCHEMA_RECOVERY", "中断账本包含非预期版本记录");
    ledger = rows[0] ?? null;
  }
  let created: string[];
  if (!ledger) {
    if (!existing.has("app_installation") || [...existing].some(name=>name!=="app_installation"&&name!=="schema_migrations") || (marker && (marker.transfer_status!=="incomplete" || !marker.transfer_task_id))) throw new DatabaseError("DB_SCHEMA_RECOVERY", "无账本目标不符合复制早期中断形态");
    created = ["schema_migrations"];
  } else {
    if (Number(ledger.version)!==SCHEMA_VERSION || ledger.fingerprint!==schemaFingerprint || !["applying","failed"].includes(ledger.status) || !/^[a-zA-Z0-9_-]{1,191}$/.test(ledger.task_id)) throw new DatabaseError("DB_SCHEMA_RECOVERY", "中断账本版本、指纹或状态不匹配");
    let recorded:unknown;
    try { recorded=JSON.parse(ledger.created_objects_json); } catch { throw new DatabaseError("DB_SCHEMA_RECOVERY", "中断账本对象清单无效"); }
    const order=["schema_migrations",...definitions.map(table=>table.name)];
    if (!Array.isArray(recorded) || !recorded.length || recorded.length>order.length || recorded.some((name,i)=>name!==order[i])) throw new DatabaseError("DB_SCHEMA_RECOVERY", "中断账本对象顺序不匹配");
    created=recorded as string[];
    if ([...existing].some(name=>name!=="app_installation"&&!created.includes(name))) throw new DatabaseError("DB_SCHEMA_RECOVERY", "发现未在中断账本登记的对象");
    if (marker && (marker.transfer_status!=="incomplete" || !marker.transfer_task_id)) throw new DatabaseError("DB_SCHEMA_RECOVERY", "中断账本缺少复制防护标记");
  }
  for (const table of definitions) if (existing.has(table.name)) await validateRecoveryTable(client,table.name,table.createSql);
  const constraints = await client.query<{tableName:string;name:string;columnName:string;refTable:string;refColumn:string;position:number;deleteRule:string;updateRule:string}>("SELECT k.TABLE_NAME AS tableName,k.CONSTRAINT_NAME AS name,k.COLUMN_NAME AS columnName,k.REFERENCED_TABLE_NAME AS refTable,k.REFERENCED_COLUMN_NAME AS refColumn,k.ORDINAL_POSITION AS position,r.DELETE_RULE AS deleteRule,r.UPDATE_RULE AS updateRule FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE k JOIN INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA=k.CONSTRAINT_SCHEMA AND r.TABLE_NAME=k.TABLE_NAME AND r.CONSTRAINT_NAME=k.CONSTRAINT_NAME WHERE k.TABLE_SCHEMA=DATABASE() AND k.REFERENCED_TABLE_NAME IS NOT NULL ORDER BY k.TABLE_NAME,k.CONSTRAINT_NAME,k.ORDINAL_POSITION");
  const foreign = MYSQL_TABLES.flatMap(table=>table.foreignSql.map(sql=>({table:table.name,sql,match:/CONSTRAINT\s+`([^`]+)`\s+FOREIGN KEY\s*\(([^)]+)\)\s+REFERENCES\s+`([^`]+)`\s*\(([^)]+)\)/i.exec(sql)})));
  for (const constraint of constraints) {
    const expected=foreign.find(item=>item.table===constraint.tableName&&item.match?.[1]===constraint.name);
    const index=Number(constraint.position)-1;
    const fields=(value:string)=>[...value.matchAll(/`([^`]+)`/g)].map(match=>match[1]);
    if (!expected?.match || expected.match[3]!==constraint.refTable || fields(expected.match[2]!)[index]!==constraint.columnName || fields(expected.match[4]!)[index]!==constraint.refColumn || constraint.deleteRule.replace("RESTRICT","NO ACTION")!==( /ON DELETE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(expected.sql)?.[1] ?? "NO ACTION").replace("RESTRICT","NO ACTION") || constraint.updateRule.replace("RESTRICT","NO ACTION")!==( /ON UPDATE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(expected.sql)?.[1] ?? "NO ACTION").replace("RESTRICT","NO ACTION")) throw new DatabaseError("DB_SCHEMA_RECOVERY", "目标存在不兼容外键");
  }
  await markTransferIncomplete(client,taskId);
  if (!existing.has("schema_migrations")) await client.execute(ledgerSql);
  if (!ledger) await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",[SCHEMA_VERSION,schemaFingerprint,"applying",taskId,JSON.stringify(created),Date.now()]);
  else await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?",[SCHEMA_VERSION]);
  try {
    for (const table of definitions) {
      if (!created.includes(table.name)) { created.push(table.name); await client.execute("UPDATE schema_migrations SET created_objects_json=? WHERE version=?",[JSON.stringify(created),SCHEMA_VERSION]); }
      if (!existing.has(table.name)) await client.execute(table.createSql);
    }
    for (const item of foreign) {
      if (!item.match) throw new DatabaseError("DB_SCHEMA_RECOVERY", "受控外键定义无法解析");
      if (!constraints.some(constraint=>constraint.tableName===item.table&&constraint.name===item.match![1])) await client.execute(item.sql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",[Date.now(),SCHEMA_VERSION]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?",[SCHEMA_VERSION]).catch(()=>undefined);
    throw error;
  }
}

/** 按库内 Schema 账本独立启动，不依赖本机迁移记录。 */
export async function prepareDatabaseSchema(client: DbClient, transferTaskId?: string): Promise<void> {
  if (client.dialect === "sqlite") {
    if (transferTaskId) await markTransferIncomplete(client, transferTaskId);
    else await assertTransferReady(client);
    const { CREATE_SQL } = await import("../appDb.js");
    const { APP_SHARE_TRACKING_SQL } = await import("../appShareTrackingSchema.js");
    await upgradeSqliteWebsiteAnalytics(client);
    await upgradeSqliteSync(client);
    await upgradeSqliteFeedback(client);
    await upgradeSqliteAnnouncements(client);
    await upgradeSqliteQuotaVipV10(client);
    await upgradeSqliteMusicCredentialsV24(client);
    for (const statement of (CREATE_SQL + APP_SHARE_TRACKING_SQL).split(";")) {
      if (statement.trim()) await client.execute(statement);
    }
    await seedDefaultVipTier(client);
    await initializeSqliteSchemaMetadata(client);
    return;
  }
  await assertMysqlVersion(client);
  const tables = await client.query<{ name: string }>("SELECT TABLE_NAME AS name FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE()");
  if (!tables.length) await initializeSchema(client, "standalone-initialization", transferTaskId);
  else {
    const hasLedger = tables.some(table=>table.name === "schema_migrations");
    let row = hasLedger ? await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1") : null;
    const pendingUpgradeVersion = row && row.status !== "applied" ? Number(row.version) : 0;
    const resumableUpgrade = pendingUpgradeVersion >= 3 && pendingUpgradeVersion <= SCHEMA_VERSION &&
      await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status='applied'", [pendingUpgradeVersion - 1]);
    if (transferTaskId && (!row || (row.status !== "applied" && !resumableUpgrade))) {
      await resumeTransferSchema(client, transferTaskId, tables);
      return;
    }
    if (transferTaskId) {
      if (!row || (row.status !== "applied" && ![3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,27,28,29,30,31,32,33,34,35,36,37,38,SCHEMA_VERSION].includes(Number(row.version))) || (Number(row.version) < 1 || Number(row.version) > SCHEMA_VERSION)) throw new DatabaseError("DB_SCHEMA_RECOVERY", "目标 Schema 版本不可认领");
      if (tables.some(table=>table.name === "app_installation")) {
        const marker = await client.queryOne<{transfer_status:string;transfer_task_id:string|null}>("SELECT transfer_status,transfer_task_id FROM app_installation WHERE id=1");
        if (!marker || !["ready","incomplete"].includes(marker.transfer_status)) throw new DatabaseError("DB_SCHEMA_RECOVERY", "目标安装标记无效");
      }
      await markTransferIncomplete(client, transferTaskId);
    } else await assertTransferReady(client);
    if (row?.status === "applied" && Number(row.version) === 1) {
      // 升级仅新增安装元数据，不以旧代码包指纹决定准入。
      for (const table of tablesV17.filter(table => !["site_page_view_records", "playlist_cover_resources", "playlist_cover_refs", "song_download_quota_states", "song_download_batches", "song_download_records", "song_download_vip_tiers", "song_download_extra_logs", "redemption_codes", "redemption_logs", "sidebar_menu_config", "sidebar_menu_icon_uploads", "user_permissions", "user_checkin_states", "user_checkin_logs", "music_link_cache", "music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name))) {
        const columns = await client.query<{name:string}>("SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [table.name]);
        const actual = new Set(columns.map(column => column.name));
        if (table.columns.some(column => !["announcement_version", "delivery_json", "vip_level", "extra_balance", "regular_charged_count", "extra_charged_count"].includes(column.name) && column.name !== "domain" && column.name !== "sync_log_floor" && !["user_id", "device_kind", "device_id"].includes(column.name) && !actual.has(column.name))) throw new DatabaseError("DB_SCHEMA_NOT_READY", `业务表 ${table.name} 缺少必要字段`);
      }
      await ensureInstallationSchema(client);
      await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at,completed_at) VALUES(?,?,?,?,?,?,?)", [2, schemaFingerprint, "applied", "upgrade-v2-installation", JSON.stringify(["app_installation"]), Date.now(), Date.now()]);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 2 && row.status === "applied") || (Number(row.version) === 3 && row.status !== "applied"))) {
      await upgradeMysqlWebsiteAnalytics(client, schemaFingerprint, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 3 && row.status === "applied") || (Number(row.version) === 4 && row.status !== "applied"))) await upgradeMysqlSync(client, schemaFingerprint, validateRecoveryTable);
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 4 && row.status === "applied") || (Number(row.version) === 5 && row.status !== "applied"))) await upgradeMysqlPlaylistCovers(client, schemaFingerprint, validateRecoveryTable);
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 5 && row.status === "applied") || (Number(row.version) === 6 && row.status !== "applied"))) await upgradeMysqlSongDownloads(client, schemaFingerprint, validateRecoveryTable);
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 6 && row.status === "applied") || (Number(row.version) === 7 && row.status !== "applied"))) await upgradeMysqlFeedback(client, schemaFingerprint, validateRecoveryTable);
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 7 && row.status === "applied") || (Number(row.version) === 8 && row.status !== "applied"))) await upgradeMysqlSidebarMenus(client, schemaFingerprint, validateRecoveryTable);
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 8 && row.status === "applied") || (Number(row.version) === 9 && row.status !== "applied"))) {
      await upgradeMysqlAnnouncements(client, schemaFingerprint, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 9 && row.status === "applied") || (Number(row.version) === 10 && row.status !== "applied"))) {
      await upgradeMysqlQuotaVipV10(client, schemaFingerprint, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 10 && row.status === "applied") || (Number(row.version) === 11 && row.status !== "applied"))) {
      await upgradeMysqlUserPermissions(client, schemaFingerprint, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 11 && row.status === "applied") || (Number(row.version) === 12 && row.status !== "applied"))) {
      await upgradeMysqlCheckin(client, schemaFingerprintV12, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 12 && row.status === "applied") || (Number(row.version) === 13 && row.status !== "applied"))) {
      await upgradeMysqlMusicLinkSchema(client, 13, schemaFingerprintV13, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 13 && row.status === "applied") || (Number(row.version) === 14 && row.status !== "applied"))) {
      await upgradeMysqlMusicLinkSchema(client, 14, schemaFingerprintV14, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 14 && row.status === "applied") || (Number(row.version) === 15 && row.status !== "applied"))) {
      await upgradeMysqlMusicLinkSchema(client, 15, schemaFingerprintV16, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 15 && row.status === "applied") || (Number(row.version) === 16 && row.status !== "applied"))) {
      await upgradeMysqlFeedbackReply(client, schemaFingerprintV16, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 16 && row.status === "applied") || (Number(row.version) === 17 && row.status !== "applied"))) {
      await upgradeMysqlMusicLinkHourlyStats(client, schemaFingerprintV17, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 17 && row.status === "applied") || (Number(row.version) === 18 && row.status !== "applied"))) {
      await upgradeMysqlMusicCredentials(client, schemaFingerprintV18, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 18 && row.status === "applied") || (Number(row.version) === 19 && row.status !== "applied"))) {
      await upgradeMysqlScheduledTasks(client, schemaFingerprintV19, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 19 && row.status === "applied") || (Number(row.version) === 20 && row.status !== "applied"))) {
      await upgradeMysqlSongPlayback(client, schemaFingerprintV20, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 20 && row.status === "applied") || (Number(row.version) === 21 && row.status !== "applied"))) {
      if (Number(row.version) === 20 && row.fingerprint !== schemaFingerprintV20) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v20 Schema 指纹不匹配，禁止升级 FAQ");
      await upgradeMysqlFaqItems(client, schemaFingerprintV21, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 21 && row.status === "applied") || (Number(row.version) === 22 && row.status !== "applied"))) {
      if (Number(row.version) === 21 && row.fingerprint !== schemaFingerprintV21) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v21 Schema 指纹不匹配，禁止升级账号防刷");
      await upgradeMysqlAuthGuard(client, schemaFingerprintV22, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 22 && row.status === 'applied') || (Number(row.version) === 23 && row.status !== 'applied'))) {
      if (Number(row.version) === 22 && row.fingerprint !== schemaFingerprintV22) throw new DatabaseError('DB_SCHEMA_NOT_READY', 'v22 Schema 指纹不匹配，禁止升级取链日志');
      await upgradeMysqlMusicLinkLogs(client, schemaFingerprintV23, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 23 && row.status === "applied") || (Number(row.version) === 24 && row.status !== "applied"))) {
      if (Number(row.version) === 23 && row.fingerprint !== schemaFingerprintV23) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v23 Schema 指纹不匹配，禁止升级音源凭据投稿结构");
      await upgradeMysqlMusicCredentialsV24(client, schemaFingerprintV24, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 24 && row.status === "applied") || (Number(row.version) === 25 && row.status !== "applied"))) {
      if (Number(row.version) === 24 && row.fingerprint !== schemaFingerprintV24) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v24 Schema 指纹不匹配，禁止升级对象存储会话");
      await upgradeMysqlStorageUploads(client, schemaFingerprintV25, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 25 && row.status === "applied") || (Number(row.version) === 26 && row.status !== "applied"))) {
      if (Number(row.version) === 25 && row.fingerprint !== schemaFingerprintV25) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v25 Schema 指纹不匹配，禁止升级文件迁移");
      if (Number(row.version) === 26 && row.fingerprint === schemaFingerprintAuditedV26) {
        await upgradeMysqlFileMigrations(client, schemaFingerprintAuditedV26, validateRecoveryTable, auditedFileMigrationTablesV26);
      } else {
        await upgradeMysqlFileMigrations(client, schemaFingerprintV26, validateRecoveryTable);
      }
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 26 && row.status === "applied") || (Number(row.version) === 27 && row.status !== "applied"))) {
      if (Number(row.version) === 26 && ![schemaFingerprintV26, schemaFingerprintAuditedV26].includes(row.fingerprint)) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v26 Schema 指纹不匹配，禁止升级文件迁移审计");
      }
      await upgradeMysqlFileMigrationAudit(client, schemaFingerprintV27, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 27 && row.status === "applied") || (Number(row.version) === 28 && row.status !== "applied"))) {
      if (Number(row.version) === 27 && row.fingerprint !== schemaFingerprintV27) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v27 Schema 指纹不匹配，禁止升级用户资料");
      }
      const usersV28 = MYSQL_TABLES_V28.find(table => table.name === "users")!;
      await upgradeMysqlUserAccount(client, schemaFingerprintV28, validateRecoveryTable, usersV28);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 28 && row.status === "applied") || (Number(row.version) === userProfileV29SchemaVersion && row.status !== "applied"))) {
      if (Number(row.version) === 28 && row.fingerprint !== schemaFingerprintV28) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v28 Schema 指纹不匹配，禁止升级用户登录名与昵称分离");
      }
      const users = MYSQL_TABLES_V29.find(table => table.name === "users")!;
      await upgradeMysqlUserProfileV29(client, schemaFingerprintV29, validateRecoveryTable, users);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 29 && row.status === "applied") || (Number(row.version) === DISCOVER_NATIVE_SCHEMA_VERSION && row.status !== "applied"))) {
      if (Number(row.version) === 29 && row.fingerprint !== schemaFingerprintV29) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v29 Schema 指纹不匹配，禁止升级发现页原生配置");
      }
      await upgradeMysqlDiscoverNative(client, schemaFingerprintV30, validateRecoveryTable);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 30 && row.status === "applied") || (Number(row.version) === 31 && row.status !== "applied"))) {
      if (Number(row.version) === 30 && row.fingerprint !== schemaFingerprintV30) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v30 Schema 指纹不匹配，禁止升级投稿人和奖励账本");
      }
      await upgradeMysqlTables(client, schemaFingerprintV31, validateRecoveryTable, 31, "upgrade-v31-credential-contributions", contributionTables);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 31 && row.status === "applied") || (Number(row.version) === 32 && row.status !== "applied"))) {
      if (Number(row.version) === 31 && row.fingerprint !== schemaFingerprintV31) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v31 Schema 指纹不匹配，禁止升级换源流程追踪表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV32, validateRecoveryTable, 32, "upgrade-v32-playback-source-traces", [playbackSourceTracesTable]);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 32 && row.status === "applied") || (Number(row.version) === 33 && row.status !== "applied"))) {
      if (Number(row.version) === 32 && row.fingerprint !== schemaFingerprintV32) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v32 Schema 指纹不匹配，禁止升级客户端日志表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV33, validateRecoveryTable, 33, "upgrade-v33-client-logs", clientLogTables);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 33 && row.status === "applied") || (Number(row.version) === 34 && row.status !== "applied"))) {
      if (Number(row.version) === 33 && row.fingerprint !== schemaFingerprintV33) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v33 Schema 指纹不匹配，禁止升级在线主题表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV34, validateRecoveryTable, 34, "upgrade-v34-player-themes", playerThemeTables);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 34 && row.status === "applied") || (Number(row.version) === 35 && row.status !== "applied"))) {
      if (Number(row.version) === 34 && row.fingerprint !== schemaFingerprintV34) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v34 Schema 指纹不匹配，禁止升级永久次数流水");
      await upgradeMysqlTables(client, schemaFingerprintV35, validateRecoveryTable, 35, "upgrade-v35-extra-quota-ledger", [extraQuotaLedgerMetaTable]);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 35 && row.status === "applied") || (Number(row.version) === 36 && row.status !== "applied"))) {
      if (Number(row.version) === 35 && row.fingerprint !== schemaFingerprintV35) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v35 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV36, validateRecoveryTable, 36, "upgrade-v36-user-benefits", userBenefitGrantTables);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 36 && row.status === "applied") || (Number(row.version) === 37 && row.status !== "applied"))) {
      if (Number(row.version) === 36 && row.fingerprint !== schemaFingerprintV36) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v36 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV37, validateRecoveryTable, 37, "upgrade-v37-contributor-growth", contributorGrowthTables, migrateContributorGrowth);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 37 && row.status === "applied") || (Number(row.version) === 38 && row.status !== "applied"))) {
      if (Number(row.version) === 37 && row.fingerprint !== schemaFingerprintV37) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v37 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV38,validateRecoveryTable,38,"upgrade-v38-user-device-audit",userDeviceAuditTables);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 38 && row.status === "applied") || (Number(row.version) === 39 && row.status !== "applied"))) {
      if (Number(row.version) === 38 && row.fingerprint !== schemaFingerprintV38) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v38 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV39,validateRecoveryTable,39,"upgrade-v39-download-source-match",[downloadSourceMatchTable]);
    }
    row = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (row && ((Number(row.version) === 39 && row.status === "applied") || (Number(row.version) === 40 && row.status !== "applied"))) {
      if (Number(row.version) === 39 && row.fingerprint !== schemaFingerprintV39) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v39 Schema 指纹不匹配");
      await upgradeMysqlListeningCovers(client,schemaFingerprint,validateRecoveryTable,MYSQL_TABLES);
    }
    await assertSchemaCurrent(client, Boolean(transferTaskId));
  }
}
