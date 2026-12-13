import type {DbTransaction} from "../core/types";
import type {RawEntity} from "../../types/rawRecord";
import {canRead,registry} from "../../services/rawRecord/rawRecordRegistry";
export type RawColumn={name:string;type:string};
const quote=(identifier:string)=>"`"+identifier.replaceAll("`","``")+"`";
export async function readRawColumns(db:DbTransaction,entity:RawEntity):Promise<RawColumn[]>{
 const table=registry[entity].table;
 if(db.dialect==="sqlite"){
  const cols=await db.query<{name:string;type:string;hidden:number}>(`PRAGMA table_xinfo(${quote(table)})`);
  return cols.filter(c=>c.hidden!==1).map(c=>({name:c.name,type:c.type||"未声明"}));
 }
 return db.query<RawColumn>("SELECT COLUMN_NAME AS name, COLUMN_TYPE AS type FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? ORDER BY ORDINAL_POSITION",[table]);
}
export const isExactNumeric=(type:string)=>/\b(?:bigint|integer|int|smallint|tinyint|mediumint|decimal|numeric)\b/i.test(type);
export async function readRawRow(db:DbTransaction,entity:RawEntity,id:string,columns:RawColumn[]){
 const readable=columns.filter(c=>canRead(entity,c.name));
 const primaryKey=registry[entity].primaryKey??"id";
 if(!readable.some(c=>c.name===primaryKey))throw Error("主键结构异常");
 const projection=readable.map(c=>{const q=quote(c.name);return isExactNumeric(c.type)?`CAST(${q} AS ${db.dialect==="mysql"?"CHAR":"TEXT"}) AS ${q}`:q;}).join(",");
 return db.queryOne<Record<string,unknown>>(`SELECT ${projection} FROM ${quote(registry[entity].table)} WHERE ${quote(primaryKey)}=? LIMIT 1`,[id]);
}
