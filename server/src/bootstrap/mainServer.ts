import { finishLoadingServer, startupStep } from "../operations/startupProgress";
import { playlistCoverRouter } from "../routes/playlistCovers";
import { startSyncCleanup } from "../services/syncCleanup";
import "dotenv/config";
import { appShareRouter } from "../routes/appShare";
import cors from "cors";
import express from "express";
import { once } from "node:events";
import fs from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import { configManager } from "../config/configManager";
import { migrateMusicLinkConfig } from "../services/musicSourcesService";
import { invalidateAppConfigCache } from "../services/appConfigCache";
import { readPlaintextPaths } from "../db/configStore";
import { logInterceptor } from "../interceptor/logInterceptor";
import { requestIdMiddleware } from "../middleware/requestId";
import { encryptionMiddleware, setPlaintextPaths } from "../middleware/encryption";
import { createIpRateLimitMiddleware } from "../middleware/ipRateLimit";
import { clientQaRouter } from "../routes/clientQa";
import { createObviousBotBlocker } from "../middleware/obviousBotBlocker";
import { initRealtimeServer } from "../realtime";
import { disconnectAllImSockets } from "../realtime/im/imPublisher";
import { adminRouter } from "../routes/admin";
import { analyticsRouter } from "../routes/analytics";
import { announcementsRouter } from "../routes/announcements";
import { authRouter } from "../routes/auth";
import { checkinRouter } from "../routes/checkin";
import { cloudMusicRouter } from "../routes/cloudMusic";
import { configRouter } from "../routes/config";
import { businessApiRouter } from "../routes/businessApi";
import { BUSINESS_API_PREFIX } from "../routes/businessApiRegistry";
import { deviceRouter } from "../routes/device";
import { getUserAuth, requireUserJwt } from "../middleware/requireUserJwt";
import { createStorageUploadsRouter } from "../routes/storageUploads";
import { feedbackRouter } from "../routes/feedback";
import { defaultAccountAvatarRedirect } from "../services/defaultAccountAvatarService";
import { accountAvatarRedirect } from "../services/accountAvatarStorage";
import { feedbackImageRedirect, legacyFeedbackImageRedirect } from "../services/feedbackImageService";
import { faultReportsRouter } from "../routes/faultReports";
import { playbackSourceTracesRouter } from "../routes/playbackSourceTraces";
import { clientLogsRouter } from "../routes/clientLogs";
import { listenTogetherRouter } from "../routes/listenTogether";
import { listeningRouter } from "../routes/listening";
import { messagesRouter } from "../routes/messages";
import { notificationsRouter } from "../routes/notifications";
import { imRouter } from "../routes/im";
import { musicCredentialsRouter } from "../routes/musicCredentials";
import { musicLinksRouter } from "../routes/musicLinks";
import { startMusicLinkCache, stopMusicLinkCache } from "../services/musicLinks/cache";
import { startMusicLinkCleanup, warmPersistentMusicLinks } from "../services/musicLinks/service";
import { startMusicLinkLogCleanup, stopMusicLinkLogCleanup } from "../services/musicLinks/logAdmin";
import { startPlaybackSourceTraceCleanup, stopPlaybackSourceTraceCleanup } from "../services/playbackSourceTraceCleanup";
import { startClientLogCleanup, stopClientLogCleanup } from "../services/clientLogCleanup";
import { startMusicLinkStatsFlusher } from "../services/musicLinks/stats";
import { redemptionRouter } from "../routes/redemption";
import { sharesRouter } from "../routes/shares";
import { songDownloadsRouter } from "../routes/songDownloads";
import { syncRouter } from "../routes/sync";
import { webMusicRouter } from "../routes/webMusic";
import { audioMatchRouter } from "../routes/audioMatch";
import { fail } from "../types/response";
import { closeStaleActiveRoomRecords } from "../db/listenTogetherHistoryStore";
import { ScheduledTaskStore } from "../db/scheduledTaskStore";
import { BenefitGrantWorker } from "../services/benefitGrants/worker";
import { ScheduledTaskScheduler } from "../services/scheduledTasks/scheduler";
import { startFaqImageCleanup, stopFaqImageCleanup } from "../services/faqImageService";
import { startFileMigrationWorker, stopFileMigrationWorker } from "../services/storage/fileMigrationWorker";
import { taskHandlers } from "../services/scheduledTasks/handlers";
import { ensureContributionTasks } from "../services/musicCredentials/contributionJobs";
import { initializeDatabase } from "../db/appDb";
import { setupRouter } from "../routes/setup";
import { installationGate } from "../middleware/installation";
import { initializeInstallation, isInstallationReady } from "../services/setupService";
import { bindOperationDatabase, readOperationState, registerQuiesceHook, registerResumeHook } from "../operations/maintenance";
import { maintenanceMode } from "../middleware/maintenanceMode";
import { internalNodesRouter } from "../routes/internalNodes";
import { role,internalToken,privateIp } from "../services/nodes/config";
import { startNodeHealth } from "../services/nodes/registry";
import { initializeNodeControl,pauseNodesForMaintenance,resumeNodesAfterMaintenance } from "../services/nodes/drain";
import { sharedMusicCacheReady } from "../services/musicLinks/cache";
import { setTimeout as delay } from "node:timers/promises";

