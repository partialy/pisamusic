import { randomUUID } from "node:crypto";
import { getAppDb } from "../appDb";
import type { DbClient, DbTransaction } from "../core/types";
import { mapFileRecord, parseFileReferences, serializeFileReferences, type FileRecordRow } from "./fileRecordStore";
import { readStorageProvider, type StorageProvider } from "../../services/storage/types";
import { FaqError, faqId } from "../../services/faqContent";

type Meta = {faqId:string;phase:"uploading"|"ready"|"cleanup";tokenExpiresAt:number;confirmedAt?:number;leaseId?:string;leaseUntil?:number;nextAttemptAt?:number;attempts?:number;lastError?:string};
const GRACE=5*60_000, DRAFT_TTL=24*3600_000, LEASE=5*60_000;
function meta(row:FileRecordRow):Meta {
  const m=JSON.parse(row.owner_snapshot_json).faqImage as Meta;
  if(!m||!["uploading","ready","cleanup"].includes(m.phase)||!Number.isSafeInteger(m.tokenExpiresAt)||!row.object_key.startsWith("pisamusic/faqs/"+faqId(m.faqId)+"/"))throw new FaqError("FAQ 图片账本无效",409);
  return m;
}
function snapshot(m:Meta){return JSON.stringify({displayName:"system",faqImage:m});}
function references(row:FileRecordRow){return parseFileReferences(row.referenced_by);}
export async function lockFaqImage(db:DbTransaction,id:string,lock=true){
  const row=await db.queryOne<FileRecordRow>("SELECT * FROM file_records WHERE id=? AND usage_type='faq-image'"+(lock&&db.dialect==="mysql"?" FOR UPDATE":""),[id]);
  if(!row)throw new FaqError("常见问题图片不存在",404);
  return row;
}
export async function reserveFaqImage(input:{id:string;faqId:string;provider?:StorageProvider;bucket:string;key:string;expiresAt:number;fileName:string;mimeType:string;fileSize:number},db:DbClient=getAppDb()){
  await db.execute("INSERT INTO file_records(id,usage_type,owner_type,owner_user_id,owner_snapshot_json,platform,version,asset_type,provider,bucket,object_key,hash,file_name,mime_type,file_size,download_url,status,referenced_by,created_at,deleted_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [input.id,"faq-image","system",null,snapshot({faqId:input.faqId,phase:"uploading",tokenExpiresAt:input.expiresAt}),"","","image",input.provider??"qiniu",input.bucket,input.key,"",input.fileName,input.mimeType,input.fileSize,"","pending","[]",Date.now(),null]);
}
export async function readFaqUpload(id:string,owner:string,db:DbClient=getAppDb()){
  const row=await lockFaqImage(db,id,false),m=meta(row);
  if(m.faqId!==owner)throw new FaqError("图片不属于此问题");
  if(m.phase==="ready"&&row.status==="uploaded")return {row,ready:true};
  if(m.phase!=="uploading"||row.status!=="pending"||m.tokenExpiresAt<Date.now())throw new FaqError("上传会话已过期或失效",409);
  return {row,ready:false};
}
export async function confirmFaqImage(id:string,owner:string,hash:string,db:DbClient=getAppDb()){
  return db.transaction(async tx=>{
    const row=await lockFaqImage(tx,id),m=meta(row);
    if(m.faqId!==owner)throw new FaqError("图片不属于此问题");
    if(m.phase==="ready"&&row.status==="uploaded")return row;
    if(m.phase!=="uploading"||row.status!=="pending"||m.tokenExpiresAt<Date.now())throw new FaqError("上传会话已失效",409);
    await tx.execute("UPDATE file_records SET hash=?,status='uploaded',owner_snapshot_json=? WHERE id=?",[hash,snapshot({...m,phase:"ready",confirmedAt:Date.now()}),id]);
    return {...row,hash,status:"uploaded"};
  });
}
function cleanupMeta(m:Meta,now=Date.now()):Meta {
  return {...m,phase:"cleanup",nextAttemptAt:Math.max(now,m.tokenExpiresAt+GRACE)};
}
async function markCleanup(tx:DbTransaction,row:FileRecordRow,m:Meta){
  if(m.phase==="cleanup"||row.status==="deleted")return;
  await tx.execute("UPDATE file_records SET status='pending',owner_snapshot_json=? WHERE id=?",[snapshot(cleanupMeta(m)),row.id]);
}
export async function reconcileFaqImages(tx:DbTransaction,owner:string,oldIds:string[],newIds:string[]){
  const wanted=new Set(newIds);
  for(const id of [...new Set([...oldIds,...newIds])].sort()){
    const row=await lockFaqImage(tx,id),m=meta(row);
    if(m.faqId!==owner)throw new FaqError("图片不属于此问题");
    const refs=references(row);
    if(refs.some(r=>r.type!=="faq-image"||r.id!==owner))throw new FaqError("图片引用归属异常",409);
    if(wanted.has(id)){
      if(row.status!=="uploaded"||m.phase!=="ready")throw new FaqError("图片未上传完成或正在回收",409);
      await tx.execute("UPDATE file_records SET referenced_by=? WHERE id=?",[serializeFileReferences([{type:"faq-image",id:owner}]),id]);
    }else{
      await tx.execute("UPDATE file_records SET referenced_by='[]' WHERE id=?",[id]);
      await markCleanup(tx,row,m);
    }
  }
}
export async function discardFaqImages(owner:string,ids:string[],db:DbClient=getAppDb()){
  await db.transaction(async tx=>{
    for(const id of [...new Set(ids)].sort()){
      const row=await lockFaqImage(tx,id),m=meta(row);
      if(m.faqId!==owner)throw new FaqError("图片不属于此问题");
      if(references(row).length===0)await markCleanup(tx,row,m);
    }
  });
}
export async function requestFaqImageDeletion(id:string,db:DbClient=getAppDb()){
  return db.transaction(async tx=>{
    const row=await lockFaqImage(tx,id),m=meta(row);
    if(references(row).length)throw new FaqError("图片仍被常见问题引用，不能删除",409);
    await markCleanup(tx,row,m);
    return mapFileRecord(await lockFaqImage(tx,id))!;
  });
}
export async function faqImageCandidates(now=Date.now(),db:DbClient=getAppDb()){
  // SQL 筛出到期账本，逐行认领仍会重新核验引用、期限和 lease。
  const number=(key:string)=>"CAST(COALESCE(JSON_EXTRACT(owner_snapshot_json,'$.faqImage."+key+"'),0) AS DECIMAL(20,0))";
  const rows=await db.query<{id:string}>("SELECT id FROM file_records WHERE usage_type='faq-image' AND status<>'deleted' AND (referenced_by='' OR referenced_by='[]') AND JSON_VALID(owner_snapshot_json) AND JSON_EXTRACT(owner_snapshot_json,'$.faqImage') IS NOT NULL AND ((status='pending' AND "+number("tokenExpiresAt")+"<=? AND "+number("nextAttemptAt")+"<=? AND "+number("leaseUntil")+"<=?) OR (status='uploaded' AND "+number("confirmedAt")+"<=?)) ORDER BY created_at,id LIMIT 50",[now-GRACE,now,now,now-DRAFT_TTL]);
  return rows.map(r=>r.id);
}
export async function claimFaqImageDeletion(id:string,now=Date.now(),db:DbClient=getAppDb()){
  return db.transaction(async tx=>{
    const row=await lockFaqImage(tx,id),m=meta(row);
    if(row.status==="deleted"||references(row).length||m.tokenExpiresAt+GRACE>now||(m.leaseUntil??0)>now||(m.nextAttemptAt??0)>now)return null;
    if(m.phase==="ready"&&(m.confirmedAt??now)+DRAFT_TTL>now)return null;
    const leaseId=randomUUID();
    await tx.execute("UPDATE file_records SET status='pending',owner_snapshot_json=? WHERE id=?",[snapshot({...cleanupMeta(m,now),leaseId,leaseUntil:now+LEASE}),id]);
    return {id,provider:readStorageProvider(row.provider),bucket:row.bucket,objectKey:row.object_key,leaseId};
  });
}
export async function finishFaqImageDeletion(id:string,leaseId:string,error?:string,db:DbClient=getAppDb()){
  await db.transaction(async tx=>{
    const row=await lockFaqImage(tx,id),m=meta(row);
    if(m.phase!=="cleanup"||m.leaseId!==leaseId||row.status==="deleted")return;
    if(references(row).length)throw new FaqError("回收过程出现图片引用冲突",409);
    if(error){const attempts=(m.attempts??0)+1;await tx.execute("UPDATE file_records SET owner_snapshot_json=? WHERE id=?",[snapshot({...m,leaseId:undefined,leaseUntil:0,attempts,lastError:error.slice(0,500),nextAttemptAt:Date.now()+Math.min(86400000,60000*2**Math.min(attempts,10))}),id]);}
    else await tx.execute("UPDATE file_records SET status='deleted',deleted_at=?,referenced_by='[]',owner_snapshot_json=? WHERE id=?",[Date.now(),snapshot({...m,leaseId:undefined,leaseUntil:0,lastError:undefined}),id]);
  });
}
export async function readFaqImageForDisplay(id:string,owner:string,db:DbTransaction=getAppDb()){
  const row=await lockFaqImage(db,id,false),m=meta(row);
  if(row.status!=="uploaded"||m.phase!=="ready"||m.faqId!==owner)throw new FaqError("图片不可用",409);
  return row;
}
