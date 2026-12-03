import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, ConfigProvider, Input, Progress, QRCode, Segmented, Skeleton, Space, Tag, Typography, message } from "antd";
import { ReloadOutlined, SaveOutlined, UndoOutlined, UploadOutlined } from "@ant-design/icons";
import {
  fetchAppShare,
  saveAppShare,
  uploadAppShareIcon,
  type AppShareConfig,
  type AppShareDraft,
} from "../api/appShare";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";

const ROUTE_KEY = "appShare" as const;
const DEFAULT_ICON = "/static/app-share/default.png";
const DEFAULTS: AppShareDraft = {
  appName: "Pisa Music",
  versionOverride: "",
  iconFileId: null,
  description: "发现更多好音乐",
  qrCodeText: "https://pisamusic.partialy.cn/app-share/",
  copyTemplate: "分享 Pisa Music，发现更多好音乐！\n{url}",
};

type AppShareWorkspace = {
  baseline?: AppShareConfig;
  draft?: AppShareDraft;
  iconUrl: string;
  loading: boolean;
  saving: boolean;
  uploading: boolean;
  progress: number;
  error?: string;
  saveError?: string;
};

function toDraft(config: AppShareConfig): AppShareDraft {
  return {
    appName: config.appName,
    versionOverride: config.versionOverride,
    iconFileId: config.iconFileId ?? null,
    description: config.description,
    qrCodeText: config.qrCodeText,
    copyTemplate: config.copyTemplate,
  };
}

function isDirty({ baseline, draft }: Pick<AppShareWorkspace, "baseline" | "draft">): boolean {
  return baseline !== undefined && draft !== undefined && JSON.stringify(toDraft(baseline)) !== JSON.stringify(draft);
}

function copyText(draft: AppShareDraft): string {
  const template = draft.copyTemplate.trim();
  const url = draft.qrCodeText.trim();
  return template.includes("{url}") ? template.split("{url}").join(url) : [template, url].filter(Boolean).join("\n");
}

function validateDraft(draft: AppShareDraft): string | null {
  const appName = draft.appName.trim();
  if (!appName) return "请输入应用名称";
  if (appName.length > 60) return "应用名称不能超过 60 字";
  if (draft.versionOverride.trim().length > 40) return "版本覆盖不能超过 40 字";
  if (draft.description.trim().length > 500) return "描述不能超过 500 字";
  const qr = draft.qrCodeText.trim();
  if (!qr) return "请输入完整二维码链接";
  if (qr.length > 1000) return "二维码链接不能超过 1000 字符";
  try {
    const url = new URL(qr);
    const valid = url.protocol === "https:"
      && url.hostname === "pisamusic.partialy.cn"
      && !url.port
      && /^\/app-share\/?$/.test(url.pathname)
      && !url.hash
      && !url.searchParams.has("code")
      && !url.username
      && !url.password
      && new TextEncoder().encode(qr).length <= 2000;
    if (!valid) {
      return "请输入本站 HTTPS /app-share/ 链接，不含 code、端口、账号密码或锚点";
    }
  } catch {
    return "请输入本站 HTTPS /app-share/ 链接，不含 code、端口、账号密码或锚点";
  }
  if (draft.copyTemplate.trim().length > 1000) return "分享文案不能超过 1000 字";
  return null;
}

async function validateIcon(file: File): Promise<void> {
  if (!["image/jpeg", "image/png", "image/webp"].includes(file.type)) {
    throw new Error("请选择 JPG、PNG 或 WebP 图片");
  }
  if (file.size > 2 * 1024 * 1024) {
    throw new Error("图标不能超过 2 MiB");
  }
  const url = URL.createObjectURL(file);
  try {
    await new Promise<void>((resolve, reject) => {
      const image = new Image();
      image.onload = () => (
        image.naturalWidth > 0 && image.naturalWidth === image.naturalHeight
          ? resolve()
          : reject(new Error("请选择正方形图标"))
      );
      image.onerror = () => reject(new Error("无法读取图片，请重新选择"));
      image.src = url;
    });
  } finally {
    URL.revokeObjectURL(url);
  }
}