// 启动优先初始化运行时策略管理器
// 由 bootstrap() 在数据库就绪后执行

// 回收上次进程遗留的 active 一起听房间记录
// 由 bootstrap() 在非维护模式执行

const app = express();
const port = Number(process.env.PORT ?? "53380");

app.set("trust proxy", 1);

const uploadsRoot = path.resolve(process.cwd(), "uploads");
const discoverRoot = path.resolve(process.cwd(), "discover");
const staticRoot = path.resolve(process.cwd(), "static");

app.use(cors({ exposedHeaders: ["X-Request-Id"] }));
app.use(requestIdMiddleware);
if(role()==="master") app.use("/internal/nodes",express.json({limit:"16kb"}),internalNodesRouter);
app.use("/internal",(_req,res)=>res.status(404).json(fail("Not Found",404)));

// 防止 API 域名（如 pm.hs.partialy.cn）被搜索引擎索引；官网静态托管由 Nginx/CF Pages 自行提供 frontend-html/robots.txt。
app.get("/robots.txt", (_req, res) => {
  res.type("text/plain; charset=utf-8").send("User-agent: *\nDisallow: /\n");
});

// 挂载明显爬虫拦截中间件（排在限流之前，防爬虫消耗正常额度）
app.use(
  createObviousBotBlocker(() => ({
    paths: ["/api/config/download/*"],
    userAgentSubstrings: configManager.get("security.websiteDownloadBotUserAgentSubstrings", [
      "python/",
      "aiohttp/",
      "python-requests",
      "scrapy",
      "curl/",
      "wget/",
      "httpx",
      "go-http-client",
      "libwww-perl",
    ]),
    blockEmptyUserAgent: configManager.get("security.websiteDownloadBlockEmptyUserAgent", false),
  })),
);

// 挂载下载入口共享 IP 滑动窗口限流中间件
app.use(
  createIpRateLimitMiddleware({
    group: "download",
    getPolicy: () => ({
      paths: configManager.get("security.downloadRateLimitPaths", [
        "/api/config/download/*",
        "/api/config/release-files/*",
        "/api/config/releases/backup-download",
        "/api/config/desktop-updates/win32/x64/latest.yml",
        "/api/config/desktop-updates/win32/x64/*",
        "/api/config/desktop-updates/backup/win32/x64/*",
      ]),
      windowSeconds: configManager.get("security.downloadRateLimitWindowSeconds", 60),
      maxRequests: configManager.get("security.downloadRateLimitMaxRequests", 5),
    }),
  }),
);

// 网页试听取链与搜索/歌词分别限流，避免单一请求类型耗尽另一类额度。
app.use(
  createIpRateLimitMiddleware({
    group: "web-music-playback",
    getPolicy: () => ({
      paths: ["/api/web/music/url"],
      windowSeconds: configManager.get("security.webMusicPlaybackRateLimitWindowSeconds", 300),
      maxRequests: configManager.get("security.webMusicPlaybackRateLimitMaxRequests", 10),
    }),
  }),
);

