import { AppShareTrackingError, getIdentityAppShare, trackWebsiteDownload, resolveTrackedDownloadTarget } from "../services/appShareTrackingService";
import { Router } from "express";
import type { Request } from "express";
import { isReleasePlatform } from "../config/releasePlatforms";

import {
  readAppConfig,
  readActiveDesktopUpdateAsset,
  readPublishedDesktopBlockmap,
  readReleaseFileById,
  shouldBlock,
} from "../db/configStore";
import { readPublicDynamicConfig } from "../services/dynamicConfigService";
import { tokenFromRequest, verifyUserToken } from "../middleware/requireUserJwt";
import { resolveUserPermissions } from "../db/userPermissionStore";
import { applyUserPermissionsToBootstrap, getPublicUserPermissionsPayload } from "../services/userPermissionService";
import { releaseStorageUrl } from "../services/storage/objectStorage";
import {
  UpdateDownloadProxyError,
  decorateAppUpdateWithBackupProxy,
  decorateDesktopUpdaterConfigWithBackupProxy,
  resolveReleaseProxyDownloadUrl,
} from "../services/storage/updateDownloadProxyService";
import { readPublicAnnouncements } from "../services/announcementService";
import { readFeedbackFormConfig } from "../services/feedbackFormConfigService";
import { AnnouncementDeliveryError } from "../services/announcementDelivery";
import { DeviceReportValidationError, resolveClientIp } from "../services/deviceReportService";
import {
  ReleaseNotFoundError,
  ReleaseQueryValidationError,
  getPublicReleaseDetail,
  getPublicReleaseHistoryPage,
  getPublicReleases,
} from "../services/releaseHistoryService";
import {
  LEGACY_UPDATE_ONLY_ENDPOINTS,
  StartupServiceBlockedError,
  StartupValidationError,
  executeAndroidStartup,
  executeAndroidStartupLegacyUpdateOnly,
  executeDesktopStartup,
  executeDesktopStartupLegacyUpdateOnly,
  type ExecuteStartupInput,
} from "../services/startupService";
import { isAllowLegacyV1All } from "../crypto/encryptionV2";
import { parseSidebarMenuSchemaVersion, readPublicSidebarMenu } from "../services/sidebarMenuService";
import { readPublicDiscoverNativeLayout } from "../services/discoverNativeService";
import { isDiscoverBusinessH5Url, readH5NavConfig, verifyH5PreviewToken } from "../services/businessPagesService";
import { fail, ok } from "../types/response";

import { h5ApiProxyConfigRouter } from "./h5ApiProxyConfig";

export const configRouter = Router();
configRouter.use("/h5-api-proxy", h5ApiProxyConfigRouter);
configRouter.get("/app-share", async (_req, res) => {
  res.setHeader("Cache-Control", "private, no-store"); res.vary("Authorization"); res.vary("x-pm-device-token");
  try { const share = (await getIdentityAppShare(_req)); return res.json(ok({ ...share, iconUrl: toAbsoluteUrl(share.iconUrl, _req) })); }
  catch (e) { const status = e instanceof AppShareTrackingError ? e.status : 500; return res.status(status).json(fail(e instanceof AppShareTrackingError ? e.message : "读取 App 分享配置失败", status)); }
});

function cleanString(val: unknown, maxLen: number): string {
  if (typeof val !== "string") return "";
  const trimmed = val.trim();
  return trimmed.length <= maxLen ? trimmed : trimmed.slice(0, maxLen);
}

function cleanIp(req: Request): string {
  const rawIp = typeof req.ip === "string" && req.ip.length > 0 ? req.ip : req.socket?.remoteAddress;
  const ipStr = String(rawIp ?? "").replace(/^::ffff:/i, "").trim();
  return ipStr.length <= 64 ? ipStr : ipStr.slice(0, 64);
}

