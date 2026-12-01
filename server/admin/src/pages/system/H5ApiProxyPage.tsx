import { useEffect, useState } from "react";
import { Alert, Button, Card, Input, Popconfirm, Select, Space, Spin, Switch, Typography, message } from "antd";
import { CopyOutlined, DeleteOutlined, PlusOutlined, ReloadOutlined } from "@ant-design/icons";
import { fetchH5ApiProxyPolicy, saveH5ApiProxyPolicy, fetchBusinessApiManifest, type BusinessApiManifestItem, type ProxyPolicy, type ProxyOrigin, type ProxyEndpoint, type ProxyAuth } from "../../api/h5ApiProxy";
import { BusinessApiPicker } from "../../components/h5ApiProxy/BusinessApiPicker";

const AUTH_OPTIONS: { value: ProxyAuth; label: string }[] = [
  { value: "none", label: "无需凭证" }, { value: "device", label: "仅设备" },
  { value: "optional", label: "自动识别账号" }, { value: "user", label: "必须登录" },
];
const emptyEndpoint = (): ProxyEndpoint => ({ method: "GET", path: "", auth: "none", enabled: true });
const errorText = (error: unknown) => error instanceof Error ? error.message : "操作失败";

function EndpointEditor({ item, change, remove }: { item: ProxyEndpoint; change: (item: ProxyEndpoint) => void; remove: () => void }) {
  return <div className="rounded border border-slate-200 p-3 space-y-2">
    <Space wrap>
      <Switch checked={item.enabled} onChange={enabled => change({ ...item, enabled })} />
      <Select aria-label="请求方法" value={item.method} options={[{ value: "GET" }, { value: "POST" }]} onChange={method => change({ ...item, method })} />
      <Input aria-label="接口路径" placeholder="/api/config/announcements" style={{ width: 290 }} value={item.path} onChange={e => change({ ...item, path: e.target.value })} />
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
  const [policy, setPolicy] = useState<ProxyPolicy>();
  const [baseline, setBaseline] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [manifest, setManifest] = useState<BusinessApiManifestItem[]>([]);
  const [manifestLoading, setManifestLoading] = useState(true);
  const [manifestError, setManifestError] = useState("");
  const dirty = !!policy && JSON.stringify(policy) !== baseline;
  const accept = (data: ProxyPolicy) => { setPolicy(data); setBaseline(JSON.stringify(data)); };
  async function load() {
    setLoading(true); setError("");
    try { accept(await fetchH5ApiProxyPolicy()); } catch (e) { setError(errorText(e)); }
    finally { setLoading(false); }
  }
  async function loadManifest() {
    setManifestLoading(true); setManifestError("");
    try { setManifest(await fetchBusinessApiManifest()); }
    catch (e) { setManifestError(errorText(e)); } finally { setManifestLoading(false); }
  }
  useEffect(() => { void load(); void loadManifest(); }, []);
  function updateOrigin(index: number, value: ProxyOrigin) {
    setPolicy(p => p && ({ ...p, rules: p.rules.map((r, i) => i === index ? value : r) }));
  }
  async function save() {
    if (!policy) return;
    setSaving(true);
    try { accept(await saveH5ApiProxyPolicy(policy)); message.success("H5 请求代理配置已保存"); }
    catch (e) { message.error(errorText(e)); } finally { setSaving(false); }
  }
  if (loading) return <Spin />;
  if (!policy) return <Alert type="error" showIcon message={error || "读取配置失败"} action={<Button onClick={() => void load()}>重新加载</Button>} />;
  return <div className="space-y-4">
    <Alert type="warning" showIcon message="安全提示" description={policy.allowHttpOrigin ? "开发模式：允许完全受控的 HTTP/HTTPS 业务域名（含端口），HTTP 仅用于开发客户端。路径精确匹配，不授予原生动作权限。" : "仅授权完全受控的 HTTPS 业务域名（可包含端口）。路径精确匹配，不授予原生动作权限。配置生效需要支持动态策略的客户端版本。"} />
    <Card title="H5 请求代理" extra={<Space>
      <Popconfirm title="重新加载将放弃未保存的配置，是否继续？" disabled={!dirty} onConfirm={() => { void load(); void loadManifest(); }}>
        <Button icon={<ReloadOutlined />} onClick={() => { if (!dirty) { void load(); void loadManifest(); } }}>重新加载</Button>
      </Popconfirm>
      <Button type="primary" disabled={!dirty} loading={saving} onClick={() => void save()}>保存配置</Button>
    </Space>}>
      <Space wrap><Typography.Text strong>全局开关</Typography.Text>
        <Switch checked={policy.enabled} onChange={enabled => setPolicy({ ...policy, enabled })} />
        <Typography.Text type="secondary">版本：{policy.version} · {policy.updatedAt ? new Date(policy.updatedAt).toLocaleString("zh-CN") : "尚未保存"}</Typography.Text>
      </Space>
    </Card>
    {policy.rules.map((rule, index) => <Card key={index} title={rule.origin || "新业务域名"} extra={<Space>
      <Button icon={<CopyOutlined />} onClick={() => setPolicy({ ...policy, rules: [...policy.rules, { ...structuredClone(rule), origin: "" }] })}>复制规则</Button>
      <Popconfirm title="删除此业务域名及全部接口规则？" onConfirm={() => setPolicy({ ...policy, rules: policy.rules.filter((_, i) => i !== index) })}><Button danger icon={<DeleteOutlined />}>删除域名</Button></Popconfirm>
    </Space>}>
      <div className="space-y-3">
        <Space wrap>
          <Switch checked={rule.enabled} onChange={enabled => updateOrigin(index, { ...rule, enabled })} />
          <Input aria-label="业务域名" placeholder={policy.allowHttpOrigin ? "http://192.168.9.10:5174" : "https://h5.example.com:8443"} style={{ width: 320 }} value={rule.origin} onChange={e => updateOrigin(index, { ...rule, origin: e.target.value })} />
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
    </Card>)}
    <Button type="dashed" block icon={<PlusOutlined />} onClick={() => setPolicy({ ...policy, rules: [...policy.rules, { origin: "", enabled: true, endpoints: [] }] })}>添加业务域名</Button>
  </div>;
}
