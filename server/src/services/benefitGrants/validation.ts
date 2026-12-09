import { BenefitError, type Benefit, type GrantInput } from "./types";
import type { DbTransaction } from "../../db/core/types";
export function object(value:unknown):Record<string,unknown>{if(!value||typeof value!=="object"||Array.isArray(value))throw new BenefitError("请求参数无效");return value as Record<string,unknown>;}
function integer(value:unknown,min:number,max:number,message:string){if(typeof value!=="number"||!Number.isSafeInteger(value)||value<min||value>max)throw new BenefitError(message);return value;}
export function normalizeGrant(raw:unknown,now=Date.now(),allowPast=false):GrantInput {
 const v=object(raw);
 if(!Array.isArray(v.userIds)||v.userIds.length<1||v.userIds.length>500||v.userIds.some(x=>typeof x!=="string"||!/^[A-Za-z0-9_-]{1,128}$/.test(x.trim())))throw new BenefitError("请选择 1～500 位用户");
 const userIds=[...new Set<string>(v.userIds.map(x=>x.trim()))].sort();
 const remark=typeof v.remark==="string"?v.remark.trim():"";if(!remark||remark.length>200)throw new BenefitError("发放原因必须为 1～200 字符");
 if(!Array.isArray(v.benefits)||v.benefits.length<1||v.benefits.length>2)throw new BenefitError("至少选择一种已启用权益");
 const seen=new Set<string>();const benefits:Benefit[]=v.benefits.map(raw=>{
  const b=object(raw),type=b.type;
  if(typeof type!=="string"||seen.has(type))throw new BenefitError("权益类型重复或无效");seen.add(type);
  if(type==="extra_downloads")return {type,amount:integer(b.amount,1,100000000,"永久次数须为 1～100000000 的整数")};
  if(type!=="vip")throw new BenefitError("权益类型未启用");
  const vipLevel=integer(b.vipLevel,1,1000,"VIP 档位无效");
  if(b.mode==="duration_days")return {type,vipLevel,mode:b.mode,durationDays:integer(b.durationDays,1,36500,"VIP 天数须为 1～36500")};
  if(b.mode==="expires_at")return {type,vipLevel,mode:b.mode,expiresAt:integer(b.expiresAt,allowPast?1:now+1,8640000000000000,"VIP 到期时间必须晚于当前时间")};
  throw new BenefitError("VIP 发放方式无效");
 });
 benefits.sort((a,b)=>a.type===b.type?0:a.type==="vip"?-1:1);return {userIds,benefits,remark};
}
export async function validateTiers(db:DbTransaction,benefits:Benefit[]){
 for(const b of benefits)if(b.type==="vip"&&!await db.queryOne("SELECT level FROM song_download_vip_tiers WHERE level=?",[b.vipLevel]))throw new BenefitError("VIP 档位已不存在");
}
