import { useEffect, useMemo, useState } from "react";
import { Alert, Button, Empty, Input, Modal, Segmented, Spin, Tag, Typography } from "antd";
import { AppstoreOutlined, CheckCircleOutlined, LinkOutlined, ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { buildH5BusinessUrl, fetchBusinessPagesManifest } from "../../api/businessPages";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import type { BusinessPagesManifestResult, H5PageManifestItem } from "../../types/businessPages";
import { ModalTitle } from "../ui/ModalTitle";

const { Text } = Typography;

export type BusinessPagePickSelection = {
  page: H5PageManifestItem;
  url: string;
  origin: string;
  recommendedOpenMode: "fullscreen_web" | "web";
  recommendedShowHeaderBar: boolean;
};

type Props = {
  onSelect: (selection: BusinessPagePickSelection) => void;
  requireHttps?: boolean;
  buttonText?: string;
  buttonSize?: "small" | "middle" | "large";
  disabled?: boolean;
};

const CATEGORY_OPTIONS = [
  { label: "全部", value: "all" },
  { label: "配额", value: "quota" },
  { label: "音质", value: "quality" },
  { label: "活动", value: "activity" },
  { label: "文档", value: "docs" },
  { label: "首页", value: "home" },
];

export function BusinessPageLinkPicker({
  onSelect,
  requireHttps = false,
  buttonText = "从业务页面选取",
  buttonSize = "small",
  disabled = false,
}: Props) {
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [manifest, setManifest] = useState<BusinessPagesManifestResult | null>(null);
  const [search, setSearch] = useState("");
  const [category, setCategory] = useState("all");

  const loadManifest = async () => {
    setLoading(true);
    setError("");
    try {
      const data = await fetchBusinessPagesManifest();
      setManifest(data);
    } catch (e) {
      setError(e instanceof Error ? e.message : "加载业务页面清单失败");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (!open) return;
    void loadManifest();
  }, [open]);

  const effectiveOrigin = (manifest?.domain || manifest?.effectiveOrigin || "").trim();
  const missingSavedDomain = Boolean(manifest && !manifest.domain);
  const httpsBlocked = requireHttps && effectiveOrigin.startsWith("http://");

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

  const handlePick = (page: H5PageManifestItem) => {
    if (!effectiveOrigin || httpsBlocked) return;
    const url = buildH5BusinessUrl(effectiveOrigin, page.path);
    onSelect({
      page,
      url,
      origin: effectiveOrigin,
      recommendedOpenMode: page.recommendedOpenMode,
      recommendedShowHeaderBar: page.recommendedShowHeaderBar,
    });
    setOpen(false);
  };

  return (
    <>
      <Button
        size={buttonSize}
        icon={<AppstoreOutlined />}
        disabled={disabled}
        onClick={() => setOpen(true)}
      >
        {buttonText}
      </Button>

      <Modal
        open={open}
        centered
        width={MODAL_WIDTH.lg}
        title={
          <ModalTitle
            icon={<AppstoreOutlined className="text-blue-500" />}
            title="从 H5 业务页面选取"
            extra={manifest?.domain ? <Tag color="blue" className="!mr-0">{manifest.domain}</Tag> : undefined}
          />
        }
        onCancel={() => setOpen(false)}
        footer={[
          <Button key="manage" type="link" onClick={() => { setOpen(false); navigate("/business-pages?tab=pages"); }}>
            前往「业务页面」配置域名
          </Button>,
          <Button key="close" onClick={() => setOpen(false)}>
            关闭
          </Button>,
        ]}
        destroyOnClose
      >
        <div className={MODAL_BODY_SCROLL_CLASS}>
          {missingSavedDomain && (
            <Alert
              type="warning"
              showIcon
              message="尚未在【业务页面】保存正式业务域名"
              description={`当前暂借回落地址 ${effectiveOrigin || "（空）"} 生成示例链接；如用于客户端正式下发，建议先配置正式 HTTPS 业务域名。`}
            />
          )}

          {httpsBlocked && (
            <Alert
              type="error"
              showIcon
              message="公告模块仅支持 HTTPS 链接"
              description={`当前业务域名为 ${effectiveOrigin}（HTTP），不满足公告 HTTPS 安全要求，请先前往【业务页面】配置 HTTPS 业务域名。`}
            />
          )}

          {manifest?.remoteError && (
            <Alert
              type="info"
              showIcon
              message="远程清单读取失败，已自动回落读取本地构建清单产物"
              description={manifest.remoteError}
            />
          )}

          {error && <Alert type="error" showIcon message={error} />}

          <div className="flex flex-wrap items-center justify-between gap-2">
            <Input
              allowClear
              prefix={<SearchOutlined className="text-slate-400" />}
              placeholder="搜索页面名称、路由（如 /quota-rules）…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              className="max-w-xs"
            />
            <div className="flex items-center gap-2">
              <Segmented
                size="small"
                options={CATEGORY_OPTIONS}
                value={category}
                onChange={(val) => setCategory(String(val))}
              />
              <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => void loadManifest()}>
                刷新
              </Button>
            </div>
          </div>

          {loading && !manifest ? (
            <div className="flex justify-center py-12">
              <Spin tip="正在读取 H5 页面清单…" />
            </div>
          ) : filteredPages.length === 0 ? (
            <Empty description="没有匹配的业务页面" />
          ) : (
            <div className="space-y-2.5">
              {filteredPages.map((page) => {
                const targetUrl = effectiveOrigin ? buildH5BusinessUrl(effectiveOrigin, page.path) : `/h5/#${page.path}`;
                const pickDisabled = !effectiveOrigin || httpsBlocked;
                return (
                  <div
                    key={page.key}
                    className="flex flex-col gap-2 rounded-xl border border-slate-200 dark:border-slate-700/80 bg-white/70 dark:bg-slate-900/60 p-3 sm:flex-row sm:items-center sm:justify-between"
                  >
                    <div className="min-w-0 flex-1 space-y-1">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="font-semibold text-slate-800 dark:text-slate-100">{page.title}</span>
                        <Tag color={page.status === "ready" ? "green" : "default"} className="!mr-0">
                          {page.status === "ready" ? "已上线" : "占位页"}
                        </Tag>
                        <Tag color="cyan" className="!mr-0 font-mono text-xs">
                          #{page.path}
                        </Tag>
                        <Tag className="!mr-0 text-xs">
                          推荐: {page.recommendedOpenMode === "fullscreen_web" ? "全屏沉浸（去双顶栏）" : "常规内置页"}
                        </Tag>
                      </div>
                      {page.subtitle && (
                        <Text type="secondary" className="block text-xs">
                          {page.subtitle}
                        </Text>
                      )}
                      <div className="flex items-center gap-1 text-xs font-mono text-slate-500 dark:text-slate-400 break-all">
                        <LinkOutlined />
                        <span>{targetUrl}</span>
                      </div>
                    </div>

                    <Button
                      type="primary"
                      size="small"
                      icon={<CheckCircleOutlined />}
                      disabled={pickDisabled}
                      onClick={() => handlePick(page)}
                    >
                      选取填入
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </Modal>
    </>
  );
}
