import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, Empty, Segmented, Skeleton, Switch, Tooltip } from "antd";
import { CopyOutlined, ExportOutlined, ReloadOutlined } from "@ant-design/icons";
import { buildAdminPreviewIframeUrl, buildH5BusinessUrl } from "../../api/businessPages";
import type { H5NavConfig, H5PageManifestItem, MockUserPresetKey } from "../../types/businessPages";

const VIEWPORT_OPTIONS = [
  { label: "390 × 844", value: "phone_390" },
  { label: "360 × 780", value: "phone_360" },
  { label: "桌面宽屏", value: "desktop" },
] as const;

const MOCK_USER_OPTIONS = [
  { label: "游客", value: "guest" },
  { label: "注册用户", value: "standard" },
  { label: "VIP 会员", value: "vip" },
] as const;

type Props = {
  page?: H5PageManifestItem;
  origin: string;
  navConfig?: H5NavConfig;
  token?: string;
  revision: number;
  loading: boolean;
  error?: string;
  refresh: () => void;
  copy: (value: string, label: string) => void;
};

export function BusinessPagePreview({ page, origin, navConfig, token, revision, loading, error, refresh, copy }: Props) {
  const [viewport, setViewport] = useState<(typeof VIEWPORT_OPTIONS)[number]["value"]>("phone_390");
  const [theme, setTheme] = useState<"light" | "dark">(() =>
    window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light",
  );
  const [nativeHeader, setNativeHeader] = useState(false);
  const [mockUserPreset, setMockUserPreset] = useState<MockUserPresetKey>("guest");
  const iframe = useRef<HTMLIFrameElement>(null);
  const desktop = viewport === "desktop";
  const platform = desktop ? "pc" : "mobile";
  const showNativeHeader = !desktop && nativeHeader;
  const url = page ? buildH5BusinessUrl(origin, page.path) : "";
  const previewUrl = page && origin && token
    ? buildAdminPreviewIframeUrl(origin, page.path, token, {
      theme, nativeHeader: showNativeHeader, mockUserPreset, platform,
    })
    : "";

  const pushContext = useCallback(() => {
    if (!previewUrl || !iframe.current?.contentWindow) return;
    iframe.current.contentWindow.postMessage(
      { type: "pisa-h5-preview-context", theme, nativeHeader: showNativeHeader, mockUserPreset, platform, navConfig },
      new URL(previewUrl, window.location.href).origin,
    );
  }, [mockUserPreset, navConfig, platform, previewUrl, showNativeHeader, theme]);

  useEffect(() => {
    pushContext();
  }, [pushContext]);

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <h2 className="pisa-panel-title">实时预览{page ? ` · ${page.title}` : ""}</h2>
        {page && (
          <div className="pisa-page-actions">
            <Button size="small" icon={<CopyOutlined />} onClick={() => copy(url, "完整页面地址")}>复制地址</Button>
            <Button
              size="small"
              icon={<ExportOutlined />}
              href={previewUrl || undefined}
              disabled={!previewUrl}
              target="_blank"
              rel="noopener noreferrer"
            >
              新标签预览
            </Button>
          </div>
        )}
      </div>
      <div className="pisa-panel-body space-y-3">
        {error && (
          <Alert type="error" showIcon message={error} action={<Button size="small" onClick={refresh}>重试预览</Button>} />
        )}
        {page ? (
          <>
            <div className="truncate pisa-mono text-xs pisa-text-secondary" title={url}>{url}</div>
            <div className="flex flex-wrap items-center gap-2">
              <Segmented size="small" aria-label="预览视口" options={[...VIEWPORT_OPTIONS]} value={viewport} onChange={setViewport} />
              <Segmented
                size="small"
                aria-label="预览主题"
                options={[{ label: "浅色", value: "light" }, { label: "深色", value: "dark" }]}
                value={theme}
                onChange={setTheme}
              />
              <Segmented size="small" aria-label="预览身份" options={[...MOCK_USER_OPTIONS]} value={mockUserPreset} onChange={setMockUserPreset} />
              <Tooltip title={desktop ? "桌面端使用独立原生页头" : undefined}>
                <label className="flex items-center gap-1.5 text-xs pisa-text-secondary">
                  模拟原生顶栏
                  <Switch size="small" aria-label="模拟原生顶栏" disabled={desktop} checked={showNativeHeader} onChange={setNativeHeader} />
                </label>
              </Tooltip>
              <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={refresh}>重载预览</Button>
            </div>
            {previewUrl ? (
              <div className="overflow-x-auto rounded-lg bg-[var(--pisa-page-subtle)] p-2 sm:p-3">
                <div
                  className={desktop
                    ? "min-w-[780px] overflow-hidden rounded-md border border-[var(--pisa-page-line)]"
                    : "mx-auto overflow-hidden rounded-[24px] border-4 border-slate-800"}
                  style={desktop
                    ? { height: 720 }
                    : { width: "100%", maxWidth: viewport === "phone_360" ? 368 : 398, height: viewport === "phone_360" ? 780 : 844 }}
                >
                  <iframe
                    key={revision}
                    ref={iframe}
                    title={`预览 ${page.title}`}
                    src={previewUrl}
                    onLoad={pushContext}
                    className="h-full w-full border-0 bg-white"
                  />
                </div>
              </div>
            ) : loading ? <Skeleton active /> : !error && <Empty description="当前业务来源暂不可预览" />}
          </>
        ) : <Empty description="选择一个业务页面后预览" />}
      </div>
    </section>
  );
}
