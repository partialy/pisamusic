import { fetchWithAuth,parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
export type AdminLoginOutcome="success"|"failure"|"error";
export type AdminLoginLog={id:string;username:string;outcome:AdminLoginOutcome;reason:string;clientIp:string;peerIp:string;userAgent:string;host:string;protocol:string;httpStatus:number;durationMs:number;createdAt:number};
export type LoginLogFilter={username?:string;ip?:string;outcome?:AdminLoginOutcome;from?:number;to?:number};
export async function fetchAdminLoginLogs(filter:LoginLogFilter & {offset:number;limit:number},signal?:AbortSignal){
  const query=new URLSearchParams();
  for(const [k,v] of Object.entries(filter))if(v!==undefined&&v!=="")query.set(k,String(v));
  const response=await fetchWithAuth("/api/admin/system-logs/login?"+query,{signal});
  const result=await parseJson<PaginatedListData<AdminLoginLog>>(response);
  if(!response.ok||!result.success||!result.data)throw new Error(result.msg||"登录日志读取失败");
  return result.data;
}
