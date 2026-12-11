import {adminRawRecordsRouter,rawRecordNoStore} from "./adminRawRecords";
import { Router } from "express";
import { adminNodesRouter } from "./admin/adminNodesRouter";
import bcrypt from "bcryptjs";
import jwt from "jsonwebtoken";
import { configManager } from "../config/configManager";
import { readInstallation } from "../db/installationStore";
import { readAdminUser } from "../db/configStore";
import { getAdminAuth, getAdminJwtSecret, requireAdminJwt } from "../middleware/requireAdminJwt";
import { fail, ok } from "../types/response";

import { adminAppShareRouter } from "./adminAppShare";
import { adminAppShareRecordsRouter } from "./adminAppShareRecords";
import { adminAnnouncementsRouter } from "./adminAnnouncements";
import { adminInterfaceManagementRouter } from "./adminInterfaceManagement";
import { adminBusinessPagesRouter } from "./adminBusinessPages";
import { adminCheckinRouter } from "./adminCheckin";
import { adminH5ApiProxyRouter } from "./adminH5ApiProxy";
import { adminCloudMusicRouter } from "./adminCloudMusic";
import { adminDashboardRouter } from "./adminDashboard";
import { adminDatabaseMigrationRouter } from "./adminDatabaseMigration";
import { adminDiscoverNativeRouter } from "./adminDiscoverNative";
import { adminDevicesRouter } from "./admin/adminDevicesRouter";
import { adminDirectMessagesRouter } from "./adminDirectMessages";
import { adminDynamicConfigRouter } from "./adminDynamicConfig";
import { adminFaultReportsRouter } from "./adminFaultReports";
import { adminFeedbackConfigRouter } from "./admin/adminFeedbackConfig";
import { adminFeedbackRouter } from "./adminFeedback";
import { adminFilesRouter } from "./admin/adminFilesRouter";
import { adminListeningRouter } from "./adminListening";
import { adminListenTogetherRouter } from "./adminListenTogether";
import { adminRedemptionCodesRouter } from "./adminRedemptionCodes";
import { adminRuntimeConfigRouter } from "./adminRuntimeConfig";
import { adminSharesRouter } from "./adminShares";
import { adminSidebarMenuRouter } from "./adminSidebarMenu";
import { adminSongPlaybackRouter } from "./adminSongPlayback";
import { adminFaqRouter } from "./adminFaq";
import { adminPlayerThemesRouter } from "./adminPlayerThemes";
import { adminSongDownloadsRouter } from "./adminSongDownloads";
import { adminMusicLinkLogsRouter } from "./admin/adminMusicLinkLogsRouter";
import { adminPlaybackSourceTracesRouter } from "./admin/adminPlaybackSourceTracesRouter";
import { adminClientLogsRouter } from "./admin/adminClientLogsRouter";
import { adminMusicSourcesRouter } from "./admin/adminMusicSourcesRouter";
import { adminScheduledTasksRouter } from "./admin/adminScheduledTasksRouter";
import { adminMusicCredentialsRouter } from "./admin/adminMusicCredentialsRouter";
import { adminSystemRouter } from "./admin/adminSystemRouter";
import { createStorageUploadsRouter } from "./storageUploads";
import { adminUpdatesRouter } from "./admin/adminUpdatesRouter";
import { adminUsersRouter } from "./adminUsers";
import { adminUserPermissionsRouter } from "./adminUserPermissions";
import { adminVerificationCodesRouter } from "./adminVerificationCodes";
import { adminWebsiteRecordsRouter } from "./adminWebsiteRecords";

export const adminRouter = Router();

export const DEFAULT_ADMIN_JWT_TTL_SECONDS = 7 * 24 * 60 * 60;

export function getAdminJwtTtlSeconds(): number {
  return configManager.get("auth.adminJwtTtlSeconds", DEFAULT_ADMIN_JWT_TTL_SECONDS);
}

