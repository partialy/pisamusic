import { app, BrowserWindow, ipcMain } from "electron";
import updaterPkg from "electron-updater";
import type { ProgressInfo, UpdateInfo } from "electron-updater";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import {
  getBootstrap,
  getDesktopReleaseFromStartupSnapshot,
  getStartupServiceState,
  refreshBootstrap,
  requestSystem,
} from "../system/systemClient";
import type { BootstrapConfig } from "../system/types";
import { logger } from "../utils/logger";
import {
  resolveBackupUpdaterFeedCandidates,
  resolveUpdaterFeedCandidates,
} from "./updaterConfig";

const { autoUpdater } = updaterPkg;

type DesktopReleaseInfo = {
  latestVersion: string;
  forceUpdate: boolean;
  updateContent: string;
  updateTime?: string;
  downloadUrl?: string;
  officialUrl?: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[] | null;
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
  backupDownloadAvailable?: boolean;
};

type UpdateHistoryEntry = {
  platform?: string;
  version?: string;
  updateContent?: string;
  forceUpdate?: boolean;
  updateTime?: string;
  officialUrl?: string;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[] | null;
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
};

export type UpdaterDownloadRoute = "primary" | "backup";

export type UpdaterStatus =
  | "idle"
  | "disabled"
  | "checking"
  | "available"
  | "not-available"
  | "downloading"
  | "downloaded"
  | "error";

export type UpdaterState = {
  status: UpdaterStatus;
  feedUrl: string;
  updateInfo: UpdateInfo | null;
  progress: ProgressInfo | null;
  forceUpdate: boolean;
  error: string;
  manual: boolean;
  simulated?: boolean;
  backupDownloadAvailable: boolean;
  downloadRoute: UpdaterDownloadRoute | null;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[];
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
  officialUrl?: string;
  updateTime?: string;
};

type CheckOptions = {
  manual?: boolean;
};

type DownloadOptions = {
  route?: UpdaterDownloadRoute;
};

type UpdaterCancellationToken = NonNullable<
  Awaited<ReturnType<typeof autoUpdater.checkForUpdates>>
>["cancellationToken"];

let registered = false;
let startupTimer: NodeJS.Timeout | null = null;
let checkingFallbackFeeds = false;
let switchingDownloadRoute = false;
let updateCheckInFlight: Promise<void> | null = null;
let pendingAvailableTask: Promise<void> | null = null;
let lastCheckCancellationToken: UpdaterCancellationToken | null = null;
let lastCheckFeedUrl = "";
let activeCancellationToken: UpdaterCancellationToken | null = null;
let activeDownloadPromise: Promise<unknown> | null = null;
let downloadGeneration = 0;
let cachedPrimaryFeeds: string[] = [];
let cachedBackupFeeds: string[] = [];
let cachedBackupAvailable = false;

let currentState: UpdaterState = {
  status: "idle",
  feedUrl: "",
  updateInfo: null,
  progress: null,
  forceUpdate: false,
  error: "",
  manual: false,
  simulated: false,
  backupDownloadAvailable: false,
  downloadRoute: null,
};

function canUseUpdater() {
  return app.isPackaged && process.platform === "win32" && process.arch === "x64";
}

function createInitialProgress(): ProgressInfo {
  return {
    total: 0,
    delta: 0,
    transferred: 0,
    percent: 0,
    bytesPerSecond: 0,
  };
}

function isCancellationError(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const err = error as { name?: string; message?: string };
  return (
    err.name === "CancellationError" ||
    String(err.message ?? "").trim().toLowerCase() === "cancelled"
  );
}

function emitState(getMainWindow: () => BrowserWindow | null) {
  getMainWindow()?.webContents.send("updater:state", currentState);
}

function setState(getMainWindow: () => BrowserWindow | null, patch: Partial<UpdaterState>) {
  currentState = {
    ...currentState,
    ...patch,
  };
  emitState(getMainWindow);
}

function createSimulatedUpdateInfo(release: DesktopReleaseInfo | null): UpdateInfo {
  const version = release?.latestVersion?.trim() || app.getVersion();
  const releaseNotes = release?.updateContent?.trim() || "开发环境模拟更新";
  const releaseDate = release?.updateTime?.trim() || new Date().toISOString();
  return {
    version,
    releaseName: `PisaMusic ${version}`,
    releaseNotes,
    releaseDate,
    files: [],
    path: release?.downloadUrl || "",
    sha512: "",
  } as UpdateInfo;
}

