import { fetchWithAuth, parseJson } from "./client";
export type SchemaVersion={version:number;name:string};
export type SchemaStatus={
  dialect:"mysql"|"sqlite";engineVersion:number;validationRevision:number;codeVersion:number;databaseVersion:number|null;
  ledgerStatus:string|null;transferStatus:string|null;trusted:boolean;unresolved:boolean;verifiedAt:number|null;configuredMode:"FAST"|"FULL";
  pendingVersions:SchemaVersion[];lastAdmission?:{mode:"FAST"|"FULL";durationMs:number;at:number};
};
export type SchemaHistoryRow=SchemaVersion&{status:string;startedAt:number;completedAt:number|null;durationMs:number|null;verifiedAt:number|null;fingerprint:string;errorCode:string|null};
export type SchemaIssue={table:string;object:string;code:string;detail:string;severity:"error"|"warning"};
export type SchemaReport={passed:boolean;checkedTables:number;issues:SchemaIssue[];durationMs:number};
export type VerificationTask={id:string;status:"running"|"completed"|"failed";createdAt:number;completedAt?:number;report?:SchemaReport;error?:string};
type Page<T>={list:T[];total:number;offset:number;limit:number;hasMore:boolean};
const PREFIX="/api/admin/database-migration/schema";
async function request<T>(path:string,init?:RequestInit):Promise<T>{
  const res=await fetchWithAuth(PREFIX+path,init);
  const payload=await parseJson<T>(res);
  if(!res.ok||!payload.success||payload.data==null)throw new Error(payload.msg||"数据库请求失败");
  return payload.data;
}
export const fetchSchemaStatus=()=>request<SchemaStatus>("/status");
export const fetchSchemaHistory=(offset:number,limit:number)=>request<Page<SchemaHistoryRow>>("/history?offset="+offset+"&limit="+limit);
export const fetchSchemaHistoryDetail=(version:number)=>request<SchemaHistoryRow>("/history/"+version);
export const startSchemaVerification=()=>request<VerificationTask>("/verify",{method:"POST",body:"{}"});
export const fetchSchemaVerification=(id:string)=>request<VerificationTask>("/verify/"+encodeURIComponent(id));
export const fetchSchemaReport=(id:string)=>request<SchemaReport>("/verify/"+encodeURIComponent(id)+"/report");

export const fetchLatestSchemaVerification=()=>request<{task:VerificationTask|null}>("/verify/latest");