app.use(
  createIpRateLimitMiddleware({
    group: "web-music-search",
    getPolicy: () => ({
      paths: ["/api/web/music/search", "/api/web/music/lyric"],
      windowSeconds: configManager.get("security.webMusicSearchRateLimitWindowSeconds", 300),
      maxRequests: configManager.get("security.webMusicSearchRateLimitMaxRequests", 30),
    }),
  }),
);

const faultReportBodyLimit = process.env.HTTP_FAULT_REPORT_BODY_LIMIT?.trim() || "5mb";
const jsonBodyLimit = process.env.HTTP_JSON_BODY_LIMIT?.trim() || "1mb";

app.use(
  "/api/fault-reports",
  express.json({ limit: faultReportBodyLimit }),
);
app.use(
  "/api/playback-source-traces",
  express.json({ limit: faultReportBodyLimit }),
);
app.use(express.json({ limit: jsonBodyLimit }));
app.use(createIpRateLimitMiddleware({ group: "playback-source-traces", getPolicy: () => ({ paths: ["/api/playback-source-traces"], windowSeconds: 60, maxRequests: 30 }) }));
app.use(createIpRateLimitMiddleware({ group: "client-logs", getPolicy: () => ({ paths: ["/api/client-logs/batches"], windowSeconds: 60, maxRequests: 30 }) }));
app.use(createIpRateLimitMiddleware({ group: "music-link-proxy", getPolicy: () => ({ paths: ["/api/music/v2/*"], windowSeconds: 60, maxRequests: 120 }) }));
app.use(createIpRateLimitMiddleware({ group: "audio-match", getPolicy: () => ({ paths: ["/api/audio/match"], windowSeconds: 60, maxRequests: 30 }) }));
app.use(createIpRateLimitMiddleware({ group: "app-share-public", getPolicy: () => ({ paths: ["/api/app-share/public/*", "/api/app-share/visits"], windowSeconds: 60, maxRequests: 60 }) }));
app.use(createIpRateLimitMiddleware({ group: "app-share-identity", getPolicy: () => ({ paths: ["/api/config/app-share"], windowSeconds: 60, maxRequests: 60 }) }));
app.use(createIpRateLimitMiddleware({ group: "release-query", getPolicy: () => ({ paths: ["/api/config/releases/history", "/api/config/releases/detail"], windowSeconds: 60, maxRequests: 60 }) }));
app.use(createIpRateLimitMiddleware({ group: "redemption-redeem", getPolicy: () => ({ paths: ["/api/redemption-codes/redeem"], windowSeconds: 60, maxRequests: 20 }) }));
app.use(createIpRateLimitMiddleware({ group: "checkin-submit", getPolicy: () => ({ paths: ["/api/checkin"], windowSeconds: 60, maxRequests: 20 }) }));
app.use(createIpRateLimitMiddleware({ group: "music-credential-contribute", getPolicy: () => ({ paths: ["/api/music-credentials/contribute"], windowSeconds: 60, maxRequests: 20 }) }));
const contributionLoginWriteLimit = createIpRateLimitMiddleware({group:"credential-login-write", getPolicy:()=>({paths:["/api/music-credentials/login/sessions/*"],windowSeconds:60,maxRequests:20})});
const contributionLoginReadLimit = createIpRateLimitMiddleware({group:"credential-login-read", getPolicy:()=>({paths:["/api/music-credentials/login/*"],windowSeconds:60,maxRequests:120})});
app.use((req,res,next)=> (req.method==="GET" ? contributionLoginReadLimit : contributionLoginWriteLimit)(req,res,next));
app.use(logInterceptor);
app.use(createIpRateLimitMiddleware({ group: "setup", getPolicy: () => ({ paths: ["/api/setup/complete"], windowSeconds: 60, maxRequests: 10 }) }));

import { clientPlayerThemesRouter } from "../routes/clientPlayerThemes";
import { clientLyricFontsRouter } from "../routes/clientLyricFonts";

