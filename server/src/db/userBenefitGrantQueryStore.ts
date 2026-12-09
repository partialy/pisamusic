import type {DbTransaction,SqlValue} from "./core/types";
import {buildPaginatedList,normalizePagination} from "../utils/pagination";
import type {BatchRow,RecordRow} from "../services/benefitGrants/types";
const decode=(v:string|null)=>v===null?null:JSON.parse(v);
export const batchDto=(r:BatchRow)=>({id:r.id,benefits:decode(r.benefits_json),remark:r.remark,operator:r.operator,status:r.status,totalCount:Number(r.total_count),successCount:Number(r.success_count),failedCount:Number(r.failed_count),retryCount:Number(r.retry_count),createdAt:Number(r.created_at),startedAt:r.started_at===null?null:Number(r.started_at),completedAt:r.completed_at===null?null:Number(r.completed_at),updatedAt:Number(r.updated_at)});
export const recordDto=(r:RecordRow)=>({id:r.id,batchId:r.batch_id,userId:r.user_id,username:r.username_snapshot,nickname:r.nickname_snapshot,status:r.status,before:decode(r.before_json),after:decode(r.after_json),result:decode(r.result_json),attemptCount:Number(r.attempt_count),errorCode:r.error_code,errorMessage:r.error_message,attemptHistory:decode(r.attempt_history_json),createdAt:Number(r.created_at),completedAt:r.completed_at===null?null:Number(r.completed_at)});
type Filter=Record<string,unknown>;
const text=(v:unknown)=>typeof v==="string"?v.trim().slice(0,200):"";
function batchFilter(f:Filter){
 const clauses:string[]=[],params:SqlValue[]=[];
 const add=(sql:string,value:SqlValue)=>{clauses.push(sql);params.push(value);};
 if(text(f.batchId))add("b.id=?",text(f.batchId));
 if(text(f.operator))add("b.operator=?",text(f.operator));
 if(text(f.status))add("b.status=?",text(f.status));
 if(text(f.remark))add("b.remark LIKE ?","%"+text(f.remark)+"%");
 if(["vip","extra_downloads"].includes(text(f.type)))add("b.benefits_json LIKE ?",'%"type":"'+text(f.type)+'"%');
 if(text(f.userId))add("EXISTS (SELECT 1 FROM user_benefit_grant_records r WHERE r.batch_id=b.id AND r.user_id=?)",text(f.userId));
 for(const [k,op] of [["startAt",">="],["endAt","<="]])if(f[k]!==undefined&&Number.isSafeInteger(Number(f[k])))add("b.created_at"+op+"?",Number(f[k]));
 return {where:clauses.length?" WHERE "+clauses.join(" AND "):"",params};
}
export async function listGrantBatches(db:DbTransaction,f:Filter){
 const {offset,limit}=normalizePagination(f.offset,f.limit),{where,params}=batchFilter(f);
 const rows=await db.query<BatchRow>("SELECT b.* FROM user_benefit_grant_batches b"+where+" ORDER BY b.created_at DESC,b.id DESC LIMIT ? OFFSET ?",[...params,limit,offset]);
 const total=await db.queryOne<{n:number}>("SELECT COUNT(*) n FROM user_benefit_grant_batches b"+where,params);
 return buildPaginatedList(rows.map(batchDto),total?.n,offset,limit);
}
export async function grantSummary(db:DbTransaction,f:Filter){
 const {where,params}=batchFilter(f);
 const rows=await db.query<Pick<BatchRow,"benefits_json"|"success_count"|"failed_count">&{batch_count:number}>("SELECT b.benefits_json,SUM(b.success_count) success_count,SUM(b.failed_count) failed_count,COUNT(*) batch_count FROM user_benefit_grant_batches b"+where+" GROUP BY b.benefits_json",params);
 let successCount=0,failedCount=0,extraDownloadTotal=0,batchCount=0;
 for(const row of rows){const n=Number(row.success_count);batchCount+=Number(row.batch_count);successCount+=n;failedCount+=Number(row.failed_count);const b=(JSON.parse(row.benefits_json) as {type:string;amount?:number}[]).find(x=>x.type==="extra_downloads");extraDownloadTotal+=n*(b?.amount??0);}
 return {batchCount,successCount,failedCount,extraDownloadTotal};
}
export async function listGrantRecords(db:DbTransaction,f:Filter,batchId?:string){
 const {offset,limit}=normalizePagination(f.offset,f.limit),clauses:string[]=[],params:SqlValue[]=[];
 if(batchId){clauses.push("batch_id=?");params.push(batchId);}
 if(text(f.userId)){clauses.push("user_id=?");params.push(text(f.userId));}
 if(text(f.status)){clauses.push("status=?");params.push(text(f.status));}
 const where=clauses.length?" WHERE "+clauses.join(" AND "):"";
 const list=await db.query<RecordRow>("SELECT * FROM user_benefit_grant_records"+where+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...params,limit,offset]);
 const count=await db.queryOne<{n:number}>("SELECT COUNT(*) n FROM user_benefit_grant_records"+where,params);
 return buildPaginatedList(list.map(recordDto),count?.n,offset,limit);
}
export async function readGrantRecord(db:DbTransaction,id:string){const r=await db.queryOne<RecordRow>("SELECT * FROM user_benefit_grant_records WHERE id=?",[id]);return r?recordDto(r):null;}
