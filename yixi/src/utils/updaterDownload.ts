import { ref } from "vue";
import electronAPI from "./electron";
import { message } from "./pure/message";
import { getUserErrorMessage, UNKNOWN_ERROR_MESSAGE } from "./userErrorMessage";

type UpdaterState = Awaited<ReturnType<ElectronIpc["getUpdaterState"]>>;

export const updateDownloadPending = ref(false);
let progressMessage: ReturnType<typeof message.loading> | null = null;
let lastPercent = -1;

function finishDownloadMessage(text: string, type: "success" | "error") {
  progressMessage?.update(text, type);
  progressMessage = null;
  lastPercent = -1;
}

function downloadErrorText(error: unknown) {
  const text = getUserErrorMessage(error);
  return text === UNKNOWN_ERROR_MESSAGE ? "更新下载失败" : text;
}

export function syncUpdateDownloadMessage(state: UpdaterState) {
  if (state.status === "downloading") {
    const percent = Math.round(state.progress?.percent ?? 0);
    if (percent === lastPercent) return;
    lastPercent = percent;
    const text = `更新下载中 ${percent}%`;
    if (progressMessage) {
      progressMessage.update(text);
    } else {
      progressMessage = message.loading(text);
    }
  } else if (state.status === "downloaded") {
    finishDownloadMessage("更新下载完成", "success");
  } else if (state.status === "error") {
    finishDownloadMessage(downloadErrorText(state.error), "error");
  }
}

export async function requestUpdateDownload() {
  if (updateDownloadPending.value) return;

  updateDownloadPending.value = true;
  progressMessage = message.loading("正在获取数据....");
  try {
    const state = await electronAPI.downloadUpdate();
    syncUpdateDownloadMessage(state);
    return state;
  } catch (error) {
    finishDownloadMessage(downloadErrorText(error), "error");
  } finally {
    progressMessage?.close();
    progressMessage = null;
    lastPercent = -1;
    updateDownloadPending.value = false;
  }
}
