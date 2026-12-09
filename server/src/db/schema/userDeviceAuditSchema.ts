
import type { SchemaColumn, SchemaTable } from "./types";
const text = (name: string, length: number, nullable = false): SchemaColumn => ({ name, type: "VARCHAR("+length+")", sqliteType:"TEXT", nullable });
const int = (name: string): SchemaColumn => ({ name, type:"BIGINT", sqliteType:"INTEGER", nullable:false });
const columns = [text("id",36),text("user_id",32,true),text("device_kind",16),text("device_id",36),text("fingerprint",64),text("installation_id",64,true),text("event_type",32),text("auth_method",32,true),text("client_ip",64),text("error_code",64,true),{name:"snapshot_json",type:"LONGTEXT",sqliteType:"TEXT",nullable:false},int("created_at")];
const indexes = {idx_udal_user:["user_id","created_at","id"],idx_udal_device:["device_kind","device_id","created_at","id"],idx_udal_fingerprint:["device_kind","fingerprint","installation_id","created_at","id"],idx_udal_time:["created_at","id"]};
const q = (s:string) => String.fromCharCode(96)+s+String.fromCharCode(96);
const fields=(mysql:boolean)=>columns.map(c=>q(c.name)+" "+(mysql?c.type:c.sqliteType)+(c.nullable?"":" NOT NULL"));
export const userDeviceAuditTables:SchemaTable[]=[{name:"user_device_audit_logs",columns,primaryKey:["id"],foreignSql:[],createSql:"CREATE TABLE "+q("user_device_audit_logs")+" ("+[...fields(true),"PRIMARY KEY ("+q("id")+")",...Object.entries(indexes).map(([k,v])=>"KEY "+q(k)+" ("+v.map(q).join(",")+")")].join(", ")+") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC"}];
const accountColumns=[text("device_kind",16),text("fingerprint",64),text("user_id",32),int("first_seen_at")];
userDeviceAuditTables.push({name:"device_account_history",columns:accountColumns,primaryKey:["device_kind","fingerprint","user_id"],foreignSql:[],createSql:"CREATE TABLE "+q("device_account_history")+" ("+[...accountColumns.map(c=>q(c.name)+" "+c.type+" NOT NULL"),"PRIMARY KEY ("+["device_kind","fingerprint","user_id"].map(q).join(",")+")","KEY "+q("idx_dah_user")+" ("+q("user_id")+")"].join(", ")+") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC"});
const accountSql="CREATE TABLE IF NOT EXISTS device_account_history (device_kind TEXT NOT NULL, fingerprint TEXT NOT NULL, user_id TEXT NOT NULL, first_seen_at INTEGER NOT NULL, PRIMARY KEY (device_kind,fingerprint,user_id)); CREATE INDEX IF NOT EXISTS idx_dah_user ON device_account_history(user_id);";
const identityColumns=[text("device_kind",16),text("device_id",191),text("fingerprint",64)];
userDeviceAuditTables.push({name:"device_download_identities",columns:identityColumns,primaryKey:["device_kind","device_id"],foreignSql:[],createSql:"CREATE TABLE "+q("device_download_identities")+" ("+[...identityColumns.map(c=>q(c.name)+" "+c.type+" NOT NULL"),"PRIMARY KEY ("+["device_kind","device_id"].map(q).join(",")+")","KEY "+q("idx_ddi_fp")+" ("+["device_kind","fingerprint","device_id"].map(q).join(",")+")"].join(", ")+") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC"});
const identitySql="CREATE TABLE IF NOT EXISTS device_download_identities (device_kind TEXT NOT NULL, device_id TEXT NOT NULL, fingerprint TEXT NOT NULL, PRIMARY KEY (device_kind,device_id)); CREATE INDEX IF NOT EXISTS idx_ddi_fp ON device_download_identities(device_kind,fingerprint,device_id);";

/** v38 尚未发布，实例、批次归属和挑战消费账本一起增量建立。 */
function addIdentityTable(name:string, cols:SchemaColumn[], pk:string[], idx:Record<string,string[]>={}):string {
  const columnsSql=(mysql:boolean)=>cols.map(c=>q(c.name)+" "+(mysql?c.type:c.sqliteType)+(c.nullable?"":" NOT NULL"));
  const primary="PRIMARY KEY ("+pk.map(q).join(",")+")";
  userDeviceAuditTables.push({name,columns:cols,primaryKey:pk,foreignSql:[],createSql:"CREATE TABLE "+q(name)+" ("+[...columnsSql(true),primary,...Object.entries(idx).map(([k,v])=>"KEY "+q(k)+" ("+v.map(q).join(",")+")")].join(", ")+") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC"});
  return "CREATE TABLE IF NOT EXISTS "+q(name)+" ("+[...columnsSql(false),primary].join(", ")+");\n"+Object.entries(idx).map(([k,v])=>"CREATE INDEX IF NOT EXISTS "+q(k)+" ON "+q(name)+" ("+v.map(q).join(",")+");").join("\n")+"\n";
}
const instanceSql=
  addIdentityTable("device_verified_instances",[text("id",64),text("device_kind",16),text("fingerprint",64),text("installation_id",64),text("legacy_device_id",191),text("public_key",512),text("group_id",64),int("reviewed"),int("token_version"),int("first_seen_at"),int("last_seen_at"),text("last_ip",64)],["id"],{idx_dvi_family:["device_kind","fingerprint","group_id"],idx_dvi_device:["device_kind","legacy_device_id"]})+
  addIdentityTable("device_proof_consumed",[text("nonce",64),int("expires_at")],["nonce"],{idx_dpc_expiry:["expires_at"]})+
  addIdentityTable("device_instance_batches",[text("batch_id",191),text("instance_id",64)],["batch_id"],{idx_dib_instance:["instance_id"]})+
  addIdentityTable("device_instance_accounts",[text("instance_id",64),text("user_id",32),int("first_seen_at"),int("last_seen_at")],["instance_id","user_id"])+
  addIdentityTable("device_legacy_batch_assignments",[text("batch_id",191),text("instance_id",64)],["batch_id"],{idx_dlba_instance:["instance_id"]})+
  addIdentityTable("device_legacy_batch_operations",[text("id",36),text("device_kind",16),text("fingerprint",64),text("batch_id",191),text("from_instance",64,true),text("to_instance",64,true),text("actor",191),text("reason",512),int("created_at")],["id"],{idx_dlbo_family:["device_kind","fingerprint","created_at"]})+
  addIdentityTable("device_group_reviews",[text("device_kind",16),text("fingerprint",64),int("requires_review")],["device_kind","fingerprint"])+
  addIdentityTable("device_group_operations",[text("id",36),text("device_kind",16),text("fingerprint",64),text("instance_id",64),text("from_group",64),text("to_group",64),text("actor",191),text("reason",512),int("created_at")],["id"],{idx_dgo_family:["device_kind","fingerprint","created_at"]});

export const USER_DEVICE_AUDIT_SQL=accountSql+identitySql+instanceSql+"\nCREATE TABLE IF NOT EXISTS user_device_audit_logs ("+[...fields(false),"PRIMARY KEY (id)"].join(", ")+");\n"+Object.entries(indexes).map(([k,v])=>"CREATE INDEX IF NOT EXISTS "+k+" ON user_device_audit_logs ("+v.join(",") +");").join("\n")+"\n";
