import { useState } from "react";
import { Alert, Button, Select, Space, Typography } from "antd";
import { PlusOutlined, EditOutlined, ReloadOutlined } from "@ant-design/icons";
import type { BusinessApiManifestItem, ProxyEndpoint } from "../../api/h5ApiProxy";

const endpointKey = (item: Pick<ProxyEndpoint, "method" | "path">) => item.method + " " + item.path;
type Props = {
  manifest: BusinessApiManifestItem[];
  endpoints: ProxyEndpoint[];
  loading: boolean;
  error: string;
  onRetry: () => void;
  onAdd: (items: ProxyEndpoint[]) => void;
  onManual: () => void;
};

export function BusinessApiPicker({ manifest, endpoints, loading, error, onRetry, onAdd, onManual }: Props) {
  const [selected, setSelected] = useState<string[]>([]);
  const existing = new Set(endpoints.map(endpointKey));
  const choices = manifest.filter(item => !existing.has(endpointKey(item)));
  const selectedItems = choices.filter(item => selected.includes(endpointKey(item)));
  const options = (["business", "legacy"] as const).map(kind => ({
    label: kind === "business" ? "业务接口" : "已有接口",
    options: manifest.filter(item => item.kind === kind).map(item => ({
      value: endpointKey(item),
      label: item.name + " · " + item.method + " " + item.path + " · " + item.description,
      name: item.name,
      disabled: existing.has(endpointKey(item)),
    })),
  })).filter(group => group.options.length);
  const canAdd = selectedItems.length > 0 && endpoints.length + selectedItems.length <= 100;
  function add() {
    if (!canAdd) return;
    onAdd(selectedItems.map(({ path, method, auth, description, query }) => ({
      path, method, auth, description, enabled: true,
      ...(query ? { query: structuredClone(query) } : {}),
    })));
    setSelected([]);
  }
  return <div className="space-y-2">
    {error && <Alert type="warning" showIcon message={error}
      action={<Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>重试</Button>} />}
    <Space.Compact block>
      <Select mode="multiple" showSearch optionFilterProp="label" optionLabelProp="name"
        maxTagCount="responsive" style={{ flex: 1, minWidth: 0 }} options={options}
        loading={loading} disabled={loading || !!error || !choices.length}
        value={selectedItems.map(endpointKey)} onChange={setSelected}
        placeholder={loading ? "正在读取业务接口" : !choices.length ? "暂无可添加接口" : "搜索并选择接口（支持多选）"}
        aria-label="选择业务接口" notFoundContent="没有匹配的接口" />
      <Button type="primary" icon={<PlusOutlined />} disabled={!canAdd || loading || !!error} onClick={add}>
        添加{selectedItems.length ? "（" + selectedItems.length + "）" : ""}
      </Button>
    </Space.Compact>
    {endpoints.length + selectedItems.length > 100 && <Typography.Text type="danger">每个域名最多配置 100 条接口规则</Typography.Text>}
    <Space wrap>
      <Button icon={<EditOutlined />} disabled={endpoints.length >= 100} onClick={onManual}>手动填写</Button>
      <Typography.Text type="secondary">选中后填入接口路径、方法、推荐鉴权及备注，保存配置后才会生效。</Typography.Text>
    </Space>
  </div>;
}
