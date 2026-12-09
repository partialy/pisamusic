import { getAppDb } from "../db/appDb";
import { extraLedgerSummary, getExtraLedgerDetail, listExtraLedger, reconcileExtraLedger, type LedgerFilter } from "../db/extraQuotaLedgerQueryStore";
import { normalizePagination } from "../utils/pagination";
import { SongDownloadValidationError } from "./songDownloadService";

const SOURCES = new Set(["register_gift","redeem_code","daily_checkin","credential_contribution","admin_adjust","download_charge","subject_closed","correction","benefit_grant"]);
function str(v:unknown, max=191) {
  if (v === undefined || v === "") return undefined;
  if (typeof v !== "string" || v.length > max) throw new SongDownloadValidationError("流水筛选参数无效");
  return v.trim() || undefined;
}
function date(v:unknown) {
  if(v===undefined || v==="") return undefined;
  if(typeof v!=="string" || !/^\d{4}-\d{2}-\d{2}$/.test(v)) throw new SongDownloadValidationError("日期格式无效");
  const time=Date.parse(v+"T00:00:00+08:00");
  if(!Number.isFinite(time) || new Date(time+8*3600000).toISOString().slice(0,10)!==v) throw new SongDownloadValidationError("日期无效");
  return time;
}
function filters(q:Record<string,unknown>): LedgerFilter {
  const subjectType=str(q.subjectType), sourceType=str(q.sourceType), direction=str(q.direction);
  if(subjectType && !["user","device"].includes(subjectType)) throw new SongDownloadValidationError("主体类型无效");
  if(sourceType && !SOURCES.has(sourceType)) throw new SongDownloadValidationError("流水来源无效");
  if(direction && !["income","expense"].includes(direction)) throw new SongDownloadValidationError("收支类型无效");
  const startAt=date(q.startDay), end=date(q.endDay);
  if(startAt!==undefined && end!==undefined && startAt>end) throw new SongDownloadValidationError("开始日期不能晚于结束日期");
  return {subjectType,subjectKey:str(q.subjectKey),keyword:str(q.keyword),sourceType,direction,startAt,endAt:end===undefined?undefined:end+86400000};
}
export async function adminExtraLedger(q:Record<string,unknown>) {
  const filter=filters(q),{offset,limit}=normalizePagination(q.offset,q.limit);
  return getAppDb().transaction(tx=>listExtraLedger(filter,offset,limit,tx));
}
export async function adminExtraLedgerSummary(q:Record<string,unknown>) {
  return getAppDb().transaction(tx=>extraLedgerSummary(filters(q),tx));
}
export async function adminExtraLedgerDetail(id: string) {
  if (!str(id)) throw new SongDownloadValidationError("流水标识无效");
  return getExtraLedgerDetail(id);
}
export async function adminExtraLedgerReconcile(q:Record<string,unknown>) {
  const {subjectType,subjectKey}=filters(q),{offset,limit}=normalizePagination(q.offset,q.limit);
  return getAppDb().transaction(tx=>reconcileExtraLedger({subjectType,subjectKey},offset,limit,tx));
}
export async function adminExtraLedgerExport(q:Record<string,unknown>) {
  const result=await getAppDb().transaction(tx=>listExtraLedger(filters(q),0,10000,tx));
  if(result.hasMore) throw new SongDownloadValidationError("导出超过 10000 条，请缩小筛选范围");
  const csvCell=(value:unknown)=>{let s=String(value??"");if(/^[\s]*[=+\-@]/.test(s) && typeof value!=="number")s="'"+s;return '"'+s.replace(/"/g,'""')+'"';};
  const header=["流水ID","主体类型","主体ID","用户昵称","变动","变动前","变动后","来源","关联ID","批次","操作者","序号","时间","备注"];
  const lines=result.list.map(r=>[r.id,r.subjectType,r.subjectKey,r.displayName,r.delta,r.balanceBefore,r.balanceAfter,r.sourceType,r.refId,r.batchId,r.actor,r.sequence,new Date(r.createdAt).toISOString(),r.remark].map(csvCell).join(","));
  return { filename:"永久次数流水.csv", csv:"\ufeff"+[header.map(csvCell).join(","),...lines].join("\r\n"), total:result.total };
}
export async function userExtraLedger(userId:string,q:Record<string,unknown>) {
  const filter=filters({sourceType:q.sourceType,direction:q.direction,startDay:q.startDay,endDay:q.endDay});
  const {offset,limit}=normalizePagination(q.offset,q.limit);
  const result=await getAppDb().transaction(tx=>listExtraLedger({...filter,subjectType:"user",subjectKey:userId},offset,limit,tx));
  return {...result,list:result.list.map(r=>({id:r.id,delta:r.delta,balanceBefore:r.balanceBefore,balanceAfter:r.balanceAfter,sourceType:r.sourceType,createdAt:r.createdAt}))};
}
