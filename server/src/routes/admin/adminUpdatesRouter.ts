import { Router } from "express";
import { ReleaseUpdatePolicyError } from "../../services/releaseUpdatePolicy";
import { randomUUID } from "node:crypto";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import { validateDesktopUpdateManifest } from "../../services/storage/desktopUpdateValidation";
import { completeDesktopUpload, completeReleaseUpload, prepareDesktopUpload, prepareDesktopUploadBatch, prepareReleaseUpload } from "../../services/storage/releaseUploads";
import { completeUpdateMediaUpload, prepareUpdateMediaUpload, type UpdateMediaKind } from "../../services/storage/updateMediaUploads";
import {
  normalizeButtonText,
  normalizeHexColor,
  normalizePreviewImages,
} from "../../db/system/systemConfigStore";
import { RELEASE_PLATFORM_LABELS, isReleasePlatform, supportsMinimumReleaseVersion } from "../../config/releasePlatforms";
import {
  type DesktopUpdateAssetType,
  type ReleaseInfo,
  type ReleasePlatform,
  activateDesktopUpdateVersion,
  publishUpdate,
  readDesktopUpdateAssets,
  updatePublishedUpdate,
} from "../../db/configStore";
import {
  ReleaseQueryValidationError,
  exportAdminUpdateHistory,
  getAdminUpdateHistoryPage,
} from "../../services/releaseHistoryService";
import {
  deleteManagedReleaseFileForHistory,
  deleteManagedUpdateHistory,
  previewManagedUpdateHistoryDeletion,
} from "../../services/fileManagementService";
import {
  validateDesktopUpdateAsset,
  validateReleaseFile,
} from "../../services/qiniuReleaseFiles";
import {
  UpdateDownloadProxyError,
  getAdminUpdateDownloadProxyConfig,
  saveAdminUpdateDownloadProxyConfig,
} from "../../services/storage/updateDownloadProxyService";
import { fail, ok } from "../../types/response";

export const adminUpdatesRouter = Router();

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function normalizePlatform(value: unknown): ReleasePlatform | null {
  if (value == null || value === "") return "android";
  const normalized = typeof value === "string" ? value.trim().toLowerCase() : "";
  return isReleasePlatform(normalized) ? normalized : null;
}

function normalizePayload(
  body: unknown,
): { platform: ReleasePlatform; release: ReleaseInfo; releaseFileId?: string } | null {
  const b = body as Record<string, unknown>;
  if (!b || typeof b !== "object") return null;

  const platform = normalizePlatform(b.platform);
  if (!platform) return null;
  const latestVersion = String(b.latestVersion ?? "").trim();
  const updateTime = String(b.updateTime ?? "").trim();
  const downloadUrl = String(b.downloadUrl ?? "").trim();
  const officialUrl = String(b.officialUrl ?? "").trim();
  const updateContent = String(b.updateContent ?? "").trim();
  const forceUpdate = Boolean(b.forceUpdate);
  const minSupportedVersion = b.minSupportedVersion;
  if (supportsMinimumReleaseVersion(platform) && minSupportedVersion != null && typeof minSupportedVersion !== "string") return null;
  const platformLabel = String(b.platformLabel ?? RELEASE_PLATFORM_LABELS[platform]).trim();
  const fileSizeText = String(b.fileSizeText ?? "").trim();
  const available = Boolean(b.available) && Boolean(downloadUrl);
  const releaseFileId = typeof b.releaseFileId === "string" ? b.releaseFileId.trim() : "";
  const appName = typeof b.appName === "string" ? b.appName.trim().slice(0, 64) : "";
  const appIconUrl = typeof b.appIconUrl === "string" ? b.appIconUrl.trim().slice(0, 1024) : "";
  const previewImages = normalizePreviewImages(b.previewImages);
  const skipButtonText = normalizeButtonText(b.skipButtonText);
  const skipButtonColor = normalizeHexColor(b.skipButtonColor);
  const updateButtonText = normalizeButtonText(b.updateButtonText);
  const updateButtonColor = normalizeHexColor(b.updateButtonColor);
  const backupButtonText = normalizeButtonText(b.backupButtonText);
  const backupButtonColor = normalizeHexColor(b.backupButtonColor);

  if (!latestVersion || !updateTime || !officialUrl || !updateContent || !platformLabel) return null;
  if (available && !downloadUrl) return null;
  if (platform !== "desktop" && !downloadUrl) return null;
  return {
    platform,
    releaseFileId: releaseFileId || undefined,
    release: {
      latestVersion,
      updateTime,
      forceUpdate,
      ...(supportsMinimumReleaseVersion(platform) && (typeof minSupportedVersion === "string" || minSupportedVersion === null)
        ? { minSupportedVersion } : {}),
      downloadUrl,
      officialUrl,
      updateContent,
      ...(appName ? { appName } : {}),
      ...(appIconUrl ? { appIconUrl } : {}),
      previewImages,
      ...(skipButtonText ? { skipButtonText } : {}),
      ...(skipButtonColor ? { skipButtonColor } : {}),
      ...(updateButtonText ? { updateButtonText } : {}),
      ...(updateButtonColor ? { updateButtonColor } : {}),
      ...(backupButtonText ? { backupButtonText } : {}),
      ...(backupButtonColor ? { backupButtonColor } : {}),
      platformLabel,
      fileSizeText,
      available,
    },
  };
}

