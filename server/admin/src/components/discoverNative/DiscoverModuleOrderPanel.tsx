import { ArrowDownOutlined, ArrowUpOutlined } from "@ant-design/icons";
import { Button, Space, Switch, Tag, Tooltip, Typography } from "antd";
import {
  DISCOVER_MODULE_META,
  type DiscoverNativeModuleConfig,
} from "../../types/discoverNative";

type Props = {
  modules: DiscoverNativeModuleConfig[];
  onChange: (next: DiscoverNativeModuleConfig[]) => void;
};

function kindTagColor(kind: "native" | "upstream" | "admin"): string {
  if (kind === "admin") return "blue";
  if (kind === "upstream") return "purple";
  return "green";
}

export default function DiscoverModuleOrderPanel({ modules, onChange }: Props) {
  const move = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= modules.length) return;
    const copy = [...modules];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    onChange(copy.map((m, idx) => ({ ...m, sortOrder: idx })));
  };

  const toggle = (index: number, enabled: boolean) => {
    onChange(
      modules.map((m, idx) => (idx === index ? { ...m, enabled } : m)),
    );
  };

  return (
    <div className="space-y-2">
      <div className="text-xs pisa-text-secondary">
        调整 PM 与 Yixi 双端发现页积木的展示顺序与显隐开关。停用的模块不会在客户端展示。
      </div>
      <div className="divide-y divide-[var(--pisa-page-line)]">
        {modules.map((mod, idx) => {
          const meta = DISCOVER_MODULE_META[mod.id];
          return (
            <div
              key={mod.id}
              className="flex flex-wrap items-center justify-between gap-2 py-2.5"
            >
              <div className="min-w-0 flex-1 space-y-1">
                <div className="flex flex-wrap items-center gap-1.5">
                  <Typography.Text strong className={mod.enabled ? "" : "opacity-50"}>
                    {idx + 1}. {meta?.name ?? mod.id}
                  </Typography.Text>
                  {meta && (
                    <Tag color={kindTagColor(meta.kind)} style={{ marginInlineEnd: 0 }}>
                      {meta.kindLabel}
                    </Tag>
                  )}
                  {!mod.enabled && <Tag style={{ marginInlineEnd: 0 }}>已隐藏</Tag>}
                </div>
                {meta && (
                  <div className="text-xs pisa-text-secondary">{meta.description}</div>
                )}
              </div>
              <Space size={4}>
                <Switch
                  size="small"
                  aria-label={`启用${meta?.name ?? mod.id}`}
                  checked={mod.enabled}
                  checkedChildren="显示"
                  unCheckedChildren="隐藏"
                  onChange={(checked) => toggle(idx, checked)}
                />
                <Tooltip title="上移">
                  <Button
                    type="link"
                    size="small"
                    aria-label="上移"
                    icon={<ArrowUpOutlined />}
                    disabled={idx === 0}
                    onClick={() => move(idx, -1)}
                  />
                </Tooltip>
                <Tooltip title="下移">
                  <Button
                    type="link"
                    size="small"
                    aria-label="下移"
                    icon={<ArrowDownOutlined />}
                    disabled={idx === modules.length - 1}
                    onClick={() => move(idx, 1)}
                  />
                </Tooltip>
              </Space>
            </div>
          );
        })}
      </div>
    </div>
  );
}
