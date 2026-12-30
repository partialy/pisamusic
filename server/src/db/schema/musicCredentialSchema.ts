import { CREDENTIAL_AUTHORIZATION_SQL } from "./credentialAuthorizationSchema";
import { KG_CREDENTIAL_DEVICE_SQL } from "./kgCredentialDeviceSchema";
import { withMusicCredentialDiagnosticV57Columns } from "./musicCredentialDiagnosticV57Migration";
import { musicCredentialTables } from "./mysql/musicCredentials";

/** 同一字段描述生成 SQLite 结构，MySQL 描述同时用于备份/复制校验。 */
export const MUSIC_CREDENTIAL_SQL = musicCredentialTables.map(withMusicCredentialDiagnosticV57Columns).map(table => {
  const fields = table.columns.map(column =>
    column.name + " " + column.sqliteType + (column.name === "id" ? " PRIMARY KEY NOT NULL" : column.nullable ? "" : " NOT NULL"));
  return "CREATE TABLE IF NOT EXISTS " + table.name + " (\n" + fields.join(",\n") + "\n);\n";
}).join("\n") + `
CREATE INDEX IF NOT EXISTS idx_music_credential_source ON music_source_credentials(source, enabled, priority);
CREATE INDEX IF NOT EXISTS idx_music_credential_fingerprint ON music_source_credentials(source, account_fingerprint);
CREATE INDEX IF NOT EXISTS idx_music_credential_log_time ON music_source_credential_logs(credential_id, created_at);
` + KG_CREDENTIAL_DEVICE_SQL + CREDENTIAL_AUTHORIZATION_SQL;
