import {getAppDb} from "../../db/appDb";
import {createGrantBatch,readRequest,readBatch,retryGrantBatch} from "../../db/userBenefitGrantStore";
import {batchDto,listGrantBatches,grantSummary,listGrantRecords,readGrantRecord} from "../../db/userBenefitGrantQueryStore";
import {normalizeGrant,object,validateTiers} from "./validation";
import {hashGrant,makePreviewToken,verifyPreviewToken} from "./preview";
import {BenefitError} from "./types";
export {benefitTypes} from "./registry";
export async function previewGrant(raw:unknown,operator:string){
 const input=normalizeGrant(raw),db=getAppDb();await validateTiers(db,input.benefits);
 const placeholders=input.userIds.map(()=>"?").join(",");
 const users=await db.query<{id:string}>("SELECT id FROM users WHERE id IN ("+placeholders+")",input.userIds);
 const found=new Set(users.map(u=>u.id)),missingIds=input.userIds.filter(id=>!found.has(id));
 const extra=input.benefits.find(b=>b.type==="extra_downloads");
 return {...await makePreviewToken(input,operator),totalCount:input.userIds.length,eligibleCount:users.length,missingCount:missingIds.length,missingIds,summary:{vipUserCount:input.benefits.some(b=>b.type==="vip")?users.length:0,extraDownloadTotal:extra?.type==="extra_downloads"?extra.amount*users.length:0}};
}
export async function submitGrant(raw:unknown,operator:string){
 const v=object(raw),requestId=v.requestId;
 if(typeof requestId!=="string"||!/^[A-Za-z0-9_-]{8,64}$/.test(requestId))throw new BenefitError("提交 ID 无效");
 const input=normalizeGrant(raw,Date.now(),true),hash=hashGrant(input),db=getAppDb();
 const existing=await readRequest(db,requestId);
 if(existing){if(existing.operator!==operator||existing.request_hash!==hash)throw new BenefitError("提交 ID 已被其他请求使用",409);return batchDto(existing);}
 await verifyPreviewToken(v.previewToken,input,operator,requestId);
 normalizeGrant(raw);await validateTiers(db,input.benefits);
 return batchDto(await createGrantBatch(db,requestId,hash,input,operator));
}
export async function grantDetail(id:string){const b=await readBatch(getAppDb(),id);if(!b)throw new BenefitError("批次不存在",404);return batchDto(b);}
export const retryGrant=async(id:string,operator:string)=>batchDto(await retryGrantBatch(getAppDb(),id,operator));
export const getGrantBatches=(f:Record<string,unknown>)=>listGrantBatches(getAppDb(),f);
export const getGrantSummary=(f:Record<string,unknown>)=>grantSummary(getAppDb(),f);
export const getGrantRecords=(f:Record<string,unknown>,batchId?:string)=>listGrantRecords(getAppDb(),f,batchId);
export async function getGrantRecord(id:string){const record=await readGrantRecord(getAppDb(),id);if(!record)throw new BenefitError("发放记录不存在",404);return record;}
