import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { message } from "antd";
import {
  activateDesktopUpdate,
  publishUpdate,
  updatePublishedUpdate,
  fetchDesktopUploadBatch,
  uploadDesktopUpdateAsset,
  uploadReleasePackage,
  uploadUpdateMediaImage,
} from "../api/client";
import { compressManagedImage } from "../utils/fileImageCompression";
import type {
  DesktopUpdateAssetInfo,
  DesktopUpdateAssetType,
  ReleaseFileInfo,
  UpdateFormDraft,
} from "../types/config";
import {
  DESKTOP_REQUIRED_SLOTS,
  formatReleaseFileSize,
  RELEASE_PLATFORM_LABELS,
  type DesktopStagedFiles,
} from "../utils/releaseFormHelpers";
import { draftToPayload } from "../utils/updatePayload";
import { useAdminConfigWorkspace } from "./AdminConfigWorkspaceContext";

export type ReleasePublishTaskState = "queued" | "running" | "completed" | "failed";
export type ReleasePublishTaskPhase =
  | "waiting"
  | "compressing"
  | "uploading"
  | "activating"
  | "publishing"
  | "done"
  | "error";

export type ReleasePublishProgressSlots = Partial<
  Record<"package" | DesktopUpdateAssetType, number>
>;

export type ReleasePublishMediaInput = {
  key: string;
  kind: "icon" | "preview";
  file: File;
};

export type ReleasePreviewSlot =
  | { kind: "uploaded"; url: string }
  | { kind: "media"; key: string };

export type UploadedReleaseMedia = { url: string; fileSize: number };

export type ReleasePublishTaskItem = {
  id: string;
  mode: "create" | "edit";
  historyId?: string;
  isCurrent: boolean;
  draft: UpdateFormDraft;
  packageFile?: File | null;
  desktopFiles?: DesktopStagedFiles;
  existingDesktopAssets?: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>>;
  uploadedPackageFile?: ReleaseFileInfo;
  uploadedDesktopAssets?: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>>;
  mediaFiles?: ReleasePublishMediaInput[];
  previewSequence?: ReleasePreviewSlot[];
  compressedMedia?: Record<string, File>;
  uploadedMedia?: Record<string, UploadedReleaseMedia>;
  mediaProgress?: Record<string, number>;
  fileProgress: ReleasePublishProgressSlots;
  state: ReleasePublishTaskState;
  phase: ReleasePublishTaskPhase;
  overallPercent: number;
  errorMessage?: string;
  createdAt: number;
  finishedAt?: number;
};

export type EnqueueReleasePublishInput = {
  mode: "create" | "edit";
  historyId?: string;
  isCurrent: boolean;
  draft: UpdateFormDraft;
  packageFile?: File | null;
  desktopFiles?: DesktopStagedFiles;
  existingDesktopAssets?: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>>;
  mediaFiles?: ReleasePublishMediaInput[];
  previewSequence?: ReleasePreviewSlot[];
};

type ReleasePublishQueueContextValue = {
  tasks: ReleasePublishTaskItem[];
  queueModalOpen: boolean;
  openQueueModal: () => void;
  closeQueueModal: () => void;
  enqueuePublish: (input: EnqueueReleasePublishInput) => string;
  retryTask: (taskId: string) => void;
  cancelUpload: (taskId: string) => void;
  removeTask: (taskId: string) => void;
  clearCompletedTasks: () => void;
  completedRevision: number;
  stats: {
    total: number;
    queued: number;
    running: number;
    active: number;
    completed: number;
    failed: number;
  };
};

const ReleasePublishQueueContext = createContext<ReleasePublishQueueContextValue | null>(null);

function computeWeightedUploadPercent(
  files: Array<{ key: "package" | DesktopUpdateAssetType; file: File }>,
  progressMap: ReleasePublishProgressSlots,
): number {
  if (files.length === 0) return 90;
  let totalBytes = 0;
  let uploadedBytes = 0;
  for (const item of files) {
    const size = Math.max(1, item.file.size);
    const pct = Math.min(100, Math.max(0, progressMap[item.key] ?? 0));
    totalBytes += size;
    uploadedBytes += (size * pct) / 100;
  }
  if (totalBytes <= 0) return 0;
  return Math.min(90, Math.round((uploadedBytes / totalBytes) * 90));
}

