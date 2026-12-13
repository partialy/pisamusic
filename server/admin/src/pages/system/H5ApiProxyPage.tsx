import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Input, Popconfirm, Select, Space, Switch, Typography } from "antd";
import { CopyOutlined, DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import { fetchH5ApiProxyPolicy, saveH5ApiProxyPolicy, fetchBusinessApiManifest, type BusinessApiManifestItem, type ProxyPolicy, type ProxyOrigin, type ProxyEndpoint, type ProxyAuth } from "../../api/h5ApiProxy";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";
import { useSystemSettingsEditor } from "../../hooks/useSystemSettingsEditor";
import { BusinessApiPicker } from "../../components/h5ApiProxy/BusinessApiPicker";

const AUTH_OPTIONS: { value: ProxyAuth; label: string }[] = [
  { value: "none", label: "无需凭证" }, { value: "device", label: "仅设备" },
  { value: "optional", label: "自动识别账号" }, { value: "user", label: "必须登录" },
];
const emptyEndpoint = (): ProxyEndpoint => ({ method: "GET", path: "", auth: "none", enabled: true });
const errorText = (error: unknown) => error instanceof Error ? error.message : "操作失败";

function EndpointEditor({ item, change, remove }: { item: ProxyEndpoint; change: (item: ProxyEndpoint) => void; remove: () => void }) {
  return <div className="rounded border border-[var(--pisa-page-line)] p-3 space-y-2">
    <Space wrap>
      <Switch aria-label="启用接口" checked={item.enabled} onChange={enabled => change({ ...item, enabled })} />
      <Select aria-label="请求方法" value={item.method} options={[{ value: "GET" }, { value: "POST" }]} onChange={method => change({ ...item, method })} />
      <Input aria-label="接口路径" placeholder="/api/config/announcements" style={{ width: 290, maxWidth: "100%" }} value={item.path} onChange={e => change({ ...item, path: e.target.value })} />
      <Select aria-label="鉴权模式" style={{ width: 140 }} options={AUTH_OPTIONS} value={item.auth} onChange={auth => change({ ...item, auth })} />
      <Input aria-label="备注" placeholder="备注（可选）" value={item.description ?? ""} onChange={e => change({ ...item, description: e.target.value })} />
      <Button danger type="text" icon={<DeleteOutlined />} onClick={remove} aria-label="删除接口" />
    </Space>
    {item.path === "/api/config/get" && <div>
      <Typography.Text type="secondary">允许读取的动态配置 ID（必须限制）</Typography.Text>
      <Select mode="tags" style={{ width: "100%" }} value={item.query?.id ?? []} placeholder="输入配置 ID 后回车"
        onChange={id => change({ ...item, query: { id } })} />
    </div>}
    {item.path !== "/api/config/get" && item.query && <Alert type="info" showIcon message="此规则已有查询参数限制，修改路径时请重新确认。" action={<Button size="small" onClick={() => change({ ...item, query: undefined })}>清除限制</Button>} />}
  </div>;
}

export default function H5ApiProxyPage() {
  const editor = useSystemSettingsEditor("h5ApiProxy", "H5 请求代理", fetchH5ApiProxyPolicy, saveH5ApiProxyPolicy);
  const [manifest, setManifest] = useState<BusinessApiManifestItem[]>([]);
  const [manifestLoading, setManifestLoading] = useState(true);
  const [manifestError, setManifestError] = useState("");
  const loadManifest = useCallback(async () => {
    setManifestLoading(true);
    setManifestError("");
    try {
      setManifest(await fetchBusinessApiManifest());
    } catch (error) {
      setManifestError(errorText(error));
    } finally {
      setManifestLoading(false);
    }
  }, []);
  useEffect(() => { void loadManifest(); }, [loadManifest]);

  function updateOrigin(index: number, value: ProxyOrigin) {
    editor.change((policy) => ({ ...policy, rules: policy.rules.map((rule, i) => i === index ? value : rule) }));
  }

  return <SystemSettingsPage embedded title="H5 请求代理" description="按业务来源配置客户端可代理的接口和鉴权方式。" editor={editor}>
    {(policy: ProxyPolicy) => <>
      <SystemConfigPanel section="proxy-status" title="代理状态">
        <Space wrap>
          <Typography.Text>启用 H5 请求代理</Typography.Text>
          <Switch aria-label="启用 H5 请求代理" checked={policy.enabled} onChange={enabled => editor.change({ ...policy, enabled })} />
          <Typography.Text type="secondary">版本：{policy.version} · {policy.updatedAt ? new Date(policy.updatedAt).toLocaleString("zh-CN") : "尚未保存"}</Typography.Text>
        </Space>
      </SystemConfigPanel>
      <SystemConfigPanel section="proxy-rules" title="业务来源与接口规则">
        {policy.rules.map((rule, index) => <div key={index} className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 border-b border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)]">
            <span className="font-semibold text-sm pisa-text-primary">{rule.origin || "新业务域名"}</span>
            <Space>
              <Button size="small" icon={<CopyOutlined />} onClick={() => editor.change({ ...policy, rules: [...policy.rules, { ...structuredClone(rule), origin: "" }] })}>复制规则</Button>
              <Popconfirm title="删除此业务域名及全部接口规则？" onConfirm={() => editor.change({ ...policy, rules: policy.rules.filter((_, i) => i !== index) })}><Button size="small" danger icon={<DeleteOutlined />}>删除域名</Button></Popconfirm>
            </Space>
          </div>
          <div className="p-4 space-y-3">
            <Space wrap>
              <Switch aria-label="启用业务来源" checked={rule.enabled} onChange={enabled => updateOrigin(index, { ...rule, enabled })} />
              <Input aria-label="业务域名" placeholder={policy.allowHttpOrigin ? "http://192.168.9.10:5174" : "https://h5.example.com:8443"} style={{ width: 320, maxWidth: "100%" }} value={rule.origin} onChange={e => updateOrigin(index, { ...rule, origin: e.target.value })} />
              <Input aria-label="域名备注" placeholder="域名备注" value={rule.description ?? ""} onChange={e => updateOrigin(index, { ...rule, description: e.target.value })} />
            </Space>
            <Typography.Text strong>接口白名单（{rule.endpoints.length}）</Typography.Text>
            {rule.endpoints.map((item, i) => <EndpointEditor key={i} item={item}
              change={next => updateOrigin(index, { ...rule, endpoints: rule.endpoints.map((r, j) => j === i ? next : r) })}
              remove={() => updateOrigin(index, { ...rule, endpoints: rule.endpoints.filter((_, j) => j !== i) })} />)}
            <BusinessApiPicker manifest={manifest} endpoints={rule.endpoints} loading={manifestLoading} error={manifestError}
              onRetry={() => void loadManifest()}
              onAdd={items => updateOrigin(index, { ...rule, endpoints: [...rule.endpoints, ...items] })}
              onManual={() => updateOrigin(index, { ...rule, endpoints: [...rule.endpoints, emptyEndpoint()] })} />
          </div>
        </div>)}
        <Button type="dashed" block icon={<PlusOutlined />} onClick={() => editor.change({ ...policy, rules: [...policy.rules, { origin: "", enabled: true, endpoints: [] }] })}>添加业务域名</Button>
      </SystemConfigPanel>
    </>}
  </SystemSettingsPage>;
}
