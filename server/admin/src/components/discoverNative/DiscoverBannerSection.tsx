import { useState } from "react";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
} from "@ant-design/icons";
import { Button, Empty, InputNumber, Popconfirm, Space, Switch, Tag, Tooltip, Typography } from "antd";
import { describeAction, parseAction } from "../../shared/pmAction/protocol";
import {
  DISCOVER_SEMANTIC_TONE_OPTIONS,
  type DiscoverBannerConfig,
  type DiscoverBannerItem,
} from "../../types/discoverNative";
import DiscoverBannerModal from "./DiscoverBannerModal";

type Props = {
  banner: DiscoverBannerConfig;
  onChange: (next: DiscoverBannerConfig) => void;
};

function actionSummary(uri: string): string {
  try {
    return describeAction(parseAction(uri));
  } catch {
    return uri;
  }
}

export default function DiscoverBannerSection({ banner, onChange }: Props) {
  const [modalOpen, setModalOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<DiscoverBannerItem | null>(null);

  const items = banner.items;
  const atLimit = items.length >= 8;

  const move = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= items.length) return;
    const copy = [...items];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    onChange({
      ...banner,
      items: copy.map((item, idx) => ({ ...item, sortOrder: idx })),
    });
  };

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--pisa-page-line)] px-3 py-2.5">
        <div className="flex flex-wrap items-center gap-4">
          <div className="flex items-center gap-2">
            <span className="text-sm font-medium">自动轮播</span>
            <Switch
              checked={banner.autoPlay}
              checkedChildren="开启"
              unCheckedChildren="关闭"
              onChange={(autoPlay) => onChange({ ...banner, autoPlay })}
            />
          </div>
          <div className="flex items-center gap-2">
            <span className="text-sm font-medium">切换间隔（秒）</span>
            <InputNumber
              min={2}
              max={15}
              precision={0}
              disabled={!banner.autoPlay}
              value={Math.round(banner.intervalMs / 1000)}
              onChange={(val) => {
                const sec = Math.min(15, Math.max(2, Math.round(Number(val ?? 4))));
                onChange({ ...banner, intervalMs: sec * 1000 });
              }}
              style={{ width: 92 }}
            />
          </div>
        </div>
        <Button
          type="primary"
          icon={<PlusOutlined />}
          disabled={atLimit}
          onClick={() => {
            setEditingItem(null);
            setModalOpen(true);
          }}
        >
          新增轮播 ({items.length}/8)
        </Button>
      </div>

      {!items.length ? (
        <Empty description="暂无运营轮播，点击右上角新增" image={Empty.PRESENTED_IMAGE_SIMPLE} />
      ) : (
        <div className="divide-y divide-[var(--pisa-page-line)]">
          {items.map((item, idx) => {
            const toneMeta = DISCOVER_SEMANTIC_TONE_OPTIONS.find((o) => o.value === item.bgGradient);
            return (
              <div
                key={item.id}
                className="flex flex-wrap items-center justify-between gap-3 py-2.5"
              >
                <div className="flex min-w-0 flex-1 items-center gap-3">
                  <div
                    className="h-12 w-20 shrink-0 overflow-hidden rounded-lg border border-slate-200/70 bg-cover bg-center"
                    style={
                      item.bgType === "image" && item.bgImageUrl
                        ? { backgroundImage: `url(${item.bgImageUrl})` }
                        : { background: toneMeta?.gradient }
                    }
                  />
                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      {item.capsule && (
                        <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                          {item.capsule}
                        </Tag>
                      )}
                      <Typography.Text strong>{item.title}</Typography.Text>
                      <Tag
                        color={item.bgType === "image" ? "geekblue" : toneMeta?.tagColor ?? "cyan"}
                        style={{ marginInlineEnd: 0 }}
                      >
                        {item.bgType === "image" ? "图片背景" : `渐变 · ${toneMeta?.label ?? item.bgGradient}`}
                      </Tag>
                      {item.thumbUrl && <Tag style={{ marginInlineEnd: 0 }}>含小图</Tag>}
                    </div>
                    {item.subtitle && (
                      <div className="text-xs pisa-text-secondary truncate">{item.subtitle}</div>
                    )}
                    <div className="text-xs pisa-text-secondary truncate">
                      点击动作：{actionSummary(item.action.default)}
                    </div>
                  </div>
                </div>
                <Space size={4}>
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
                      disabled={idx === items.length - 1}
                      onClick={() => move(idx, 1)}
                    />
                  </Tooltip>
                  <Tooltip title="编辑">
                    <Button
                      type="link"
                      size="small"
                      aria-label="编辑"
                      icon={<EditOutlined />}
                      onClick={() => {
                        setEditingItem(item);
                        setModalOpen(true);
                      }}
                    />
                  </Tooltip>
                  <Tooltip title="删除">
                    <Popconfirm
                      title="确认删除该轮播项？"
                      onConfirm={() =>
                        onChange({
                          ...banner,
                          items: items
                            .filter((b) => b.id !== item.id)
                            .map((b, i) => ({ ...b, sortOrder: i })),
                        })
                      }
                    >
                      <Button
                        type="link"
                        danger
                        size="small"
                        aria-label="删除"
                        icon={<DeleteOutlined />}
                      />
                    </Popconfirm>
                  </Tooltip>
                </Space>
              </div>
            );
          })}
        </div>
      )}

      <DiscoverBannerModal
        open={modalOpen}
        initialItem={editingItem}
        onCancel={() => setModalOpen(false)}
        onSubmit={(submitted) => {
          const exists = items.some((b) => b.id === submitted.id);
          const nextItems = exists
            ? items.map((b) => (b.id === submitted.id ? submitted : b))
            : [...items, { ...submitted, sortOrder: items.length }].slice(0, 8);
          onChange({ ...banner, items: nextItems });
          setModalOpen(false);
        }}
      />
    </div>
  );
}
