import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Alert,
  Button,
  Card,
  Empty,
  Input,
  Segmented,
  Spin,
  Switch,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import {
  ApiOutlined,
  AppstoreOutlined,
  CopyOutlined,
  DesktopOutlined,
  ExportOutlined,
  GlobalOutlined,
  MobileOutlined,
  ReloadOutlined,
  SaveOutlined,
  SearchOutlined,
  SwapOutlined,
  UserOutlined,
} from "@ant-design/icons";
import {
  buildAdminPreviewIframeUrl,
  buildH5BusinessUrl,
  fetchBusinessPagesManifest,
  fetchBusinessPagesNavConfig,
  issueAdminPreviewToken,
  saveBusinessDomainConfig,
  saveBusinessPagesNavConfig,
} from "../api/businessPages";
import { BusinessDomainReplaceModal } from "../components/businessPages/BusinessDomainReplaceModal";
import { BusinessPageApisModal } from "../components/businessPages/BusinessPageApisModal";
import { collectManifestApiCalls } from "../components/businessPages/pageApiAuthorization";
import { adminCardClasses } from "../constants/theme";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import type {
  AdminPreviewTokenResult,
  BusinessPagesManifestResult,
  H5NavConfig,
  H5PageManifestItem,
  MockUserPresetKey,
} from "../types/businessPages";

const { Text } = Typography;

type ViewportPreset = "phone_390" | "phone_360" | "desktop";

function resolvePageNavEnabled(
  page: H5PageManifestItem,
  config: { pageSwitches: Record<string, boolean> },
): boolean {
  const configured = config.pageSwitches[page.key];
  return typeof configured === "boolean" ? configured : page.status === "ready";
}

const CATEGORY_OPTIONS = [
  { label: "全部", value: "all" },
  { label: "配额", value: "quota" },
  { label: "音质", value: "quality" },
  { label: "活动", value: "activity" },
  { label: "文档", value: "docs" },
];

const VIEWPORT_OPTIONS: Array<{ label: string; value: ViewportPreset }> = [
  { label: "390×844", value: "phone_390" },
  { label: "360×780", value: "phone_360" },
  { label: "桌面宽屏", value: "desktop" },
];

const MOCK_USER_OPTIONS: Array<{ label: string; value: MockUserPresetKey }> = [
  { label: "游客", value: "guest" },
  { label: "注册用户", value: "standard" },
  { label: "VIP 会员", value: "vip" },
];