function extractFileRecordId(downloadUrl: string): string | null {
  const match = downloadUrl.match(/\/api\/config\/release-files\/([^/?#]+)\/download/);
  return match ? match[1] ?? null : null;
}

async function blockedResponse() {
  const cfg = (await readAppConfig());
  const state = shouldBlock(cfg);
  return { cfg, state };
}

function getPublicBaseUrl(req: Request): string {
  const forwardedProto = String(req.headers["x-forwarded-proto"] ?? "").split(",")[0].trim();
  const proto = forwardedProto || req.protocol;
  const host = req.get("host") ?? "";
  return host ? `${proto}://${host}` : "";
}

function toAbsoluteUrl(url: string, req: Request): string {
  if (!url.startsWith("/")) return url;
  const baseUrl = getPublicBaseUrl(req);
  return baseUrl ? `${baseUrl}${url}` : url;
}

function requireEncV2(res: import("express").Response): boolean {
  if (res.locals.encVersion === 2) return true;
  res.status(401).json({
    ...fail("客户端安全协议版本过低，请更新到最新版本", 401),
    errorKey: "ENCRYPTION_UPGRADE_REQUIRED",
  });
  return false;
}

async function sendFullBootstrap(req: Request, res: import("express").Response): Promise<void> {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const [permissions, desktopUpdater] = await Promise.all([
      resolveUserPermissions(null),
      decorateDesktopUpdaterConfigWithBackupProxy(
        cfg.bootstrap.updater?.desktop,
        (url) => toAbsoluteUrl(url, req),
      ),
    ]);
    const bootstrapWithProxy = desktopUpdater
      ? {
          ...cfg.bootstrap,
          updater: {
            ...cfg.bootstrap.updater,
            desktop: desktopUpdater,
          },
        }
      : cfg.bootstrap;
    res.json(ok(applyUserPermissionsToBootstrap(bootstrapWithProxy, permissions)));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
}

async function sendCheckUpdate(req: Request, res: import("express").Response): Promise<void> {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const decorated = await decorateAppUpdateWithBackupProxy(cfg.update, (url) => toAbsoluteUrl(url, req));
    res.json(ok(decorated));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
}

configRouter.get("/v2/bootstrap", async (req, res) => {
  if (!requireEncV2(res)) return;
  await sendFullBootstrap(req, res);
});

configRouter.post("/v2/startup", async (req, res) => {
  if (!requireEncV2(res)) return;
  await handleStartupRequest(req, res, executeAndroidStartup);
});

configRouter.post("/v2/desktop-startup", async (req, res) => {
  if (!requireEncV2(res)) return;
  await handleStartupRequest(req, res, executeDesktopStartup);
});

configRouter.get("/v2/check-update", async (req, res) => {
  if (!requireEncV2(res)) return;
  await sendCheckUpdate(req, res);
});

configRouter.get("/bootstrap", async (req, res) => {
  const allowLegacyV1Full = res.locals.encVersion === 1 && isAllowLegacyV1All();
  if (res.locals.encVersion !== 2 && !allowLegacyV1Full) {
    try {
      const { cfg, state } = (await blockedResponse());
      if (state.blocked) {
        res.json(fail(state.reason, -233));
        return;
      }
      // 强制防泄露：无论 /api/config/bootstrap 是否仍残留在存量数据库明文白名单中，
      // 非 V2 请求仅返回不可解析占位端点与桌面端更新配置（保留 3.8 手动检查更新与备用源）。
      const desktopUpdater = await decorateDesktopUpdaterConfigWithBackupProxy(
        cfg.bootstrap.updater?.desktop,
        (url) => toAbsoluteUrl(url, req),
      );
      res.json(
        ok({
          version: "legacy-update-only",
          updatedAt: Date.now(),
          endpoints: { ...LEGACY_UPDATE_ONLY_ENDPOINTS },
          musicService: { enabledSources: [] },
          gatewaySign: { secret: "", as: "" },
          ...(desktopUpdater ? { updater: { desktop: desktopUpdater } } : {}),
          userPermissions: { downloadEnabled: false },
        }),
      );
      return;
    } catch (e) {
      const message = e instanceof Error ? e.message : "读取配置失败";
      res.status(500).json(fail(message, 500));
      return;
    }
  }
  await sendFullBootstrap(req, res);
});

configRouter.get("/user-permissions", async (req, res) => {
  res.setHeader("Cache-Control", "private, no-store");
  res.vary("Authorization");
  try {
    const rawToken = tokenFromRequest(req);
    const user = rawToken ? await verifyUserToken(rawToken) : null;
    if (rawToken && !user) {
      res.status(401).json(fail("账号登录已失效，请重新登录", 401));
      return;
    }
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(await getPublicUserPermissionsPayload(user?.id ?? null)));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取用户权限失败";
    res.status(500).json(fail(message, 500));
  }
});

async function handleStartupRequest(
  req: Request,
  res: import("express").Response,
  executor: (input: ExecuteStartupInput) => Promise<unknown>,
) {
  res.setHeader("Cache-Control", "private, no-store");
  try {
    const result = await executor({
      rawBody: req.body,
      clientIp: resolveClientIp(req),
      bearerToken: tokenFromRequest(req),
      absolutizeUrl: (url) => toAbsoluteUrl(url, req),
    });
    res.json(ok(result));
  } catch (e) {
    if (e instanceof StartupServiceBlockedError) {
      res.json(fail(e.message, -233));
      return;
    }
    if (e instanceof StartupValidationError || e instanceof DeviceReportValidationError) {
      res.status(400).json(fail(e.message, 400));
      return;
    }
    const message = e instanceof Error ? e.message : "启动配置读取失败";
    res.status(500).json(fail(message, 500));
  }
}

configRouter.post("/startup", async (req, res) => {
  const executor =
    res.locals.encVersion === 1 && !isAllowLegacyV1All()
      ? executeAndroidStartupLegacyUpdateOnly
      : executeAndroidStartup;
  await handleStartupRequest(req, res, executor);
});

configRouter.post("/desktop-startup", async (req, res) => {
  const executor =
    res.locals.encVersion === 1 && !isAllowLegacyV1All()
      ? executeDesktopStartupLegacyUpdateOnly
      : executeDesktopStartup;
  await handleStartupRequest(req, res, executor);
});

configRouter.get("/check-update", async (req, res) => {
  await sendCheckUpdate(req, res);
});

configRouter.get("/releases", async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(await getPublicReleases(cfg.releases, (url) => toAbsoluteUrl(url, req))));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/releases/backup-download", async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    const platformParam = String(req.query.platform ?? "android").trim().toLowerCase();
    if (!isReleasePlatform(platformParam)) {
      res.status(400).json(fail("platform 仅支持 android、desktop、ios 或 mac", 400));
      return;
    }
    const platform = platformParam;
    const release = cfg.releases[platform];
    if (!release || !release.available || !release.downloadUrl) {
      res.status(404).json(fail(`${platform} 下载暂未开放`, 404));
      return;
    }
    const fileId = extractFileRecordId(release.downloadUrl);
    if (!fileId) {
      res.status(404).json(fail("当前版本安装包不支持加速代理下载", 404));
      return;
    }
    const file = await readReleaseFileById(fileId);
    if (!file || file.status !== "uploaded") {
      res.status(404).json(fail("安装包不存在或已删除", 404));
      return;
    }
    const resolved = await resolveReleaseProxyDownloadUrl(file);
    res.json(ok({
      platform,
      version: release.latestVersion,
      url: resolved.url,
      proxied: resolved.proxied,
      expiresAt: resolved.expiresAt ?? null,
    }));
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      res.status(e.status).json(fail(e.message, e.status));
      return;
    }
    const message = e instanceof Error ? e.message : "生成加速下载链接失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/desktop-updates/backup/:platform/:arch/latest.yml", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).type("text/plain").send(state.reason);
      return;
    }
    const platform = String(req.params.platform ?? "").trim();
    const arch = String(req.params.arch ?? "").trim();
    if (platform !== "win32" || arch !== "x64") {
      res.status(404).type("text/plain").send("Not found");
      return;
    }
    const asset = await readActiveDesktopUpdateAsset("latest.yml", platform, arch);
    if (!asset) {
      res.status(404).type("text/plain").send("latest.yml not configured");
      return;
    }
    const resolved = await resolveReleaseProxyDownloadUrl(asset);
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, resolved.url);
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      res.status(e.status).type("text/plain").send(e.message);
      return;
    }
    const message = e instanceof Error ? e.message : "读取自动更新代理配置失败";
    res.status(500).type("text/plain").send(message);
  }
});

