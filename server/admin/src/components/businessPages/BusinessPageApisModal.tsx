import { useCallback, useEffect, useMemo, useState } from "react";
import { Alert, Button, Empty, Modal, Space, Spin, Tag, Typography, message } from "antd";
import { ApiOutlined, CopyOutlined, ReloadOutlined, SafetyCertificateOutlined } from "@ant-design/icons";
import {
  fetchBusinessApiManifest,
  fetchH5ApiProxyPolicy,
  saveH5ApiProxyPolicy,
  type BusinessApiManifestItem,
  type ProxyPolicy,
} from "../../api/h5ApiProxy";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import type { H5PageApiCall, H5PageManifestItem } from "../../types/businessPages";
import { ModalTitle } from "../ui/ModalTitle";
import {
  apiCallKey,
  applyPageApiAuthorization,
  canAuthorizeBusinessOrigin,
  collectManifestApiCalls,
  inspectPageApiAuthorization,
} from "./pageApiAuthorization";

type Props = {
  pages: H5PageManifestItem[];
  apiCalls?: H5PageApiCall[];
  origin: string;
  savedDomain: string;
  fallback: boolean;
  onClose: () => void;
};

const AUTH_LABELS = { none: "无需凭证", device: "仅设备", optional: "自动识别账号", user: "必须登录" };
const STATUS_LABELS = {
  granted: { color: "green", label: "已放开" },
  missing: { color: "orange", label: "未授权" },
  disabled: { color: "orange", label: "规则已停用" },
  extend: { color: "orange", label: "待补充查询参数" },
  manual: { color: "default", label: "需手动确认" },
};
const errorText = (e: unknown) => (e instanceof Error ? e.message : "操作失败");