function resolveDesktopUpdaterConfig(bootstrap: BootstrapConfig | null) {
  const desktop = bootstrap?.updater?.desktop;
  return {
    enabled: desktop?.enabled ?? true,
    bootstrapFeedBaseUrl: desktop?.feedBaseUrl ?? "",
    backupDownloadAvailable: Boolean(desktop?.backupDownloadAvailable),
    backupFeedBaseUrl: desktop?.backupFeedBaseUrl ?? "",
    checkOnStartup: desktop?.checkOnStartup ?? true,
    startupDelayMs: Number.isFinite(Number(desktop?.startupDelayMs))
      ? Math.max(0, Number(desktop?.startupDelayMs))
      : 15000,
  };
}

async function getUpdaterBootstrap(forceRefresh = false) {
  if (forceRefresh) {
    try {
      return await refreshBootstrap();
    } catch {
      // 刷新失败时回退本地缓存配置。
    }
  }
  try {
    return await getBootstrap();
  } catch {
    return null;
  }
}

async function getDesktopReleaseInfo(forceRefresh = false): Promise<DesktopReleaseInfo | null> {
  if (!forceRefresh) {
    const cachedRelease = getDesktopReleaseFromStartupSnapshot();
    if (cachedRelease) return cachedRelease;
  }
  try {
    const response = await requestSystem<Record<string, DesktopReleaseInfo>>("/api/config/releases", {
      encrypted: false,
    });
    if (!response.success || !response.data?.desktop) return null;
    return response.data.desktop;
  } catch {
    return null;
  }
}

function normalizeVersionKey(version?: string | null): string {
  return String(version ?? "").trim().replace(/^v/i, "").toLowerCase();
}

function extractRawReleaseNotes(raw: UpdateInfo["releaseNotes"]): string {
  if (typeof raw === "string") return raw.trim();
  if (Array.isArray(raw)) {
    return raw
      .map((item) => (typeof item === "string" ? item : String(item?.note ?? "")))
      .map((s) => s.trim())
      .filter(Boolean)
      .join("\n");
  }
  return "";
}

async function getDesktopHistoryReleaseByVersion(version: string): Promise<UpdateHistoryEntry | null> {
  const target = String(version ?? "").trim();
  if (!target) return null;
  try {
    const response = await requestSystem<UpdateHistoryEntry>(
      `/api/config/releases/detail?platform=pc&version=${encodeURIComponent(target)}`,
      { encrypted: false },
    );
    if (!response.success || !response.data) return null;
    return response.data;
  } catch {
    return null;
  }
}

