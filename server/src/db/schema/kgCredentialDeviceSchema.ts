import type { SchemaColumn, SchemaTable } from "./types";

const text = (name: string, length: number): SchemaColumn => ({name,type:"VARCHAR("+length+")",sqliteType:"TEXT",nullable:false});
const integer = (name: string): SchemaColumn => ({name,type:"BIGINT",sqliteType:"INTEGER",nullable:false});
const columns = [text("id",64),text("source",32),text("account_hash",64),text("dfid_hash",64),
  {name:"context_encrypted",type:"LONGTEXT",sqliteType:"TEXT",nullable:false},
  integer("registered_at"),integer("last_used_at"),integer("revision")];
const q = (s:string) => String.fromCharCode(96)+s+String.fromCharCode(96);
const fields=(mysql:boolean)=>columns.map(c=>q(c.name)+" "+(mysql?c.type:c.sqliteType)+" NOT NULL");
export const kgCredentialDeviceTable: SchemaTable = {
  name:"music_credential_devices",columns,primaryKey:["id"],foreignSql:[],
  createSql:"CREATE TABLE "+q("music_credential_devices")+" ("+[...fields(true),"PRIMARY KEY ("+q("id")+")",
    "UNIQUE KEY "+q("uq_kg_device_source_dfid")+" ("+q("source")+","+q("dfid_hash")+")"].join(", ")+
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};
export const KG_CREDENTIAL_DEVICE_SQL = "CREATE TABLE IF NOT EXISTS music_credential_devices ("+
  [...fields(false),"PRIMARY KEY (id)"].join(", ")+");\n"+
  "CREATE UNIQUE INDEX IF NOT EXISTS uq_kg_device_source_dfid ON music_credential_devices(source,dfid_hash);\n";
