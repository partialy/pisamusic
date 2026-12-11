import { createHash, timingSafeEqual } from "node:crypto";
import type { RequestHandler } from "express";
import { internalToken } from "./config";
export const requireInternalToken:RequestHandler=(req,res,next)=>{
  const supplied=req.get("X-Internal-Token");
  try {
    const hash=(v:string)=>createHash("sha256").update(v).digest();
    if(supplied && timingSafeEqual(hash(supplied),hash(internalToken()))) {next();return;}
  } catch {}
  res.status(403).json({code:403,success:false,msg:"内部认证失败"});
};
