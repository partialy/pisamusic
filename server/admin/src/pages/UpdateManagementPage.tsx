import { useCallback, useEffect, useRef, useState } from "react";
import { Modal, message } from "antd";
import type {
  DesktopUpdateAssetInfo,
  DesktopUpdateAssetType,
  ReleasePlatform,
  SaveUpdateDownloadProxyPayload,
  UpdateDownloadProxyConfig,
  UpdateFormDraft,
  UpdateHistoryDeletionPreview,
  UpdateHistoryItem,
  PendingUpdateIcon,
  UpdatePreviewItem,
} from "../types/config";
import { getCurrentPlus8Time } from "../utils/date";
import { DEFAULT_UPDATE_APP_NAME, draftToPayload, historyItemToDraft } from "../utils/updatePayload";
import {
  formatReleaseFileSize,
  getMissingDesktopSlotLabels,
  matchReleasePackageFiles,
  RELEASE_PLATFORM_LABELS,
  SINGLE_RELEASE_PACKAGE_EXTENSIONS,
  matchDesktopReleaseFiles,
  normalizeReleaseVersionWithV,
  parseLatestYmlVersion,
  stripVersionPrefix,
  suggestNextVersion,
  supportsMinimumReleaseVersion,
  type DesktopStagedFiles,
} from "../utils/releaseFormHelpers";
import {
  deleteReleasePackage,
  deleteUpdateHistory,
  exportUpdateHistory,
  fetchDesktopUpdateAssets,
  fetchUpdateDownloadProxyConfig,
  fetchUpdateHistoryDeletePreview,
  fetchUpdateHistoryPage,
  saveUpdateDownloadProxyConfig,
} from "../api/client";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useReleasePublishQueue, type ReleasePublishMediaInput, type ReleasePreviewSlot } from "../state/ReleasePublishQueueContext";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import UpdateTab, { type UpdateHistoryPlatformFilter } from "../components/tabs/UpdateTab";
import UpdateModal from "../components/modals/UpdateModal";
import UpdateDownloadProxyModal from "../components/modals/UpdateDownloadProxyModal";
import UpdateHistoryDeletePreviewModal from "../components/modals/UpdateHistoryDeletePreviewModal";

function mapAssetsByType(
  assets: DesktopUpdateAssetInfo[],
): Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>> {
  const result: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>> = {};
  for (const asset of assets) {
    if (asset.status !== "uploaded") continue;
    if (!result[asset.fileType]) {
      result[asset.fileType] = asset;
    }
  }
  return result;
}

const ROUTE_KEY = "update";

type Editor = {
  id: symbol;
  draft: UpdateFormDraft;
  initial: UpdateFormDraft;
  step: 0 | 1;
  historyId?: string;
  isCurrent?: boolean;
  versionEdited?: boolean;
  packageFile?: File;
  desktopFiles: DesktopStagedFiles;
  existingAssets: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>>;
  pendingIcon?: PendingUpdateIcon | null;
  previewItems: UpdatePreviewItem[];
  loadingAssets?: boolean;
  assetsError?: string;
  readingVersion?: boolean;
};

type Workspace = {
  view: { offset: number; limit: number; platform: UpdateHistoryPlatformFilter };
  editor?: Editor;
};

const MAX_UPDATE_PREVIEWS = 12;
const UPDATE_MEDIA_TYPES = new Set(["image/png", "image/jpeg", "image/webp"]);
const MAX_UPDATE_MEDIA_SOURCE_BYTES = 32 * 1024 * 1024;

function hasChanges(editor?: Editor) {
  return Boolean(editor && (
    editor.packageFile || editor.pendingIcon || editor.previewItems.some(item => item.kind === "pending")
    || Object.values(editor.desktopFiles).some(Boolean)
    || JSON.stringify(editor.draft) !== JSON.stringify(editor.initial)
  ));
}

function releaseMedium(item: UpdatePreviewItem | PendingUpdateIcon | null | undefined) {
  if (item && "previewUrl" in item) URL.revokeObjectURL(item.previewUrl);
}

function releaseEditorMedia(editor?: Editor) {
  if (!editor) return;
  releaseMedium(editor.pendingIcon);
  for (const item of editor.previewItems) releaseMedium(item);
}

function applyPreviewItems(editor: Editor, previewItems: UpdatePreviewItem[]): Editor {
  return {
    ...editor,
    previewItems,
    draft: {
      ...editor.draft,
      previewImages: previewItems.flatMap(item => item.kind === "uploaded" ? [item.url] : []),
    },
  };
}