const DEFAULT_PLAINTEXT_PATHS = [
  "/api/health",
  "/api/client/lyric-fonts/catalog",
  "/api/client/lyric-fonts/*/files/*",
  "/api/config/bootstrap",
  "/api/config/check-update",
  "/api/config/get",
  "/api/config/app-share",
  "/api/app-share/public/*",
  "/api/app-share/visits",
  "/api/config/releases",
  "/api/config/releases/*",
  "/api/config/release-files/*",
  "/api/config/desktop-updates/*",
  "/api/config/download/*",
  "/api/config/discover",
  "/api/config/h5-preview/verify",
  "/api/config/h5-nav",
  "/api/config/h5-music-sources",
  "/api/config/agreement",
  "/api/config/service-agreement",
  "/api/config/privacy-policy",
  "/api/config/about",
  "/api/config/feedback-form",
  "/api/config/announcements",
  "/api/analytics/site-visit",
  "/api/analytics/page-view",
  "/api/cloud-music/tracks/*/cover",
  "/api/listen-together/config",
  "/api/shares/public/*",
  "/api/web/music/*",
  "/api/feedback",
  "/api/feedback/v2",
  "/discover/*",
  "/static/*",
  "/uploads/*",
  "/h5/*",
];

const MANDATORY_PLAINTEXT_PATHS = [
  "/api/client/player-themes/catalog",
  "/api/client/player-themes/*/versions/*/download",
  "/api/client/lyric-fonts/catalog",
  "/api/client/lyric-fonts/*/files/*",
  "/api/health",
  "/api/feedback/uploads",
  "/api/feedback/v3",
  "/api/setup/*",
  "/api/config/get",
  "/api/config/app-share",
  "/api/app-share/public/*",
  "/api/app-share/visits",
  "/api/config/releases",
  "/api/config/releases/*",
  "/api/config/release-files/*",
  "/api/config/desktop-updates/*",
  "/api/config/download/*",
  "/api/config/discover",
  "/api/config/h5-preview/verify",
  "/api/config/h5-nav",
  "/api/config/h5-music-sources",
  "/api/analytics/site-visit",
  "/api/analytics/page-view",
  "/api/cloud-music/tracks/*/cover",
  "/api/listen-together/config",
  "/api/shares/public/*",
  "/api/web/music/*",
  "/discover/*",
  "/static/*",
  "/uploads/*",
  "/h5/*",
];

async function loadPlaintextPaths(): Promise<string[]> {
  const paths = (await readPlaintextPaths()).filter((s) => s.length > 0);
  const base = paths.length > 0 ? paths : DEFAULT_PLAINTEXT_PATHS;
  return [...new Set([...base, ...MANDATORY_PLAINTEXT_PATHS])];
}

// 由 bootstrap() 在数据库就绪后加载加密白名单
app.use(installationGate);
app.use(encryptionMiddleware());
app.use(maintenanceMode);

app.get("/api/health", (_req, res) => {
  res.json({ msg: "ok", code: 0, data: { status: "up" }, success: true });
});

app.use("/api/setup", setupRouter);
app.use("/api/config", configRouter);
app.use(BUSINESS_API_PREFIX, businessApiRouter);
app.use("/api/app-share", appShareRouter);
app.use("/api/announcements", announcementsRouter);
app.use("/api/analytics", analyticsRouter);
app.use("/api/auth", authRouter);
app.use("/api/admin", adminRouter);
app.use("/api/client/player-themes", clientPlayerThemesRouter);
app.use("/api/client/lyric-fonts", clientLyricFontsRouter);
app.use("/api/feedback", feedbackRouter);
app.use("/api/client/qa", clientQaRouter);
app.use("/api/storage/uploads", requireUserJwt, createStorageUploadsRouter(req => "user:" + getUserAuth(req).userId));
app.use("/api/fault-reports", faultReportsRouter);
app.use("/api/playback-source-traces", playbackSourceTracesRouter);
app.use("/api/client-logs", clientLogsRouter);
app.use("/api/device", deviceRouter);
app.use("/api/sync", syncRouter);
app.use("/api/playlist-covers", playlistCoverRouter);
app.use("/api/listen-together", listenTogetherRouter);
app.use("/api/listening", listeningRouter);
app.use("/api/messages", messagesRouter);
app.use("/api/notifications", notificationsRouter);
app.use("/api/im", imRouter);
app.use("/api/shares", sharesRouter);
app.use("/api/song-downloads", songDownloadsRouter);
app.use("/api/music-credentials", musicCredentialsRouter);
app.use("/api/music/v2", musicLinksRouter);
app.use("/api/audio", audioMatchRouter);
app.use("/api/redemption-codes", redemptionRouter);
app.use("/api/checkin", checkinRouter);
app.use("/api/cloud-music", cloudMusicRouter);
app.use("/api/web/music", webMusicRouter);

