import { ref } from "vue";
import electronAPI from "./electron";
import { message } from "./pure/message";
import { getUserErrorMessage, UNKNOWN_ERROR_MESSAGE } from "./userErrorMessage";

type UpdaterState = Awaited<ReturnType<ElectronIpc["getUpdaterState"]>>;
export type UpdateDownloadRoute = "primary" | "backup";

export const updateDownloadPending = ref(false);
export const updateDownloadRoute = ref<UpdateDownloadRoute | null>(null);

let progressMessage: ReturnType<typeof message.loading> | null = null;
let lastPercent = -1;
let lastRoute: UpdateDownloadRoute | null = null;
let activeRequestToken = 0;

function formatDownloadingText(route: UpdateDownloadRoute | null, percent: number) {
  const prefix = route === "backup" ? "正在加速下载中" : "正在下载中";
  return `${prefix} ${percent}%`;
}

function showOrUpdateLoadingMessage(text: string) {
  if (progressMessage) {
    progressMessage.update(text, "loading");
  } else {
    progressMessage = message.loading(text);
  }
}

function finishDownloadMessage(text: string, type: "success" | "error") {
  if (progressMessage) {
    progressMessage.update(text, type);
  } else if (type === "success") {
    message.success(text);
  } else {
    message.error(text);
  }
  progressMessage = null;
  lastPercent = -1;
  lastRoute = null;
}

function downloadErrorText(error: unknown) {
  const text = getUserErrorMessage(error);
  return text === UNKNOWN_ERROR_MESSAGE ? "更新下载失败" : text;
}

export function syncUpdateDownloadMessage(state: UpdaterState) {
  if (state.status === "downloading") {
    const route: UpdateDownloadRoute = state.downloadRoute ?? updateDownloadRoute.value ?? "primary";
    const rawPercent = Math.min(100, Math.max(0, Math.round(state.progress?.percent ?? 0)));
    if (route !== lastRoute) {
      lastRoute = route;
      lastPercent = -1;
    }
    const percent = lastPercent >= 0 ? Math.max(lastPercent, rawPercent) : rawPercent;
    if (percent === lastPercent && progressMessage) return;
    lastPercent = percent;
    showOrUpdateLoadingMessage(formatDownloadingText(route, percent));
  } else if (state.status === "downloaded") {
    finishDownloadMessage("更新下载完成", "success");
  } else if (state.status === "error") {
    if (progressMessage || updateDownloadPending.value) {
      finishDownloadMessage(downloadErrorText(state.error), "error");
    }
  }
}

export async function requestUpdateDownload(
  options?: { route?: UpdateDownloadRoute },
): Promise<UpdaterState | undefined> {
  const route: UpdateDownloadRoute = options?.route === "backup" ? "backup" : "primary";

  if (route === "primary" && updateDownloadPending.value) return;
  if (route === "backup" && updateDownloadPending.value && updateDownloadRoute.value === "backup") {
    return;
  }

  const token = ++activeRequestToken;
  updateDownloadPending.value = true;
  updateDownloadRoute.value = route;
  lastRoute = route;
  lastPercent = 0;
  // 点击后立即展示 0% 下载进度，不等首个 download-progress 事件
  showOrUpdateLoadingMessage(formatDownloadingText(route, 0));

  try {
    const state = await electronAPI.downloadUpdate({ route });
    if (token !== activeRequestToken) {
      return state;
    }
    syncUpdateDownloadMessage(state);
    return state;
  } catch (error) {
    if (token === activeRequestToken) {
      finishDownloadMessage(downloadErrorText(error), "error");
    }
  } finally {
    if (token === activeRequestToken) {
      if (progressMessage) {
        progressMessage.close();
        progressMessage = null;
      }
      lastPercent = -1;
      lastRoute = null;
      updateDownloadPending.value = false;
      updateDownloadRoute.value = null;
    }
  }
}

/**
 * 触发加速下载：若主线路正在下载中，先弹出确认框，确认后取消原任务并切至代理加速下载。
 */
export function requestBackupUpdateDownload(
  options?: {
    onStart?: () => void;
    onFinished?: (state: UpdaterState | undefined) => void;
  },
): Promise<UpdaterState | undefined> {
  if (updateDownloadPending.value && updateDownloadRoute.value === "backup") {
    return Promise.resolve(undefined);
  }
  const run = async () => {
    options?.onStart?.();
    const state = await requestUpdateDownload({ route: "backup" });
    options?.onFinished?.(state);
    return state;
  };
  if (updateDownloadPending.value && updateDownloadRoute.value === "primary" && window.$dialog) {
    return new Promise((resolve) => {
      window.$dialog.warning({
        title: "加速下载",
        content: "是否取消当前任务，使用代理加速下载？",
        positiveText: "确定",
        negativeText: "取消",
        onPositiveClick: () => {
          void run().then(resolve);
        },
        onNegativeClick: () => resolve(undefined),
        onClose: () => resolve(undefined),
      });
    });
  }
  return run();
}
