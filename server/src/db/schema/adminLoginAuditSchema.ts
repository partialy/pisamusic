import type { SchemaColumn, SchemaTable } from "./types";

const text = (name: string, length: number): SchemaColumn => ({name,type:"VARCHAR("+length+")",sqliteType:"TEXT",nullable:false});
const int = (name: string): SchemaColumn => ({name,type:"BIGINT",sqliteType:"INTEGER",nullable:false});
const columns = [text("id",36),text("username",191),text("outcome",16),text("reason",32),
  text("client_ip",64),text("peer_ip",64),text("user_agent",1024),text("host",255),
  text("protocol",16),int("http_status"),int("duration_ms"),int("created_at")];
const indexes = {idx_ala_time:["created_at","id"],idx_ala_username:["username","created_at","id"],
  idx_ala_ip:["client_ip","created_at","id"],idx_ala_outcome:["outcome","created_at","id"]};
const q = (s:string) => String.fromCharCode(96)+s+String.fromCharCode(96);
const fields = (mysql:boolean) => columns.map(c=>q(c.name)+" "+(mysql?c.type:c.sqliteType)+" NOT NULL");
export const adminLoginAuditTable: SchemaTable = {
  name:"admin_login_audit_logs",columns,primaryKey:["id"],foreignSql:[],
  createSql:"CREATE TABLE "+q("admin_login_audit_logs")+" ("+[...fields(true),"PRIMARY KEY ("+q("id")+")",
    ...Object.entries(indexes).map(([k,v])=>"KEY "+q(k)+" ("+v.map(q).join(",")+")")].join(", ")+") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};
export const ADMIN_LOGIN_AUDIT_SQL = "\nCREATE TABLE IF NOT EXISTS admin_login_audit_logs ("+
  [...fields(false),"PRIMARY KEY (id)"].join(", ")+");\n"+
  Object.entries(indexes).map(([k,v])=>"CREATE INDEX IF NOT EXISTS "+k+" ON admin_login_audit_logs ("+v.join(",")+");").join("\n")+"\n";