async function resolveDesktopReleaseMetadata(
  info: UpdateInfo,
  forceRefresh = false,
): Promise<{
  releaseNotes: string;
  forceUpdate: boolean;
  releaseDate?: string;
  appName?: string;
  appIconUrl?: string;
  previewImages: string[];
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
  officialUrl?: string;
}> {
  const release = await getDesktopReleaseInfo(forceRefresh);
  const targetVer = normalizeVersionKey(info.version);
  const releaseVer = normalizeVersionKey(release?.latestVersion);
  const normalizeImages = (list?: string[] | null) =>
    Array.isArray(list) ? list.map((item) => String(item ?? "").trim()).filter(Boolean) : [];
  const trimOpt = (value?: string | null) => {
    const trimmed = typeof value === "string" ? value.trim() : "";
    return trimmed || undefined;
  };

  if (release && (!targetVer || !releaseVer || releaseVer === targetVer)) {
    return {
      releaseNotes: release.updateContent?.trim() || extractRawReleaseNotes(info.releaseNotes),
      forceUpdate: Boolean(release.forceUpdate),
      releaseDate: release.updateTime?.trim() || info.releaseDate,
      appName: trimOpt(release.appName),
      appIconUrl: trimOpt(release.appIconUrl),
      previewImages: normalizeImages(release.previewImages),
      skipButtonText: trimOpt(release.skipButtonText),
      skipButtonColor: trimOpt(release.skipButtonColor),
      updateButtonText: trimOpt(release.updateButtonText),
      updateButtonColor: trimOpt(release.updateButtonColor),
      backupButtonText: trimOpt(release.backupButtonText),
      backupButtonColor: trimOpt(release.backupButtonColor),
      officialUrl: trimOpt(release.officialUrl),
    };
  }

  const matchedHistory = await getDesktopHistoryReleaseByVersion(info.version);
  if (matchedHistory) {
    return {
      releaseNotes:
        matchedHistory.updateContent?.trim() ||
        release?.updateContent?.trim() ||
        extractRawReleaseNotes(info.releaseNotes),
      forceUpdate: Boolean(matchedHistory.forceUpdate ?? release?.forceUpdate),
      releaseDate: matchedHistory.updateTime?.trim() || info.releaseDate,
      appName: trimOpt(matchedHistory.appName) || trimOpt(release?.appName),
      appIconUrl: trimOpt(matchedHistory.appIconUrl) || trimOpt(release?.appIconUrl),
      previewImages: normalizeImages(matchedHistory.previewImages ?? release?.previewImages),
      skipButtonText: trimOpt(matchedHistory.skipButtonText) || trimOpt(release?.skipButtonText),
      skipButtonColor: trimOpt(matchedHistory.skipButtonColor) || trimOpt(release?.skipButtonColor),
      updateButtonText: trimOpt(matchedHistory.updateButtonText) || trimOpt(release?.updateButtonText),
      updateButtonColor: trimOpt(matchedHistory.updateButtonColor) || trimOpt(release?.updateButtonColor),
      backupButtonText: trimOpt(matchedHistory.backupButtonText) || trimOpt(release?.backupButtonText),
      backupButtonColor: trimOpt(matchedHistory.backupButtonColor) || trimOpt(release?.backupButtonColor),
      officialUrl: trimOpt(matchedHistory.officialUrl) || trimOpt(release?.officialUrl),
    };
  }

  return {
    releaseNotes: release?.updateContent?.trim() || extractRawReleaseNotes(info.releaseNotes),
    forceUpdate: Boolean(release?.forceUpdate),
    releaseDate: release?.updateTime?.trim() || info.releaseDate,
    appName: trimOpt(release?.appName),
    appIconUrl: trimOpt(release?.appIconUrl),
    previewImages: normalizeImages(release?.previewImages),
    skipButtonText: trimOpt(release?.skipButtonText),
    skipButtonColor: trimOpt(release?.skipButtonColor),
    updateButtonText: trimOpt(release?.updateButtonText),
    updateButtonColor: trimOpt(release?.updateButtonColor),
    backupButtonText: trimOpt(release?.backupButtonText),
    backupButtonColor: trimOpt(release?.backupButtonColor),
    officialUrl: trimOpt(release?.officialUrl),
  };
}

function buildUpdateInfoWithNotes(
  info: UpdateInfo,
  releaseNotes: string,
  releaseDate?: string,
): UpdateInfo {
  return {
    ...info,
    releaseNotes: releaseNotes || extractRawReleaseNotes(info.releaseNotes),
    releaseDate: info.releaseDate || releaseDate || "",
  } as UpdateInfo;
}

function applyFeedUrl(feedUrl: string) {
  const managedFeed = new URL(feedUrl).pathname.startsWith("/api/config/desktop-updates/");
  autoUpdater.setFeedURL({
    provider: "generic",
    url: feedUrl,
    ...(managedFeed ? { useMultipleRangeRequest: false } : {}),
  });
}

async function prepareFeeds(getMainWindow: () => BrowserWindow | null, manual: boolean) {
  if (!canUseUpdater()) {
    setState(getMainWindow, {
      status: "disabled",
      manual,
      error: app.isPackaged ? "当前平台暂不支持自动更新" : "开发模式不检查自动更新",
      backupDownloadAvailable: false,
      downloadRoute: null,
    });
    return false;
  }
  const config = resolveDesktopUpdaterConfig(await getUpdaterBootstrap(manual));
  if (!config.enabled) {
    setState(getMainWindow, {
      status: "disabled",
      manual,
      feedUrl: config.bootstrapFeedBaseUrl.trim(),
      error: "自动更新已关闭",
      backupDownloadAvailable: false,
      downloadRoute: null,
    });
    return null;
  }
  const discoveryFeeds = getServiceDiscoverySnapshot().updateFeedBaseUrls;
  const feeds = resolveUpdaterFeedCandidates(config.bootstrapFeedBaseUrl, discoveryFeeds);
  const backupFeeds = config.backupDownloadAvailable
    ? resolveBackupUpdaterFeedCandidates(config.backupFeedBaseUrl, feeds)
    : [];
  cachedPrimaryFeeds = feeds;
  cachedBackupFeeds = backupFeeds;
  cachedBackupAvailable = config.backupDownloadAvailable && backupFeeds.length > 0;
  return feeds;
}