app.use(
  "/discover",
  express.static(discoverRoot, {
    index: "index.html",
    fallthrough: false,
  }),
);

app.get("/uploads/account-avatars/managed/:id", async (req, res) => {
  try {
    const url = await accountAvatarRedirect(String(req.params.id));
    return url ? res.redirect(302, url) : res.sendStatus(404);
  } catch {
    return res.sendStatus(404);
  }
});

app.get("/uploads/feedback/managed/:id", async (req, res) => {
  try {
    const url = await feedbackImageRedirect(String(req.params.id));
    if (!url) return res.sendStatus(404);
    return res.redirect(302, url);
  } catch {
    return res.sendStatus(404);
  }
});

app.get("/uploads/feedback/:fileName", async (req, res, next) => {
  try {
    const url = await legacyFeedbackImageRedirect(String(req.params.fileName));
    if (url) return res.redirect(302, url);
  } catch {
    // 迁移过渡期保留原静态路径的读取行为。
  }
  return next();
});

app.use(
  "/uploads",
  express.static(uploadsRoot, {
    index: false,
    fallthrough: false,
  }),
);

app.get("/static/account-avatars/default.jpg", async (_req, res) => {
  res.set("Cache-Control", "no-cache, must-revalidate");
  try {
    const url = await defaultAccountAvatarRedirect();
    if (url) return res.redirect(302, url);
  } catch {
    // Keep the bundled image available during storage failures.
  }
  return res.sendFile(path.join(staticRoot, "account-avatars", "default.jpg"), { cacheControl: false });
});

app.use(
  "/static",
  express.static(staticRoot, {
    index: false,
    fallthrough: false,
  }),
);

// 独立本地环境回落：存在构建产物 server/web-h5 时同步在 /h5 提供静态托管
const webH5Root = path.resolve(process.cwd(), "web-h5");
if (fs.existsSync(path.join(webH5Root, "index.html"))) {
  app.use(
    "/h5",
    express.static(webH5Root, {
      index: "index.html",
      maxAge: "5m",
      setHeaders: (res, filePath) => {
        if (filePath.endsWith("pages-manifest.json") || filePath.endsWith("index.html")) {
          res.setHeader("Cache-Control", "no-store");
        }
      },
    }),
  );
}

app.use((_req, res) => {
  res.status(404).json(fail("Not Found", 404));
});

app.use((err: unknown, _req: express.Request, res: express.Response, _next: express.NextFunction) => {
  const message = err instanceof Error ? err.message : "Internal Server Error";
  res.status(500).json(fail(message, 500));
});

const httpServer = createServer(app);
httpServer.once("close", stopMusicLinkCache);
finishLoadingServer();

