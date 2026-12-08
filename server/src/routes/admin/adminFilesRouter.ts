import { Router } from "express";
import { listFileRecords, readFileRecordById } from "../../db/configStore";
import type { FileRecordUsageType } from "../../db/files/fileRecordStore";
import { deleteManagedFileRecord } from "../../services/fileManagementService";
import { storageReadUrl } from "../../services/storage/objectStorage";
import { adminFileMigrationsRouter } from "./adminFileMigrationsRouter";
import { fail, ok } from "../../types/response";

export const adminFilesRouter = Router();
adminFilesRouter.use("/migrations", adminFileMigrationsRouter);

const FILE_USAGE_TYPES: FileRecordUsageType[] = [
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
];

function normalizeUsageType(value: string): FileRecordUsageType | "all" {
  return FILE_USAGE_TYPES.some((type) => type === value) ? value as FileRecordUsageType : "all";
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
        await listFileRecords({
          status: status === "deleted" || status === "pending" || status === "all" ? status : "uploaded",
          usageType: normalizeUsageType(usageType),
          provider: provider === "r2" || provider === "qiniu" ? provider : undefined,
          platform,
          version,
          keyword,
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
