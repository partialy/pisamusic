import { Router } from "express";
import { listAdminLoginAudit } from "../../db/adminLoginAuditStore";
import { ok,fail } from "../../types/response";
export const adminSystemLogsRouter=Router();
adminSystemLogsRouter.get("/login",async(req,res)=>{
  res.set("Cache-Control","private, no-store");
  try{return res.json(ok(await listAdminLoginAudit(req.query)));}
  catch{return res.status(500).json(fail("登录日志读取失败",500));}
});