export default function AppSharePage() {
  const { appConfigServer, hydrated, loadError } = useAdminConfigWorkspace();
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<AppShareWorkspace>(ROUTE_KEY, {
    iconUrl: DEFAULT_ICON,
    loading: false,
    saving: false,
    uploading: false,
    progress: 0,
  });

  const [view, setView] = useState<"edit" | "preview">("edit");
  const inputRef = useRef<HTMLInputElement>(null);
  const { baseline, draft, iconUrl, loading, saving, uploading, progress, error, saveError } = snapshot;

  const syncDirty = useCallback(() => {
    const current = read();
    setTabDirty(ROUTE_KEY, current.uploading || isDirty(current));
  }, [read, setTabDirty]);

  const load = useCallback(async () => {
    const current = read();
    if (current.loading || current.saving || current.uploading) return;
    update({ loading: true, error: undefined, saveError: undefined });
    try {
      const data = await fetchAppShare();
      if (update({ baseline: data, draft: toDraft(data), iconUrl: data.iconUrl || DEFAULT_ICON })) {
        syncDirty();
      }
    } catch (e) {
      update({ error: e instanceof Error ? e.message : "加载 App 分享配置失败" });
    } finally {
      update({ loading: false });
    }
  }, [read, syncDirty, update]);

  useEffect(() => {
    const current = read();
    if (!isDirty(current) && !current.uploading) void load();
    registerPageActions({ refresh: load });
    return () => registerPageActions(null);
  }, [load, read, registerPageActions]);

  function patchDraft(patch: Partial<AppShareDraft>, nextIconUrl?: string) {
    const current = read();
    if (!current.draft || current.loading || current.saving || current.uploading) return;
    const next: Partial<AppShareWorkspace> = {
      draft: { ...current.draft, ...patch },
      saveError: undefined,
    };
    if (nextIconUrl !== undefined) next.iconUrl = nextIconUrl;
    if (update(next)) syncDirty();
  }

  async function handleUpload(file: File) {
    const current = read();
    if (!current.draft || current.loading || current.saving || current.uploading) return;
    update({ uploading: true, progress: 0, saveError: undefined });
    syncDirty();
    try {
      await validateIcon(file);
      const uploaded = await uploadAppShareIcon(file, (value) => update({ progress: value }));
      const latest = read();
      if (latest.draft) {
        update({
          draft: { ...latest.draft, iconFileId: uploaded.fileId },
          iconUrl: uploaded.url,
        });
        void message.success("图标已上传，保存后才会对外生效");
      }
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "上传图标失败");
    } finally {
      update({ uploading: false, progress: 0 });
      syncDirty();
    }
  }

  async function handleSave() {
    const current = read();
    if (!current.draft || current.loading || current.saving || current.uploading || !isDirty(current)) return;
    const validation = validateDraft(current.draft);
    if (validation) {
      update({ saveError: validation });
      return;
    }
    update({ saving: true, saveError: undefined });
    try {
      const data = await saveAppShare({
        appName: current.draft.appName.trim(),
        versionOverride: current.draft.versionOverride.trim(),
        iconFileId: current.draft.iconFileId || null,
        description: current.draft.description.trim(),
        qrCodeText: current.draft.qrCodeText.trim(),
        copyTemplate: current.draft.copyTemplate.trim(),
      });
      if (update({ baseline: data, draft: toDraft(data), iconUrl: data.iconUrl || DEFAULT_ICON })) {
        syncDirty();
        void message.success("App 分享配置已发布");
      }
    } catch (e) {
      update({ saveError: e instanceof Error ? e.message : "保存 App 分享配置失败" });
    } finally {
      update({ saving: false });
    }
  }

  function handleRestoreDefaults() {
    const current = read();
    if (!current.draft || current.loading || current.saving || current.uploading) return;
    if (update({ draft: { ...DEFAULTS }, iconUrl: DEFAULT_ICON, saveError: undefined })) {
      syncDirty();
    }
  }

  const ready = draft !== undefined && baseline !== undefined;
  const dirty = isDirty(snapshot);
  const busy = loading || saving || uploading;
  const activeDraft = draft ?? DEFAULTS;

  const androidVersion = appConfigServer.releases.android.latestVersion.trim();
  const automaticVersion = hydrated && !loadError && androidVersion && !/^v?0\.0\.0$/i.test(androidVersion) ? androidVersion : "";
  const override = activeDraft.versionOverride.trim();
  const rawPreviewVersion = override || (baseline?.versionOverride ? automaticVersion : baseline?.version) || "";
  const previewVersion = /^v?0\.0\.0$/i.test(rawPreviewVersion) ? "" : rawPreviewVersion;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">App 分享</h2>
            {dirty && <Tag color="warning" style={{ marginInlineEnd: 0 }}>有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">
            配置应用内分享卡片的名称、图标、二维码入口与复制文案，保存发布后对外生效。
          </p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} disabled={saving || uploading} onClick={refreshCurrentPage}>
            {error && !ready ? "重试" : "刷新"}
          </Button>
          <Button icon={<UndoOutlined />} disabled={!ready || busy} onClick={handleRestoreDefaults}>
            恢复默认草稿
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!ready || !dirty || loading || uploading}
            onClick={() => void handleSave()}
          >
            保存并发布
          </Button>
        </div>
      </header>

      <Alert
        type="info"
        showIcon
        message="修改和上传只更新草稿，点击「保存并发布」后客户端才会获取新配置；恢复默认也需要保存。"
      />

      {error && (
        <Alert
          type="error"
          showIcon
          message={error}
          action={<Button size="small" onClick={() => void load()}>重试</Button>}
        />
      )}

      {saveError && <Alert type="error" showIcon message={saveError} />}

      {ready ? (
        <>
          <div className="xl:hidden">
            <Segmented<"edit" | "preview">
              aria-label="App 分享编辑视图"
              value={view}
              onChange={setView}
              options={[
                { label: "分享配置", value: "edit" },
                { label: "实时预览", value: "preview" },
              ]}
            />
          </div>

          <div className="grid min-w-0 gap-4 xl:grid-cols-[minmax(0,14fr)_minmax(0,10fr)]">
            <section className={`pisa-panel ${view === "edit" ? "" : "hidden xl:flex"}`}>
              <div className="pisa-panel-head">
                <h2 className="pisa-panel-title">分享配置</h2>
              </div>
              <div className="pisa-panel-body">
                <ConfigProvider componentDisabled={busy}>
                  <div className="space-y-4">
                    <div className="space-y-1.5">
                      <label htmlFor="app-share-name" className="block text-xs font-medium pisa-text-primary">
                        应用名称
                      </label>
                      <Input
                        id="app-share-name"
                        maxLength={60}
                        showCount
                        value={activeDraft.appName}
                        onChange={(e) => patchDraft({ appName: e.target.value })}
                        placeholder="请输入应用名称"
                      />
                    </div>

                    <div className="space-y-1.5">
                      <label htmlFor="app-share-version" className="block text-xs font-medium pisa-text-primary">
                        版本覆盖
                      </label>
                      <Input
                        id="app-share-version"
                        maxLength={40}
                        value={activeDraft.versionOverride}
                        onChange={(e) => patchDraft({ versionOverride: e.target.value })}
                        placeholder="自动模式（留空）"
                      />
                      <p className="m-0 text-xs pisa-text-secondary">
                        留空自动使用 Android 发布版本；当前生效：{baseline.version || "客户端本机版本"}
                      </p>
                    </div>

                    <div className="space-y-2">
                      <span className="block text-xs font-medium pisa-text-primary">应用图标</span>
                      <Space wrap align="center">
                        <img
                          src={iconUrl}
                          alt="应用图标"
                          className="h-16 w-16 rounded-xl object-cover"
                          style={{ border: "1px solid var(--pisa-page-line)" }}
                          onError={(event) => {
                            if (event.currentTarget.getAttribute("src") !== DEFAULT_ICON) {
                              event.currentTarget.src = DEFAULT_ICON;
                            }
                          }}
                        />
                        <Button icon={<UploadOutlined />} loading={uploading} onClick={() => inputRef.current?.click()}>
                          上传图标
                        </Button>
                        <Button onClick={() => patchDraft({ iconFileId: null }, DEFAULT_ICON)}>
                          使用默认图标
                        </Button>
                      </Space>
                      <input
                        ref={inputRef}
                        type="file"
                        accept="image/jpeg,image/png,image/webp"
                        style={{ display: "none" }}
                        disabled={busy}
                        onChange={(event) => {
                          const file = event.target.files?.[0];
                          event.target.value = "";
                          if (file) void handleUpload(file);
                        }}
                      />
                      {uploading && <Progress percent={progress} size="small" />}
                      <p className="m-0 text-xs pisa-text-secondary">
                        JPG / PNG / WebP，正方形，最大 2 MiB，建议 256 × 256。旧图保留，可在文件管理清理。
                      </p>
                    </div>

                    <div className="space-y-1.5">
                      <label htmlFor="app-share-desc" className="block text-xs font-medium pisa-text-primary">
                        描述
                      </label>
                      <Input.TextArea
                        id="app-share-desc"
                        rows={3}
                        maxLength={500}
                        showCount
                        value={activeDraft.description}
                        onChange={(e) => patchDraft({ description: e.target.value })}
                        placeholder="发现更多好音乐"
                      />
                    </div>

                    <div className="space-y-1.5">
                      <label htmlFor="app-share-qr" className="block text-xs font-medium pisa-text-primary">
                        二维码链接
                      </label>
                      <Input
                        id="app-share-qr"
                        maxLength={1000}
                        value={activeDraft.qrCodeText}
                        onChange={(e) => patchDraft({ qrCodeText: e.target.value })}
                        placeholder="https://pisamusic.partialy.cn/app-share/"
                      />
                      <p className="m-0 text-xs pisa-text-secondary">
                        仅支持本站 /app-share/；不要填写 code。客户端实际二维码由服务端按账号与设备生成专属短码，预览为通用链接。
                      </p>
                    </div>

                    <div className="space-y-1.5">
                      <label htmlFor="app-share-copy" className="block text-xs font-medium pisa-text-primary">
                        复制 / 系统分享文案
                      </label>
                      <Input.TextArea
                        id="app-share-copy"
                        rows={4}
                        maxLength={1000}
                        showCount
                        value={activeDraft.copyTemplate}
                        onChange={(e) => patchDraft({ copyTemplate: e.target.value })}
                        placeholder="分享 Pisa Music，发现更多好音乐！\n{url}"
                      />
                      <p className="m-0 text-xs pisa-text-secondary">
                        使用 {"{url}"} 插入二维码链接；未包含时会自动在文案末尾追加链接。
                      </p>
                    </div>
                  </div>
                </ConfigProvider>
              </div>
            </section>

            <section className={`pisa-panel ${view === "preview" ? "" : "hidden xl:flex"}`}>
              <div className="pisa-panel-head">
                <h2 className="pisa-panel-title">实时预览</h2>
                <Tag color={dirty ? "warning" : "success"} style={{ marginInlineEnd: 0 }}>
                  {dirty ? "未保存草稿" : "已与服务端同步"}
                </Tag>
              </div>
              <div className="pisa-panel-body space-y-5">
                <div
                  className="mx-auto max-w-sm space-y-5 rounded-xl border p-6 text-center"
                  style={{
                    borderColor: "var(--pisa-page-line)",
                    background: "var(--pisa-page-subtle)",
                  }}
                >
                  <img
                    src={iconUrl}
                    alt="分享图标预览"
                    className="mx-auto h-20 w-20 rounded-2xl object-cover"
                    style={{ border: "1px solid var(--pisa-page-line)" }}
                    onError={(event) => {
                      if (event.currentTarget.getAttribute("src") !== DEFAULT_ICON) {
                        event.currentTarget.src = DEFAULT_ICON;
                      }
                    }}
                  />
                  <div>
                    <Typography.Title level={4} className="!mb-1 break-words">
                      {activeDraft.appName || "应用名称"}
                    </Typography.Title>
                    <span className="text-xs pisa-text-secondary">
                      {previewVersion || "客户端本机版本"}
                    </span>
                  </div>
                  <div className="flex justify-center">
                    <div className="rounded-lg bg-white p-2">
                      <QRCode
                        value={activeDraft.qrCodeText || DEFAULTS.qrCodeText}
                        size={196}
                        color="#000"
                        bgColor="#fff"
                        bordered={false}
                      />
                    </div>
                  </div>
                  <p className="m-0 whitespace-pre-wrap break-words text-sm pisa-text-secondary">
                    {activeDraft.description}
                  </p>
                </div>

                <div className="space-y-2">
                  <div className="text-xs font-semibold pisa-text-primary">复制与系统分享文案</div>
                  <div
                    className="whitespace-pre-wrap break-words rounded-lg border p-3 text-sm pisa-text-primary"
                    style={{
                      borderColor: "var(--pisa-page-line)",
                      background: "var(--pisa-page-subtle)",
                    }}
                  >
                    {copyText(activeDraft)}
                  </div>
                </div>

                <p className="m-0 text-xs pisa-text-secondary">
                  版本模式：{activeDraft.versionOverride.trim() ? "手动覆盖" : "自动（Android 发布版本，缺失时使用客户端版本）"}
                </p>
              </div>
            </section>
          </div>
        </>
      ) : !error ? (
        <section className="pisa-panel">
          <div className="pisa-panel-body">
            <Skeleton active />
          </div>
        </section>
      ) : null}
    </div>
  );
}
