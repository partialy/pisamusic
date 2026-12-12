import bcrypt from "bcryptjs";
import jwt from "jsonwebtoken";
import type { Request } from "express";
import { configManager } from "../config/configManager";
import { readInstallation } from "../db/installationStore";
import { readAdminUser } from "../db/configStore";
import { getAdminJwtSecret } from "../middleware/requireAdminJwt";
import { getClientIp, normalizeIp } from "../middleware/clientIp";
import { appendAdminLoginAudit, type AdminLoginAuditInput } from "../db/adminLoginAuditStore";

export const DEFAULT_ADMIN_JWT_TTL_SECONDS = 7 * 24 * 60 * 60;
export function getAdminJwtTtlSeconds(): number {
  return configManager.get("auth.adminJwtTtlSeconds",DEFAULT_ADMIN_JWT_TTL_SECONDS);
}
function safeText(value:unknown,max:number):string {
  return typeof value==="string" ? value.replace(/[\x00-\x1f\x7f]/g," ").slice(0,max) : "";
}
export type LoginResult={status:200;token:string;username:string}|{status:400|401|500;message:string};
export async function executeAdminLogin(req:Request):Promise<LoginResult> {
  const start=Date.now();
  const body=req.body as Record<string,unknown>|undefined;
  const username=String(body?.username??"").trim();
  const password=String(body?.password??"");
  let outcome:AdminLoginAuditInput["outcome"]="failure";
  let reason:AdminLoginAuditInput["reason"]="invalid_input";
  let result:LoginResult={status:400,message:"用户名和密码不能为空"};
  try {
    if(username && password){
      const auth=await readAdminUser(username);
      if(!auth || !bcrypt.compareSync(password,auth.passwordHash)){
        reason="invalid_credentials";result={status:401,message:"用户名或密码错误"};
      }else{
        const token=jwt.sign({sub:username,installationId:(await readInstallation())?.installation_id},getAdminJwtSecret(),{expiresIn:getAdminJwtTtlSeconds()});
        outcome="success";reason="authenticated";result={status:200,token,username};
      }
    }
  }catch{
    outcome="error";reason="internal_error";result={status:500,message:"登录失败，请稍后重试"};
  }
  // Never persist request bodies, passwords, tokens, query strings, or arbitrary headers.
  await appendAdminLoginAudit({username:safeText(username,191),outcome,reason,
    clientIp:safeText(getClientIp(req),64),peerIp:safeText(normalizeIp(req.socket?.remoteAddress??""),64),
    userAgent:safeText(req.get("user-agent"),1024),host:safeText(req.get("host"),255),
    protocol:safeText(req.protocol,16),httpStatus:result.status,durationMs:Math.max(0,Date.now()-start),createdAt:start});
  return result;
}