async function bootstrap(): Promise<void> {
  if(role()==="master"){
    if(process.env.DB_TYPE!=="MYSQL"||!process.env.MUSIC_LINK_REDIS_URL)throw new Error("master 模式必须配置 MySQL 和共享 Redis");
    internalToken();
  }
  const db = await initializeDatabase({ startupStep });
  // initializeDatabase 已完成版本、复制标记及结构准入，不重复校验。
  await startupStep("检查首次安装状态", initializeInstallation);
  await startupStep("读取数据库维护状态", () => bindOperationDatabase(db));
  const benefitWorker = new BenefitGrantWorker(db);
  registerQuiesceHook(() => benefitWorker.stop());
  httpServer.once("close", () => { void benefitWorker.stop(); });
  const scheduler = new ScheduledTaskScheduler(new ScheduledTaskStore(db), taskHandlers(db));
  registerQuiesceHook(() => scheduler.stop());
  registerQuiesceHook(stopFaqImageCleanup);
  registerQuiesceHook(stopFileMigrationWorker);
  httpServer.once("close", () => { void stopFaqImageCleanup(); });
  httpServer.once("close", () => { void stopFileMigrationWorker(); });
  httpServer.once("close", () => { void scheduler.stop(); });
  const resumeBusiness = async () => {
    if (!await isInstallationReady()) throw new Error("数据库未就绪，禁止恢复业务");
    await startupStep("加载运行配置", () => configManager.initialize());
    await startupStep("检查音乐取链配置迁移", migrateMusicLinkConfig);
    invalidateAppConfigCache();
    await startupStep("关闭上次进程遗留的一起听房间", () => closeStaleActiveRoomRecords(Date.now()));
    await startupStep("加载加密白名单", async () => setPlaintextPaths(await loadPlaintextPaths()));
    await startupStep("初始化贡献定时任务", () => ensureContributionTasks(db));
    startupStep("启动业务后台任务", () => {
      scheduler.start();
      benefitWorker.start();
      startFaqImageCleanup();
      startFileMigrationWorker();
      if (role() !== "master") {
        void warmPersistentMusicLinks().catch(() => console.warn("[music-link] 启动预热失败"));
      }
    });
  };
  registerResumeHook(resumeBusiness);
  const maintenance = readOperationState().maintenance;
  if (!maintenance && await startupStep("确认业务已安装", isInstallationReady)) {
    await resumeBusiness();
  } else {
    console.info(`[bootstrap-server] ${maintenance ? "维护模式" : "待首次安装"}，启用基础服务`);
    setPlaintextPaths([...new Set([...DEFAULT_PLAINTEXT_PATHS, ...MANDATORY_PLAINTEXT_PATHS])]);
  }
  startupStep("启动缓存与清理任务", () => {
    startSyncCleanup();
    startMusicLinkCache();
    startMusicLinkCleanup();
    startMusicLinkStatsFlusher();
    startMusicLinkLogCleanup();
    httpServer.once("close", stopMusicLinkLogCleanup);
    startPlaybackSourceTraceCleanup();
    httpServer.once("close", stopPlaybackSourceTraceCleanup);
    startClientLogCleanup();
    httpServer.once("close", stopClientLogCleanup);
  });
  if(role()==="master"){
    for(let i=0;i<50&&!sharedMusicCacheReady();i++)await delay(100);
    if(!sharedMusicCacheReady())throw new Error("共享 Redis 未就绪");
    if(!configManager.isInitialized())await configManager.initialize(true);
    await initializeNodeControl(maintenance);
    if (!maintenance && await isInstallationReady()) {
      void warmPersistentMusicLinks().catch(() => console.warn("[music-link] 启动预热失败"));
    }
    registerQuiesceHook(pauseNodesForMaintenance);
    registerResumeHook(resumeNodesAfterMaintenance);
  }
  const io = startupStep("初始化实时通信", () => initRealtimeServer(httpServer));
  registerQuiesceHook(async () => {
    disconnectAllImSockets();
    io.disconnectSockets(true);
  });
  await startupStep("绑定 HTTP 监听端口", async () => {
    httpServer.listen(port);
    await once(httpServer, "listening");
  });
  const stopHealth=startNodeHealth(); if(stopHealth)httpServer.once("close",stopHealth);
  const address = httpServer.address();
  const listeningPort = typeof address === "object" && address ? address.port : port;
  console.info(`[bootstrap-server] listening on http://localhost:${listeningPort}，启动总耗时 ${Math.round(process.uptime() * 1000)} ms`);
}

void bootstrap().catch((error: unknown) => {
  console.error("[bootstrap-server] startup failed:", error);
  process.exitCode = 1;
  process.stderr.write("", () => process.exit(1));
});
