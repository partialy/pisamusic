import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
export type LedgerFilter = { subjectType?: string; subjectKey?: string; keyword?: string; sourceType?: string; direction?: string; startDay?: string; endDay?: string; offset?: number; limit?: number };
export type LedgerItem = { id:string; subjectType:string; subjectKey:string; displayName:string; username:string|null; delta:number; balanceBefore:number; balanceAfter:number; sourceType:string; refId:string; remark:string; createdAt:number; sequence:number|null; actor:string|null; batchId:string|null; legacy:boolean };
export type LedgerSummary = {income:number;expense:number;count:number;currentBalance:number;bySource:{sourceType:string;income:number;expense:number;count:number}[]};
export type ReconcileItem = {subjectType:string;subjectKey:string;balance:number;ledgerNet:number;difference:number;logCount:number};
export type LedgerDetail = LedgerItem & {download: {id:string;item_count:number;regular_charged_count:number;extra_charged_count:number;platform:string;created_at:number}|null};
async function query<T>(path:string, filter:LedgerFilter = {}):Promise<T> {
  const params=new URLSearchParams();
  Object.entries(filter).forEach(([k,v])=>{if(v!==undefined&&v!=="")params.set(k,String(v));});
  const res=await fetchWithAuth("/api/admin/song-downloads/extra-logs"+path+(params.size?"?"+params:""));
  const data=await parseJson<T>(res);
  if(!res.ok || !data.success || data.data==null) throw new Error(data.msg || "读取永久次数流水失败");
  return data.data;
}
export const fetchExtraLedger=(f:LedgerFilter)=>query<PaginatedListData<LedgerItem>>("",f);
export const fetchExtraLedgerSummary=(f:LedgerFilter)=>query<LedgerSummary>("/summary",f);
export const fetchExtraLedgerDetail=(id:string)=>query<LedgerDetail>("/"+encodeURIComponent(id));
export const fetchExtraLedgerReconcile=(f:LedgerFilter)=>query<PaginatedListData<ReconcileItem>>("/reconcile",f);
export const exportExtraLedger=(f:LedgerFilter)=>query<{filename:string;csv:string;total:number}>("/export",f);