export default function BusinessPagesPage() {
  const { refreshRemote } = useAdminConfigWorkspace();
  const [domainInput, setDomainInput] = useState("");
  const [savedDomain, setSavedDomain] = useState("");
  const [manifest, setManifest] = useState<BusinessPagesManifestResult | null>(null);
  const [previewTokenInfo, setPreviewTokenInfo] = useState<AdminPreviewTokenResult | null>(null);
  const [loading, setLoading] = useState(true);
  const [savingDomain, setSavingDomain] = useState(false);
  const [tokenError, setTokenError] = useState("");
  const [manifestError, setManifestError] = useState("");

  const [search, setSearch] = useState("");
  const [category, setCategory] = useState("all");
  const [selectedKey, setSelectedKey] = useState("quota-rules");

  const [viewport, setViewport] = useState<ViewportPreset>("phone_390");
  const [previewTheme, setPreviewTheme] = useState<"light" | "dark">(() =>
    typeof window !== "undefined" && window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light",
  );
  const [nativeHeader, setNativeHeader] = useState(false);
  const [mockUserPreset, setMockUserPreset] = useState<MockUserPresetKey>("guest");
  const [iframeVersion, setIframeVersion] = useState(0);
  const [replaceModalOpen, setReplaceModalOpen] = useState(false);
  const [apiModalOpen, setApiModalOpen] = useState(false);

  const [savedNavConfig, setSavedNavConfig] = useState<H5NavConfig>({
    enabled: true,
    pageSwitches: {},
    updatedAt: 0,
  });
  const [navDraft, setNavDraft] = useState<{ enabled: boolean; pageSwitches: Record<string, boolean> }>({
    enabled: true,
    pageSwitches: {},
  });
  const [savingNav, setSavingNav] = useState(false);

  const iframeRef = useRef<HTMLIFrameElement | null>(null);

  const loadWorkspace = useCallback(async (domainOverride?: string) => {
    setLoading(true);
    setManifestError("");
    setTokenError("");
    try {
      const [manifestData, tokenData, navData] = await Promise.all([
        fetchBusinessPagesManifest(domainOverride !== undefined ? { domain: domainOverride } : undefined),
        issueAdminPreviewToken(),
        fetchBusinessPagesNavConfig(),
      ]);
      setManifest(manifestData);
      setSavedDomain(manifestData.domain);
      if (domainOverride === undefined) {
        setDomainInput(manifestData.domain);
      }
      setPreviewTokenInfo(tokenData);
      setSavedNavConfig(navData);
      setNavDraft({ enabled: navData.enabled, pageSwitches: { ...navData.pageSwitches } });
      setSelectedKey((prev) =>
        manifestData.pages.some((p) => p.key === prev) ? prev : manifestData.pages[0]?.key ?? "",
      );
    } catch (e) {
      const msg = e instanceof Error ? e.message : "加载业务页面数据失败";
      setManifestError(msg);
      setTokenError(msg);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadWorkspace();
  }, [loadWorkspace]);

  const effectiveOrigin = useMemo(
    () => (manifest?.domain || manifest?.effectiveOrigin || "").trim(),
    [manifest],
  );

  const allManifestApiCalls = useMemo(
    () => (manifest ? collectManifestApiCalls(manifest.pages, manifest.apiCalls) : undefined),
    [manifest],
  );

  const enabledNavCount = useMemo(() => {
    const pages = manifest?.pages ?? [];
    return pages.filter((page) => resolvePageNavEnabled(page, navDraft)).length;
  }, [manifest, navDraft]);

  const navDirty = useMemo(() => {
    if (navDraft.enabled !== savedNavConfig.enabled) return true;
    const pages = manifest?.pages ?? [];
    return pages.some(
      (page) => resolvePageNavEnabled(page, navDraft) !== resolvePageNavEnabled(page, savedNavConfig),
    );
  }, [manifest, navDraft, savedNavConfig]);

  const filteredPages = useMemo(() => {
    const pages = manifest?.pages ?? [];
    const keyword = search.trim().toLowerCase();
    return pages.filter((page) => {
      if (category !== "all" && page.category !== category) return false;
      if (!keyword) return true;
      return (
        page.title.toLowerCase().includes(keyword) ||
        page.subtitle.toLowerCase().includes(keyword) ||
        page.path.toLowerCase().includes(keyword) ||
        page.key.toLowerCase().includes(keyword)
      );
    });
  }, [manifest, search, category]);

  const selectedPage: H5PageManifestItem | null = useMemo(() => {
    const pages = manifest?.pages ?? [];
    return pages.find((p) => p.key === selectedKey) ?? pages[0] ?? null;
  }, [manifest, selectedKey]);

  const selectedBusinessUrl = useMemo(() => {
    if (!selectedPage) return "";
    if (!effectiveOrigin) return `/h5/#${selectedPage.path}`;
    return buildH5BusinessUrl(effectiveOrigin, selectedPage.path);
  }, [selectedPage, effectiveOrigin]);

  const previewIframeUrl = useMemo(() => {
    if (!selectedPage || !effectiveOrigin || !previewTokenInfo?.token) return "";
    return buildAdminPreviewIframeUrl(effectiveOrigin, selectedPage.path, previewTokenInfo.token, {
      theme: previewTheme,
      nativeHeader,
      mockUserPreset,
      platform: viewport === "desktop" ? "pc" : "mobile",
    });
  }, [selectedPage, effectiveOrigin, previewTokenInfo, previewTheme, nativeHeader, mockUserPreset, viewport]);

  const pushPreviewContext = useCallback(() => {
    const win = iframeRef.current?.contentWindow;
    if (!win || !effectiveOrigin) return;
    try {
      const targetOrigin = new URL(effectiveOrigin).origin;
      win.postMessage(
        {
          type: "pisa-h5-preview-context",
          theme: previewTheme,
          nativeHeader,
          mockUserPreset,
          platform: viewport === "desktop" ? "pc" : "mobile",
          navConfig: savedNavConfig,
        },
        targetOrigin,
      );
    } catch {
      // 忽略无效域名
    }
  }, [effectiveOrigin, previewTheme, nativeHeader, mockUserPreset, viewport, savedNavConfig]);

  useEffect(() => {
    pushPreviewContext();
  }, [pushPreviewContext]);

  const handleSaveNavConfig = async () => {
    const pages = manifest?.pages ?? [];
    if (pages.length === 0) return;
    setSavingNav(true);
    try {
      const normalizedSwitches: Record<string, boolean> = { ...navDraft.pageSwitches };
      for (const page of pages) {
        normalizedSwitches[page.key] = resolvePageNavEnabled(page, navDraft);
      }
      const saved = await saveBusinessPagesNavConfig({
        enabled: navDraft.enabled,
        pageSwitches: normalizedSwitches,
      });
      setSavedNavConfig(saved);
      setNavDraft({ enabled: saved.enabled, pageSwitches: { ...saved.pageSwitches } });
      void message.success("导航配置已保存");
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "保存导航配置失败");
    } finally {
      setSavingNav(false);
    }
  };

  const handleSaveDomain = async () => {
    setSavingDomain(true);
    try {
      const saved = await saveBusinessDomainConfig(domainInput);
      setSavedDomain(saved.domain);
      setDomainInput(saved.domain);
      void message.success(saved.domain ? "业务域名已保存，正在刷新清单" : "已清空自定义业务域名");
      await loadWorkspace();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "保存业务域名失败");
    } finally {
      setSavingDomain(false);
    }
  };

  const handleRefreshPreview = async () => {
    setTokenError("");
    try {
      const tokenData = await issueAdminPreviewToken();
      setPreviewTokenInfo(tokenData);
      setIframeVersion((v) => v + 1);
    } catch (e) {
      const msg = e instanceof Error ? e.message : "签发预览令牌失败";
      setTokenError(msg);
      void message.error(msg);
    }
  };

  const copyText = async (text: string, label: string) => {
    try {
      await navigator.clipboard.writeText(text);
      void message.success(`已复制${label}`);
    } catch {
      void message.error("复制失败，请手动复制");
    }
  };

  const domainDirty = domainInput.trim().replace(/\/+$/, "") !== savedDomain;

  return (
    <div className="space-y-4">
      <Card className={adminCardClasses} size="small">
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2">
              <GlobalOutlined className="text-blue-500 text-base" />
              <span className="text-base font-semibold text-slate-800 dark:text-slate-100">H5 业务域名与页面清单</span>
              {manifest && (
                <Tag color={manifest.source === "remote" ? "green" : "orange"} className="!mr-0">
                  {manifest.source === "remote" ? "远程清单实时拉取" : "本地构建产物回落"}
                </Tag>
              )}
              {manifest && <Tag className="!mr-0">共 {manifest.pages.length} 个页面</Tag>}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <Button
                icon={<ReloadOutlined />}
                loading={loading}
                onClick={() => void loadWorkspace()}
              >
                刷新清单
              </Button>
              <Button
                icon={<SwapOutlined />}
                onClick={() => setReplaceModalOpen(true)}
              >
                批量替换旧域名
              </Button>
            </div>
          </div>

          <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
            <Input
              value={domainInput}
              onChange={(e) => setDomainInput(e.target.value)}
              placeholder="输入纯域名 origin，例如 https://h5.example.com（勿附带 /h5 路径）"
              prefix={<GlobalOutlined className="text-slate-400" />}
              className="flex-1 font-mono"
              allowClear
            />
            <Button
              type="primary"
              icon={<SaveOutlined />}
              loading={savingDomain}
              disabled={!domainDirty && Boolean(savedDomain)}
              onClick={() => void handleSaveDomain()}
            >
              保存业务域名
            </Button>
          </div>

          <Text type="secondary" className="text-xs">
            客户端打开地址统一按{" "}
            <Text code className="text-xs">
              {"{业务域名}/h5/#<路由路径>"}
            </Text>{" "}
            拼接；后台预览将携带后端临时 HMAC 授权参数{" "}
            <Text code className="text-xs">previewType=admin</Text>，不影响手机/PC 客户端无桥接拦截校验。
          </Text>

          {!savedDomain && manifest && (
            <Alert
              type="warning"
              showIcon
              message="尚未保存正式业务域名"
              description={`当前暂使用本地访问源 ${effectiveOrigin || "（空）"} 预览页面，建议部署后配置正式 HTTPS 域名，以便在公告（强制 HTTPS）、侧栏与九宫格中安全引用。`}
            />
          )}

          {manifest?.remoteError && (
            <Alert
              type="info"
              showIcon
              message="远程页面清单暂不可达，已自动切换本地构建产物清单"
              description={manifest.remoteError}
            />
          )}

          {manifestError && <Alert type="error" showIcon message={manifestError} />}
        </div>
      </Card>

      <div className="grid grid-cols-1 gap-4 xl:grid-cols-12">
        {/* 左侧业务页面清单 */}
        <Card
          className={`${adminCardClasses} xl:col-span-5`}
          size="small"
          title={
            <div className="flex items-center gap-2">
              <AppstoreOutlined className="text-blue-500" />
              <span>页面目录</span>
            </div>
          }
          extra={
            <Button
              size="small"
              icon={<ApiOutlined />}
              disabled={!manifest}
              onClick={() => setApiModalOpen(true)}
            >
              调用接口{allManifestApiCalls?.length ? `（${allManifestApiCalls.length}）` : ""}
            </Button>
          }
        >
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200/80 bg-slate-50/70 px-3 py-2 dark:border-slate-700/70 dark:bg-slate-900/50">
              <div className="flex flex-wrap items-center gap-2 text-xs">
                <span className="font-medium text-slate-700 dark:text-slate-200">右上角导航</span>
                <Switch
                  size="small"
                  checked={navDraft.enabled}
                  onChange={(checked) => setNavDraft((prev) => ({ ...prev, enabled: checked }))}
                />
                <Tag color={navDraft.enabled ? "blue" : "default"} className="!mr-0">
                  {navDraft.enabled ? `已开 ${enabledNavCount}/${manifest?.pages.length ?? 0}` : "已隐藏"}
                </Tag>
              </div>
              <Button
                size="small"
                type="primary"
                icon={<SaveOutlined />}
                loading={savingNav}
                disabled={!navDirty || !manifest?.pages.length}
                onClick={() => void handleSaveNavConfig()}
              >
                保存导航
              </Button>
            </div>

            <Input
              allowClear
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              prefix={<SearchOutlined className="text-slate-400" />}
              placeholder="搜索标题、路由（如 /quota-rules）…"
            />

            <Segmented
              block
              size="small"
              options={CATEGORY_OPTIONS}
              value={category}
              onChange={(val) => setCategory(String(val))}
            />

            {loading && !manifest ? (
              <div className="flex justify-center py-12">
                <Spin tip="加载页面清单…" />
              </div>
            ) : filteredPages.length === 0 ? (
              <Empty description="没有匹配的业务页面" />
            ) : (
              <div className="space-y-2 max-h-[680px] overflow-y-auto pr-1">
                {filteredPages.map((page) => {
                  const selected = selectedPage?.key === page.key;
                  const fullUrl = effectiveOrigin ? buildH5BusinessUrl(effectiveOrigin, page.path) : `/h5/#${page.path}`;
                  const pageNavChecked = resolvePageNavEnabled(page, navDraft);
                  return (
                    <div
                      key={page.key}
                      role="button"
                      tabIndex={0}
                      onClick={() => setSelectedKey(page.key)}
                      onKeyDown={(e) => {
                        if (e.target === e.currentTarget && (e.key === "Enter" || e.key === " ")) {
                          e.preventDefault();
                          setSelectedKey(page.key);
                        }
                      }}
                      className={`rounded-xl border p-3 cursor-pointer transition-all ${
                        selected
                          ? "border-blue-500/70 bg-blue-50/70 ring-2 ring-blue-500/20 dark:border-blue-400/70 dark:bg-blue-950/35"
                          : "border-slate-200/90 bg-white/60 hover:border-slate-300 dark:border-slate-700/70 dark:bg-slate-900/50 dark:hover:border-slate-600"
                      }`}
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span className="font-semibold text-sm text-slate-800 dark:text-slate-100">
                              {page.title}
                            </span>
                            <Tag color={page.status === "ready" ? "green" : "default"} className="!mr-0">
                              {page.status === "ready" ? "已上线" : "占位"}
                            </Tag>
                            {page.supportsMockUser && (
                              <Tag color="purple" className="!mr-0">
                                模拟用户
                              </Tag>
                            )}
                          </div>
                          <div className="mt-1 flex flex-wrap items-center gap-1.5">
                            <Tag color="cyan" className="!mr-0 font-mono text-xs">
                              #{page.path}
                            </Tag>
                            <Tag className="!mr-0 text-xs">
                              {page.recommendedOpenMode === "fullscreen_web" ? "建议 fullscreen_web" : "建议 web"}
                            </Tag>
                          </div>
                        </div>

                        <div className="flex shrink-0 items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
                          <Tooltip
                            title={
                              navDraft.enabled
                                ? pageNavChecked
                                  ? "点击在 H5 右上角导航中隐藏此页"
                                  : "点击在 H5 右上角导航中显示此页"
                                : "右上角导航总开关已关闭"
                            }
                          >
                            <span className="inline-flex items-center gap-1 pr-0.5 text-xs text-slate-500 dark:text-slate-400">
                              <span>导航</span>
                              <Switch
                                size="small"
                                checked={pageNavChecked}
                                disabled={!navDraft.enabled}
                                onChange={(checked) =>
                                  setNavDraft((prev) => ({
                                    ...prev,
                                    pageSwitches: { ...prev.pageSwitches, [page.key]: checked },
                                  }))
                                }
                              />
                            </span>
                          </Tooltip>

                          <Tooltip title="复制客户端完整地址">
                            <Button
                              size="small"
                              type="text"
                              icon={<CopyOutlined />}
                              onClick={() => void copyText(fullUrl, "完整页面地址")}
                            />
                          </Tooltip>
                          <Tooltip title="复制路由路径">
                            <Button
                              size="small"
                              type="text"
                              onClick={() => void copyText(page.path, "路由路径")}
                            >
                              路由
                            </Button>
                          </Tooltip>
                        </div>
                      </div>

                      {page.subtitle && (
                        <div className="mt-1.5 text-xs text-slate-500 dark:text-slate-400 line-clamp-2">
                          {page.subtitle}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </Card>

        {/* 右侧真实页面 iframe 实时预览 */}
        <Card
          className={`${adminCardClasses} xl:col-span-7`}
          size="small"
          title={
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                {viewport === "desktop" ? (
                  <DesktopOutlined className="text-blue-500" />
                ) : (
                  <MobileOutlined className="text-blue-500" />
                )}
                <span>实时交互预览{selectedPage ? ` · ${selectedPage.title}` : ""}</span>
              </div>
              {selectedBusinessUrl && (
                <div className="flex items-center gap-1.5">
                  <Button
                    size="small"
                    icon={<CopyOutlined />}
                    onClick={() => void copyText(selectedBusinessUrl, "完整页面地址")}
                  >
                    复制地址
                  </Button>
                  <Button
                    size="small"
                    icon={<ExportOutlined />}
                    disabled={!previewIframeUrl}
                    onClick={() => {
                      if (previewIframeUrl) window.open(previewIframeUrl, "_blank", "noopener,noreferrer");
                    }}
                  >
                    新标签预览
                  </Button>
                </div>
              )}
            </div>
          }
        >
          {!selectedPage ? (
            <Empty description="请在左侧选择一个业务页面" />
          ) : (
            <div className="space-y-3">
              {/* 客户端下发地址只读展示 */}
              <div className="flex items-center justify-between gap-2 rounded-lg border border-slate-200 dark:border-slate-700/70 bg-slate-50/80 dark:bg-slate-900/70 px-3 py-1.5 text-xs">
                <span className="shrink-0 text-slate-500 dark:text-slate-400">业务地址：</span>
                <span className="min-w-0 flex-1 truncate font-mono text-slate-700 dark:text-slate-200">
                  {selectedBusinessUrl}
                </span>
              </div>

              {/* 预览工具栏：视口 / 深浅色 / 顶栏模拟 / 模拟用户态 / 刷新 */}
              <div className="flex flex-wrap items-center justify-between gap-2.5 rounded-xl border border-slate-200/80 dark:border-slate-700/70 bg-white/50 dark:bg-slate-900/40 px-3 py-2">
                <div className="flex flex-wrap items-center gap-2">
                  <Segmented
                    size="small"
                    options={VIEWPORT_OPTIONS}
                    value={viewport}
                    onChange={(val) => setViewport(val as ViewportPreset)}
                  />
                  <Segmented
                    size="small"
                    options={[
                      { label: "浅色", value: "light" },
                      { label: "深色", value: "dark" },
                    ]}
                    value={previewTheme}
                    onChange={(val) => setPreviewTheme(val as "light" | "dark")}
                  />
                </div>

                <div className="flex flex-wrap items-center gap-3">
                  <Tooltip title={viewport === "desktop" ? "PC 桌面端已使用 yixi 原生风格页头，无移动端原生顶栏" : ""}>
                    <div className="flex items-center gap-1.5 text-xs">
                      <span className="text-slate-500 dark:text-slate-400">模拟原生顶栏</span>
                      <Switch
                        size="small"
                        disabled={viewport === "desktop"}
                        checked={viewport === "desktop" ? false : nativeHeader}
                        onChange={setNativeHeader}
                      />
                    </div>
                  </Tooltip>

                  <div className="flex items-center gap-1.5 text-xs">
                    <UserOutlined className="text-slate-400" />
                    <Segmented
                      size="small"
                      options={MOCK_USER_OPTIONS}
                      value={mockUserPreset}
                      onChange={(val) => setMockUserPreset(val as MockUserPresetKey)}
                    />
                  </div>

                  <Button size="small" icon={<ReloadOutlined />} onClick={() => void handleRefreshPreview()}>
                    重载预览
                  </Button>
                </div>
              </div>

              {tokenError && <Alert type="error" showIcon message={tokenError} />}

              {!previewIframeUrl ? (
                <div className="flex min-h-[420px] items-center justify-center rounded-2xl border border-dashed border-slate-300 dark:border-slate-700">
                  <Empty description="暂无可用预览地址或授权令牌" />
                </div>
              ) : (
                <div className="flex justify-center rounded-2xl bg-slate-100/80 dark:bg-slate-950/70 p-4 overflow-x-auto">
                  {viewport === "desktop" ? (
                    <iframe
                      key={`${selectedPage.key}-${iframeVersion}`}
                      ref={iframeRef}
                      title={`H5 Preview - ${selectedPage.title}`}
                      src={previewIframeUrl}
                      onLoad={pushPreviewContext}
                      className="h-[720px] w-full min-w-[780px] rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-black shadow-sm"
                    />
                  ) : (
                    <div
                      className="overflow-hidden rounded-[32px] border-[6px] border-slate-800 dark:border-slate-700 bg-black shadow-xl transition-all"
                      style={{
                        width: viewport === "phone_360" ? 372 : 402,
                        height: viewport === "phone_360" ? 780 : 844,
                      }}
                    >
                      <iframe
                        key={`${selectedPage.key}-${iframeVersion}`}
                        ref={iframeRef}
                        title={`H5 Preview - ${selectedPage.title}`}
                        src={previewIframeUrl}
                        onLoad={pushPreviewContext}
                        className="h-full w-full border-0 bg-white dark:bg-black"
                      />
                    </div>
                  )}
                </div>
              )}
            </div>
          )}
        </Card>
      </div>

      {apiModalOpen && manifest && (
        <BusinessPageApisModal
          pages={manifest.pages}
          apiCalls={manifest.apiCalls}
          origin={effectiveOrigin}
          savedDomain={savedDomain}
          fallback={manifest.source === "local_artifact" && !!manifest.remoteError}
          onClose={() => setApiModalOpen(false)}
        />
      )}
      <BusinessDomainReplaceModal
        open={replaceModalOpen}
        currentDomain={domainInput.trim() || savedDomain}
        onClose={() => setReplaceModalOpen(false)}
        onReplaced={async () => {
          await refreshRemote();
          await loadWorkspace();
        }}
      />
    </div>
  );
}
