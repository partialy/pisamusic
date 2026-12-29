import { getUserErrorMessage } from "../utils/userErrorMessage";
import { computed, onMounted, onUnmounted, ref } from "vue";
import { storeToRefs } from "pinia";
import { useLocalLibraryStore } from "@/store";
import type { Song } from "@/types/song";
import type {
  DownloadChangeEvent,
  DownloadDeletePreview,
  DownloadDeleteResult,
  DownloadFileSnapshot,
  DownloadFileTarget,
  DownloadTaskSnapshot,
} from "@/types/download";
import { normalizeLocalLibrarySong, normalizeSong, type LocalLibrarySong } from "@/utils/song";
import {
  cancelDownload,
  deleteDownloads,
  listDownloadFiles,
  listDownloadTasks,
  listDownloadedSongs,
  onDownloadChanged,
  openDownloadDirectory,
  pauseDownload,
  previewDownloadDelete,
  repairDownloadFile,
  repairDownloadFiles,
  resumeDownload,
  retryDownload,
  revealDownloadFile,
  selectDownloadTaskDirectory,
} from "@/utils/api/downloadAPI";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";


const downloadedSongs = ref<LocalLibrarySong[]>([]);
const downloadTasks = ref<DownloadTaskSnapshot[]>([]);
const downloadFiles = ref<DownloadFileSnapshot[]>([]);
const refreshing = ref(false);
const loadError = ref("");
const actionBusy = ref("");
const actionMessage = ref("");
const detailShown = ref(false);
const detailTarget = ref<DownloadFileTarget | null>(null);
const failedScanPaths = ref<string[]>([]);
const deleteShown = ref(false);
const deleting = ref(false);
const repairing = ref(false);
const previewing = ref(false);
const deleteAll = ref(false);
const deletePreview = ref<DownloadDeletePreview | null>(null);
const scanDeleteTargets = ref<string[]>([]);
const deleteResult = ref<DownloadDeleteResult | null>(null);

let activeConsumers = 0;
let taskTrackingConsumers = 0;
let unsubscribeDownloadChanged: (() => void) | null = null;
let pendingReload: Promise<void> | undefined;
let reloadQueued = false;
let pendingTasksReload: Promise<void> | undefined;
let tasksReloadQueued = false;
let tasksDirty = false;
let libraryInitialized = false;
let downloadedSongsSignature = "";
let downloadTasksSignature = "";
let downloadFilesSignature = "";

function snapshotSignature(value: unknown): string {
  try {
    return JSON.stringify(value);
  } catch {
    return "";
  }
}

function applyDownloadedSongs(songs: Awaited<ReturnType<typeof listDownloadedSongs>>) {
  const normalized = songs.map(normalizeLocalLibrarySong);
  const signature = snapshotSignature(normalized);
  if (signature && signature === downloadedSongsSignature) return;
  downloadedSongsSignature = signature;
  downloadedSongs.value = normalized;
}

function applyDownloadTasks(tasks: DownloadTaskSnapshot[]) {
  const signature = snapshotSignature(tasks);
  if (signature && signature === downloadTasksSignature) return;
  downloadTasksSignature = signature;
  downloadTasks.value = tasks;
}

function applyDownloadFiles(files: DownloadFileSnapshot[]) {
  const signature = snapshotSignature(files);
  if (signature && signature === downloadFilesSignature) return;
  downloadFilesSignature = signature;
  downloadFiles.value = files;
}

function reloadDownloadData(): Promise<void> {
  if (pendingReload) {
    reloadQueued = true;
    return pendingReload;
  }
  pendingReload = (async () => {
    try {
      do {
        reloadQueued = false;
        const [songs, tasks, files] = await Promise.all([
          listDownloadedSongs(),
          listDownloadTasks(),
          listDownloadFiles(),
        ]);
        applyDownloadedSongs(songs);
        applyDownloadTasks(tasks);
        applyDownloadFiles(files);
        tasksDirty = false;
        loadError.value = "";
      } while (reloadQueued);
    } catch (error) {
      loadError.value = getUserErrorMessage(error);
    } finally {
      pendingReload = undefined;
    }
  })();
  return pendingReload;
}

