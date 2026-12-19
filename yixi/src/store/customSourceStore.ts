import { defineStore } from "pinia";
import { computed, ref } from "vue";
import { reportError } from "@/utils/errorReporter";
import {
  formatCustomSourceError,
  type ActiveCustomSourcePreview,
  type CustomSourceCapability,
  type CustomSourceMode,
  type CustomSourcePreviewIntent,
  type CustomSourceRecord,
  type CustomSourceRegistry,
  type CustomSourceTestResult,
} from "@/types/customSource";

function createDefaultRegistry(): CustomSourceRegistry {
  return {
    schemaVersion: 1,
    enabled: false,
    playbackMode: "custom_first",
    revision: 0,
    scripts: [],
  };
}

export const useCustomSourceStore = defineStore("customSource", () => {
  const registry = ref<CustomSourceRegistry>(createDefaultRegistry());
  const loading = ref(false);
  const initialized = ref(false);
  const loadError = ref("");
  const savingConfig = ref(false);
  const reordering = ref(false);
  const previewLoading = ref(false);
  const confirming = ref(false);
  const activePreview = ref<ActiveCustomSourcePreview | null>(null);
  const busyScripts = ref<Record<string, string>>({});
  const testResults = ref<Record<string, CustomSourceTestResult>>({});

  let loadGeneration = 0;
  let subscriberCount = 0;
  let unsubscribeChanged: (() => void) | null = null;

  const scripts = computed(() =>
    [...registry.value.scripts].sort((a, b) => a.priority - b.priority)
  );
  const enabledCount = computed(() => registry.value.scripts.filter((item) => item.enabled).length);
  const isBusy = computed(
    () =>
      savingConfig.value ||
      reordering.value ||
      previewLoading.value ||
      confirming.value ||
      Object.keys(busyScripts.value).length > 0
  );

  function setScriptBusy(id: string, action: string | null) {
    const next = { ...busyScripts.value };
    if (action) next[id] = action;
    else delete next[id];
    busyScripts.value = next;
  }

  function isScriptBusy(id: string): boolean {
    return Boolean(busyScripts.value[id]);
  }

  function getScriptBusyAction(id: string): string {
    return busyScripts.value[id] ?? "";
  }

  function getTestResult(record: CustomSourceRecord): CustomSourceTestResult | null {
    return testResults.value[`${record.id}:${record.sha256}`] ?? null;
  }

  function findScript(id: string): CustomSourceRecord | null {
    return registry.value.scripts.find((item) => item.id === id) ?? null;
  }

  function applyRegistry(next: CustomSourceRegistry) {
    if (initialized.value && next.revision < registry.value.revision) return;
    registry.value = {
      ...next,
      scripts: [...next.scripts].sort((a, b) => a.priority - b.priority),
    };
    initialized.value = true;
    loadError.value = "";
  }

  async function load(silent = false): Promise<boolean> {
    const gen = ++loadGeneration;
    if (!silent) loading.value = true;
    try {
      const snapshot = await window.electronAPI.customSourceList();
      if (gen !== loadGeneration) return false;
      applyRegistry(snapshot);
      return true;
    } catch (error) {
      if (gen !== loadGeneration) return false;
      reportError(error);
      loadError.value = formatCustomSourceError(error);
      return false;
    } finally {
      if (gen === loadGeneration) loading.value = false;
    }
  }

  function subscribe(): () => void {
    subscriberCount += 1;
    if (!unsubscribeChanged && typeof window.electronAPI?.onCustomSourceChanged === "function") {
      unsubscribeChanged = window.electronAPI.onCustomSourceChanged((revision) => {
        if (revision !== registry.value.revision) {
          void load(true);
        }
      });
    }
    let released = false;
    return () => {
      if (released) return;
      released = true;
      subscriberCount = Math.max(0, subscriberCount - 1);
      if (subscriberCount === 0 && unsubscribeChanged) {
        unsubscribeChanged();
        unsubscribeChanged = null;
      }
    };
  }

  async function configure(enabled: boolean, mode: CustomSourceMode, downloadMode?:CustomSourceMode): Promise<boolean> {
    if (savingConfig.value) return false;
    savingConfig.value = true;
    try {
      const next = downloadMode===undefined ? await window.electronAPI.customSourceConfigure(enabled, mode) : await window.electronAPI.customSourceConfigureDownload(downloadMode);
      applyRegistry(next);
      return true;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return false;
    } finally {
      savingConfig.value = false;
    }
  }

  async function setEnabled(id: string, enabled: boolean): Promise<boolean> {
    if (isScriptBusy(id)) return false;
    setScriptBusy(id, "toggle");
    try {
      const next = await window.electronAPI.customSourceSetEnabled(id, enabled);
      applyRegistry(next);
      return true;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return false;
    } finally {
      setScriptBusy(id, null);
    }
  }

  async function reorder(ids: string[]): Promise<boolean> {
    if (reordering.value) return false;
    const currentIds = scripts.value.map((item) => item.id);
    if (ids.length !== currentIds.length || ids.every((id, index) => id === currentIds[index])) {
      return true;
    }
    reordering.value = true;
    try {
      const next = await window.electronAPI.customSourceReorder([...ids]);
      applyRegistry(next);
      return true;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      void load(true);
      return false;
    } finally {
      reordering.value = false;
    }
  }

  async function cancelActivePreview(): Promise<void> {
    const current = activePreview.value;
    activePreview.value = null;
    if (!current) return;
    try {
      await window.electronAPI.customSourceCancel(current.preview.token);
    } catch (error) {
      reportError(error);
    }
  }

  async function startPreview(
    intent: CustomSourcePreviewIntent,
    runner: () => Promise<ActiveCustomSourcePreview["preview"] | null>,
    meta?: { targetId?: string; targetName?: string; sourceUrl?: string }
  ): Promise<ActiveCustomSourcePreview | null> {
    if (previewLoading.value || confirming.value) return null;
    await cancelActivePreview();
    previewLoading.value = true;
    try {
      const preview = await runner();
      if (!preview) return null;
      const entry: ActiveCustomSourcePreview = {
        preview,
        intent,
        targetId: meta?.targetId,
        targetName: meta?.targetName,
        sourceUrl: meta?.sourceUrl,
      };
      activePreview.value = entry;
      return entry;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return null;
    } finally {
      previewLoading.value = false;
    }
  }

  async function previewFile(updateTarget?: CustomSourceRecord | null) {
    return startPreview(
      updateTarget ? "update_file" : "import_file",
      () => window.electronAPI.customSourcePreviewFile(updateTarget?.id),
      updateTarget ? { targetId: updateTarget.id, targetName: updateTarget.name } : undefined
    );
  }

  async function previewUrl(url: string, updateTarget?: CustomSourceRecord | null) {
    const trimmed = url.trim();
    return startPreview(
      updateTarget ? "update_url" : "import_url",
      () => window.electronAPI.customSourcePreviewUrl(trimmed, updateTarget?.id),
      {
        targetId: updateTarget?.id,
        targetName: updateTarget?.name,
        sourceUrl: trimmed,
      }
    );
  }

  async function checkUpdate(target: CustomSourceRecord) {
    return startPreview(
      "check_update",
      () => window.electronAPI.customSourceCheckUpdate(target.id),
      {
        targetId: target.id,
        targetName: target.name,
        sourceUrl: target.importUrl,
      }
    );
  }

  async function previewRollback(target: CustomSourceRecord) {
    return startPreview(
      "rollback",
      () => window.electronAPI.customSourcePreviewRollback(target.id),
      {
        targetId: target.id,
        targetName: target.name,
      }
    );
  }

  async function confirmActivePreview(): Promise<CustomSourceRecord | null> {
    const current = activePreview.value;
    if (!current || confirming.value) return null;
    confirming.value = true;
    try {
      const record = await window.electronAPI.customSourceConfirm(current.preview.token);
      activePreview.value = null;
      await load(true);
      return record;
    } catch (error) {
      reportError(error);
      activePreview.value = null;
      window.$message?.error(formatCustomSourceError(error));
      return null;
    } finally {
      confirming.value = false;
    }
  }

  async function testSource(record: CustomSourceRecord): Promise<CustomSourceTestResult | null> {
    if (isScriptBusy(record.id)) return null;
    setScriptBusy(record.id, "test");
    const key = `${record.id}:${record.sha256}`;
    try {
      const capabilities: CustomSourceCapability[] = await window.electronAPI.customSourceTest(record.id);
      const summary: CustomSourceTestResult = {
        ok: true,
        capabilities,
        message: "隔离初始化与能力校验通过（仅验证脚本加载与声明能力，不代表真实歌曲播放成功）",
        testedAt: Date.now(),
      };
      testResults.value = { ...testResults.value, [key]: summary };
      return summary;
    } catch (error) {
      reportError(error);
      const message = formatCustomSourceError(error);
      const summary: CustomSourceTestResult = {
        ok: false,
        capabilities: [],
        message,
        testedAt: Date.now(),
      };
      testResults.value = { ...testResults.value, [key]: summary };
      return summary;
    } finally {
      setScriptBusy(record.id, null);
    }
  }

  async function readCode(id: string): Promise<string | null> {
    if (isScriptBusy(id)) return null;
    setScriptBusy(id, "code");
    try {
      return await window.electronAPI.customSourceReadCode(id);
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return null;
    } finally {
      setScriptBusy(id, null);
    }
  }

  async function exportSource(id: string): Promise<boolean> {
    if (isScriptBusy(id)) return false;
    setScriptBusy(id, "export");
    try {
      const saved = await window.electronAPI.customSourceExport(id);
      if (saved) window.$message?.success("脚本已导出");
      return saved;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return false;
    } finally {
      setScriptBusy(id, null);
    }
  }

  async function deleteSource(id: string): Promise<boolean> {
    if (isScriptBusy(id)) return false;
    setScriptBusy(id, "delete");
    try {
      const next = await window.electronAPI.customSourceDelete(id);
      applyRegistry(next);
      window.$message?.success("已删除自定义音源");
      return true;
    } catch (error) {
      reportError(error);
      window.$message?.error(formatCustomSourceError(error));
      return false;
    } finally {
      setScriptBusy(id, null);
    }
  }

  return {
    registry,
    scripts,
    enabledCount,
    loading,
    initialized,
    loadError,
    savingConfig,
    reordering,
    previewLoading,
    confirming,
    activePreview,
    isBusy,
    isScriptBusy,
    getScriptBusyAction,
    getTestResult,
    findScript,
    load,
    subscribe,
    configure,
    setEnabled,
    reorder,
    previewFile,
    previewUrl,
    checkUpdate,
    previewRollback,
    confirmActivePreview,
    cancelActivePreview,
    testSource,
    readCode,
    exportSource,
    deleteSource,
  };
});
