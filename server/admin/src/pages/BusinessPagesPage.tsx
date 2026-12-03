import { useEffect, useMemo, useState } from "react";
import { useLocation, useSearchParams } from "react-router-dom";
import { Alert, Button, Empty, Input, Segmented, Skeleton, Switch, Tag, Tooltip, message } from "antd";
import { ApiOutlined, CopyOutlined, ReloadOutlined, SaveOutlined, SearchOutlined, SwapOutlined } from "@ant-design/icons";
import { buildH5BusinessUrl } from "../api/businessPages";
import { BusinessDomainReplaceModal } from "../components/businessPages/BusinessDomainReplaceModal";
import { BusinessPageApisModal } from "../components/businessPages/BusinessPageApisModal";
import { BusinessPagePreview } from "../components/businessPages/BusinessPagePreview";
import { collectManifestApiCalls } from "../components/businessPages/pageApiAuthorization";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { resolvePageNavEnabled, useBusinessPagesWorkspace } from "../hooks/useBusinessPagesWorkspace";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";

const CATEGORIES = [
  { label: "全部", value: "all" },
  { label: "配额", value: "quota" },
  { label: "音质", value: "quality" },
  { label: "活动", value: "activity" },
  { label: "文档", value: "docs" },
];

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text);
    void message.success("已复制" + label);
  } catch {
    void message.error("复制失败，请手动复制");
  }
}

