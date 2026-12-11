import { Router, type RequestHandler } from "express";
import { ok,fail } from "../types/response";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import { schemaHistory, schemaHistoryDetail, schemaStatus, schemaVersions } from "../operations/schemaStatusService";
import { activeSchemaVerification, getSchemaVerification, startSchemaVerification, latestSchemaVerification } from "../operations/schemaVerificationTasks";
import { activeTask } from "../operations/migrationTasks";
import { readOperationState } from "../operations/maintenance";
import { safeError } from "../operations/mysqlTarget";

export const adminDatabaseSchemaRouter=Router();
const action=(handler:RequestHandler):RequestHandler=>async(req,res,next)=>{
  res.setHeader("Cache-Control","no-store");
  try { await handler(req,res,next); } catch(e) { if(!res.headersSent)res.status(422).json(fail(safeError(e),422));else next(e); }
};
const integer=(value:unknown,fallback:number,min:number,max:number)=>{ const n=value===undefined?fallback:Number(value); if(!Number.isSafeInteger(n)||n<min||n>max)throw new Error("分页或版本参数无效");return n; };
adminDatabaseSchemaRouter.get("/status",action(async(_req,res)=>{res.json(ok(await schemaStatus()));}));
adminDatabaseSchemaRouter.get("/versions",action(async(_req,res)=>{res.json(ok(schemaVersions()));}));
adminDatabaseSchemaRouter.get("/history",action(async(req,res)=>{res.json(ok(await schemaHistory(integer(req.query.offset,0,0,100000),integer(req.query.limit,20,1,100))));}));
adminDatabaseSchemaRouter.get("/history/:version",action(async(req,res)=>{
  const row=await schemaHistoryDetail(integer(req.params.version,0,1,100000));
  if(!row){res.status(404).json(fail("版本记录不存在",404));return;}
  res.json(ok(row));
}));
adminDatabaseSchemaRouter.post("/verify",action(async(req,res)=>{
  if(activeTask()||readOperationState().maintenance||activeSchemaVerification()){res.status(409).json(fail("数据库正在维护、迁移或校验",409));return;}
  res.status(202).json(ok(startSchemaVerification(getAdminAuth(req).username)));
}));
adminDatabaseSchemaRouter.get("/verify/latest",action(async(_req,res)=>{res.json(ok({task:latestSchemaVerification()??null}));}));
adminDatabaseSchemaRouter.get("/verify/:id",action(async(req,res)=>{
  const task=getSchemaVerification(String(req.params.id));
  if(!task){res.status(404).json(fail("校验任务不存在或已过期",404));return;}
  res.json(ok(task));
}));
adminDatabaseSchemaRouter.get("/verify/:id/report",action(async(req,res)=>{
  const task=getSchemaVerification(String(req.params.id));
  if(!task){res.status(404).json(fail("校验任务不存在或已过期",404));return;}
  if(task.status!=="completed"||!task.report){res.status(409).json(fail("校验报告尚不可用",409));return;}
  res.setHeader("Content-Disposition",'attachment; filename="schema-report.json"');
  res.json(ok(task.report));
}));
