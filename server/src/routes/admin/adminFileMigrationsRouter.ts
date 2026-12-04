import { Router, type Request, type Response } from "express";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import {
  changeFileMigrationBatch, FileMigrationError, getFileMigrationJob, listFileMigrations,
  previewFileMigration, startFileMigration,
} from "../../services/storage/fileMigrationService";
import { fail, ok } from "../../types/response";

export const adminFileMigrationsRouter = Router();

function route(operation: string, handler: (req: Request) => Promise<unknown>, success = 200) {
  return async (req: Request, res: Response) => {
    try {
      return res.set("Cache-Control", "no-store").status(success).json(ok(await handler(req)));
    } catch (error) {
      if (error instanceof FileMigrationError) return res.status(error.status).json(fail(error.message, error.status));
      const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" &&
        /^[A-Z0-9_]{1,50}$/.test(error.code) ? error.code : undefined;
      const message = error instanceof Error ? error.message : "";
      const schemaMismatch = /(?:has no column named|no such column|no such table|unknown column)/i.test(message) &&
        /file_migration_(?:jobs|items)|source_deleted_(?:at|by)/i.test(message);
      console.error("[file-migration] 管理操作失败", {
        operation, code, reason: schemaMismatch ? "迁移表结构不完整" : error instanceof Error ? error.name : "UnknownError",
      });
      if (schemaMismatch) return res.status(503).json(fail("文件迁移数据表尚未升级，请重启 Server 后重试", 503));
      return res.status(503).json(fail("文件迁移操作失败，请检查存储配置或稍后重试", 503));
    }
  };
}

adminFileMigrationsRouter.get("/", route("list", req => listFileMigrations(req.query.offset, req.query.limit)));
adminFileMigrationsRouter.post("/preflight", route("preflight", req => previewFileMigration(req.body)));
adminFileMigrationsRouter.post("/", route("create", req => startFileMigration(req.body, getAdminAuth(req).username), 202));
adminFileMigrationsRouter.get("/:jobId", route("detail", req => getFileMigrationJob(String(req.params.jobId))));
adminFileMigrationsRouter.post("/:jobId/actions", route("action", req => {
  if (req.body?.confirm !== true) throw new FileMigrationError("请先确认操作", 400);
  return changeFileMigrationBatch(String(req.params.jobId), req.body.action, getAdminAuth(req).username, req.body.fileIds);
}));