function normalizeUploadTokenPayload(
  body: unknown,
):
  | { ok: true; value: { platform: ReleasePlatform; fileName: string; fileSize: number; mimeType: string } }
  | { ok: false; msg: string } {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const platform = normalizePlatform(body.platform);
  if (!platform) return { ok: false, msg: "发布平台无效" };
  const fileName = String(body.fileName ?? "").trim();
  const fileSize = Number(body.fileSize);
  const mimeType = String(body.mimeType ?? "").trim();
  try {
    validateReleaseFile(platform, fileName, fileSize);
    return { ok: true, value: { platform, fileName, fileSize, mimeType } };
  } catch (e) {
    return { ok: false, msg: e instanceof Error ? e.message : "安装包文件不合法" };
  }
}

function normalizeUploadCompletePayload(
  body: unknown,
):
  | {
      ok: true;
      value: {
        platform: ReleasePlatform;
        version: string;
        bucket: string;
        key: string;
        hash: string;
        fileName: string;
        mimeType: string;
        fileSize: number;
      };
    }
  | { ok: false; msg: string } {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const platform = normalizePlatform(body.platform);
  if (!platform) return { ok: false, msg: "发布平台无效" };
  const version = String(body.version ?? "").trim();
  const bucket = String(body.bucket ?? "").trim();
  const key = String(body.key ?? "").trim();
  const hash = String(body.hash ?? "").trim();
  const fileName = String(body.fileName ?? "").trim();
  const mimeType = String(body.mimeType ?? "").trim();
  const fileSize = Number(body.fileSize);
  if (!bucket) return { ok: false, msg: "bucket 不能为空" };
  if (!key.startsWith(`pisamusic/releases/${platform}/`)) {
    return { ok: false, msg: "七牛文件 key 与发布平台不匹配" };
  }
  try {
    validateReleaseFile(platform, fileName, fileSize);
    return { ok: true, value: { platform, version, bucket, key, hash, fileName, mimeType, fileSize } };
  } catch (e) {
    return { ok: false, msg: e instanceof Error ? e.message : "安装包文件不合法" };
  }
}

function normalizeDesktopUpdateUploadTokenPayload(
  body: unknown,
):
  | {
      ok: true;
      value: {
        version: string;
        platform: "win32";
        arch: "x64";
        fileType: DesktopUpdateAssetType;
        fileName: string;
        fileSize: number;
        mimeType: string;
      };
    }
  | { ok: false; msg: string } {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const version = String(body.version ?? "").trim();
  const platform = body.platform === "win32" ? "win32" : "win32";
  const arch = body.arch === "x64" ? "x64" : "x64";
  const fileName = String(body.fileName ?? "").trim();
  const fileSize = Number(body.fileSize);
  const mimeType = String(body.mimeType ?? "").trim();
  if (!version) return { ok: false, msg: "version 不能为空" };
  try {
    const fileType = validateDesktopUpdateAsset(fileName, fileSize);
    return { ok: true, value: { version, platform, arch, fileType, fileName, fileSize, mimeType } };
  } catch (e) {
    return { ok: false, msg: e instanceof Error ? e.message : "自动更新文件不合法" };
  }
}

