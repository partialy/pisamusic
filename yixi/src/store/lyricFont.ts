import { defineStore } from "pinia";
import { ref } from "vue";
import electronAPI, { cloneForIpc } from "@/utils/electron";
import type {
  InstalledLyricFontRecord,
  LyricFontStateSnapshot,
  RemoteLyricFontItem,
} from "@/types/lyricFont";

export const useLyricFontStore = defineStore("lyricFont", () => {
  const activeFontId = ref("");
  const activeFontName = ref("系统默认");
  const activeFontFamily = ref("");
  const installed = ref<InstalledLyricFontRecord[]>([]);
  const remote = ref<RemoteLyricFontItem[]>([]);
  const downloadProgress = ref<Record<string, number>>({});
  const isRefreshing = ref(false);
  const error = ref("");
  const initialized = ref(false);

  let loadedVersion = -1;
  let unsubChanged: (() => void) | null = null;
  let unsubProgress: (() => void) | null = null;

  function applySnapshot(snapshot: LyricFontStateSnapshot) {
    activeFontId.value = snapshot.activeFontId || "";
    installed.value = snapshot.installed || [];
    remote.value = snapshot.remote || [];
    if (!activeFontId.value) {
      activeFontName.value = "系统默认";
    } else {
      const rec = installed.value.find((i) => i.id === activeFontId.value);
      activeFontName.value = rec?.name || activeFontId.value;
    }
  }

  async function syncActiveFontFace() {
    const api = electronAPI;
    if (!api?.lyricFontReadActiveBinary) return;
    try {
      const payload = await api.lyricFontReadActiveBinary();
      if (payload.version === loadedVersion) return;
      loadedVersion = payload.version;
      activeFontName.value = payload.displayName || "系统默认";
      if (!payload.fontId || !payload.regularBytes || payload.regularBytes.byteLength === 0) {
        activeFontFamily.value = "";
        return;
      }
      const family = `PmLyricFont_${payload.fontId.replace(/[^a-zA-Z0-9_-]/g, "_")}_${payload.version}`;
      const regBuffer = payload.regularBytes.buffer.slice(
        payload.regularBytes.byteOffset,
        payload.regularBytes.byteOffset + payload.regularBytes.byteLength
      ) as ArrayBuffer;
      const regFace = new FontFace(family, regBuffer, { weight: "400" });
      await regFace.load();
      document.fonts.add(regFace);

      if (payload.boldBytes && payload.boldBytes.byteLength > 0) {
        const boldBuffer = payload.boldBytes.buffer.slice(
          payload.boldBytes.byteOffset,
          payload.boldBytes.byteOffset + payload.boldBytes.byteLength
        ) as ArrayBuffer;
        const boldFace = new FontFace(family, boldBuffer, { weight: "700" });
        await boldFace.load();
        document.fonts.add(boldFace);
      }
      activeFontFamily.value = family;
    } catch (e) {
      activeFontFamily.value = "";
      error.value = e instanceof Error ? e.message : "加载歌词字体失败";
    }
  }

  async function init() {
    if (initialized.value) return;
    const api = electronAPI;
    if (!api?.lyricFontGetState) return;
    initialized.value = true;
    try {
      const snapshot = await api.lyricFontGetState();
      applySnapshot(snapshot);
      await syncActiveFontFace();
    } catch (e) {
      error.value = e instanceof Error ? e.message : "初始化歌词字体失败";
    }
    unsubChanged?.();
    unsubChanged = api.onLyricFontChanged((snapshot) => {
      applySnapshot(snapshot);
      void syncActiveFontFace();
    });
    unsubProgress?.();
    unsubProgress = api.onLyricFontDownloadProgress(({ fontId, progress }) => {
      if (progress >= 100) {
        const next = { ...downloadProgress.value };
        delete next[fontId];
        downloadProgress.value = next;
      } else {
        downloadProgress.value = { ...downloadProgress.value, [fontId]: progress };
      }
    });
  }

  async function refreshCatalog() {
    const api = electronAPI;
    if (!api?.lyricFontRefreshCatalog) return;
    isRefreshing.value = true;
    error.value = "";
    try {
      const snapshot = await api.lyricFontRefreshCatalog();
      applySnapshot(snapshot);
    } catch (e) {
      error.value = e instanceof Error ? e.message : "获取在线字体列表失败";
    } finally {
      isRefreshing.value = false;
    }
  }

  async function downloadFont(item: RemoteLyricFontItem) {
    const api = electronAPI;
    if (!api?.lyricFontDownload) return;
    error.value = "";
    downloadProgress.value = { ...downloadProgress.value, [item.id]: 0 };
    try {
      const snapshot = await api.lyricFontDownload(cloneForIpc(item));
      applySnapshot(snapshot);
    } catch (e) {
      error.value = e instanceof Error ? e.message : "下载字体失败";
      throw e;
    } finally {
      const next = { ...downloadProgress.value };
      delete next[item.id];
      downloadProgress.value = next;
    }
  }

  async function importLocalFont(): Promise<{
    canceled: boolean;
    record?: InstalledLyricFontRecord;
  }> {
    const api = electronAPI;
    if (!api?.lyricFontImportLocal) return { canceled: true };
    error.value = "";
    const result = await api.lyricFontImportLocal();
    applySnapshot(result.state);
    if (!result.canceled) {
      await syncActiveFontFace();
    }
    return result;
  }

  async function selectFont(fontId: string) {
    const api = electronAPI;
    if (!api?.lyricFontSelect) return;
    error.value = "";
    const snapshot = await api.lyricFontSelect(fontId);
    applySnapshot(snapshot);
    await syncActiveFontFace();
  }

  async function deleteFont(fontId: string) {
    const api = electronAPI;
    if (!api?.lyricFontDelete) return;
    error.value = "";
    const snapshot = await api.lyricFontDelete(fontId);
    applySnapshot(snapshot);
    await syncActiveFontFace();
  }

  return {
    activeFontId,
    activeFontName,
    activeFontFamily,
    installed,
    remote,
    downloadProgress,
    isRefreshing,
    error,
    initialized,
    init,
    refreshCatalog,
    downloadFont,
    importLocalFont,
    selectFont,
    deleteFont,
  };
});