async function checkForUpdatesWithFallback(
  feeds: string[],
  getMainWindow: () => BrowserWindow | null,
  manual: boolean,
) {
  let lastError: unknown = new Error("没有可用的自动更新地址");
  checkingFallbackFeeds = true;
  try {
    for (const feedUrl of feeds) {
      try {
        applyFeedUrl(feedUrl);
        setState(getMainWindow, {
          feedUrl,
          manual,
          error: "",
          backupDownloadAvailable: cachedBackupAvailable,
          downloadRoute: null,
        });
        const result = await autoUpdater.checkForUpdates();
        lastCheckCancellationToken = result?.cancellationToken ?? null;
        lastCheckFeedUrl = feedUrl;
        return;
      } catch (error) {
        lastError = error;
        logger.warn(`自动更新源不可用，准备尝试下一个：${feedUrl}`);
      }
    }
    throw lastError;
  } finally {
    checkingFallbackFeeds = false;
  }
}

async function prepareRouteForDownload(
  feeds: string[],
  generation: number,
): Promise<{ feedUrl: string; cancellationToken: UpdaterCancellationToken | null }> {
  let lastError: unknown = new Error("没有可用的更新下载地址");
  switchingDownloadRoute = true;
  try {
    for (const feedUrl of feeds) {
      if (generation !== downloadGeneration) {
        return { feedUrl, cancellationToken: null };
      }
      try {
        applyFeedUrl(feedUrl);
        const result = await autoUpdater.checkForUpdates();
        if (generation !== downloadGeneration) {
          return { feedUrl, cancellationToken: null };
        }
        if (!result?.isUpdateAvailable) {
          throw new Error("未检测到可下载的新版本");
        }
        lastCheckFeedUrl = feedUrl;
        return {
          feedUrl,
          cancellationToken: result.cancellationToken ?? null,
        };
      } catch (error) {
        lastError = error;
        logger.warn(`切换更新下载源失败，准备尝试下一个：${feedUrl}`);
      }
    }
    throw lastError;
  } finally {
    switchingDownloadRoute = false;
  }
}

async function runUpdateCheck(getMainWindow: () => BrowserWindow | null, manual: boolean) {
  try {
    const feeds = await prepareFeeds(getMainWindow, manual);
    if (!feeds) return;
    await checkForUpdatesWithFallback(feeds, getMainWindow, manual);
    if (pendingAvailableTask) await pendingAvailableTask;
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    logger.warn(`自动检查更新失败：${message}`);
    setState(getMainWindow, {
      status: "error",
      error: message,
      progress: null,
      manual,
      downloadRoute: null,
    });
  }
}

function requestUpdateCheck(getMainWindow: () => BrowserWindow | null, manual: boolean) {
  if (updateCheckInFlight) return updateCheckInFlight;
  const task = runUpdateCheck(getMainWindow, manual);
  updateCheckInFlight = task;
  void task.then(
    () => {
      if (updateCheckInFlight === task) updateCheckInFlight = null;
    },
    () => {
      if (updateCheckInFlight === task) updateCheckInFlight = null;
    },
  );
  return task;
}