// Public Login Endpoint
adminRouter.post("/login", async (req, res) => {
  try {
    const body = req.body as Record<string, unknown>;
    const username = String(body?.username ?? "").trim();
    const password = String(body?.password ?? "");
    if (!username || !password) return res.status(400).json(fail("用户名和密码不能为空", 400));

    const auth = await readAdminUser(username);
    if (!auth || !bcrypt.compareSync(password, auth.passwordHash)) {
      return res.status(401).json(fail("用户名或密码错误", 401));
    }

    const token = jwt.sign(
      { sub: username, installationId: (await readInstallation())?.installation_id },
      getAdminJwtSecret(),
      { expiresIn: getAdminJwtTtlSeconds() },
    );
    return res.json(ok({ token, username }, "登录成功"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "登录失败";
    return res.status(500).json(fail(message, 500));
  }
});

// Admin JWT Authentication Guard for all subsequent routes
adminRouter.use("/raw-records",rawRecordNoStore);
adminRouter.use(requireAdminJwt);
adminRouter.use("/storage/uploads", createStorageUploadsRouter(req => "admin:" + getAdminAuth(req).username));

// Modular Sub-Routers
adminRouter.use("/nodes", adminNodesRouter);
adminRouter.use("/database-migration", adminDatabaseMigrationRouter);
adminRouter.use("/app-share", adminAppShareRouter);
adminRouter.use("/app-share-records", adminAppShareRecordsRouter);
adminRouter.use("/announcements", adminAnnouncementsRouter);
adminRouter.use("/messages", adminDirectMessagesRouter);
adminRouter.use("/cloud-music", adminCloudMusicRouter);
adminRouter.use("/listening", adminListeningRouter);
adminRouter.use("/dashboard", adminDashboardRouter);
adminRouter.use("/dynamic-configs", adminDynamicConfigRouter);
adminRouter.use("/feedback-form", adminFeedbackConfigRouter);
adminRouter.use("/feedback", adminFeedbackRouter);
adminRouter.use("/business-pages", adminBusinessPagesRouter);
adminRouter.use("/interface-management", adminInterfaceManagementRouter);
adminRouter.use("/fault-reports", adminFaultReportsRouter);
adminRouter.use("/shares", adminSharesRouter);
adminRouter.use("/sidebar-menu", adminSidebarMenuRouter);
adminRouter.use("/discover-layout", adminDiscoverNativeRouter);
adminRouter.use("/song-downloads", adminSongDownloadsRouter);
adminRouter.use("/song-playback", adminSongPlaybackRouter);
adminRouter.use("/faqs", adminFaqRouter);
adminRouter.use("/player-themes", adminPlayerThemesRouter);
adminRouter.use("/music-sources", adminMusicSourcesRouter);
adminRouter.use("/music-link-logs", adminMusicLinkLogsRouter);
adminRouter.use("/playback-source-traces", adminPlaybackSourceTracesRouter);
adminRouter.use("/client-logs", adminClientLogsRouter);
adminRouter.use("/music-credentials", adminMusicCredentialsRouter);
adminRouter.use("/scheduled-tasks", adminScheduledTasksRouter);
adminRouter.use("/users", adminUsersRouter);
adminRouter.use("/raw-records", adminRawRecordsRouter);
adminRouter.use("/user-permissions", adminUserPermissionsRouter);
adminRouter.use("/verification-codes", adminVerificationCodesRouter);
adminRouter.use("/website-records", adminWebsiteRecordsRouter);
adminRouter.use("/runtime-config", adminRuntimeConfigRouter);
adminRouter.use("/listen-together", adminListenTogetherRouter);
adminRouter.use("/redemption-codes", adminRedemptionCodesRouter);
adminRouter.use("/checkin", adminCheckinRouter);
adminRouter.use("/system/h5-api-proxy", adminH5ApiProxyRouter);
adminRouter.use("/files", adminFilesRouter);
adminRouter.use("/", adminUpdatesRouter);
adminRouter.use("/", adminDevicesRouter);
adminRouter.use("/", adminSystemRouter);