export function BusinessPageApisModal({ pages, apiCalls, origin, savedDomain, fallback, onClose }: Props) {
  const [policy, setPolicy] = useState<ProxyPolicy>();
  const [catalog, setCatalog] = useState<BusinessApiManifestItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");

  const calls = useMemo(() => collectManifestApiCalls(pages, apiCalls), [pages, apiCalls]);
  const allowHttpOrigin = Boolean(policy?.allowHttpOrigin);
  const canUseOrigin = useMemo(
    () => canAuthorizeBusinessOrigin(origin, savedDomain, allowHttpOrigin),
    [origin, savedDomain, allowHttpOrigin],
  );
  const isHttpOrigin = origin.startsWith("http://");

  const load = useCallback(async () => {
    setLoading(true);
    setError("");
    setPolicy(undefined);
    try {
      const [data, entries] = await Promise.all([fetchH5ApiProxyPolicy(), fetchBusinessApiManifest()]);
      setPolicy(data);
      setCatalog(entries);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (calls?.length) void load();
    else setLoading(false);
  }, [load, calls]);

  const rows = useMemo(
    () => (policy && calls ? inspectPageApiAuthorization(calls, catalog, policy, origin) : []),
    [policy, calls, catalog, origin],
  );
  const changes = useMemo(() => rows.filter((row) => row.next), [rows]);
  const grantedCount = useMemo(() => rows.filter((row) => row.status === "granted").length, [rows]);
  const domainRule = policy?.rules.find((rule) => rule.origin === origin);

  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text);
      void message.success("已复制");
    } catch {
      void message.error("复制失败，请手动复制");
    }
  }

  async function grant() {
    if (!policy || !canUseOrigin || !changes.length || saving) return;
    setSaving(true);
    setError("");
    try {
      const next = applyPageApiAuthorization(policy, origin, rows);
      const saved = await saveH5ApiProxyPolicy(next);
      setPolicy(saved);
      const enabled = saved.enabled && saved.rules.find((rule) => rule.origin === origin)?.enabled;
      void message.success(enabled ? "全部 H5 接口白名单已保存" : "接口白名单已保存，代理或域名开关仍关闭");
    } catch (e) {
      setError(errorText(e) + "；请重新加载权限配置后再试");
      setPolicy(undefined);
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal
      open
      title={<ModalTitle icon={<ApiOutlined />} title="H5 全部页面 · 调用接口" />}
      width={MODAL_WIDTH.lg}
      onCancel={onClose}
      closable={!saving}
      maskClosable={!saving}
      footer={
        <Space wrap>
          <Button
            icon={<CopyOutlined />}
            disabled={!calls?.length}
            onClick={() => void copy([...new Set(calls?.map((call) => call.path))].join("\n"))}
          >
            复制全部路径
          </Button>
          <Button onClick={onClose} disabled={saving}>
            关闭
          </Button>
          <Button
            type="primary"
            icon={<SafetyCertificateOutlined />}
            loading={saving}
            disabled={!canUseOrigin || loading || !changes.length}
            onClick={() => void grant()}
          >
            一键放开{changes.length ? `（${changes.length}）` : ""}
          </Button>
        </Space>
      }
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <Typography.Text>授权域名：</Typography.Text>
            <Typography.Text code>{origin || "未配置"}</Typography.Text>
            {calls && (
              <Tag className="!mr-0">
                共 {calls.length} 条接口{policy ? ` · 已放开 ${grantedCount}/${calls.length}` : ""}
              </Tag>
            )}
          </div>
          <div>
            <Typography.Text type="secondary">
              统一汇总 H5 全部页面的业务接口依赖并自动合并固定查询参数；快捷授权保存到当前域名的请求代理白名单，不影响其他域名。
            </Typography.Text>
          </div>
        </div>

        {!loading && !canUseOrigin && (
          <Alert
            showIcon
            type="warning"
            message={
              allowHttpOrigin
                ? "请先配置有效的业务域名（开发模式支持 HTTP/HTTPS），才可一键放开。"
                : "请先保存正式 HTTPS 业务域名，才可一键放开。"
            }
          />
        )}
        {allowHttpOrigin && isHttpOrigin && canUseOrigin && (
          <Alert
            showIcon
            type="info"
            message="开发模式已启用 HTTP 一键放开，白名单规则仅对开发构建客户端生效。"
          />
        )}
        {fallback && (
          <Alert
            showIcon
            type="warning"
            message="当前使用本地构建产物的页面清单，可能与远程页面版本不同，请确认后授权。"
          />
        )}

        {calls === undefined ? (
          <Empty description="页面清单尚未声明接口或声明格式无效，请更新 H5 构建产物。" />
        ) : !calls.length ? (
          <Empty description="当前页面清单未声明需代理的接口" />
        ) : (
          <>
            {error && (
              <Alert
                showIcon
                type="error"
                message={error}
                action={
                  <Button size="small" icon={<ReloadOutlined />} onClick={() => void load()}>
                    重新加载
                  </Button>
                }
              />
            )}
            {policy && (!policy.enabled || domainRule?.enabled === false) && (
              <Alert
                showIcon
                type="info"
                message="代理总开关或该域名开关已关闭，添加规则后仍需在 H5 请求代理中开启。"
              />
            )}
            {loading && <Spin />}
            {calls.map((call) => {
              const row = rows.find((item) => apiCallKey(item.call) === apiCallKey(call));
              const status = row && STATUS_LABELS[row.status];
              const usedByAll = pages.length > 0 && call.pageTitles.length >= pages.length;
              return (
                <div key={apiCallKey(call)} className="rounded-lg border border-slate-200 dark:border-slate-700 p-3 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Space wrap>
                      <Tag color={call.method === "POST" ? "blue" : "cyan"}>{call.method}</Tag>
                      <Typography.Text strong>{row?.catalog?.name || "业务接口"}</Typography.Text>
                      {status && <Tag color={status.color}>{status.label}</Tag>}
                    </Space>
                    <Button type="text" size="small" icon={<CopyOutlined />} onClick={() => void copy(call.path)}>
                      复制路径
                    </Button>
                  </div>
                  <Typography.Text code className="break-all">
                    {call.path}
                  </Typography.Text>
                  {call.query && (
                    <div className="text-sm">
                      固定查询参数：
                      {Object.entries(call.query).map(([key, values]) => (
                        <Tag key={key}>
                          {key} = {values.join(" / ")}
                        </Tag>
                      ))}
                    </div>
                  )}
                  {call.pageTitles.length > 0 && (
                    <div className="flex flex-wrap items-center gap-1 text-xs text-slate-500 dark:text-slate-400">
                      <span>涉及页面：</span>
                      {usedByAll ? (
                        <Tag className="!mr-0">全部页面（公共）</Tag>
                      ) : (
                        call.pageTitles.map((title) => (
                          <Tag key={title} className="!mr-0">
                            {title}
                          </Tag>
                        ))
                      )}
                    </div>
                  )}
                  {row?.catalog && (
                    <div>
                      <Typography.Text type="secondary">
                        {row.catalog.description} · {AUTH_LABELS[row.catalog.auth]}
                      </Typography.Text>
                    </div>
                  )}
                  {row?.reason && <Typography.Text type="secondary">{row.reason}</Typography.Text>}
                </div>
              );
            })}
            {rows.some((row) => row.status === "manual") && (
              <Alert
                showIcon
                type="warning"
                message="未登记或规则存在冲突的接口不会被自动授权，请在 H5 请求代理中手动确认。"
              />
            )}
          </>
        )}
      </div>
    </Modal>
  );
}
