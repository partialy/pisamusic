import { fetchWithAuth, parseJson } from "./client";
export type LinkLogCredentialSummary = {
  id: string;
  name: string | null;
  source: string | null;
};
export type MusicLinkLog = {
  id:string; created_at:number; completed_at:number|null; duration_ms:number|null;
  user_id:string|null; user_name:string|null; device_id:string|null; device_kind:string|null; client_ip:string|null;
  source:string|null; song_id:string|null; purpose:string; requested_quality:string|null; effective_quality:string|null;
  cache_status:string|null; cache_hit:number|null; cache_key:string|null; operation_id:string|null; status:string;
  http_status:number|null; error_stage:string|null; error_code:string|null; error_message:string|null;
  credential_id?:string|null; credentials?:LinkLogCredentialSummary[];
};
export type MusicLinkLogDetail=MusicLinkLog & {media_url:string|null;trace_json:string|null;response_json:string|null;has_raw_response?:boolean};
export type LinkLogRawResponse={id:string;source:string|null;songId:string|null;filename:string;rawJson:string};
export type LinkLogFilter={from?:number;to?:number;keyword?:string;source?:string;purpose?:string;status?:string;deviceKind?:string;cacheStatus?:string;credentialId?:string};
export type LogPage={list:MusicLinkLog[];total:number;offset:number;limit:number;hasMore:boolean};
export type LogOverview={total:number;success:number;failed:number;rejected:number;hits:number;cacheRequests:number;successRate:number|null;cacheHitRate:number|null;writeFailures:number};
export type LogPolicy={retentionDays:number;writeFailures:number;cleaning:boolean};
export type CleanupInput={mode:"days";days:number}|{mode:"today"};
export type CleanupPreview={cutoff:number;count:number};
export type CleanupResult={cutoff:number;deleted:number;remaining:number;hasMore:boolean};
const BASE="/api/admin/music-link-logs";
async function request<T>(path="",options?:RequestInit):Promise<T> {
  const res=await fetchWithAuth(BASE+path,options);
  const body=await parseJson<T>(res);
  if(!res.ok||!body.success||body.data==null) throw new Error(body.msg||"取链日志请求失败");
  return body.data;
}
function query(filter:LinkLogFilter & {offset?:number;limit?:number}) {
  const params=new URLSearchParams();
  for(const [key,value] of Object.entries(filter)) if(value!==undefined && value!=="") params.set(key,String(value));
  return "?"+params.toString();
}
export const fetchLinkLogs=(filter:LinkLogFilter,offset:number,limit:number,signal?:AbortSignal)=>request<LogPage>(query({...filter,offset,limit}),{signal});
export const fetchLinkLogOverview=(filter:LinkLogFilter,signal?:AbortSignal)=>request<LogOverview>("/overview"+query(filter),{signal});
export const fetchLinkLogDetail=(id:string,signal?:AbortSignal)=>request<MusicLinkLogDetail>("/"+encodeURIComponent(id),{signal});
export const fetchLinkLogRawResponse=(id:string)=>request<LinkLogRawResponse>("/"+encodeURIComponent(id)+"/response");
export const fetchLinkLogPolicy=()=>request<LogPolicy>("/policy");
export const saveLinkLogPolicy=(retentionDays:number)=>request<LogPolicy>("/policy",{method:"PUT",body:JSON.stringify({retentionDays})});
export const previewLinkLogCleanup=(input:CleanupInput)=>request<CleanupPreview>("/cleanup/preview",{method:"POST",body:JSON.stringify(input)});
export const executeLinkLogCleanup=(input:CleanupInput,cutoff:number)=>request<CleanupResult>("/cleanup",{method:"POST",body:JSON.stringify({...input,cutoff})});
