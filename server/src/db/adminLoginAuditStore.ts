import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

export type AdminLoginOutcome = "success" | "failure" | "error";
export type AdminLoginReason = "authenticated" | "invalid_input" | "invalid_credentials" | "internal_error";
export const ADMIN_LOGIN_AUDIT_RETENTION_MS = 90 * 86400000;
export type AdminLoginAuditInput = {
  username:string; outcome:AdminLoginOutcome; reason:AdminLoginReason;
  clientIp:string; peerIp:string; userAgent:string; host:string; protocol:string;
  httpStatus:number; durationMs:number; createdAt:number;
};
export type AdminLoginAuditRecord = AdminLoginAuditInput & {id:string};
export async function appendAdminLoginAudit(input:AdminLoginAuditInput, db:DbTransaction=getAppDb()) {
  await db.execute("INSERT INTO admin_login_audit_logs(id,username,outcome,reason,client_ip,peer_ip,user_agent,host,protocol,http_status,duration_ms,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
    [randomUUID(),input.username,input.outcome,input.reason,input.clientIp,input.peerIp,input.userAgent,input.host,input.protocol,input.httpStatus,input.durationMs,input.createdAt]);
}
export async function listAdminLoginAudit(filter:{offset?:unknown;limit?:unknown;username?:unknown;ip?:unknown;outcome?:unknown;from?:unknown;to?:unknown},db:DbTransaction=getAppDb()) {
  const {offset,limit}=normalizePagination(filter.offset,filter.limit);
  const where:string[]=["created_at>=?"]; const params:(string|number)[]=[Date.now()-ADMIN_LOGIN_AUDIT_RETENTION_MS];
  const add = (sql:string,value:string|number) => {where.push(sql);params.push(value);};
  if(typeof filter.username==="string" && filter.username.trim()) add("username=?",filter.username.trim().slice(0,191));
  if(typeof filter.ip==="string" && filter.ip.trim()) add("client_ip=?",filter.ip.trim().slice(0,64));
  if(["success","failure","error"].includes(String(filter.outcome))) add("outcome=?",String(filter.outcome));
  for (const [key,operator] of [["from",">="],["to","<="]] as const) {
    const raw=filter[key];const n=Number(raw);
    if(typeof raw==="string" && /^\d{1,16}$/.test(raw) && Number.isSafeInteger(n)) add("created_at"+operator+"?",n);
  }
  const clause=" WHERE "+where.join(" AND ");
  const count=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM admin_login_audit_logs"+clause,params);
  const rows=await db.query<AdminLoginAuditRecord>("SELECT id,username,outcome,reason,client_ip AS clientIp,peer_ip AS peerIp,user_agent AS userAgent,host,protocol,http_status AS httpStatus,duration_ms AS durationMs,created_at AS createdAt FROM admin_login_audit_logs"+clause+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...params,limit,offset]);
  return buildPaginatedList(rows.map(r=>({...r,httpStatus:Number(r.httpStatus),durationMs:Number(r.durationMs),createdAt:Number(r.createdAt)})),count?.total,offset,limit);
}