configRouter.get("/desktop-updates/backup/:platform/:arch/:fileName", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).type("text/plain").send(state.reason);
      return;
    }
    const platform = String(req.params.platform ?? "").trim();
    const arch = String(req.params.arch ?? "").trim();
    const fileName = String(req.params.fileName ?? "").trim();
    if (platform !== "win32" || arch !== "x64" || !fileName || fileName === "latest.yml") {
      res.status(404).type("text/plain").send("Not found");
      return;
    }
    const asset =
      (await readActiveDesktopUpdateAsset(fileName, platform, arch)) ??
      (await readPublishedDesktopBlockmap(fileName, platform, arch));
    if (!asset) {
      res.status(404).type("text/plain").send("update asset not configured");
      return;
    }
    const resolved = await resolveReleaseProxyDownloadUrl(asset);
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, resolved.url);
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      res.status(e.status).type("text/plain").send(e.message);
      return;
    }
    const message = e instanceof Error ? e.message : "读取自动更新代理文件失败";
    res.status(500).type("text/plain").send(message);
  }
});

configRouter.get("/desktop-updates/:platform/:arch/latest.yml", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).type("text/plain").send(state.reason);
      return;
    }
    const platform = String(req.params.platform ?? "").trim();
    const arch = String(req.params.arch ?? "").trim();
    if (platform !== "win32" || arch !== "x64") {
      res.status(404).type("text/plain").send("Not found");
      return;
    }
    const asset = (await readActiveDesktopUpdateAsset("latest.yml", platform, arch));
    if (!asset) {
      res.status(404).type("text/plain").send("latest.yml not configured");
      return;
    }
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, await releaseStorageUrl(asset));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取自动更新配置失败";
    res.status(500).type("text/plain").send(message);
  }
});

