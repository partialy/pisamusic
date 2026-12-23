import { Router, type Response } from "express";
import { readFileRecordById } from "../../db/configStore";
import type { FileRecordUsageFilter } from "../../db/files/fileRecordStore";
import { deleteManagedFileRecord, executeFileBatchDeletion, FileBatchInputError, listAdminFileRecords,
  previewFileBatchDeletion } from "../../services/fileManagementService";
import { completeFileImageReplacement, FileImageCompressionError, prepareFileImageReplacement,
  readFileImageCompressionSource } from "../../services/fileImageCompression";
import { storageReadUrl } from "../../services/storage/objectStorage";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import { adminFileMigrationsRouter } from "./adminFileMigrationsRouter";
import { fail, ok } from "../../types/response";

export const adminFilesRouter = Router();
adminFilesRouter.use("/migrations", adminFileMigrationsRouter);

const FILE_USAGE_FILTERS: FileRecordUsageFilter[] = [
  "release-package",
  "desktop-update",
  "cloud-music",
  "announcement-image",
  "app-share-icon",
  "sidebar-menu-icon",
  "discover-image",
  "playlist-cover",
  "feedback-reply-image",
  "feedback-image",
  "account-avatar",
  "faq-image",
  "player-theme",
  "lyric-font",
  "im-attachment",
  "im-image",
  "im-file",
];

function normalizeUsageType(value: string): FileRecordUsageFilter {
  return FILE_USAGE_FILTERS.some((type) => type === value) ? value as FileRecordUsageFilter : "all";
}

adminFilesRouter.get("/", async (req, res) => {
  try {
    const status = String(req.query.status ?? "uploaded");
    const usageType = String(req.query.usageType ?? "all");
    const provider = req.query.provider;
    const platform = String(req.query.platform ?? "");
    const version = String(req.query.version ?? "");
    const keyword = String(req.query.keyword ?? "");
    const offset = Number(req.query.offset ?? 0);
    const limit = Number(req.query.limit ?? 20);
    return res.json(
      ok(
        await listAdminFileRecords({
          status: status === "deleted" || status === "pending" || status === "all" ? status : "uploaded",
          usageType: normalizeUsageType(usageType),
          provider: provider === "r2" || provider === "qiniu" ? provider : undefined,
          platform,
          version,
          keyword,
          sort: req.query.sort === "size-asc" || req.query.sort === "size-desc" ? req.query.sort : undefined,
          offset,
          limit,
        }),
      ),
    );
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取文件记录失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFilesRouter.post("/batch-delete/preview", async (req, res) => {
  try {
    return res.json(ok({ items: await previewFileBatchDeletion(req.body) }));
  } catch (error) {
    return fileOperationError(res, error, "无法预检选中的文件");
  }
});

adminFilesRouter.post("/batch-delete", async (req, res) => {
  try {
    return res.json(ok({ items: await executeFileBatchDeletion(req.body) }));
  } catch (error) {
    return fileOperationError(res, error, "批量删除失败");
  }
});

function fileOperationError(res: Response, error: unknown, fallback: string) {
  if (error instanceof FileBatchInputError) return res.status(400).json(fail(error.message, 400));
  if (error instanceof FileImageCompressionError) return res.status(error.status).json(fail(error.message, error.status));
  return res.status(503).json(fail(fallback, 503));
}

adminFilesRouter.get("/:id/compression/source", async (req, res) => {
  try {
    const source = await readFileImageCompressionSource(req.params.id);
    return res.set({
      "Cache-Control": "private, no-store",
      "Content-Type": source.image.mimeType,
      "Content-Disposition": "attachment",
      "Content-Security-Policy": "sandbox; default-src 'none'",
      "X-Content-Type-Options": "nosniff",
      "X-Image-Source-Version": source.version,
      "X-Image-Target-Type": "image/webp",
      "X-Image-Target-Max-Bytes": String(source.maxBytes),
      "X-Image-Target-Max-Edge": String(source.maxEdge),
      "X-Image-Multiple-Frames": String(source.mayHaveMultipleFrames),
    }).send(source.data);
  } catch (error) {
    return fileOperationError(res, error, "读取原图失败，请检查存储和图片格式");
  }
});

adminFilesRouter.post("/:id/compression/upload-token", async (req, res) => {
  try {
    return res.json(ok(await prepareFileImageReplacement(req.params.id, "admin:" + getAdminAuth(req).username, req.body)));
  } catch (error) {
    return fileOperationError(res, error, "申请压缩图片上传凭证失败");
  }
});

adminFilesRouter.post("/:id/compression/complete", async (req, res) => {
  try {
    return res.json(ok(await completeFileImageReplacement(req.params.id, "admin:" + getAdminAuth(req).username, req.body)));
  } catch (error) {
    return fileOperationError(res, error, "替换失败，请刷新并检查当前图片");
  }
});

adminFilesRouter.get("/:id/preview", async (req, res) => {
  const file = await readFileRecordById(req.params.id);
  if (!file || file.status !== "uploaded" || !/^image\/(?:avif|bmp|gif|jpeg|png|webp|x-icon|vnd\.microsoft\.icon)$/i.test(file.mimeType)) {
    return res.status(404).json(fail("没有可预览的图片", 404));
  }
  try {
    const url = await storageReadUrl(file, 60);
    if (new URL(url).protocol !== "https:") throw new Error("预览需要 HTTPS");
    return res.set("Cache-Control", "private, no-store").json(ok({ url }));
  } catch {
    return res.status(503).json(fail("图片存储暂不可用", 503));
  }
});

adminFilesRouter.delete("/:id", async (req, res) => {
  try {
    const id = String(req.params.id ?? "").trim();
    if (!id) return res.status(400).json(fail("文件记录 ID 不能为空", 400));
    const deleted = await deleteManagedFileRecord(id);
    return res.json(ok({ file: deleted }, deleted.status === "pending" ? "文件已登记回收" : "文件已删除"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "删除文件失败";
    const status = message === "文件记录不存在" ? 404 : 500;
    return res.status(status).json(fail(message, status));
  }
});