export default function BusinessPagesPage() {
  const { refreshCurrentPage } = useAdminLayout();
  const { refreshRemote } = useAdminConfigWorkspace();
  const workspace = useBusinessPagesWorkspace();
  const {
    domain, domainDraft, domainLoading, domainSaving, domainDirty, domainError,
    nav, navDraft, navLoading, navSaving, navDirty, navError,
    manifest, manifestLoading, manifestError, preview, previewLoading, previewRevision, previewError,
    search, category, selectedKey,
  } = workspace;

  const [view, setView] = useState<"directory" | "preview">("directory");
  const [replaceOpen, setReplaceOpen] = useState(false);
  const [apisOpen, setApisOpen] = useState(false);
  const [params] = useSearchParams();
  const { key } = useLocation();
  const section = params.get("section");
  useEffect(() => {
    if (section === "business-nav") setView("directory");
  }, [key, section]);
  useAdminConfigSection(section !== "business-nav" || view === "directory");

  const origin = (manifest?.domain || manifest?.effectiveOrigin || "").trim();
  const pages = manifest?.pages ?? [];
  const selectedPage = pages.find((page) => page.key === selectedKey) ?? pages[0];
  const keyword = search.trim().toLowerCase();
  const filteredPages = pages.filter((page) => (
    (category === "all" || category === page.category)
    && [page.title, page.subtitle, page.path, page.key].some((value) => value.toLowerCase().includes(keyword))
  ));
  const manifestCalls = useMemo(() => manifest && collectManifestApiCalls(manifest.pages, manifest.apiCalls), [manifest]);
  const previewNav = useMemo(() => nav && navDraft && { ...nav, ...navDraft }, [nav, navDraft]);
  const totalNavEnabled = navDraft ? pages.filter((page) => resolvePageNavEnabled(page, navDraft)).length : 0;
  const saving = domainSaving || navSaving;
  const loading = domainLoading || navLoading || manifestLoading || previewLoading;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">业务页面</h2>
            {(domainDirty || navDirty) && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">管理 H5 业务域名与导航，查阅页面及接口并预览客户端展示。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} disabled={saving} onClick={refreshCurrentPage}>刷新</Button>
          <Button icon={<SwapOutlined />} disabled={domainLoading || domainSaving} onClick={() => setReplaceOpen(true)}>
            批量替换旧域名
          </Button>
        </div>
      </header>

      <section className="pisa-panel" id="admin-config-business-domain">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">业务域名</h2></div>
        <div className="pisa-panel-body space-y-3">
          {domainError && (
            <Alert
              type="error"
              showIcon
              message={domainError}
              action={domain === undefined
                ? <Button size="small" onClick={() => void workspace.loadDomain()}>重试域名</Button>
                : undefined}
            />
          )}
          {domain !== undefined ? (
            <>
              <div className="flex flex-wrap items-center gap-2">
                <Input
                  aria-label="业务域名"
                  value={domainDraft ?? ""}
                  onChange={(event) => workspace.changeDomain(event.target.value)}
                  placeholder="https://h5.example.com"
                  className="pisa-mono max-w-lg"
                  disabled={domainLoading || domainSaving}
                  allowClear
                />
                <Button
                  type="primary"
                  icon={<SaveOutlined />}
                  loading={domainSaving}
                  disabled={!domainDirty || domainLoading}
                  onClick={() => void workspace.saveDomain()}
                >
                  保存业务域名
                </Button>
              </div>
              <p className="m-0 text-xs pisa-text-secondary">
                填写 HTTPS 来源，路径与路由由系统拼接。留空时使用默认访问来源{!domain && origin ? " " + origin : ""}。
              </p>
            </>
          ) : !domainError && <Skeleton active paragraph={false} />}
        </div>
      </section>

      <Segmented
        className="self-start xl:!hidden"
        aria-label="业务页面视图"
        options={[{ label: "页面目录", value: "directory" }, { label: "实时预览", value: "preview" }]}
        value={view}
        onChange={setView}
      />
      <div className="grid min-w-0 items-start gap-4 xl:grid-cols-[minmax(0,5fr)_minmax(0,7fr)]">
        <section className={"pisa-panel " + (view === "directory" ? "" : "hidden xl:flex")}>
          <div className="pisa-panel-head">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="pisa-panel-title">页面目录</h2>
              {manifest && (
                <Tag color={manifest.source === "remote" ? "green" : "orange"}>
                  {manifest.source === "remote" ? "远程清单" : "本地清单"}
                </Tag>
              )}
            </div>
            <div className="pisa-page-actions">
              <Button size="small" icon={<ReloadOutlined />} loading={manifestLoading} onClick={() => void workspace.loadManifest()}>
                刷新清单
              </Button>
              <Button size="small" icon={<ApiOutlined />} disabled={!manifest || domain === undefined} onClick={() => setApisOpen(true)}>
                查看接口{manifestCalls?.length ? "（" + manifestCalls.length + "）" : ""}
              </Button>
            </div>
          </div>
          <div className="pisa-panel-body space-y-3">
            <div className="space-y-2" id="admin-config-business-nav">
              {navError && (
                <Alert
                  type="error"
                  showIcon
                  message={navError}
                  action={!navDraft ? <Button size="small" onClick={() => void workspace.loadNav()}>重试导航</Button> : undefined}
                />
              )}
              {navDraft ? (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-[var(--pisa-page-subtle)] p-3">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm pisa-text-primary">右上角导航</span>
                    <Switch
                      size="small"
                      aria-label="右上角导航"
                      checked={navDraft.enabled}
                      disabled={navLoading || navSaving}
                      onChange={workspace.changeNav}
                    />
                    <Tag color={navDraft.enabled ? "blue" : "default"}>
                      {navDraft.enabled ? "已开启 " + totalNavEnabled + " / " + pages.length : "已关闭"}
                    </Tag>
                  </div>
                  <Button
                    size="small"
                    icon={<SaveOutlined />}
                    loading={navSaving}
                    disabled={!navDirty || navLoading}
                    onClick={() => void workspace.saveNav()}
                  >
                    保存导航
                  </Button>
                </div>
              ) : !navError && <Skeleton active paragraph={false} />}
            </div>

            {manifest?.remoteError && (
              <Alert type="info" showIcon message="远程清单暂不可达，当前显示本地清单" description={manifest.remoteError} />
            )}
            {manifestError && <Alert type="error" showIcon message={manifestError} />}
            {manifest ? (
              <>
                <Input
                  aria-label="搜索业务页面"
                  prefix={<SearchOutlined />}
                  placeholder="搜索页面标题或路由"
                  value={search}
                  onChange={(event) => workspace.updateList({ search: event.target.value })}
                  allowClear
                />
                <Segmented aria-label="页面分类" size="small" value={category} options={CATEGORIES}
                  onChange={(value) => workspace.updateList({ category: value })} />
                {filteredPages.length ? (
                  <ul className="m-0 max-h-[680px] list-none overflow-y-auto p-0">
                    {filteredPages.map((page) => {
                      const active = selectedPage?.key === page.key;
                      const pageNavEnabled = navDraft && resolvePageNavEnabled(page, navDraft);
                      return (
                        <li key={page.key} className="flex flex-wrap items-center gap-x-2 border-b border-[var(--pisa-page-line)] py-2 last:border-b-0">
                          <button
                            type="button"
                            aria-pressed={active}
                            className={"min-w-0 flex-1 rounded-md px-2 py-1.5 text-left hover:bg-[var(--pisa-page-hover)] "
                              + (active ? "bg-[var(--pisa-shell-accent-bg)] text-[var(--pisa-shell-accent-text)]" : "pisa-text-primary")}
                            onClick={() => { workspace.updateList({ selectedKey: page.key }); setView("preview"); }}
                          >
                            <span className="block truncate text-sm font-medium">{page.title}</span>
                            <span className="block truncate text-xs pisa-text-secondary">{page.path}</span>
                            {page.subtitle && <span className="block truncate text-xs pisa-text-secondary">{page.subtitle}</span>}
                          </button>
                          <div className="flex shrink-0 items-center gap-1">
                            <Tag color={page.status === "ready" ? "green" : "default"} className="!mr-0">
                              {page.status === "ready" ? "已上线" : "占位"}
                            </Tag>
                            <Tooltip title="在 H5 右上角导航中显示">
                              <Switch
                                size="small"
                                aria-label={page.title + "导航"}
                                checked={!!pageNavEnabled}
                                disabled={!navDraft?.enabled || navLoading || navSaving}
                                onChange={(checked) => workspace.changePageNav(page, checked)}
                              />
                            </Tooltip>
                            <Tooltip title="复制完整页面地址">
                              <Button size="small" type="text" aria-label={"复制 " + page.title + " 地址"} icon={<CopyOutlined />}
                                onClick={() => void copyText(buildH5BusinessUrl(origin, page.path), "完整页面地址")} />
                            </Tooltip>
                            <Tooltip title="复制路由路径">
                              <Button size="small" type="text" onClick={() => void copyText(page.path, "路由路径")}>路由</Button>
                            </Tooltip>
                          </div>
                          <div className="flex w-full flex-wrap items-center gap-1 px-2 pt-1 text-xs pisa-text-secondary">
                            <span>{page.recommendedOpenMode === "fullscreen_web" ? "建议全屏打开" : "建议网页打开"}</span>
                            {page.supportsMockUser && <span>· 支持模拟用户</span>}
                          </div>
                        </li>
                      );
                    })}
                  </ul>
                ) : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配的业务页面" />}
              </>
            ) : !manifestError && <Skeleton active />}
          </div>
        </section>

        <div className={"min-w-0 " + (view === "preview" ? "" : "hidden xl:block")}>
          <BusinessPagePreview
            page={selectedPage}
            origin={origin}
            navConfig={previewNav}
            token={preview?.token}
            revision={previewRevision}
            loading={previewLoading}
            error={previewError}
            refresh={() => void workspace.loadPreview()}
            copy={copyText}
          />
        </div>
      </div>

      {apisOpen && manifest && (
        <BusinessPageApisModal
          pages={manifest.pages}
          apiCalls={manifest.apiCalls}
          origin={origin}
          savedDomain={domain ?? manifest.domain}
          fallback={manifest.source === "local_artifact" && !!manifest.remoteError}
          onClose={() => setApisOpen(false)}
        />
      )}
      <BusinessDomainReplaceModal
        open={replaceOpen}
        currentDomain={domainDraft?.trim() || domain || ""}
        onClose={() => setReplaceOpen(false)}
        onReplaced={async ({ savedDomain }) => {
          await Promise.all([refreshRemote(), workspace.applyReplacement(savedDomain)]);
        }}
      />
    </div>
  );
}
