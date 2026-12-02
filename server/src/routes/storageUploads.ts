import { Router, type Request } from "express";
import { abortStorageUpload, renewStorageUpload, storageUploadParts } from "../services/storage/storageUploads";
import { fail, ok } from "../types/response";

export function createStorageUploadsRouter(resolveOwner: (req: Request) => string) {
  const router = Router();
  router.post("/:id/parts", async (req, res) => {
    try {
      res.json(ok(await storageUploadParts(String(req.params.id), resolveOwner(req), req.body?.partNumbers)));
    } catch (error) {
      res.status(400).json(fail(error instanceof Error ? error.message : "获取分片凭证失败", 400));
    }
  });
  router.post("/:id/renew", async (req, res) => {
    try {
      res.json(ok(await renewStorageUpload(String(req.params.id), resolveOwner(req))));
    } catch (error) {
      res.status(400).json(fail(error instanceof Error ? error.message : "续签失败", 400));
    }
  });
  router.post("/:id/abort", async (req, res) => {
    try {
      await abortStorageUpload(String(req.params.id), resolveOwner(req));
      res.json(ok(null, "上传已取消"));
    } catch (error) {
      res.status(400).json(fail(error instanceof Error ? error.message : "取消失败", 400));
    }
  });
  return router;
}