configRouter.get("/desktop-updates/:platform/:arch/:fileName", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).type("text/plain").send(state.reason);
      return;
    }
    const platform = String(req.params.platform ?? "").trim();
    const arch = String(req.params.arch ?? "").trim();
    const fileName = String(req.params.fileName ?? "").trim();
    if (platform !== "win32" || arch !== "x64" || !fileName || fileName === "latest.yml") {
      res.status(404).type("text/plain").send("Not found");
      return;
    }
    const asset = await readActiveDesktopUpdateAsset(fileName, platform, arch) ?? await readPublishedDesktopBlockmap(fileName, platform, arch);
    if (!asset) {
      res.status(404).type("text/plain").send("update asset not configured");
      return;
    }
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, await releaseStorageUrl(asset));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取自动更新文件失败";
    res.status(500).type("text/plain").send(message);
  }
});

configRouter.get("/discover", async (_req, res) => {
  res.setHeader("Cache-Control", "private, no-store");
  res.vary("Authorization");
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const rawToken = tokenFromRequest(_req);
    const user = rawToken ? await verifyUserToken(rawToken) : null;
    const [nativeLayout, permissions] = await Promise.all([
      readPublicDiscoverNativeLayout((url) => toAbsoluteUrl(url, _req)),
      resolveUserPermissions(user?.id ?? null),
    ]);
    const filteredLayout = {
      ...nativeLayout,
      modules: nativeLayout.modules.map((mod) => {
        if (mod.id === "firefly_top3" && !permissions.modules.firefly) return { ...mod, enabled: false };
        if (mod.id === "listen_together" && !permissions.modules.listen_together) return { ...mod, enabled: false };
        return mod;
      }),
    };
    res.json(ok({ ...cfg.discover, businessH5: isDiscoverBusinessH5Url(cfg.discover.url), nativeLayout: filteredLayout }));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/sidebar-menu", async (req, res) => {
  res.setHeader("Cache-Control", "private, no-store");
  res.vary("Authorization");
  try {
    const { state } = await blockedResponse();
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const rawToken = tokenFromRequest(req);
    const user = rawToken ? await verifyUserToken(rawToken) : null;
    const schemaVersion = parseSidebarMenuSchemaVersion(req.query.schemaVersion);
    const [menu, permissions] = await Promise.all([
      readPublicSidebarMenu((url) => toAbsoluteUrl(url, req), schemaVersion),
      resolveUserPermissions(user?.id ?? null),
    ]);
    const projectedMenu = menu.builtinItems
      ? {
          ...menu,
          builtinItems: menu.builtinItems.map((item) => {
            if (item.key === "firefly") return { ...item, enabled: permissions.modules.firefly };
            if (item.key === "kl_auto") return { ...item, enabled: permissions.modules.kl_auto };
            if (item.key === "contact_author") return { ...item, enabled: permissions.modules.contact_author };
            return item;
          }),
        }
      : menu;
    res.json(ok(projectedMenu));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取侧栏菜单配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/h5-preview/verify", async (req, res) => {
  res.setHeader("Cache-Control", "private, no-store");
  try {
    const result = await verifyH5PreviewToken(req.query.type, req.query.token);
    res.json(ok(result));
  } catch (e) {
    const message = e instanceof Error ? e.message : "预览校验失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/h5-music-sources", async (_req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const { cfg, state } = await blockedResponse();
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    const config = cfg.bootstrap.musicSources;
    if (!config) {
      res.status(503).json(fail("音源配置暂不可用", 503));
      return;
    }
    const sources = Object.entries(config.sources).filter(([, source]) => source.enabled);
    res.json(ok({
      sources: Object.fromEntries(sources.map(([id]) => [id, { enabled: true }])),
      qualities: Object.fromEntries(sources.map(([id]) => [
        id,
        (config.qualities[id as keyof typeof config.qualities] ?? []).map(({ key, label }) => ({ key, label })),
      ])),
    }));
  } catch (e) {
    res.status(500).json(fail(e instanceof Error ? e.message : "读取音质配置失败", 500));
  }
});

configRouter.get("/feedback-form", async (_req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    res.json(ok(await readFeedbackFormConfig()));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取反馈表单配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/h5-nav", (_req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    res.json(ok(readH5NavConfig()));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取 H5 导航配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/get", async (_req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    const id = String(_req.query.id ?? "").trim();
    if (!id) {
      res.status(400).json(fail("id 不能为空", 400));
      return;
    }
    const item = await readPublicDynamicConfig(id);
    if (!item) {
      res.status(404).json(fail("配置不存在", 404));
      return;
    }
    res.json(ok(item));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/agreement", async (_req, res) => {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(cfg.agreement));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/service-agreement", async (_req, res) => {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(cfg.agreement));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/privacy-policy", async (_req, res) => {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(cfg.privacy));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/announcements", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok(await readPublicAnnouncements(req.query)));
  } catch (e) {
    if (e instanceof AnnouncementDeliveryError) {
      res.status(400).json(fail(e.message, 400));
      return;
    }
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/releases/history", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const data = await getPublicReleaseHistoryPage(
      req.query as Record<string, unknown>,
      (url) => toAbsoluteUrl(url, req),
    );
    res.json(ok(data));
  } catch (e) {
    if (e instanceof ReleaseQueryValidationError) {
      res.status(400).json(fail(e.message, 400));
      return;
    }
    const message = e instanceof Error ? e.message : "读取版本历史失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/releases/detail", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    const data = await getPublicReleaseDetail(
      req.query as Record<string, unknown>,
      (url) => toAbsoluteUrl(url, req),
    );
    res.json(ok(data));
  } catch (e) {
    if (e instanceof ReleaseQueryValidationError) {
      res.status(400).json(fail(e.message, 400));
      return;
    }
    if (e instanceof ReleaseNotFoundError) {
      res.status(404).json(fail(e.message, 404));
      return;
    }
    const message = e instanceof Error ? e.message : "读取版本详情失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/release-files/:id/backup-url", async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    const id = String(req.params.id ?? "").trim();
    const file = await readReleaseFileById(id);
    if (!file || file.status !== "uploaded") {
      res.status(404).json(fail("安装包不存在或已删除", 404));
      return;
    }
    const resolved = await resolveReleaseProxyDownloadUrl(file);
    res.json(ok({
      url: resolved.url,
      proxied: resolved.proxied,
      expiresAt: resolved.expiresAt ?? null,
    }));
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      res.status(e.status).json(fail(e.message, e.status));
      return;
    }
    const message = e instanceof Error ? e.message : "生成加速下载链接失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/release-files/:id/download", async (req, res) => {
  try {
    const { state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }
    const id = String(req.params.id ?? "").trim();
    const file = (await readReleaseFileById(id));
    if (!file || file.status !== "uploaded") {
      res.status(404).json(fail("安装包不存在或已删除", 404));
      return;
    }
    const useBackupProxy = String(req.query.route ?? "").trim().toLowerCase() === "backup";
    const targetUrl = useBackupProxy
      ? (await resolveReleaseProxyDownloadUrl(file)).url
      : await releaseStorageUrl(file);
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, targetUrl);
  } catch (e) {
    if (e instanceof UpdateDownloadProxyError) {
      res.status(e.status).json(fail(e.message, e.status));
      return;
    }
    const message = e instanceof Error ? e.message : "生成下载链接失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/about", async (_req, res) => {
  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.json(fail(state.reason, -233));
      return;
    }
    res.json(ok({
      ...cfg.about,
      contact: cfg.contact,
      agreement: cfg.agreement,
      privacy: cfg.privacy,
    }));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取配置失败";
    res.status(500).json(fail(message, 500));
  }
});

