
import { auditedFileMigrationTablesV26, upgradeMysqlFileMigrationAudit, upgradeMysqlFileMigrations } from "./fileMigrations";
import { upgradeMysqlStorageUploads } from "./storageUploadMigration";
import { upgradeMysqlAnnouncements } from "./announcementMigration";
import { upgradeMysqlCheckin } from "./checkinMigration";
import { upgradeMysqlMusicLinkSchema } from "./musicLinkCacheMigration";
import { upgradeMysqlMusicLinkHourlyStats } from "./musicLinkHourlyStatsMigration";
import { upgradeMysqlMusicCredentials } from "./musicCredentialMigration";
import { upgradeMysqlMusicCredentialsV24 } from "./musicCredentialContributeMigration";
import { upgradeMysqlSongPlayback } from "./songPlaybackMigration";

import { upgradeMysqlMusicLinkLogs } from './musicLinkLogsMigration';
import { upgradeMysqlAuthGuard } from './authGuardMigration';

import { upgradeMysqlFaqItems } from "./faqMigration";
import { upgradeMysqlScheduledTasks } from "./scheduledTaskMigration";

import { upgradeMysqlFeedback } from "./feedbackMigration";
import { upgradeMysqlFeedbackReply } from "./feedbackReplyMigration";

import { upgradeMysqlPlaylistCovers } from "./playlistCoverMigration";
import { upgradeMysqlSidebarMenus } from "./sidebarMenuMigration";
import { upgradeMysqlSongDownloads } from "./songDownloadMigration";
import { upgradeMysqlQuotaVipV10 } from "./songDownloadV10Migration";

import { upgradeMysqlSync } from "./syncMigration";
import { upgradeMysqlUserPermissions } from "./userPermissionMigration";
import { upgradeMysqlWebsiteAnalytics } from "./websiteAnalyticsMigration";

import { DatabaseError, DbClient } from "../core/types";
import { MYSQL_TABLES_V40, MYSQL_TABLES_V28, MYSQL_TABLES_V29 } from "./mysql/tables";
import { upgradeMysqlUserAccount } from "./userAccountMigration";
import { upgradeMysqlUserProfileV29 } from "./userAccountV29Migration";
import { upgradeMysqlDiscoverNative, upgradeMysqlTables } from "./discoverNativeMigration";
import { contributionTables } from "./contributionSchema";
import { playbackSourceTracesTable } from "./playbackSourceTracesSchema";
import { clientLogTables } from "./clientLogsSchema";

import { playerThemeTables } from "./playerThemeSchema";
import { extraQuotaLedgerMetaTable } from "./extraQuotaLedgerSchema";
import { userBenefitGrantTables } from './userBenefitGrantSchema';
import { contributorGrowthTables } from './contributorGrowthSchema';
import { migrateContributorGrowth } from './contributorGrowthMigration';
import { userDeviceAuditTables } from "./userDeviceAuditSchema";
import { downloadSourceMatchTable } from "./downloadSourceMatchSchema";
import { userDailyActivityTable } from "./userDailyActivitySchema";
import { imTablesV45 } from "./imSchema";
import { upgradeMysqlImSettingsV46 } from "./imSettingsV46Migration";
import { upgradeMysqlImV47 } from "./imV47Migration";
import { upgradeMysqlPmDocV48 } from "./pmDocV48Migration";
import { notificationTables } from "./notificationSchema";
import { lyricFontSubmissionTables, lyricFontTables } from "./lyricFontSchema";
import { schemaFingerprintV50, schemaFingerprintV51, schemaFingerprintV52, schemaFingerprintV53, schemaFingerprintV54, schemaFingerprintV55, schemaFingerprintV56, schemaFingerprintV57, schemaFingerprintV58 } from "./version";
import { upgradeMysqlAndroidUpdatePolicyV58 } from "./androidUpdatePolicyV58Migration";
import { upgradeMysqlNotificationActionStateV51 } from "./notificationActionStateV51Migration";
import { upgradeMysqlMusicLinkLogsV50 } from "./musicLinkLogsV50Migration";
import { upgradeMysqlUpdateHistoryV54 } from "./updateHistoryV54Migration";
import { upgradeMysqlUpdateHistoryV55 } from "./updateHistoryV55Migration";
import { upgradeMysqlMusicCredentialDiagnosticV57 } from "./musicCredentialDiagnosticV57Migration";
import { upgradeMysqlUserPermissionV59 } from "./userPermissionV59Migration";
import { MYSQL_TABLES, MYSQL_TABLES_V54, MYSQL_TABLES_V55, MYSQL_TABLES_V57, MYSQL_TABLES_V58 } from "./mysql/tables";
import { credentialAuthorizationTables } from "./credentialAuthorizationSchema";
import { kgCredentialDeviceTable } from "./kgCredentialDeviceSchema";
import { adminLoginAuditTable } from "./adminLoginAuditSchema";
import { upgradeMysqlFaqV2 } from './faqV2Migration';
import { upgradeMysqlListeningCovers } from './listeningCoverMigration';