function normalizeDesktopUpdateCompletePayload(
  body: unknown,
):
  | {
      ok: true;
      value: {
        version: string;
        platform: "win32";
        arch: "x64";
        fileType: DesktopUpdateAssetType;
        bucket: string;
        key: string;
        hash: string;
        fileName: string;
        mimeType: string;
        fileSize: number;
      };
    }
  | { ok: false; msg: string } {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const version = String(body.version ?? "").trim();
  const platform = body.platform === "win32" ? "win32" : "win32";
  const arch = body.arch === "x64" ? "x64" : "x64";
  const bucket = String(body.bucket ?? "").trim();
  const key = String(body.key ?? "").trim();
  const hash = String(body.hash ?? "").trim();
  const fileName = String(body.fileName ?? "").trim();
  const mimeType = String(body.mimeType ?? "").trim();
  const fileSize = Number(body.fileSize);
  if (!version) return { ok: false, msg: "version 不能为空" };
  if (!bucket) return { ok: false, msg: "bucket 不能为空" };
  if (!key.startsWith(`pisamusic/desktop-updates/${platform}/${arch}/`)) {
    return { ok: false, msg: "七牛文件 key 与自动更新平台不匹配" };
  }
  try {
    const fileType = validateDesktopUpdateAsset(fileName, fileSize);
    return {
      ok: true,
      value: { version, platform, arch, fileType, bucket, key, hash, fileName, mimeType, fileSize },
    };
  } catch (e) {
    return { ok: false, msg: e instanceof Error ? e.message : "自动更新文件不合法" };
  }
}

function normalizeDesktopUpdateActivatePayload(
  body: unknown,
):
  | { ok: true; value: {
      version: string;
      platform: "win32";
      arch: "x64";
      assetIds?: string[];
      updatePolicy?: { forceUpdate: boolean; minSupportedVersion?: string | null };
    } }
  | { ok: false; msg: string } {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const version = String(body.version ?? "").trim();
  if (!version) return { ok: false, msg: "version 不能为空" };
  const assetIds = Array.isArray(body.assetIds)
    ? body.assetIds.map((item) => String(item ?? "").trim()).filter(Boolean)
    : undefined;
  let updatePolicy: { forceUpdate: boolean; minSupportedVersion?: string | null } | undefined;
  if (body.updatePolicy !== undefined) {
    if (!isRecord(body.updatePolicy)) return { ok: false, msg: "更新策略必须是对象" };
    const minimum = body.updatePolicy.minSupportedVersion;
    if (minimum != null && typeof minimum !== "string") return { ok: false, msg: "最低可用版本必须是版本号或空值" };
    updatePolicy = { forceUpdate: Boolean(body.updatePolicy.forceUpdate), minSupportedVersion: minimum };
  }
  return {
    ok: true,
    value: {
      version,
      platform: "win32",
      arch: "x64",
      assetIds: assetIds && assetIds.length > 0 ? assetIds : undefined,
      updatePolicy,
    },
  };
}

