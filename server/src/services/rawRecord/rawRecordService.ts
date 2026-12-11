import type {DbTransaction} from "../../db/core/types";
import {readRawColumns,readRawRow,isExactNumeric} from "../../db/admin/rawRecordStore";
import type {RawEntity,RawRecord,RawField} from "../../types/rawRecord";
import {registry,labelFor,canRead} from "./rawRecordRegistry";
import {displayField} from "./rawRecordFieldLabels";
import {sanitizeField} from "./rawRecordSanitizer";
export async function queryRawRecord(db:DbTransaction,entity:RawEntity,id:string):Promise<RawRecord|null>{
 const columns=await readRawColumns(db,entity);
 if(!columns.length)throw Error("表结构不可用");
 const row=await readRawRow(db,entity,id,columns);
 if(!row)return null;
 const fields:RawField[]=columns.map(c=>{
  const label=labelFor(entity,c.name);
  const base={name:c.name,label:label??"待补充中文说明",type:c.type};
  if(!canRead(entity,c.name))return {...base,visibility:"hidden",reason:label?"敏感字段，禁止返回":"待安全分类"};
  let value=row[c.name]; let exact=false;
  if(isExactNumeric(c.type)&&typeof value==="string"){
   if(!/decimal|numeric/i.test(c.type)&&/^-?\d+$/.test(value)&&Number.isSafeInteger(Number(value)))value=Number(value);
   else exact=true;
  }
  const safe=sanitizeField(c.name,value);
  return {...base,...safe,...(exact&&safe.visibility==="visible"?{valueEncoding:"decimal-string" as const}:{}),displayValue:safe.visibility==="visible"?displayField(c.name,safe.value):undefined};
 });
 return {entity,table:registry[entity].table,primaryKey:registry[entity].primaryKey??"id",id,dialect:db.dialect,queriedAt:Date.now(),fields};
}
export function auditRawRecord(actor:string,entity:string,id:string,result:string){
 console.info(JSON.stringify({event:"admin.raw_record.read",actor,entity,id,at:Date.now(),result}));
}
