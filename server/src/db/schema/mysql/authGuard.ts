import type { SchemaColumn, SchemaTable } from "../types";
const text = (name: string, size: number): SchemaColumn => ({ name, type: "VARCHAR(" + size + ")", nullable: false, sqliteType: "TEXT" });
const num = (name: string, nullable = false): SchemaColumn => ({ name, type: "BIGINT", nullable, sqliteType: "INTEGER" });
const q = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);
type Index = { name: string; columns: string[]; unique?: boolean };
function table(name: string, columns: SchemaColumn[], primaryKey: string[], indexes: Index[]): SchemaTable {
  return { name, columns, primaryKey, foreignSql: [], createSql: "CREATE TABLE " + q(name) + " (\n" + [
    ...columns.map(c => "  " + q(c.name) + " " + c.type + (c.nullable ? " NULL" : " NOT NULL")),
    "  PRIMARY KEY (" + primaryKey.map(q).join(", ") + ")",
    ...indexes.map(i => "  " + (i.unique ? "UNIQUE " : "") + "KEY " + q(i.name) + " (" + i.columns.map(q).join(", ") + ")"),
  ].join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC" };
}
export const authGuardIndexes: Record<string, Index[]> = {
  user_device_relations: [{ name: "idx_udr_device", columns: ["device_kind","fingerprint","user_id"] }, { name: "idx_udr_device_id", columns: ["device_kind","device_id"] }],
  device_registration_history: [{ name: "idx_drh_device", columns: ["device_kind","fingerprint","created_at"] }, { name: "ux_drh_user", columns: ["user_id"], unique: true }],
  verification_rate_limit_events: [{ name: "idx_vrle_scope", columns: ["scope_key","created_at"] }, { name: "idx_vrle_time", columns: ["created_at"] }],
  auth_guard_locks: [{ name: "idx_agl_time", columns: ["updated_at"] }],
  auth_verification_challenges: [{ name: "idx_avc_expiry", columns: ["expires_at"] }],
};
export const authGuardTables = [
  table("user_device_relations", [text("user_id",32),text("device_kind",16),text("fingerprint",64),text("device_id",36),num("first_seen_at"),num("last_seen_at"),text("first_ip",64),text("last_ip",64),num("last_login_at",true),num("registered_here")], ["user_id","device_kind","fingerprint"],authGuardIndexes.user_device_relations),
  table("device_registration_history", [text("id",36),text("device_kind",16),text("fingerprint",64),text("device_id",36),text("user_id",32),text("client_ip",64),num("created_at")], ["id"],authGuardIndexes.device_registration_history),
  table("verification_rate_limit_events", [text("id",36),text("request_id",36),text("scope_type",16),text("scope_key",64),num("created_at")], ["id"],authGuardIndexes.verification_rate_limit_events),
  table("auth_guard_locks", [text("scope_key",64),num("updated_at")], ["scope_key"],authGuardIndexes.auth_guard_locks),
  table("auth_verification_challenges", [text("scope_key",64),text("record_id",36),text("code_digest",64),text("device_key",64),num("expires_at"),num("failed_attempts"),num("consumed_at",true)], ["scope_key"],authGuardIndexes.auth_verification_challenges),
];
export const authGuardTableNames = authGuardTables.map(t => t.name);
