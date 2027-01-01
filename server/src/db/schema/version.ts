import { createHash } from "node:crypto";
import { CLOUD_DELETION_TABLE, STORAGE_UPLOAD_TABLE } from "./storageUploadSchema";
import { auditedFileMigrationTablesV26, fileMigrationTableNames, fileMigrationTablesV26 } from "./fileMigrations";
import { musicCredentialTableNames, musicCredentialTablesV18 } from "./mysql/musicCredentials";
import { songPlaybackTableNames } from "./mysql/songPlayback";
import { authGuardTableNames } from "./mysql/authGuard";
import { faqTableNames } from "./mysql/faqItems";
import { scheduledTaskTableNames } from "./mysql/scheduledTasks";
import { MYSQL_TABLES, MYSQL_TABLES_V51, MYSQL_TABLES_V50, MYSQL_TABLES_V27, MYSQL_TABLES_V28, MYSQL_TABLES_V29, MYSQL_TABLES_V30, MYSQL_TABLES_V31, MYSQL_TABLES_V32, MYSQL_TABLES_V33, MYSQL_TABLES_V34, MYSQL_TABLES_V35, MYSQL_TABLES_V36, MYSQL_TABLES_V37, MYSQL_TABLES_V38, MYSQL_TABLES_V39, MYSQL_TABLES_V40, MYSQL_TABLES_V41, MYSQL_TABLES_V42, MYSQL_TABLES_V43, MYSQL_TABLES_V44, MYSQL_TABLES_V45, MYSQL_TABLES_V46, MYSQL_TABLES_V47, MYSQL_TABLES_V49 } from "./mysql/tables";
import { MYSQL_ARCHIVE_TABLES } from "./mysql/archives";
import { MYSQL_TABLES_V52, MYSQL_TABLES_V53, MYSQL_TABLES_V54, MYSQL_TABLES_V55, MYSQL_TABLES_V57, MYSQL_TABLES_V58 } from "./mysql/tables";

export const SCHEMA_VERSION = 59;
export const schemaFingerprintV51 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V51, archives: MYSQL_ARCHIVE_TABLES, dataRevision: "v51-notification-action-state" })).digest("hex");
export const schemaFingerprintV49 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V49, archives: MYSQL_ARCHIVE_TABLES, dataRevision: "v49-notification-center" })).digest("hex");
export const schemaFingerprintV48 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V47, archives: MYSQL_ARCHIVE_TABLES, dataRevision: "v48-pmdoc-v1" })).digest("hex");
export const schemaFingerprintV47 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V47, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV46 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V46, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV45 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V45, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV44 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V44, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV43 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V43, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV42 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V42, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV41 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V41, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV40 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V40, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV39 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V39, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV38 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V38, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV37 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V37, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV36 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V36, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV35 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V35, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV34 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V34, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV50 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V50, archives: MYSQL_ARCHIVE_TABLES, dataRevision: "v50-music-link-log-credential" })).digest("hex");
export const schemaFingerprintV33 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V33, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV32 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V32, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV31 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V31, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV30 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V30, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV29 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V29, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV28 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V28, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV27 = createHash("sha256").update(JSON.stringify({ tables: MYSQL_TABLES_V27, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV25 = MYSQL_TABLES_V27.filter(table => !fileMigrationTableNames.includes(table.name));
export const schemaFingerprintV25 = createHash("sha256").update(JSON.stringify({ tables: tablesV25, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV26 = createHash("sha256")
  .update(JSON.stringify({ tables: [...tablesV25, ...fileMigrationTablesV26], archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintAuditedV26 = createHash("sha256")
  .update(JSON.stringify({ tables: [...tablesV25, ...auditedFileMigrationTablesV26], archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV24 = tablesV25.filter(table => table.name !== STORAGE_UPLOAD_TABLE && table.name !== CLOUD_DELETION_TABLE);
export const schemaFingerprintV24 = createHash("sha256").update(JSON.stringify({ tables: tablesV24, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV23 = tablesV24.map(table => {
  if (table.name !== "music_source_credentials") return table;
  return musicCredentialTablesV18.find(item => item.name === "music_source_credentials") ?? table;
});
export const schemaFingerprintV23 = createHash("sha256").update(JSON.stringify({ tables: tablesV23, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV22 = tablesV23.filter(table => table.name !== 'music_link_logs');
export const schemaFingerprintV22 = createHash('sha256').update(JSON.stringify({ tables: tablesV22, archives: MYSQL_ARCHIVE_TABLES })).digest('hex');
export const tablesV21 = tablesV22.filter(table => !authGuardTableNames.includes(table.name));
export const schemaFingerprintV21 = createHash("sha256").update(JSON.stringify({ tables: tablesV21, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV20 = tablesV21.filter(table => !faqTableNames.includes(table.name));
export const schemaFingerprintV20 = createHash("sha256").update(JSON.stringify({ tables: tablesV20, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV19 = tablesV20.filter(table => !songPlaybackTableNames.includes(table.name));
export const schemaFingerprintV19 = createHash("sha256").update(JSON.stringify({ tables: tablesV19, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV18 = tablesV19.filter(table => !scheduledTaskTableNames.includes(table.name));
export const schemaFingerprintV18 = createHash("sha256").update(JSON.stringify({ tables: tablesV18, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const tablesV17 = tablesV18.filter(table => !musicCredentialTableNames.includes(table.name));
export const schemaFingerprintV17 = createHash("sha256").update(JSON.stringify({ tables: tablesV17, archives: MYSQL_ARCHIVE_TABLES })).digest("hex");
export const schemaFingerprintV12 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_link_cache", "music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
export const schemaFingerprintV13 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_link_cache_stats", "music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
export const schemaFingerprintV14 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => !["music_download_plans", "music_link_cache_stats_hourly"].includes(table.name)), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");
export const schemaFingerprintV16 = createHash("sha256").update(JSON.stringify({
  tables: tablesV17.filter(table => table.name !== "music_link_cache_stats_hourly"), archives: MYSQL_ARCHIVE_TABLES,
})).digest("hex");

export const schemaFingerprintV52 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V52, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v52-lyric-fonts"})).digest("hex");
export const schemaFingerprintV53 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V53, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v53-lyric-font-submissions"})).digest("hex");
export const schemaFingerprintV54 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V54, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v54-update-presentation"})).digest("hex");
export const schemaFingerprintV55 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V55, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v55-update-button-style"})).digest("hex");
export const schemaFingerprintV56 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V55, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v56-website-download-platforms"})).digest("hex");
export const schemaFingerprintV57 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V57, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v57-music-credential-diagnostic-snapshot"})).digest("hex");
export const schemaFingerprintV58 = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES_V58, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v58-android-update-minimum"})).digest("hex");
export const schemaFingerprint = createHash("sha256").update(JSON.stringify({tables: MYSQL_TABLES, archives: MYSQL_ARCHIVE_TABLES,dataRevision:"v59-user-permissions-center"})).digest("hex");
