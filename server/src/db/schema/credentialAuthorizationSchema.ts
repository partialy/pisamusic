import type { SchemaColumn, SchemaTable } from "./types";
const text = (name:string,length:number,nullable=false):SchemaColumn=>({name,type:"VARCHAR("+length+")",sqliteType:"TEXT",nullable});
const integer=(name:string,nullable=false):SchemaColumn=>({name,type:"BIGINT",sqliteType:"INTEGER",nullable});
const q=(s:string)=>String.fromCharCode(96)+s+String.fromCharCode(96);
function table(name:string,columns:SchemaColumn[],indexes:Record<string,string[]>={}):SchemaTable{
  const fields=columns.map(c=>q(c.name)+" "+c.type+(c.nullable?" NULL":" NOT NULL"));
  return {name,columns,primaryKey:["id"],foreignSql:[],createSql:"CREATE TABLE "+q(name)+" ("+
    [...fields,"PRIMARY KEY (id)",...Object.entries(indexes).map(([k,v])=>"KEY "+q(k)+" ("+v.map(q).join(",")+")")].join(", ")+
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC"};
}
const auth=table("music_credential_authorizations",[
  text("id",64),text("user_id",64),text("source",32),text("login_mode",16),text("submission_source",16),text("dfid_origin",24),
  text("consent_version",128,true),integer("authorized_at"),integer("first_valid_at",true),integer("last_valid_at",true),
  integer("first_invalid_at",true),text("invalid_reason",64,true),integer("refresh_success_count"),integer("refresh_failure_count"),
  integer("last_refresh_at",true),integer("dfid_change_count"),integer("auto_sync"),text("last_update_source",24),
],{idx_mca_mode:["source","login_mode"]});
const receipts=table("music_credential_sync_receipts",[
  text("id",64),text("credential_id",64),text("user_id",64),integer("base_revision"),integer("result_revision"),
  text("request_hash",64),integer("created_at"),
],{idx_mcsr_credential:["credential_id","created_at"]});
export const credentialAuthorizationTables=[auth,receipts] as const;
export const CREDENTIAL_AUTHORIZATION_SQL=credentialAuthorizationTables.map(t=>{
  const cols=t.columns.map(c=>q(c.name)+" "+c.sqliteType+(c.nullable?"":" NOT NULL"));
  return "CREATE TABLE IF NOT EXISTS "+t.name+" ("+[...cols,"PRIMARY KEY (id)"].join(", ")+");";
}).join("\n")+"\nCREATE INDEX IF NOT EXISTS idx_mca_mode ON music_credential_authorizations(source,login_mode);\n"+
  "CREATE INDEX IF NOT EXISTS idx_mcsr_credential ON music_credential_sync_receipts(credential_id,created_at);\n";