// Routes
adminUpdatesRouter.get("/update-download-proxy", (_req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    return res.json(ok(getAdminUpdateDownloadProxyConfig()));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取加速代理配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.put("/update-download-proxy", async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const saved = await saveAdminUpdateDownloadProxyConfig(req.body);
    return res.json(ok(saved, "加速代理配置已保存"));
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      return res.status(e.status).json(fail(e.message, e.status));
    }
    const message = e instanceof Error ? e.message : "保存加速代理配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.get("/update-history", async (req, res) => {
  try {
    return res.json(ok(await getAdminUpdateHistoryPage(req.query as Record<string, unknown>)));
  } catch (e) {
    if (e instanceof ReleaseQueryValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "读取更新历史失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.get("/update-history/export", async (req, res) => {
  try {
    return res.json(ok(await exportAdminUpdateHistory(req.query.format)));
  } catch (e) {
    if (e instanceof ReleaseQueryValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "导出发行记录失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.post("/update-media/upload-token", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const kind: UpdateMediaKind = req.body.kind === "icon" ? "icon" : "preview";
    const fileName = String(req.body.fileName ?? "").trim();
    const fileSize = Number(req.body.fileSize);
    const mimeType = String(req.body.mimeType ?? "").trim();
    const owner = "admin:" + getAdminAuth(req).username;
    return res.json(ok(await prepareUpdateMediaUpload(owner, { kind, fileName, fileSize, mimeType })));
  } catch (e) {
    const message = e instanceof Error ? e.message : "申请图片上传凭证失败";
    return res.status(400).json(fail(message, 400));
  }
});

adminUpdatesRouter.post("/update-media/upload-complete", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const kind: UpdateMediaKind = req.body.kind === "icon" ? "icon" : "preview";
    const sessionId = typeof req.body.sessionId === "string" ? req.body.sessionId.trim() : undefined;
    const bucket = String(req.body.bucket ?? "").trim();
    const key = String(req.body.key ?? "").trim();
    const fileName = String(req.body.fileName ?? "").trim();
    const fileSize = Number(req.body.fileSize);
    const mimeType = String(req.body.mimeType ?? "").trim();
    const owner = "admin:" + getAdminAuth(req).username;
    const result = await completeUpdateMediaUpload(owner, {
      sessionId,
      kind,
      bucket,
      key,
      fileName,
      fileSize,
      mimeType,
    });
    return res.json(ok(result, "图片上传完成"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "图片上传确认失败";
    return res.status(400).json(fail(message, 400));
  }
});

adminUpdatesRouter.post("/release-files/upload-token", async (req, res) => {
  try {
    const payload = normalizeUploadTokenPayload(req.body);
    if (!payload.ok) return res.status(400).json(fail(payload.msg, 400));
    return res.json(ok(await prepareReleaseUpload("admin:" + getAdminAuth(req).username, payload.value), "上传凭证已生成"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "生成上传凭证失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.post("/release-files/complete", async (req, res) => {
  try {
    const payload = normalizeUploadCompletePayload(req.body);
    if (!payload.ok) return res.status(400).json(fail(payload.msg, 400));
    const file = await completeReleaseUpload("admin:" + getAdminAuth(req).username, String(req.body?.sessionId ?? ""), payload.value);
    return res.json(ok(file, "安装包已登记"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "登记安装包失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.post("/desktop-updates/upload-token", async (req, res) => {
  try {
    const payload = normalizeDesktopUpdateUploadTokenPayload(req.body);
    if (!payload.ok) return res.status(400).json(fail(payload.msg, 400));
    return res.json(ok(await prepareDesktopUpload("admin:" + getAdminAuth(req).username, payload.value), "自动更新上传凭证已生成"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "生成自动更新上传凭证失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.post("/desktop-updates/upload-tokens", async (req, res) => {
  try {
    const files: unknown = req.body?.files;
    if (!Array.isArray(files) || files.length < 1 || files.length > 3) return res.status(400).json(fail("请选择 1 至 3 个更新文件", 400));
    const declarations = files.map(file => normalizeDesktopUpdateUploadTokenPayload({ ...(isRecord(file) ? file : {}), version: req.body.version }));
    const valid = declarations.filter(item => item.ok).map(item => item.value);
    if (valid.length !== files.length || new Set(valid.map(item => item.fileType)).size !== files.length) {
      return res.status(400).json(fail("更新文件无效或类型重复", 400));
    }
    const existingIds: unknown = req.body?.existingIds ?? [];
    if (!Array.isArray(existingIds) || existingIds.length > 3 || existingIds.some(id => typeof id !== "string" || !/^[a-z0-9-]{1,128}$/i.test(id))) {
      return res.status(400).json(fail("更新文件编号无效", 400));
    }
    return res.json(ok(await prepareDesktopUploadBatch("admin:" + getAdminAuth(req).username, valid, existingIds)));
  } catch (error) {
    return res.status(400).json(fail(error instanceof Error ? error.message : "生成自动更新凭证失败", 400));
  }
});

adminUpdatesRouter.post("/desktop-updates/complete", async (req, res) => {
  try {
    const payload = normalizeDesktopUpdateCompletePayload(req.body);
    if (!payload.ok) return res.status(400).json(fail(payload.msg, 400));
    const asset = await completeDesktopUpload("admin:" + getAdminAuth(req).username, String(req.body?.sessionId ?? ""), payload.value);
    return res.json(ok(asset, "自动更新文件已登记"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "登记自动更新文件失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.get("/desktop-updates/assets", async (req, res) => {
  try {
    const version = String(req.query.version ?? "").trim();
    if (!version) return res.status(400).json(fail("version 不能为空", 400));
    const assets = await readDesktopUpdateAssets(version, "win32", "x64");
    return res.json(ok({ assets }));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取 PC 自动更新文件失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminUpdatesRouter.post("/desktop-updates/activate", async (req, res) => {
  try {
    const payload = normalizeDesktopUpdateActivatePayload(req.body);
    if (!payload.ok) return res.status(400).json(fail(payload.msg, 400));
    await validateDesktopUpdateManifest(payload.value);
    const assets = await activateDesktopUpdateVersion(
      payload.value.version,
      payload.value.platform,
      payload.value.arch,
      payload.value.assetIds,
      payload.value.updatePolicy,
    );
    return res.json(ok({ assets }, "PC 自动更新版本已启用"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "启用 PC 自动更新版本失败";
    const status = e instanceof ReleaseUpdatePolicyError ? 400 : 500;
    return res.status(status).json(fail(message, status));
  }
});

adminUpdatesRouter.post("/publish-update", async (req, res) => {
  try {
    const payload = normalizePayload(req.body);
    if (!payload) return res.status(400).json(fail("发布信息不完整", 400));
    const history = await publishUpdate(payload.release, randomUUID(), payload.platform, payload.releaseFileId);
    const update = supportsMinimumReleaseVersion(payload.platform)
      ? { ...payload.release, minSupportedVersion: history.minSupportedVersion, forceUpdate: history.forceUpdate }
      : payload.release;
    return res.json(ok({ id: history.id, update, platform: payload.platform }, "发布成功"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "发布更新失败";
    const status = e instanceof ReleaseUpdatePolicyError ? 400 : 500;
    return res.status(status).json(fail(message, status));
  }
});

adminUpdatesRouter.put("/update-history/:id", async (req, res) => {
  try {
    const historyId = String(req.params.id ?? "").trim();
    if (!historyId) return res.status(400).json(fail("发布记录 ID 不能为空", 400));
    const payload = normalizePayload(req.body);
    if (!payload) return res.status(400).json(fail("发布信息不完整", 400));
    const history = await updatePublishedUpdate(
      historyId,
      payload.release,
      payload.platform,
      payload.releaseFileId,
    );
    const update = supportsMinimumReleaseVersion(payload.platform)
      ? { ...payload.release, minSupportedVersion: history.minSupportedVersion, forceUpdate: history.forceUpdate }
      : payload.release;
    return res.json(ok({ id: history.id, update, platform: payload.platform, history }, "发布记录已保存"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "保存发布记录失败";
    const status = message === "发布记录不存在" ? 404
      : e instanceof ReleaseUpdatePolicyError || message === "发布记录平台不能修改" ? 400 : 500;
    return res.status(status).json(fail(message, status));
  }
});

adminUpdatesRouter.get("/update-history/:id/delete-preview", async (req, res) => {
  try {
    const historyId = String(req.params.id ?? "").trim();
    if (!historyId) return res.status(400).json(fail("发布记录 ID 不能为空", 400));
    return res.json(ok(await previewManagedUpdateHistoryDeletion(historyId)));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取版本删除预览失败";
    const status = message === "发布记录不存在" ? 404 : message === "当前最新版本不可删除" ? 400 : 500;
    return res.status(status).json(fail(message, status));
  }
});

adminUpdatesRouter.delete("/update-history/:id/release-file", async (req, res) => {
  try {
    const historyId = String(req.params.id ?? "").trim();
    if (!historyId) return res.status(400).json(fail("发布记录 ID 不能为空", 400));
    const deleted = await deleteManagedReleaseFileForHistory(historyId);
    return res.json(ok({ releaseFile: deleted }, "安装包已删除"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "删除安装包失败";
    const status = message === "该发布记录没有可删除的安装包" ? 404 : 500;
    return res.status(status).json(fail(message, status));
  }
});

adminUpdatesRouter.delete("/update-history/:id", async (req, res) => {
  try {
    const historyId = String(req.params.id ?? "").trim();
    if (!historyId) return res.status(400).json(fail("发布记录 ID 不能为空", 400));
    const result = await deleteManagedUpdateHistory(historyId);
    return res.json(ok(result, "版本记录及相关文件已删除"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "删除版本记录失败";
    const status = message === "发布记录不存在" ? 404 : message === "当前最新版本不可删除" ? 400 : 500;
    return res.status(status).json(fail(message, status));
  }
});