const MEDIA_COMPRESSION = {
  icon: { maxBytes: 2 * 1024 * 1024, maxEdge: 1024, label: "应用图标" },
  preview: { maxBytes: 5 * 1024 * 1024, maxEdge: 1920, label: "新功能截图" },
} as const;

function computeOverallPercent(
  files: Array<{ key: "package" | DesktopUpdateAssetType; file: File }>,
  progressMap: ReleasePublishProgressSlots,
  mediaTotalBytes: number,
  mediaUploadedBytes: number,
): number {
  const filePart = computeWeightedUploadPercent(files, progressMap);
  if (mediaTotalBytes <= 0) return filePart;
  const mediaPart = Math.min(100, (mediaUploadedBytes / mediaTotalBytes) * 100);
  return Math.min(90, Math.round(filePart * 0.8 + mediaPart * 0.2));
}

export function ReleasePublishQueueProvider({ children }: { children: ReactNode }) {
  const { refreshRemote } = useAdminConfigWorkspace();
  const [tasks, setTasks] = useState<ReleasePublishTaskItem[]>([]);
  const [queueModalOpen, setQueueModalOpen] = useState(false);
  const [completedRevision, setCompletedRevision] = useState(0);

  const tasksRef = useRef<ReleasePublishTaskItem[]>([]);
  tasksRef.current = tasks;
  const runningTaskIdRef = useRef<string | null>(null);
  const runningUploadRef = useRef<AbortController | null>(null);

  const patchTask = useCallback(
    (taskId: string, updater: (item: ReleasePublishTaskItem) => ReleasePublishTaskItem) => {
      setTasks((prev) => prev.map((item) => (item.id === taskId ? updater(item) : item)));
    },
    [],
  );

  const runTask = useCallback(
    async (task: ReleasePublishTaskItem, signal: AbortSignal) => {
      const { id: taskId } = task;
      const basePayload = draftToPayload(task.draft);
      let finalPayload = { ...basePayload };

      const pendingUploads: Array<{ key: "package" | DesktopUpdateAssetType; file: File }> = [];
      if (task.draft.platform !== "desktop") {
        if (task.packageFile && !task.uploadedPackageFile) {
          pendingUploads.push({ key: "package", file: task.packageFile });
        }
      } else {
        for (const slot of DESKTOP_REQUIRED_SLOTS) {
          const stagedFile = task.desktopFiles?.[slot.type];
          const alreadyUploaded = task.uploadedDesktopAssets?.[slot.type];
          if (stagedFile && !alreadyUploaded) {
            pendingUploads.push({ key: slot.type, file: stagedFile });
          }
        }
      }

      const localProgress: ReleasePublishProgressSlots = { ...task.fileProgress };
      const mediaFiles = task.mediaFiles ?? [];
      const compressedMedia: Record<string, File> = { ...(task.compressedMedia ?? {}) };
      const uploadedMedia: Record<string, UploadedReleaseMedia> = { ...(task.uploadedMedia ?? {}) };
      const localMediaProgress: Record<string, number> = {};
      for (const item of mediaFiles) {
        if (uploadedMedia[item.key]) localMediaProgress[item.key] = 100;
      }
      const mediaSizes = mediaFiles.map(item => Math.max(1, (compressedMedia[item.key] ?? item.file).size));
      const mediaTotalBytes = mediaSizes.reduce((sum, size) => sum + size, 0);
      let uploadedPackage = task.uploadedPackageFile;
      const uploadedDesktop: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>> = {
        ...(task.uploadedDesktopAssets ?? {}),
      };

      const syncOverallPercent = () => {
        let mediaUploadedBytes = 0;
        mediaFiles.forEach((item, index) => {
          mediaUploadedBytes += mediaSizes[index] * (localMediaProgress[item.key] ?? 0) / 100;
        });
        const overallPercent = computeOverallPercent(pendingUploads, localProgress, mediaTotalBytes, mediaUploadedBytes);
        patchTask(taskId, (cur) => ({
          ...cur,
          overallPercent: Math.max(cur.overallPercent, overallPercent),
        }));
      };

      const updateUploadProgress = (key: "package" | DesktopUpdateAssetType, pct: number) => {
        localProgress[key] = pct;
        patchTask(taskId, (cur) => ({
          ...cur,
          fileProgress: { ...cur.fileProgress, [key]: pct },
        }));
        syncOverallPercent();
      };

      const pendingCompression = mediaFiles.filter(item => !compressedMedia[item.key]);
      if (pendingCompression.length > 0) {
        patchTask(taskId, (cur) => ({
          ...cur,
          state: "running",
          phase: "compressing",
          errorMessage: undefined,
        }));
        for (let index = 0; index < pendingCompression.length; index += 1) {
          const item = pendingCompression[index];
          const settings = MEDIA_COMPRESSION[item.kind];
          try {
            const compressed = await compressManagedImage(
              item.file,
              { mimeType: "image/webp", quality: 90 },
              settings.maxBytes,
              settings.maxEdge,
              signal,
            );
            compressedMedia[item.key] = compressed.file;
          } catch (error) {
            if (signal.aborted) throw error;
            throw new Error(`${settings.label}压缩失败：${error instanceof Error ? error.message : "无法输出 WebP 图片"}`);
          }
          patchTask(taskId, (cur) => ({
            ...cur,
            compressedMedia: { ...cur.compressedMedia, [item.key]: compressedMedia[item.key] },
            overallPercent: Math.max(cur.overallPercent, 2 + Math.round(((index + 1) / pendingCompression.length) * 8)),
          }));
        }
      }

      if (pendingUploads.length > 0) {
        patchTask(taskId, (cur) => ({
          ...cur,
          state: "running",
          phase: "uploading",
          errorMessage: undefined,
        }));

        if (task.draft.platform !== "desktop") {
          const pkg = pendingUploads[0];
          const releaseFile = await uploadReleasePackage(
            pkg.file,
            task.draft.platform,
            basePayload.latestVersion,
            (pct) => updateUploadProgress("package", pct),
            signal,
          );
          uploadedPackage = releaseFile;
          patchTask(taskId, (cur) => ({
            ...cur,
            uploadedPackageFile: releaseFile,
            fileProgress: { ...cur.fileProgress, package: 100 },
          }));
        } else {
          const pendingTypes = new Set(pendingUploads.map(item => item.key));
          const reused = { ...task.existingDesktopAssets, ...uploadedDesktop };
          const existingIds = Object.entries(reused).flatMap(([type, asset]) =>
            asset && !pendingTypes.has(type as DesktopUpdateAssetType) ? [asset.id] : []);
          const tickets = await fetchDesktopUploadBatch(pendingUploads.map(item => item.file), basePayload.latestVersion, existingIds);
          const results = await Promise.allSettled(
            pendingUploads.map(async (item, index) => {
              const slotType = item.key as DesktopUpdateAssetType;
              const asset = await uploadDesktopUpdateAsset(
                item.file,
                basePayload.latestVersion,
                (pct) => updateUploadProgress(slotType, pct),
                tickets[index],
                signal,
              );
              uploadedDesktop[slotType] = asset;
              patchTask(taskId, (cur) => ({
                ...cur,
                uploadedDesktopAssets: {
                  ...(cur.uploadedDesktopAssets ?? {}),
                  [slotType]: asset,
                },
                fileProgress: { ...cur.fileProgress, [slotType]: 100 },
              }));
            }),
          );
          const failed = results.find(result => result.status === "rejected");
          if (failed) throw failed.reason;
        }
      }

      const pendingMedia = mediaFiles.filter(item => !uploadedMedia[item.key]);
      if (pendingMedia.length > 0) {
        patchTask(taskId, (cur) => ({
          ...cur,
          state: "running",
          phase: "uploading",
          errorMessage: undefined,
        }));
        for (const item of pendingMedia) {
          const compressed = compressedMedia[item.key];
          if (!compressed) throw new Error("待上传图片缺少压缩结果");
          const result = await uploadUpdateMediaImage(
            compressed,
            item.kind,
            (pct) => {
              localMediaProgress[item.key] = pct;
              patchTask(taskId, (cur) => ({
                ...cur,
                mediaProgress: { ...cur.mediaProgress, [item.key]: pct },
              }));
              syncOverallPercent();
            },
            signal,
          );
          uploadedMedia[item.key] = { url: result.url, fileSize: result.fileSize };
          localMediaProgress[item.key] = 100;
          patchTask(taskId, (cur) => ({
            ...cur,
            uploadedMedia: { ...cur.uploadedMedia, [item.key]: uploadedMedia[item.key] },
            mediaProgress: { ...cur.mediaProgress, [item.key]: 100 },
          }));
          syncOverallPercent();
        }
      }

      signal.throwIfAborted();
      runningUploadRef.current = null;
      if (task.draft.platform !== "desktop") {
        if (uploadedPackage) {
          finalPayload = {
            ...finalPayload,
            downloadUrl: uploadedPackage.downloadUrl,
            fileSizeText:
              finalPayload.fileSizeText || formatReleaseFileSize(uploadedPackage.fileSize),
            available: task.draft.available,
            releaseFileId: uploadedPackage.id,
          };
        }
      } else {
        const mergedDesktopAssets: Partial<
          Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>
        > = {
          ...(task.existingDesktopAssets ?? {}),
          ...uploadedDesktop,
        };
        const installerAsset = mergedDesktopAssets.installer;
        const latestYmlAsset = mergedDesktopAssets["latest-yml"];
        const blockmapAsset = mergedDesktopAssets.blockmap;

        if (installerAsset?.releaseFile) {
          finalPayload = {
            ...finalPayload,
            downloadUrl: installerAsset.releaseFile.downloadUrl,
            fileSizeText:
              finalPayload.fileSizeText || formatReleaseFileSize(installerAsset.fileSize),
            releaseFileId: installerAsset.releaseFile.id,
          };
        } else if (installerAsset) {
          finalPayload = {
            ...finalPayload,
            fileSizeText:
              finalPayload.fileSizeText || formatReleaseFileSize(installerAsset.fileSize),
            releaseFileId: finalPayload.releaseFileId || installerAsset.id,
          };
        }

        const shouldActivate =
          finalPayload.available && (task.mode === "create" || task.isCurrent);
        if (shouldActivate) {
          patchTask(taskId, (cur) => ({
            ...cur,
            phase: "activating",
            overallPercent: 93,
          }));
          const assetIds = [latestYmlAsset?.id, installerAsset?.id, blockmapAsset?.id].filter(
            (id): id is string => Boolean(id),
          );
          await activateDesktopUpdate(finalPayload.latestVersion, assetIds, {
            forceUpdate: finalPayload.forceUpdate,
            minSupportedVersion: finalPayload.minSupportedVersion,
          });
        }
      }

      if (task.previewSequence?.length) {
        const previewImages: string[] = [];
        for (const slot of task.previewSequence) {
          const url = slot.kind === "uploaded" ? slot.url : uploadedMedia[slot.key]?.url;
          if (url) previewImages.push(url);
        }
        finalPayload = { ...finalPayload, previewImages };
      }
      if (uploadedMedia.icon?.url) {
        finalPayload = { ...finalPayload, appIconUrl: uploadedMedia.icon.url };
      }

      patchTask(taskId, (cur) => ({
        ...cur,
        phase: "publishing",
        overallPercent: 97,
      }));

      if (task.mode === "create") {
        await publishUpdate(finalPayload);
      } else {
        await updatePublishedUpdate(task.historyId!, finalPayload);
      }

      await refreshRemote();
      setCompletedRevision((v) => v + 1);

      patchTask(taskId, (cur) => ({
        ...cur,
        state: "completed",
        phase: "done",
        overallPercent: 100,
        finishedAt: Date.now(),
      }));

      const platformLabel = RELEASE_PLATFORM_LABELS[task.draft.platform];
      void message.success(
        `${platformLabel} ${finalPayload.latestVersion} ${task.mode === "create" ? "发布成功" : "已保存更新"}`,
      );
    },
    [patchTask, refreshRemote],
  );

  const scheduleNext = useCallback(() => {
    if (runningTaskIdRef.current) return;
    const nextTask = tasksRef.current.find((t) => t.state === "queued");
    if (!nextTask) return;

    runningTaskIdRef.current = nextTask.id;
    const controller = new AbortController();
    runningUploadRef.current = controller;
    patchTask(nextTask.id, (cur) => ({
      ...cur,
      state: "running",
      phase: nextTask.mediaFiles?.length ? "compressing" : "uploading",
      overallPercent: Math.max(cur.overallPercent, 2),
      errorMessage: undefined,
    }));

    void (async () => {
      try {
        await runTask(nextTask, controller.signal);
      } catch (err) {
        const msg = controller.signal.aborted ? "任务已取消" : err instanceof Error ? err.message : "发布任务执行失败";
        patchTask(nextTask.id, (cur) => ({
          ...cur,
          state: "failed",
          phase: "error",
          errorMessage: msg,
          finishedAt: Date.now(),
        }));
        if (controller.signal.aborted) void message.info(msg);
        else void message.error(`版本 ${nextTask.draft.version} 发布失败：${msg}`);
      } finally {
        runningTaskIdRef.current = null;
        runningUploadRef.current = null;
        window.setTimeout(() => {
          scheduleNext();
        }, 0);
      }
    })();
  }, [patchTask, runTask]);

  useEffect(() => {
    if (!runningTaskIdRef.current && tasks.some((t) => t.state === "queued")) {
      scheduleNext();
    }
  }, [tasks, scheduleNext]);

  const stats = useMemo(() => {
    let queued = 0;
    let running = 0;
    let completed = 0;
    let failed = 0;
    for (const t of tasks) {
      if (t.state === "queued") queued += 1;
      else if (t.state === "running") running += 1;
      else if (t.state === "completed") completed += 1;
      else if (t.state === "failed") failed += 1;
    }
    return {
      total: tasks.length,
      queued,
      running,
      active: queued + running,
      completed,
      failed,
    };
  }, [tasks]);

  useEffect(() => {
    if (stats.active <= 0) return;
    const handleBeforeUnload = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = "当前仍有版本发布任务正在上传，离开页面将中断上传";
    };
    window.addEventListener("beforeunload", handleBeforeUnload);
    return () => window.removeEventListener("beforeunload", handleBeforeUnload);
  }, [stats.active]);

  const openQueueModal = useCallback(() => setQueueModalOpen(true), []);
  const closeQueueModal = useCallback(() => setQueueModalOpen(false), []);

  const enqueuePublish = useCallback((input: EnqueueReleasePublishInput) => {
    const id = `release-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
    const newTask: ReleasePublishTaskItem = {
      id,
      mode: input.mode,
      historyId: input.historyId,
      isCurrent: input.isCurrent,
      draft: input.draft,
      packageFile: input.packageFile,
      desktopFiles: input.desktopFiles,
      existingDesktopAssets: input.existingDesktopAssets,
      mediaFiles: input.mediaFiles,
      previewSequence: input.previewSequence,
      fileProgress: {},
      state: "queued",
      phase: "waiting",
      overallPercent: 0,
      createdAt: Date.now(),
    };
    setTasks((prev) => [newTask, ...prev]);
    return id;
  }, []);

  const retryTask = useCallback((taskId: string) => {
    setTasks((prev) =>
      prev.map((item) =>
        item.id === taskId && item.state === "failed"
          ? {
              ...item,
              state: "queued",
              phase: "waiting",
              errorMessage: undefined,
              finishedAt: undefined,
            }
          : item,
      ),
    );
  }, []);

  const cancelUpload = useCallback((taskId: string) => {
    if (runningTaskIdRef.current === taskId) runningUploadRef.current?.abort();
  }, []);

  const removeTask = useCallback((taskId: string) => {
    setTasks((prev) =>
      prev.filter((item) => item.id !== taskId || item.state === "running"),
    );
  }, []);

  const clearCompletedTasks = useCallback(() => {
    setTasks((prev) => prev.filter((item) => item.state !== "completed"));
  }, []);

  const value = useMemo<ReleasePublishQueueContextValue>(
    () => ({
      tasks,
      queueModalOpen,
      openQueueModal,
      closeQueueModal,
      enqueuePublish,
      retryTask,
      cancelUpload,
      removeTask,
      clearCompletedTasks,
      completedRevision,
      stats,
    }),
    [
      tasks,
      queueModalOpen,
      openQueueModal,
      closeQueueModal,
      enqueuePublish,
      retryTask,
      cancelUpload,
      removeTask,
      clearCompletedTasks,
      completedRevision,
      stats,
    ],
  );

  return (
    <ReleasePublishQueueContext.Provider value={value}>
      {children}
    </ReleasePublishQueueContext.Provider>
  );
}

export function useReleasePublishQueue(): ReleasePublishQueueContextValue {
  const ctx = useContext(ReleasePublishQueueContext);
  if (!ctx) {
    throw new Error("useReleasePublishQueue 必须在 ReleasePublishQueueProvider 内使用");
  }
  return ctx;
}
