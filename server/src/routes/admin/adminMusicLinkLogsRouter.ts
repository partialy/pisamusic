import { Router, type Request, type Response, type NextFunction } from "express";
import { getMusicLinkLog, listMusicLinkLogs } from "../../db/musicLinkLogStore";
import { sanitizeStoredResponseJson } from "../../services/musicLinks/trace";
import { executeMusicLinkLogCleanup, getMusicLinkLogOverview, getMusicLinkLogPolicy, LinkLogBusyError, LinkLogValidationError, parseLinkLogQuery, previewMusicLinkLogCleanup, setMusicLinkLogPolicy } from "../../services/musicLinks/logAdmin";
import { fail, ok } from "../../types/response";

export const adminMusicLinkLogsRouter=Router();
adminMusicLinkLogsRouter.use((_req,res,next)=>{res.set("Cache-Control","private, no-store");next();});
function route(action:(req:Request,res:Response)=>Promise<unknown>) {
  return async(req:Request,res:Response,next:NextFunction)=>{
    try { await action(req,res); }
    catch(error) {
      if(error instanceof LinkLogValidationError) { res.status(400).json(fail(error.message,400)); return; }
      if(error instanceof LinkLogBusyError) { res.status(409).json(fail(error.message,409)); return; }
      next(error);
    }
  };
}
adminMusicLinkLogsRouter.get("/",route(async(req,res)=>res.json(ok(await listMusicLinkLogs(parseLinkLogQuery(req.query))))));
adminMusicLinkLogsRouter.get("/overview",route(async(req,res)=>res.json(ok(await getMusicLinkLogOverview(parseLinkLogQuery(req.query))))));
adminMusicLinkLogsRouter.get("/policy",route(async(_req,res)=>res.json(ok(getMusicLinkLogPolicy()))));
adminMusicLinkLogsRouter.put("/policy",route(async(req,res)=>res.json(ok(await setMusicLinkLogPolicy(req.body?.retentionDays),"日志保留策略已保存"))));
adminMusicLinkLogsRouter.post("/cleanup/preview",route(async(req,res)=>res.json(ok(await previewMusicLinkLogCleanup(req.body)))));
adminMusicLinkLogsRouter.post("/cleanup",route(async(req,res)=>res.json(ok(await executeMusicLinkLogCleanup(req.body),"日志清理完成"))));
adminMusicLinkLogsRouter.get("/:id/response",route(async(req,res)=>{
  if(typeof req.params.id!=="string" || !/^[a-f0-9-]{36}$/i.test(req.params.id)) return res.status(400).json(fail("日志 ID 无效",400));
  const row=await getMusicLinkLog(req.params.id);
  if(!row) return res.status(404).json(fail("日志不存在或已清理",404));
  if(!row.response_json) return res.status(404).json(fail("该日志未记录上游响应",404));
  return res.json(ok({
    id: row.id,
    source: row.source,
    songId: row.song_id,
    filename: `music-link-response-${row.source || "unknown"}-${row.id}.json`,
    rawJson: row.response_json,
  }));
}));
adminMusicLinkLogsRouter.get("/:id",route(async(req,res)=>{
  if(typeof req.params.id!=="string" || !/^[a-f0-9-]{36}$/i.test(req.params.id)) return res.status(400).json(fail("日志 ID 无效",400));
  const row=await getMusicLinkLog(req.params.id);
  if(!row) return res.status(404).json(fail("日志不存在或已清理",404));
  return res.json(ok({
    ...row,
    has_raw_response: Boolean(row.response_json),
    response_json: sanitizeStoredResponseJson(row.response_json),
  }));
}));