async function startRouteDownload(
  getMainWindow: () => BrowserWindow | null,
  route: UpdaterDownloadRoute,
): Promise<UpdaterState> {
  if (currentState.simulated) return currentState;

  const canStartFresh =
    currentState.status === "available" ||
    (currentState.status === "error" && Boolean(currentState.updateInfo));
  const canSwitchToBackup =
    route === "backup" &&
    currentState.status === "downloading" &&
    currentState.downloadRoute === "primary";

  if (!canStartFresh && !canSwitchToBackup) {
    return currentState;
  }

  if (route === "backup" && (!cachedBackupAvailable || cachedBackupFeeds.length === 0)) {
    const message = "加速代理未开启或暂不可用";
    setState(getMainWindow, {
      status: "error",
      error: message,
      progress: null,
      downloadRoute: null,
    });
    return currentState;
  }

  const generation = ++downloadGeneration;

  // 立即切换至 downloading (0%)，消除点击后等待首个 progress 事件的 2~3 秒空白感
  setState(getMainWindow, {
    status: "downloading",
    downloadRoute: route,
    progress: createInitialProgress(),
    error: "",
    simulated: false,
  });

  if (activeDownloadPromise) {
    switchingDownloadRoute = true;
    try {
      activeCancellationToken?.cancel();
      await activeDownloadPromise.catch(() => undefined);
    } finally {
      activeCancellationToken = null;
      activeDownloadPromise = null;
      switchingDownloadRoute = false;
    }
    if (generation !== downloadGeneration) {
      return currentState;
    }
  }

  let token: UpdaterCancellationToken | null = null;
  const needPrepareFeed =
    route === "backup" ||
    !lastCheckCancellationToken ||
    !cachedPrimaryFeeds.includes(lastCheckFeedUrl);

  try {
    if (needPrepareFeed) {
      const targetFeeds = route === "backup" ? cachedBackupFeeds : cachedPrimaryFeeds;
      if (targetFeeds.length === 0) {
        throw new Error(route === "backup" ? "没有可用的加速更新地址" : "没有可用的自动更新地址");
      }
      const prepared = await prepareRouteForDownload(targetFeeds, generation);
      if (generation !== downloadGeneration) {
        return currentState;
      }
      token = prepared.cancellationToken;
      setState(getMainWindow, {
        status: "downloading",
        feedUrl: prepared.feedUrl,
        downloadRoute: route,
        progress: currentState.progress ?? createInitialProgress(),
        error: "",
      });
    } else {
      token = lastCheckCancellationToken;
      lastCheckCancellationToken = null;
    }

    if (generation !== downloadGeneration) {
      return currentState;
    }

    activeCancellationToken = token;
    const downloadTask = token ? autoUpdater.downloadUpdate(token) : autoUpdater.downloadUpdate();
    activeDownloadPromise = downloadTask;
    try {
      await downloadTask;
    } finally {
      if (activeDownloadPromise === downloadTask) {
        activeDownloadPromise = null;
        activeCancellationToken = null;
      }
    }
    return currentState;
  } catch (error) {
    if (generation !== downloadGeneration || isCancellationError(error)) {
      return currentState;
    }
    const message = error instanceof Error ? error.message : String(error);
    logger.warn(`更新下载失败（route=${route}）：${message}`);
    setState(getMainWindow, {
      status: "error",
      error: message,
      progress: null,
      downloadRoute: null,
    });
    return currentState;
  }
}