import {
  SCHEMA_VERSION,
  schemaFingerprintV39,
  schemaFingerprintV40,
  schemaFingerprintV41,
  schemaFingerprintV42,
  schemaFingerprintV43,
  schemaFingerprintV44,
  schemaFingerprintV45,
  schemaFingerprintV46,
  schemaFingerprintV47,
  schemaFingerprintV48,
  schemaFingerprintV49,
  schemaFingerprintV38,
  schemaFingerprintV37,
  schemaFingerprintV36,
  schemaFingerprintV35,
  schemaFingerprintV34,
  schemaFingerprint,
  schemaFingerprintV33,
  schemaFingerprintV32,
  schemaFingerprintV31,
  schemaFingerprintV30,
  schemaFingerprintV29,
  schemaFingerprintV28,
  schemaFingerprintV27,
  schemaFingerprintV25,
  schemaFingerprintV26,
  schemaFingerprintAuditedV26,
  schemaFingerprintV24,
  schemaFingerprintV23,
  schemaFingerprintV22,
  schemaFingerprintV21,
  schemaFingerprintV20,
  schemaFingerprintV19,
  schemaFingerprintV18,
  schemaFingerprintV17,
  schemaFingerprintV12,
  schemaFingerprintV13,
  schemaFingerprintV14,
  schemaFingerprintV16,
} from "./version";
export interface MigrationRow { version: number; fingerprint: string; status: string }
type Validate = (client: DbClient, name: string, ddl: string) => Promise<void>;
export type MysqlMigration = { version: number; up: (row: MigrationRow) => Promise<void> };
/** 历史升级函数仍负责各自的 DDL 意图账本与续迁。 */
export function mysqlMigrationRegistry(client: DbClient, validateRecoveryTable: Validate): readonly MysqlMigration[] {
  return [
    { version: 3, up: async (row) => {
      await upgradeMysqlWebsiteAnalytics(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 4, up: async (row) => {
      await upgradeMysqlSync(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 5, up: async (row) => {
      await upgradeMysqlPlaylistCovers(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 6, up: async (row) => {
      await upgradeMysqlSongDownloads(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 7, up: async (row) => {
      await upgradeMysqlFeedback(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 8, up: async (row) => {
      await upgradeMysqlSidebarMenus(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 9, up: async (row) => {
      await upgradeMysqlAnnouncements(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 10, up: async (row) => {
      await upgradeMysqlQuotaVipV10(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 11, up: async (row) => {
      await upgradeMysqlUserPermissions(client, schemaFingerprint, validateRecoveryTable);
    } },
    { version: 12, up: async (row) => {
      await upgradeMysqlCheckin(client, schemaFingerprintV12, validateRecoveryTable);
    } },
    { version: 13, up: async (row) => {
      await upgradeMysqlMusicLinkSchema(client, 13, schemaFingerprintV13, validateRecoveryTable);
    } },
    { version: 14, up: async (row) => {
      await upgradeMysqlMusicLinkSchema(client, 14, schemaFingerprintV14, validateRecoveryTable);
    } },
    { version: 15, up: async (row) => {
      await upgradeMysqlMusicLinkSchema(client, 15, schemaFingerprintV16, validateRecoveryTable);
    } },
    { version: 16, up: async (row) => {
      await upgradeMysqlFeedbackReply(client, schemaFingerprintV16, validateRecoveryTable);
    } },
    { version: 17, up: async (row) => {
      await upgradeMysqlMusicLinkHourlyStats(client, schemaFingerprintV17, validateRecoveryTable);
    } },
    { version: 18, up: async (row) => {
      await upgradeMysqlMusicCredentials(client, schemaFingerprintV18, validateRecoveryTable);
    } },
    { version: 19, up: async (row) => {
      await upgradeMysqlScheduledTasks(client, schemaFingerprintV19, validateRecoveryTable);
    } },
    { version: 20, up: async (row) => {
      await upgradeMysqlSongPlayback(client, schemaFingerprintV20, validateRecoveryTable);
    } },
    { version: 21, up: async (row) => {
      if (Number(row.version) === 20 && row.fingerprint !== schemaFingerprintV20) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v20 Schema 指纹不匹配，禁止升级 FAQ");
      await upgradeMysqlFaqItems(client, schemaFingerprintV21, validateRecoveryTable);
    } },
    { version: 22, up: async (row) => {
      if (Number(row.version) === 21 && row.fingerprint !== schemaFingerprintV21) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v21 Schema 指纹不匹配，禁止升级账号防刷");
      await upgradeMysqlAuthGuard(client, schemaFingerprintV22, validateRecoveryTable);
    } },
    { version: 23, up: async (row) => {
      if (Number(row.version) === 22 && row.fingerprint !== schemaFingerprintV22) throw new DatabaseError('DB_SCHEMA_NOT_READY', 'v22 Schema 指纹不匹配，禁止升级取链日志');
      await upgradeMysqlMusicLinkLogs(client, schemaFingerprintV23, validateRecoveryTable);
    } },
    { version: 24, up: async (row) => {
      if (Number(row.version) === 23 && row.fingerprint !== schemaFingerprintV23) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v23 Schema 指纹不匹配，禁止升级音源凭据投稿结构");
      await upgradeMysqlMusicCredentialsV24(client, schemaFingerprintV24, validateRecoveryTable);
    } },
    { version: 25, up: async (row) => {
      if (Number(row.version) === 24 && row.fingerprint !== schemaFingerprintV24) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v24 Schema 指纹不匹配，禁止升级对象存储会话");
      await upgradeMysqlStorageUploads(client, schemaFingerprintV25, validateRecoveryTable);
    } },
    { version: 26, up: async (row) => {
      if (Number(row.version) === 25 && row.fingerprint !== schemaFingerprintV25) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v25 Schema 指纹不匹配，禁止升级文件迁移");
      if (Number(row.version) === 26 && row.fingerprint === schemaFingerprintAuditedV26) {
        await upgradeMysqlFileMigrations(client, schemaFingerprintAuditedV26, validateRecoveryTable, auditedFileMigrationTablesV26);
      } else {
        await upgradeMysqlFileMigrations(client, schemaFingerprintV26, validateRecoveryTable);
      }
    } },
    { version: 27, up: async (row) => {
      if (Number(row.version) === 26 && ![schemaFingerprintV26, schemaFingerprintAuditedV26].includes(row.fingerprint)) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v26 Schema 指纹不匹配，禁止升级文件迁移审计");
      }
      await upgradeMysqlFileMigrationAudit(client, schemaFingerprintV27, validateRecoveryTable);
    } },
    { version: 28, up: async (row) => {
      if (Number(row.version) === 27 && row.fingerprint !== schemaFingerprintV27) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v27 Schema 指纹不匹配，禁止升级用户资料");
      }
      const usersV28 = MYSQL_TABLES_V28.find(table => table.name === "users")!;
      await upgradeMysqlUserAccount(client, schemaFingerprintV28, validateRecoveryTable, usersV28);
    } },
    { version: 29, up: async (row) => {
      if (Number(row.version) === 28 && row.fingerprint !== schemaFingerprintV28) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v28 Schema 指纹不匹配，禁止升级用户登录名与昵称分离");
      }
      const users = MYSQL_TABLES_V29.find(table => table.name === "users")!;
      await upgradeMysqlUserProfileV29(client, schemaFingerprintV29, validateRecoveryTable, users);
    } },
    { version: 30, up: async (row) => {
      if (Number(row.version) === 29 && row.fingerprint !== schemaFingerprintV29) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v29 Schema 指纹不匹配，禁止升级发现页原生配置");
      }
      await upgradeMysqlDiscoverNative(client, schemaFingerprintV30, validateRecoveryTable);
    } },
    { version: 31, up: async (row) => {
      if (Number(row.version) === 30 && row.fingerprint !== schemaFingerprintV30) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v30 Schema 指纹不匹配，禁止升级投稿人和奖励账本");
      }
      await upgradeMysqlTables(client, schemaFingerprintV31, validateRecoveryTable, 31, "upgrade-v31-credential-contributions", contributionTables);
    } },
    { version: 32, up: async (row) => {
      if (Number(row.version) === 31 && row.fingerprint !== schemaFingerprintV31) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v31 Schema 指纹不匹配，禁止升级换源流程追踪表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV32, validateRecoveryTable, 32, "upgrade-v32-playback-source-traces", [playbackSourceTracesTable]);
    } },
    { version: 33, up: async (row) => {
      if (Number(row.version) === 32 && row.fingerprint !== schemaFingerprintV32) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v32 Schema 指纹不匹配，禁止升级客户端日志表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV33, validateRecoveryTable, 33, "upgrade-v33-client-logs", clientLogTables);
    } },
    { version: 34, up: async (row) => {
      if (Number(row.version) === 33 && row.fingerprint !== schemaFingerprintV33) {
        throw new DatabaseError("DB_SCHEMA_NOT_READY", "v33 Schema 指纹不匹配，禁止升级在线主题表");
      }
      await upgradeMysqlTables(client, schemaFingerprintV34, validateRecoveryTable, 34, "upgrade-v34-player-themes", playerThemeTables);
    } },
    { version: 35, up: async (row) => {
      if (Number(row.version) === 34 && row.fingerprint !== schemaFingerprintV34) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v34 Schema 指纹不匹配，禁止升级永久次数流水");
      await upgradeMysqlTables(client, schemaFingerprintV35, validateRecoveryTable, 35, "upgrade-v35-extra-quota-ledger", [extraQuotaLedgerMetaTable]);
    } },
    { version: 36, up: async (row) => {
      if (Number(row.version) === 35 && row.fingerprint !== schemaFingerprintV35) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v35 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV36, validateRecoveryTable, 36, "upgrade-v36-user-benefits", userBenefitGrantTables);
    } },
    { version: 37, up: async (row) => {
      if (Number(row.version) === 36 && row.fingerprint !== schemaFingerprintV36) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v36 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV37, validateRecoveryTable, 37, "upgrade-v37-contributor-growth", contributorGrowthTables, migrateContributorGrowth);
    } },
    { version: 38, up: async (row) => {
      if (Number(row.version) === 37 && row.fingerprint !== schemaFingerprintV37) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v37 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV38,validateRecoveryTable,38,"upgrade-v38-user-device-audit",userDeviceAuditTables);
    } },
    { version: 39, up: async (row) => {
      if (Number(row.version) === 38 && row.fingerprint !== schemaFingerprintV38) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v38 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV39,validateRecoveryTable,39,"upgrade-v39-download-source-match",[downloadSourceMatchTable]);
    } },
    { version: 40, up: async (row) => {
      if (Number(row.version) === 39 && row.fingerprint !== schemaFingerprintV39) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v39 Schema 指纹不匹配");
      await upgradeMysqlListeningCovers(client,schemaFingerprintV40,validateRecoveryTable,MYSQL_TABLES_V40);
    } },
    { version: 41, up: async (row) => {
      if (Number(row.version) === 40 && row.fingerprint !== schemaFingerprintV40) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v40 Schema 指纹不匹配");
      await upgradeMysqlFaqV2(client, schemaFingerprintV41, validateRecoveryTable);
    } },
    { version: 42, up: async (row) => {
      if (Number(row.version) === 41 && row.fingerprint !== schemaFingerprintV41) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v41 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV42,validateRecoveryTable,42,"upgrade-v42-admin-login-audit",[adminLoginAuditTable]);
    } },
    { version: 43, up: async (row) => {
      if (Number(row.version) === 42 && row.fingerprint !== schemaFingerprintV42) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v42 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV43,validateRecoveryTable,43,"upgrade-v43-credential-devices",[kgCredentialDeviceTable,...credentialAuthorizationTables]);
    } },
    { version: 44, up: async (row) => {
      if (Number(row.version) === 43 && row.fingerprint !== schemaFingerprintV43) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v43 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV44,validateRecoveryTable,44,"upgrade-v44-user-daily-activity",[userDailyActivityTable]);
    } },
    { version: 45, up: async (row) => {
      if (Number(row.version) === 44 && row.fingerprint !== schemaFingerprintV44) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v44 Schema 指纹不匹配");
      await upgradeMysqlTables(client,schemaFingerprintV45,validateRecoveryTable,45,"upgrade-v45-contact-author-im",imTablesV45);
    } },
    { version: 46, up: async (row) => {
      if (Number(row.version) === 45 && row.fingerprint !== schemaFingerprintV45) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v45 Schema 指纹不匹配");
      await upgradeMysqlImSettingsV46(client,schemaFingerprintV46,validateRecoveryTable);
    } },
    { version: 47, up: async (row) => {
      if (Number(row.version) === 46 && row.fingerprint !== schemaFingerprintV46) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v46 Schema 指纹不匹配");
      await upgradeMysqlImV47(client, schemaFingerprintV47, validateRecoveryTable);
    } },
    { version: 48, up: async (row) => {
      if (Number(row.version) === 47 && row.fingerprint !== schemaFingerprintV47) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v47 Schema 指纹不匹配");
      await upgradeMysqlPmDocV48(client, schemaFingerprintV48);
    } },
    { version: 49, up: async (row) => {
      if (Number(row.version) === 48 && row.fingerprint !== schemaFingerprintV48) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v48 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV49, validateRecoveryTable, 49, "upgrade-v49-notification-center", notificationTables);
    } },
    { version: 50, up: async (row) => {
      if (Number(row.version) === 49 && row.fingerprint !== schemaFingerprintV49) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v49 Schema 指纹不匹配");
      await upgradeMysqlMusicLinkLogsV50(client, schemaFingerprintV50, validateRecoveryTable);
    } },
    { version: 51, up: async (row) => {
      if (Number(row.version) === 50 && row.fingerprint !== schemaFingerprintV50) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v50 Schema 指纹不匹配");
      await upgradeMysqlNotificationActionStateV51(client, schemaFingerprintV51, validateRecoveryTable);
    } },
    { version: 52, up: async (row) => {
      if (Number(row.version) === 51 && row.fingerprint !== schemaFingerprintV51) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v51 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV52, validateRecoveryTable, 52, "upgrade-v52-lyric-fonts", lyricFontTables);
    } },
    { version: 53, up: async (row) => {
      if (Number(row.version) === 52 && row.fingerprint !== schemaFingerprintV52) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v52 Schema 指纹不匹配");
      await upgradeMysqlTables(client, schemaFingerprintV53, validateRecoveryTable, 53, "upgrade-v53-lyric-font-submissions", lyricFontSubmissionTables);
    } },
    { version: 54, up: async (row) => {
      if (Number(row.version) === 53 && row.fingerprint !== schemaFingerprintV53) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v53 Schema 指纹不匹配");
      const table = MYSQL_TABLES_V54.find((item) => item.name === "update_history");
      if (!table) throw new DatabaseError("DB_SCHEMA_NOT_READY", "缺少 update_history 表定义");
      await upgradeMysqlUpdateHistoryV54(client, schemaFingerprintV54, validateRecoveryTable, table);
    } },
    { version: 55, up: async (row) => {
      if (Number(row.version) === 54 && row.fingerprint !== schemaFingerprintV54) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v54 Schema 指纹不匹配");
      const table = MYSQL_TABLES_V55.find((item) => item.name === "update_history");
      if (!table) throw new DatabaseError("DB_SCHEMA_NOT_READY", "缺少 update_history 表定义");
      await upgradeMysqlUpdateHistoryV55(client, schemaFingerprintV55, validateRecoveryTable, table);
    } },
    { version: 56, up: async (row) => {
      if (Number(row.version) === 55 && row.fingerprint !== schemaFingerprintV55) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v55 Schema 指纹不匹配");
      // MySQL 的 platform 已是 VARCHAR，只推进版本账本。
      await upgradeMysqlTables(client, schemaFingerprintV56, validateRecoveryTable, 56, "upgrade-v56-website-download-platforms", []);
    } },
    { version: 57, up: async (row) => {
      if (Number(row.version) === 56 && row.fingerprint !== schemaFingerprintV56) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v56 Schema 指纹不匹配");
      const table = MYSQL_TABLES_V57.find((item) => item.name === "music_source_credentials");
      if (!table) throw new DatabaseError("DB_SCHEMA_NOT_READY", "缺少 music_source_credentials 表定义");
      await upgradeMysqlMusicCredentialDiagnosticV57(client, schemaFingerprintV57, validateRecoveryTable, table);
    } },
    { version: 58, up: async (row) => {
      if (Number(row.version) === 57 && row.fingerprint !== schemaFingerprintV57) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v57 Schema 指纹不匹配");
      await upgradeMysqlAndroidUpdatePolicyV58(client, schemaFingerprintV58, validateRecoveryTable, MYSQL_TABLES_V58);
    } },
    { version: 59, up: async (row) => {
      if (Number(row.version) === 58 && row.fingerprint !== schemaFingerprintV58) throw new DatabaseError("DB_SCHEMA_NOT_READY", "v58 Schema 指纹不匹配");
      const table = MYSQL_TABLES.find((item) => item.name === "user_permissions");
      if (!table) throw new DatabaseError("DB_SCHEMA_NOT_READY", "缺少 user_permissions 表定义");
      await upgradeMysqlUserPermissionV59(client, schemaFingerprint, validateRecoveryTable, table);
    } },
  ];
}
export async function runMysqlMigrations(client: DbClient, initial: MigrationRow | null, registry: readonly MysqlMigration[]): Promise<void> {
  if (!initial) throw new DatabaseError("DB_SCHEMA_NOT_READY", "缺少数据库版本账本");
  let row = initial;
  if (!Number.isSafeInteger(Number(row.version)) || Number(row.version) < 2 || Number(row.version) > SCHEMA_VERSION) throw new DatabaseError("DB_SCHEMA_NOT_READY", "数据库版本不受支持");
  if (!["applied", "applying", "failed"].includes(row.status)) throw new DatabaseError("DB_SCHEMA_NOT_READY", "未知迁移状态");
  if (row.status !== "applied") {
    if (Number(row.version) < 3 || !await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status=\x27applied\x27", [Number(row.version)-1])) {
      throw new DatabaseError("DB_SCHEMA_NOT_READY", "迁移中断且前置版本未完成，禁止自动续迁");
    }
  }
  const first = Number(row.version) + (row.status === "applied" ? 1 : 0);
  const pending = Array.from({ length: SCHEMA_VERSION - first + 1 }, (_, i) => first + i);
  for (const version of pending) {
    if (registry.filter(item => item.version === version).length !== 1) throw new DatabaseError("DB_SCHEMA_MIGRATION_MISSING", "升级脚本缺失或重复：v" + version);
  }
  for (let version = first; version <= SCHEMA_VERSION; version++) {
    const migration = registry.find(item => item.version === version);
    if (!migration) throw new DatabaseError("DB_SCHEMA_MIGRATION_MISSING", "缺少 v" + version + " 升级脚本");
    console.info("[schema] 开始升级 V" + (version - 1) + " -> V" + version);
    const started = Date.now();
    await migration.up(row);
    const applied = await client.queryOne<MigrationRow>("SELECT version,fingerprint,status FROM schema_migrations ORDER BY version DESC LIMIT 1");
    if (!applied || Number(applied.version) !== version || applied.status !== "applied") throw new DatabaseError("DB_SCHEMA_NOT_READY", "升级未正确登记 v" + version);
    row = applied;
    console.info("[schema] V" + version + " 升级完成（" + (Date.now() - started) + " ms）");
  }
}