configRouter.get("/download/:platform", async (req, res) => {
  const platformParam = String(req.params.platform ?? "").trim().toLowerCase();
  if (!isReleasePlatform(platformParam)) {
    res.status(404).json(fail("Not Found", 404));
    return;
  }
  const platform = platformParam;

  try {
    const { cfg, state } = (await blockedResponse());
    if (state.blocked) {
      res.status(403).json(fail(state.reason, -233));
      return;
    }

    const release = cfg.releases[platform];
    if (!release || !release.available || !release.downloadUrl) {
      res.status(404).json(fail(`${platform} 下载暂未开放`, 404));
      return;
    }

    const downloadUrl = release.downloadUrl.trim();
    if (downloadUrl === `/api/config/download/${platform}` || downloadUrl.endsWith(`/api/config/download/${platform}`)) {
      res.status(500).json(fail("下载地址配置循环", 500));
      return;
    }

    const fileRecordId = extractFileRecordId(downloadUrl);
    const useBackupProxy = String(req.query.route ?? "").trim().toLowerCase() === "backup";
    // 先核验实际对象并生成签名，再统计成功的下载触发，避免第二跳失败被误计数。
    const redirectUrl = (await resolveTrackedDownloadTarget(downloadUrl, fileRecordId, { useBackupProxy }));
    const ipAddress = cleanIp(req);
    const userAgent = cleanString(req.headers["user-agent"], 512);
    const referrer = cleanString(req.headers.referer || req.headers.referrer, 512);

    try {
      (await trackWebsiteDownload(req, {
        platform,
        version: release.latestVersion,
        fileRecordId,
        ipAddress,
        referrer,
        userAgent,
        occurredAt: Date.now(),
      }));
    } catch (err) {
      // eslint-disable-next-line no-console
      console.warn("[analytics] recordDownload failed:", err);
    }

    res.setHeader("Referrer-Policy", "no-referrer");
    res.setHeader("Cache-Control", "no-store");
    res.redirect(302, redirectUrl);
  } catch (err) {
    const message = err instanceof Error ? err.message : "下载重定向失败";
    const status = err instanceof AppShareTrackingError ? err.status : 500;
    res.status(status).json(fail(message, status));
  }
});