export function setupUpdaterIpc(getMainWindow: () => BrowserWindow | null) {
  if (registered) return;
  registered = true;
  autoUpdater.autoDownload = false;
  autoUpdater.autoInstallOnAppQuit = false;

  autoUpdater.on("checking-for-update", () => {
    if (switchingDownloadRoute) return;
    setState(getMainWindow, {
      status: "checking",
      progress: null,
      error: "",
      simulated: false,
      downloadRoute: null,
    });
  });
  autoUpdater.on("update-available", (info) => {
    if (switchingDownloadRoute) return;
    const isManual = currentState.manual;
    const task = resolveDesktopReleaseMetadata(info, isManual)
      .then((meta) => {
        setState(getMainWindow, {
          status: "available",
          updateInfo: buildUpdateInfoWithNotes(info, meta.releaseNotes, meta.releaseDate),
          progress: null,
          forceUpdate: meta.forceUpdate,
          error: "",
          simulated: false,
          backupDownloadAvailable: cachedBackupAvailable,
          downloadRoute: null,
          appName: meta.appName,
          appIconUrl: meta.appIconUrl,
          previewImages: meta.previewImages,
          skipButtonText: meta.skipButtonText,
          skipButtonColor: meta.skipButtonColor,
          updateButtonText: meta.updateButtonText,
          updateButtonColor: meta.updateButtonColor,
          backupButtonText: meta.backupButtonText,
          backupButtonColor: meta.backupButtonColor,
          officialUrl: meta.officialUrl,
          updateTime: meta.releaseDate,
        });
      })
      .catch(() => {
        setState(getMainWindow, {
          status: "available",
          updateInfo: buildUpdateInfoWithNotes(info, extractRawReleaseNotes(info.releaseNotes)),
          progress: null,
          forceUpdate: false,
          error: "",
          simulated: false,
          backupDownloadAvailable: cachedBackupAvailable,
          downloadRoute: null,
        });
      })
      .finally(() => {
        if (pendingAvailableTask === task) pendingAvailableTask = null;
      });
    pendingAvailableTask = task;
  });
  autoUpdater.on("update-not-available", (info) => {
    if (switchingDownloadRoute) return;
    setState(getMainWindow, {
      status: "not-available",
      updateInfo: info,
      progress: null,
      forceUpdate: false,
      error: "",
      simulated: false,
      backupDownloadAvailable: false,
      downloadRoute: null,
    });
  });
  autoUpdater.on("download-progress", (progress) => {
    if (switchingDownloadRoute) return;
    const prevPercent = currentState.status === "downloading" ? (currentState.progress?.percent ?? 0) : 0;
    const normalizedProgress: ProgressInfo = {
      ...progress,
      percent: Math.min(100, Math.max(prevPercent, Number.isFinite(progress.percent) ? progress.percent : 0)),
    };
    setState(getMainWindow, {
      status: "downloading",
      progress: normalizedProgress,
      error: "",
      simulated: false,
      downloadRoute: currentState.downloadRoute ?? "primary",
    });
  });
  autoUpdater.on("update-downloaded", (info) => {
    const preservedNotes =
      extractRawReleaseNotes(info.releaseNotes) ||
      extractRawReleaseNotes(currentState.updateInfo?.releaseNotes);
    setState(getMainWindow, {
      status: "downloaded",
      updateInfo: buildUpdateInfoWithNotes(info, preservedNotes, currentState.updateInfo?.releaseDate),
      progress: null,
      error: "",
      simulated: false,
    });
  });
  autoUpdater.on("error", (error) => {
    const message = error instanceof Error ? error.message : String(error);
    logger.warn(`自动更新失败：${message}`);
    if (checkingFallbackFeeds || switchingDownloadRoute || isCancellationError(error)) return;
    setState(getMainWindow, {
      status: "error",
      error: message,
      progress: null,
      downloadRoute: null,
    });
  });

  ipcMain.handle("updater:get-state", () => currentState);
  ipcMain.handle("updater:check", async (_event, options?: CheckOptions) => {
    const manual = Boolean(options?.manual);
    await requestUpdateCheck(getMainWindow, manual);
    return currentState;
  });
  ipcMain.handle("updater:simulate-check", async () => {
    if (app.isPackaged) {
      setState(getMainWindow, {
        status: "disabled",
        manual: true,
        error: "模拟检查更新仅支持开发环境",
        simulated: false,
        backupDownloadAvailable: false,
        downloadRoute: null,
      });
      return currentState;
    }

    setState(getMainWindow, {
      status: "checking",
      manual: true,
      progress: null,
      error: "",
      simulated: true,
      backupDownloadAvailable: false,
      downloadRoute: null,
    });
    const [bootstrap, release] = await Promise.all([
      getUpdaterBootstrap(true),
      getDesktopReleaseInfo(true),
    ]);
    const config = resolveDesktopUpdaterConfig(bootstrap);
    const backupAvailable = Boolean(config.backupDownloadAvailable || release?.backupDownloadAvailable);
    setState(getMainWindow, {
      status: "available",
      updateInfo: createSimulatedUpdateInfo(release),
      progress: null,
      forceUpdate: Boolean(release?.forceUpdate),
      error: "",
      manual: true,
      simulated: true,
      backupDownloadAvailable: backupAvailable,
      downloadRoute: null,
      appName: release?.appName?.trim() || undefined,
      appIconUrl: release?.appIconUrl?.trim() || undefined,
      previewImages: Array.isArray(release?.previewImages)
        ? release.previewImages.map((item) => String(item ?? "").trim()).filter(Boolean)
        : [],
      officialUrl: release?.officialUrl?.trim() || undefined,
      updateTime: release?.updateTime?.trim() || undefined,
    });
    return currentState;
  });
  ipcMain.handle("updater:download", async (_event, options?: DownloadOptions) => {
    const route: UpdaterDownloadRoute = options?.route === "backup" ? "backup" : "primary";
    return await startRouteDownload(getMainWindow, route);
  });
  ipcMain.handle("updater:quit-and-install", () => {
    autoUpdater.quitAndInstall(false, true);
  });
}

export async function startUpdaterOnStartup(getMainWindow: () => BrowserWindow | null) {
  if (startupTimer || getStartupServiceState().localMode) return;
  const config = resolveDesktopUpdaterConfig(await getUpdaterBootstrap());
  if (!config.checkOnStartup) return;
  startupTimer = setTimeout(() => {
    void requestUpdateCheck(getMainWindow, false);
  }, config.startupDelayMs);
}