function reloadDownloadTasks(): Promise<void> {
  if (pendingReload) {
    reloadQueued = true;
    return pendingReload;
  }
  if (pendingTasksReload) {
    tasksReloadQueued = true;
    return pendingTasksReload;
  }
  pendingTasksReload = (async () => {
    try {
      do {
        tasksReloadQueued = false;
        const tasks = await listDownloadTasks();
        applyDownloadTasks(tasks);
        tasksDirty = false;
        loadError.value = "";
      } while (tasksReloadQueued);
    } catch (error) {
      loadError.value = getUserErrorMessage(error);
    } finally {
      pendingTasksReload = undefined;
    }
  })();
  return pendingTasksReload;
}

function handleDownloadChanged(event: DownloadChangeEvent) {
  if (event.kind === "completed" || event.kind === "files") {
    void reloadDownloadData();
    return;
  }
  if (taskTrackingConsumers > 0) {
    void reloadDownloadTasks();
  } else {
    tasksDirty = true;
  }
}

export function useLocalDownloadLibrary(options: { trackTasks?: boolean } = {}) {
  const localLibrary = useLocalLibraryStore();
  const playbackCommands = usePlaybackCommands();
  const { songs: localSongs } = storeToRefs(localLibrary);

  const mergedLocalSongs = computed(() => {
    const seenPaths = new Set<string>();
    const seenFiles = new Set<string>();
    return [...localSongs.value, ...downloadedSongs.value].filter(song => {
      const path = song.filePath || `${song.source}:${song.id}`;
      const file = song.localFileKey;
      if (seenPaths.has(path) || (file && seenFiles.has(file))) return false;
      seenPaths.add(path);
      if (file) seenFiles.add(file);
      return true;
    });
  });

  const ongoingTasks = computed(() =>
    downloadTasks.value.filter(
      (task) => !["completed", "failed", "cancelled"].includes(task.status)
    )
  );

  const busy = computed(
    () =>
      Boolean(actionBusy.value) ||
      deleting.value ||
      repairing.value ||
      previewing.value ||
      deleteShown.value
  );

  const taskSearchTerms = computed(() =>
    Object.fromEntries(
      downloadFiles.value.map((file) => [
        file.taskId,
        [file.payload.name, file.payload.singer, file.payload.album]
          .filter(Boolean)
          .join(" "),
      ])
    )
  );

  const deleteCount = computed(
    () => (deletePreview.value?.count || 0) + scanDeleteTargets.value.length
  );

  const failedDeleteTargets = computed(
    () =>
      deleteResult.value?.items
        .filter(
          (item) =>
            ["failed", "occupied", "shared", "not-executed"].includes(
              item.status
            ) && Boolean(item.fileId || item.taskId)
        )
        .map((item) =>
          item.fileId ? { fileId: item.fileId } : { taskId: item.taskId }
        ) || []
  );

  const localStatusText = computed(() => {
    const status = localLibrary.status;
    if (status.scanning) return "正在扫描本地音乐…";
    if (status.lastError) return getUserErrorMessage(status.lastError);
    return `共 ${mergedLocalSongs.value.length} 首`;
  });

  async function refreshData(includeLocalScan: boolean) {
    if (refreshing.value || busy.value) return;
    refreshing.value = true;
    try {
      if (includeLocalScan) {
        await localLibrary.refresh();
      }
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      refreshing.value = false;
    }
  }

  async function runTaskAction(
    action: "pause" | "resume" | "cancel" | "retry",
    id: string
  ) {
    if (busy.value) return;
    actionBusy.value = id;
    try {
      const result = await {
        pause: pauseDownload,
        resume: resumeDownload,
        cancel: cancelDownload,
        retry: retryDownload,
      }[action](id);
      actionMessage.value = `${result.name || result.songId}：${
        { pause: "暂停", resume: "继续", cancel: "取消", retry: "重试" }[action]
      }请求已处理，当前状态以列表为准。`;
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      actionBusy.value = "";
    }
  }

  async function changeTaskDirectory(id: string) {
    if (busy.value) return;
    actionBusy.value = id;
    try {
      const result = await selectDownloadTaskDirectory(id);
      if (!result) return;
      actionMessage.value = `${result.name || result.songId}：下载目录已更新，进度从零开始，其他入队配置保留。任务保持暂停，点击“继续”重新下载。`;
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      actionBusy.value = "";
    }
  }

  function openDetail(target: DownloadFileTarget) {
    detailTarget.value = { ...target };
    detailShown.value = true;
  }

  async function locateDownloadTarget(target: DownloadFileTarget, hasFile: boolean) {
    try {
      if (hasFile) await revealDownloadFile(target);
      else await openDownloadDirectory(target);
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    }
  }

  function playDownloadedTask(task: DownloadTaskSnapshot) {
    const file = downloadFiles.value.find(
      (item) => item.fileId === task.fileId || item.taskId === task.taskId
    );
    const targetPath = file?.filePath || task.filePath;
    if (!targetPath) {
      window.$message.warning("音频文件不存在，无法播放");
      return;
    }
    const matched = downloadedSongs.value.find(
      (song) => song.filePath === targetPath || song.urlParam === targetPath
    );
    const durationMs =
      file && Number.isSafeInteger(file.durationMs) && file.durationMs > 0
        ? file.durationMs
        : undefined;
    const song: Song = matched || normalizeSong({
      ...(file?.payload || {}),
      id: targetPath,
      source: "local",
      urlParam: targetPath,
      filePath: targetPath,
      name: file?.payload?.name || task.name,
      singer: file?.payload?.singer || task.singer || "",
      album: file?.payload?.album || task.album || "",
      cover: file?.payload?.cover || task.cover || "",
      ...(durationMs ? { durationMs, duration: durationMs } : {}),
    });
    playbackCommands.playSingle(song);
  }

  async function repairSingleFile(target: DownloadFileTarget) {
    if (busy.value) return;
    repairing.value = true;
    try {
      const result = await repairDownloadFile(target);
      const failed = result.file?.metadataStatus === "failed";
      const text =
        result.file?.message ||
        (failed ? "修复未完成，请查看详情" : "信息补缺已完成");
      if (failed) window.$message.warning(text);
      else window.$message.success(text);
      actionMessage.value = `${result.task.name || result.task.songId}：${text}`;
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      repairing.value = false;
    }
  }

  async function repairBatchFiles(targets: DownloadFileTarget[]) {
    if (busy.value || !targets.length) return;
    repairing.value = true;
    try {
      const result = await repairDownloadFiles(targets);
      const summary = `修复信息完成：成功 ${result.repaired} 项，失败 ${result.failed} 项。`;
      actionMessage.value = summary;
      if (result.failed > 0) window.$message.warning(summary);
      else window.$message.success(summary);
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      repairing.value = false;
    }
  }

  async function prepareDelete(targets?: DownloadFileTarget[], all = false) {
    if (busy.value) return;
    previewing.value = true;
    try {
      const result = await previewDownloadDelete(
        all
          ? { all: true }
          : { targets: targets?.map((target) => ({ ...target })) }
      );
      if (!result.count) {
        window.$message.info("没有可清理的下载记录");
        return;
      }
      deletePreview.value = result;
      scanDeleteTargets.value = [];
      deleteAll.value = all;
      deleteShown.value = true;
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      previewing.value = false;
    }
  }

  async function prepareSongDelete(songs: Song[]) {
    if (busy.value || !songs.length) return;
    // 映射到 main 权威 fileId；纯扫描歌曲路径只作为现有可信索引的 lookup。
    const selected = songs.map((song) => ({ ...song }));
    const filesByPath = new Map(
      downloadFiles.value.map((file) => [file.filePath, file.fileId])
    );
    const fileIds = new Set<string>();
    const scanPaths = new Set<string>();
    for (const song of selected) {
      const path = song.filePath || song.urlParam;
      if (!path) {
        window.$message.warning("所选歌曲缺少可信本地索引");
        return;
      }
      const fileId = filesByPath.get(path);
      if (fileId) fileIds.add(fileId);
      else scanPaths.add(path);
    }
    previewing.value = true;
    try {
      const preview = fileIds.size
        ? await previewDownloadDelete({
            targets: [...fileIds].map((fileId) => ({ fileId })),
          })
        : null;
      deletePreview.value = preview;
      scanDeleteTargets.value = [...scanPaths];
      deleteAll.value = false;
      deleteShown.value = true;
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      previewing.value = false;
    }
  }

  async function retryUnfinishedDelete() {
    if (busy.value) return;
    const targets = failedDeleteTargets.value.map((target) => ({ ...target }));
    const paths = [...failedScanPaths.value];
    previewing.value = true;
    try {
      const preview = targets.length
        ? await previewDownloadDelete({ targets })
        : null;
      deletePreview.value = preview;
      scanDeleteTargets.value = paths;
      deleteAll.value = false;
      deleteShown.value = true;
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      previewing.value = false;
    }
  }

  async function confirmDelete(deleteFiles: boolean) {
    if (deleting.value) return;
    const previewId = deletePreview.value?.previewId;
    const scanPaths = [...scanDeleteTargets.value];
    deleting.value = true;
    const combined: DownloadDeleteResult = {
      recordsRemoved: 0,
      filesDeleted: 0,
      sharedSkipped: 0,
      occupied: 0,
      failed: 0,
      notExecuted: 0,
      items: [],
    };
    try {
      if (previewId) {
        Object.assign(
          combined,
          await deleteDownloads({
            previewId,
            deleteFiles,
            confirmed: deleteFiles,
          })
        );
      }
      const retainedScanPaths: string[] = [];
      for (const path of scanPaths) {
        try {
          const result = await localLibrary.removeSongFromList(
            path,
            deleteFiles
          );
          combined.recordsRemoved += Number(result.removed);
          combined.filesDeleted += Number(result.deleted);
          const status =
            result.status === "shared" ||
            result.status === "occupied" ||
            result.status === "failed" ||
            result.status === "not-executed"
              ? result.status
              : "removed";
          if (status === "shared") combined.sharedSkipped++;
          if (status === "occupied") combined.occupied++;
          if (status === "failed") combined.failed++;
          if (status === "not-executed") combined.notExecuted++;
          if (!result.removed) retainedScanPaths.push(path);
          combined.items.push({
            status,
            recordsRemoved: Number(result.removed),
            filesDeleted: Number(result.deleted),
            message: `${path}：${result.reason}`,
          });
        } catch (error) {
          retainedScanPaths.push(path);
          combined.failed++;
          combined.items.push({
            status: "failed",
            recordsRemoved: 0,
            filesDeleted: 0,
            message: `${path}：${getUserErrorMessage(error)}`,
          });
        }
      }
      failedScanPaths.value = retainedScanPaths;
      deleteResult.value = combined;
      deleteShown.value = false;
      deletePreview.value = null;
      scanDeleteTargets.value = [];
      await localLibrary.loadSongs();
      await pendingReload;
      await reloadDownloadData();
    } catch (error) {
      window.$message.error(getUserErrorMessage(error));
    } finally {
      deleting.value = false;
    }
  }

  function ensureLocalLibraryInit() {
    if (libraryInitialized) return;
    libraryInitialized = true;
    void localLibrary.init().catch((error) => {
      libraryInitialized = false;
      window.$message.error(getUserErrorMessage(error));
    });
  }

  onMounted(() => {
    ensureLocalLibraryInit();
    const wasIdle = activeConsumers === 0;
    activeConsumers++;
    if (options.trackTasks) {
      taskTrackingConsumers++;
    }
    if (wasIdle) {
      unsubscribeDownloadChanged = onDownloadChanged(handleDownloadChanged);
      void reloadDownloadData();
    } else if (options.trackTasks && tasksDirty) {
      tasksDirty = false;
      void reloadDownloadTasks();
    }
  });

  onUnmounted(() => {
    activeConsumers = Math.max(0, activeConsumers - 1);
    if (options.trackTasks) {
      taskTrackingConsumers = Math.max(0, taskTrackingConsumers - 1);
    }
    if (activeConsumers === 0) {
      unsubscribeDownloadChanged?.();
      unsubscribeDownloadChanged = null;
      tasksDirty = false;
    }
  });

  return {
    downloadTasks,
    downloadFiles,
    mergedLocalSongs,
    ongoingTasks,
    refreshing,
    busy,
    loadError,
    actionMessage,
    deleteResult,
    deleteShown,
    deleting,
    deleteAll,
    deleteCount,
    detailShown,
    detailTarget,
    failedDeleteTargets,
    failedScanPaths,
    taskSearchTerms,
    localStatusText,
    refreshData,
    reloadDownloadData,
    runTaskAction,
    changeTaskDirectory,
    openDetail,
    locateDownloadTarget,
    playDownloadedTask,
    repairSingleFile,
    repairBatchFiles,
    prepareDelete,
    prepareSongDelete,
    retryUnfinishedDelete,
    confirmDelete,
  };
}