export default function UpdateManagementPage() {
  const [modal, modalHolder] = Modal.useModal();
  const { themeColor, registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { appConfigServer, refreshRemote } = useAdminConfigWorkspace();
  const { tasks, stats, completedRevision, openQueueModal, enqueuePublish } = useReleasePublishQueue();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>(ROUTE_KEY, {
    view: { offset: 0, limit: 15, platform: "all" },
  });
  const { editor, view } = snapshot;
  const { offset, limit, platform } = view;

  const [historyItems, setHistoryItems] = useState<UpdateHistoryItem[]>([]);
  const [historyTotal, setHistoryTotal] = useState(0);
  const [historyLoading, setHistoryLoading] = useState(true);
  const [historyError, setHistoryError] = useState<string>();
  const [exporting, setExporting] = useState(false);
  const [deletingPackageHistoryId, setDeletingPackageHistoryId] = useState<string | null>(null);
  const [deletingHistoryId, setDeletingHistoryId] = useState<string | null>(null);
  const [updateHistoryDeletePreview, setUpdateHistoryDeletePreview] =
    useState<UpdateHistoryDeletionPreview | null>(null);
  const [proxyModalOpen, setProxyModalOpen] = useState(false);
  const [proxyConfig, setProxyConfig] = useState<UpdateDownloadProxyConfig | null>(null);
  const [proxyLoading, setProxyLoading] = useState(false);
  const [proxySaving, setProxySaving] = useState(false);
  const [proxyError, setProxyError] = useState<string>();
  const historyRequest = useRef(0);

  const loadProxyConfig = useCallback(async (silent = false) => {
    if (!silent) setProxyLoading(true);
    setProxyError(undefined);
    try {
      const cfg = await fetchUpdateDownloadProxyConfig();
      setProxyConfig(cfg);
    } catch (error) {
      if (!silent) {
        setProxyError(error instanceof Error ? error.message : "读取加速代理配置失败");
      }
    } finally {
      if (!silent) setProxyLoading(false);
    }
  }, []);

  const setEditor = useCallback((next?: Editor) => {
    if (update({ editor: next })) setTabDirty(ROUTE_KEY, hasChanges(next));
  }, [update, setTabDirty]);

  const loadHistoryPage = useCallback(async () => {
    const target = read().view;
    const request = ++historyRequest.current;
    setHistoryLoading(true);
    setHistoryError(undefined);
    try {
      const res = await fetchUpdateHistoryPage(target);
      if (request !== historyRequest.current || read().view !== target) return;
      setHistoryItems(res.list);
      setHistoryTotal(res.total);
    } catch (error) {
      if (request === historyRequest.current && read().view === target) {
        setHistoryItems([]);
        setHistoryTotal(0);
        setHistoryError(error instanceof Error ? error.message : "加载版本发布历史失败");
      }
    } finally {
      if (request === historyRequest.current) setHistoryLoading(false);
    }
  }, [read]);

  const refresh = useCallback(async () => {
    releaseEditorMedia(read().editor);
    setEditor();
    await Promise.all([refreshRemote(), loadHistoryPage(), loadProxyConfig(true)]);
  }, [loadHistoryPage, loadProxyConfig, read, refreshRemote, setEditor]);

  useEffect(() => {
    void loadProxyConfig(true);
  }, [loadProxyConfig]);

  useEffect(() => {
    void loadHistoryPage();
    return () => { historyRequest.current += 1; };
  }, [view, completedRevision, loadHistoryPage]);

  useEffect(() => {
    registerPageActions({ refresh });
    return () => registerPageActions(null);
  }, [refresh, registerPageActions]);

  const isCurrentReleaseHistory = useCallback(
    (item: UpdateHistoryItem) => {
      if (typeof item.isCurrent === "boolean") return item.isCurrent;
      const current = appConfigServer.releases[item.platform];
      return (
        current.latestVersion === item.version &&
        current.updateTime === item.updateTime &&
        current.forceUpdate === item.forceUpdate &&
        (!supportsMinimumReleaseVersion(item.platform) ||
          (current.minSupportedVersion ?? (current.forceUpdate ? current.latestVersion : null)) ===
          (item.minSupportedVersion ?? (item.forceUpdate ? item.version : null))) &&
        current.downloadUrl === item.downloadUrl &&
        current.officialUrl === item.officialUrl &&
        current.updateContent === item.updateContent
      );
    },
    [appConfigServer.releases],
  );

  function discardEditor() {
    releaseEditorMedia(read().editor);
    setEditor();
  }

  function closeEditor() {
    if (!hasChanges(read().editor)) {
      discardEditor();
      return;
    }
    modal.confirm({
      title: "放弃版本发布草稿？",
      content: "表单修改和已选择的文件将被清除。",
      okText: "放弃草稿",
      cancelText: "继续编辑",
      autoFocusButton: "cancel",
      onOk: discardEditor,
    });
  }

  function openEditor(item?: UpdateHistoryItem) {
    if (read().editor) return;
    const isCurrent = item && isCurrentReleaseHistory(item);
    const draft: UpdateFormDraft = item ? historyItemToDraft(item) : {
      platform: "android",
      version: suggestNextVersion("android", appConfigServer, historyItems),
      updateTime: getCurrentPlus8Time(),
      forceUpdate: false,
      downloadUrl: "",
      officialUrl: "https://pisamusic.partialy.cn",
      updateContent: "",
      appName: DEFAULT_UPDATE_APP_NAME,
      appIconUrl: "",
      previewImages: [],
      skipButtonText: "",
      skipButtonColor: "",
      updateButtonText: "",
      updateButtonColor: "",
      backupButtonText: "",
      backupButtonColor: "",
      platformLabel: "Android",
      fileSizeText: "",
      available: true,
    };
    if (item && isCurrent) draft.available = appConfigServer.releases[item.platform]?.available ?? draft.available;
    if (item?.releaseFile?.fileSize) draft.fileSizeText = formatReleaseFileSize(item.releaseFile.fileSize);
    const next: Editor = {
      id: Symbol(),
      initial: draft,
      draft,
      step: 0,
      historyId: item?.id,
      isCurrent,
      desktopFiles: {},
      existingAssets: {},
      pendingIcon: null,
      previewItems: draft.previewImages.map((url, index) => ({
        kind: "uploaded", key: `url:${index}:${url}`, url,
      })),
    };
    setEditor(next);
    if (item?.platform === "desktop" && item.version) void loadAssets();
  }

  async function loadAssets() {
    const current = read().editor;
    if (!current?.historyId || current.loadingAssets || !current.initial.version) return;
    setEditor({ ...current, loadingAssets: true, assetsError: undefined });
    try {
      const assets = await fetchDesktopUpdateAssets(current.initial.version);
      const latest = read().editor;
      if (latest?.id === current.id) {
        setEditor({ ...latest, existingAssets: mapAssetsByType(assets), loadingAssets: false });
      }
    } catch {
      const latest = read().editor;
      if (latest?.id === current.id) {
        setEditor({ ...latest, loadingAssets: false, assetsError: "无法读取原有 PC 文件" });
      }
    }
  }

  function handleDraftChange(draft: UpdateFormDraft) {
    const current = read().editor;
    if (!current) return;
    setEditor({ ...current, draft, versionEdited: current.versionEdited || draft.version !== current.draft.version });
  }

  function handlePlatformChange(nextPlatform: ReleasePlatform) {
    const current = read().editor;
    if (!current || current.historyId || current.draft.platform === nextPlatform) return;
    setEditor({
      ...current,
      packageFile: undefined,
      desktopFiles: {},
      readingVersion: false,
      draft: {
        ...current.draft,
        platform: nextPlatform,
        minSupportedVersion: undefined,
        version: current.versionEdited ? current.draft.version : suggestNextVersion(nextPlatform, appConfigServer, historyItems),
        platformLabel: RELEASE_PLATFORM_LABELS[nextPlatform],
        available: nextPlatform !== "desktop" || current.draft.available,
        downloadUrl: "",
        fileSizeText: "",
        releaseFileId: undefined,
      },
    });
  }

  async function handleSelectFiles(files: File[]) {
    const current = read().editor;
    if (!current || !files.length) return;
    if (current.draft.platform !== "desktop") {
      const { file, ignoredCount } = matchReleasePackageFiles(current.draft.platform, files);
      if (!file) {
        void message.error(`请选择 ${SINGLE_RELEASE_PACKAGE_EXTENSIONS[current.draft.platform].join("、")} 安装包`);
        return;
      }
      setEditor({
        ...current,
        packageFile: file,
        draft: { ...current.draft, fileSizeText: formatReleaseFileSize(file.size), available: true },
      });
      if (ignoredCount) void message.info(`已选中 ${file.name}，忽略其余 ${ignoredCount} 个文件`);
      return;
    }

    const { matched, invalidYamlNames } = matchDesktopReleaseFiles(files);
    if (invalidYamlNames.length) void message.warning(`YAML 更新文件必须命名为 latest.yml，已忽略 ${invalidYamlNames.join("、")}`);
    if (!Object.keys(matched).length) {
      void message.error("未匹配到 latest.yml、.exe 或 .blockmap 文件");
      return;
    }
    const yaml = matched["latest-yml"];
    setEditor({
      ...current,
      desktopFiles: { ...current.desktopFiles, ...matched },
      readingVersion: Boolean(yaml) || current.readingVersion,
      draft: matched.installer
        ? { ...current.draft, fileSizeText: formatReleaseFileSize(matched.installer.size), available: true }
        : current.draft,
    });
    if (!yaml) return;

    let version: string | undefined;
    try {
      version = parseLatestYmlVersion(await yaml.text()) ?? undefined;
    } catch {
      // 保留当前表单中的版本号。
    }
    const latest = read().editor;
    if (latest?.id !== current.id || latest.desktopFiles["latest-yml"] !== yaml) return;
    const changed = Boolean(version && stripVersionPrefix(latest.draft.version) !== stripVersionPrefix(version));
    if (changed) void message.warning("已按 latest.yml 填入版本号，请核对");
    setEditor({
      ...latest,
      readingVersion: false,
      versionEdited: latest.versionEdited || changed,
      draft: changed && version ? { ...latest.draft, version: normalizeReleaseVersionWithV(version) } : latest.draft,
    });
  }

  function clearFile(slot?: DesktopUpdateAssetType) {
    const current = read().editor;
    if (!current) return;
    const desktopFiles = { ...current.desktopFiles };
    const file = slot ? desktopFiles[slot] : current.packageFile;
    if (slot) delete desktopFiles[slot];
    const resetSize = file && (!slot || slot === "installer")
      && current.draft.fileSizeText === formatReleaseFileSize(file.size);
    setEditor({
      ...current,
      packageFile: slot ? current.packageFile : undefined,
      desktopFiles,
      readingVersion: slot === "latest-yml" ? false : current.readingVersion,
      draft: resetSize ? { ...current.draft, fileSizeText: current.initial.fileSizeText } : current.draft,
    });
  }

  function handleSelectIcon(file: File) {
    const current = read().editor;
    if (!current) return;
    if (!UPDATE_MEDIA_TYPES.has(file.type)) {
      void message.error("仅支持 PNG、JPG、WebP 格式的应用图标");
      return;
    }
    if (file.size > MAX_UPDATE_MEDIA_SOURCE_BYTES) {
      void message.error("应用图标原图不能超过 32MB");
      return;
    }
    releaseMedium(current.pendingIcon);
    setEditor({ ...current, pendingIcon: { file, previewUrl: URL.createObjectURL(file) } });
  }

  function handleRestoreDefaultIcon() {
    const current = read().editor;
    if (!current) return;
    releaseMedium(current.pendingIcon);
    setEditor({ ...current, pendingIcon: null, draft: { ...current.draft, appIconUrl: "" } });
  }

  function handleSelectPreviews(files: File[]) {
    const current = read().editor;
    if (!current || !files.length) return;
    const supported = files.filter(file => UPDATE_MEDIA_TYPES.has(file.type));
    if (supported.length !== files.length) {
      void message.warning("已忽略不支持的图片格式（仅支持 PNG / JPG / WebP）");
    }
    const candidates = supported.filter(file => file.size <= MAX_UPDATE_MEDIA_SOURCE_BYTES);
    if (candidates.length < supported.length) {
      void message.warning("已忽略超过 32MB 的原图");
    }
    const remaining = MAX_UPDATE_PREVIEWS - current.previewItems.length;
    if (remaining <= 0) {
      void message.warning(`最多选择 ${MAX_UPDATE_PREVIEWS} 张新功能截图`);
      return;
    }
    const batch = candidates.slice(0, remaining);
    if (candidates.length > remaining) void message.info(`已自动截取前 ${remaining} 张截图`);
    if (!batch.length) return;
    const added: UpdatePreviewItem[] = batch.map(file => ({
      kind: "pending",
      key: `pending:${Date.now()}:${Math.random().toString(36).slice(2, 8)}`,
      file,
      previewUrl: URL.createObjectURL(file),
    }));
    setEditor(applyPreviewItems(current, [...current.previewItems, ...added]));
  }

  function handleRemovePreview(key: string) {
    const current = read().editor;
    if (!current) return;
    const target = current.previewItems.find(item => item.key === key);
    if (!target) return;
    releaseMedium(target);
    setEditor(applyPreviewItems(current, current.previewItems.filter(item => item.key !== key)));
  }

  function handleMovePreview(index: number, delta: -1 | 1) {
    const current = read().editor;
    if (!current) return;
    const target = index + delta;
    if (target < 0 || target >= current.previewItems.length) return;
    const next = [...current.previewItems];
    [next[index], next[target]] = [next[target], next[index]];
    setEditor(applyPreviewItems(current, next));
  }

  function handleContinue() {
    const current = read().editor;
    if (!current || current.readingVersion || current.loadingAssets || current.assetsError) return;
    const payload = draftToPayload(current.draft);
    if (!payload.latestVersion || /^[vV]$/.test(payload.latestVersion) || !payload.updateTime
      || !payload.officialUrl || !payload.updateContent || !payload.platformLabel) {
      void message.error("请填写版本号、发布时间、官网地址、平台显示名和更新日志");
      return;
    }
    if (supportsMinimumReleaseVersion(current.draft.platform) && payload.minSupportedVersion === "") {
      void message.error("请填写最低可用版本");
      return;
    }
    if (current.draft.platform !== "desktop") {
      if (!current.packageFile && !payload.downloadUrl) {
        void message.error(`请选择 ${RELEASE_PLATFORM_LABELS[current.draft.platform]} 安装包或填写直接下载地址`);
        return;
      }
    } else if (!current.historyId || payload.available || Object.values(current.desktopFiles).some(Boolean)) {
      const missing = getMissingDesktopSlotLabels(current.desktopFiles, current.existingAssets);
      if (missing.length) {
        void message.error(`缺少 PC 必选文件：${missing.join("、")}`);
        return;
      }
    }

    if (current.step === 0) {
      setEditor({ ...current, step: 1 });
      return;
    }
    const mediaFiles: ReleasePublishMediaInput[] = [];
    if (current.pendingIcon) {
      mediaFiles.push({ key: "icon", kind: "icon", file: current.pendingIcon.file });
    }
    const previewSequence: ReleasePreviewSlot[] = current.previewItems.map(item => {
      if (item.kind === "uploaded") return { kind: "uploaded", url: item.url };
      mediaFiles.push({ key: item.key, kind: "preview", file: item.file });
      return { kind: "media", key: item.key };
    });
    enqueuePublish({
      mode: current.historyId ? "edit" : "create",
      historyId: current.historyId,
      isCurrent: current.isCurrent ?? false,
      draft: { ...current.draft, version: payload.latestVersion },
      packageFile: current.packageFile,
      desktopFiles: current.desktopFiles,
      existingDesktopAssets: current.existingAssets,
      mediaFiles,
      previewSequence,
    });
    releaseEditorMedia(current);
    setEditor();
    void message.info("已加入发布队列，可在发布队列和任务中心查看进度");
  }

  const handleExport = async (format: "json" | "csv") => {
    setExporting(true);
    try {
      await exportUpdateHistory(format);
      void message.success(`已导出全部发行记录 (${format.toUpperCase()})`);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "导出发行记录失败");
    } finally {
      setExporting(false);
    }
  };

  const handleDeleteReleasePackage = async (item: UpdateHistoryItem) => {
    if (!item.releaseFile || item.releaseFile.status !== "uploaded") return;
    setDeletingPackageHistoryId(item.id);
    try {
      await deleteReleasePackage(item.id);
      await Promise.all([refreshRemote(), loadHistoryPage()]);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除安装包失败");
    } finally {
      setDeletingPackageHistoryId(null);
    }
  };

  const handleOpenUpdateHistoryDeletePreview = async (item: UpdateHistoryItem) => {
    setDeletingHistoryId(item.id);
    try {
      const preview = await fetchUpdateHistoryDeletePreview(item.id);
      setUpdateHistoryDeletePreview(preview);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "读取版本删除预览失败");
    } finally {
      setDeletingHistoryId(null);
    }
  };

  const handleConfirmDeleteUpdateHistory = async () => {
    if (!updateHistoryDeletePreview) return;
    const historyId = updateHistoryDeletePreview.history.id;
    setDeletingHistoryId(historyId);
    try {
      await deleteUpdateHistory(historyId);
      setUpdateHistoryDeletePreview(null);
      const current = read().view;
      if (current === view && historyItems.length === 1 && current.offset > 0) {
        update({ view: { ...current, offset: Math.max(0, current.offset - current.limit) } });
        await refreshRemote();
      } else {
        await Promise.all([refreshRemote(), loadHistoryPage()]);
      }
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除版本及相关文件失败");
    } finally {
      setDeletingHistoryId(null);
    }
  };

  const handleOpenProxyConfig = () => {
    setProxyModalOpen(true);
    void loadProxyConfig(false);
  };

  const handleSaveProxyConfig = async (payload: SaveUpdateDownloadProxyPayload) => {
    setProxySaving(true);
    try {
      const saved = await saveUpdateDownloadProxyConfig(payload);
      setProxyConfig(saved);
      setProxyModalOpen(false);
      void message.success(saved.ready ? "加速代理配置已保存并启用" : "加速代理配置已保存");
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "保存加速代理配置失败");
    } finally {
      setProxySaving(false);
    }
  };

  return (
    <>
      {modalHolder}
      <UpdateTab
        items={historyItems}
        total={historyTotal}
        page={Math.floor(offset / limit) + 1}
        pageSize={limit}
        loading={historyLoading}
        error={historyError}
        platformFilter={platform}
        exporting={exporting}
        publishTasks={tasks}
        publishQueueStats={stats}
        onPlatformFilterChange={(platform) => update({ view: { ...read().view, platform, offset: 0 } })}
        onPageChange={(page, limit) => update({ view: { ...read().view, limit, offset: (page - 1) * limit } })}
        onRefresh={refreshCurrentPage}
        onRetry={() => void loadHistoryPage()}
        onExport={(format) => void handleExport(format)}
        onOpenQueueModal={openQueueModal}
        onOpenProxyConfig={handleOpenProxyConfig}
        proxyReady={Boolean(proxyConfig?.ready)}
        onPublishNew={() => openEditor()}
        onEdit={openEditor}
        onDeletePackage={handleDeleteReleasePackage}
        deletingPackageHistoryId={deletingPackageHistoryId}
        onDeleteHistory={(item) => void handleOpenUpdateHistoryDeletePreview(item)}
        deletingHistoryId={deletingHistoryId}
      />

      {editor && (
        <UpdateModal
          draft={editor.draft}
          currentMinimumVersion={appConfigServer.releases[editor.draft.platform].minSupportedVersion ??
            (appConfigServer.releases[editor.draft.platform].forceUpdate
              ? appConfigServer.releases[editor.draft.platform].latestVersion : null)}
          pendingIcon={editor.pendingIcon}
          previewItems={editor.previewItems}
          onSelectIcon={handleSelectIcon}
          onRestoreDefaultIcon={handleRestoreDefaultIcon}
          onSelectPreviews={handleSelectPreviews}
          onRemovePreview={handleRemovePreview}
          onMovePreview={handleMovePreview}
          isNew={!editor.historyId}
          isCurrent={Boolean(editor.isCurrent)}
          step={editor.step}
          stagedPackageFile={editor.packageFile}
          stagedDesktopFiles={editor.desktopFiles}
          existingDesktopAssets={editor.existingAssets}
          loadingExistingAssets={Boolean(editor.loadingAssets)}
          readingVersion={Boolean(editor.readingVersion)}
          assetsError={editor.assetsError}
          onRetryAssets={() => void loadAssets()}
          onClose={closeEditor}
          onChange={handleDraftChange}
          onPlatformChange={handlePlatformChange}
          onSelectFiles={(files) => void handleSelectFiles(files)}
          onClearPackageFile={() => clearFile()}
          onClearDesktopSlot={clearFile}
          onBack={() => {
            const current = read().editor;
            if (current) setEditor({ ...current, step: 0 });
          }}
          onSubmit={handleContinue}
        />
      )}

      {updateHistoryDeletePreview && (
        <UpdateHistoryDeletePreviewModal
          preview={updateHistoryDeletePreview}
          themeColor={themeColor}
          deleting={deletingHistoryId === updateHistoryDeletePreview.history.id}
          onClose={() => setUpdateHistoryDeletePreview(null)}
          onConfirm={() => void handleConfirmDeleteUpdateHistory()}
        />
      )}

      <UpdateDownloadProxyModal
        open={proxyModalOpen}
        loading={proxyLoading}
        saving={proxySaving}
        config={proxyConfig}
        error={proxyError}
        onRetry={() => void loadProxyConfig(false)}
        onClose={() => setProxyModalOpen(false)}
        onSave={handleSaveProxyConfig}
      />
    </>
  );
}
