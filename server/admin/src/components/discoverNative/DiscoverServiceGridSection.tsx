import { useState } from "react";
import { ArrowDownOutlined, ArrowUpOutlined, EditOutlined, PlusOutlined } from "@ant-design/icons";
import { Alert, Button, Space, Tag, Tooltip, Typography } from "antd";
import { describeAction, parseAction } from "../../shared/pmAction/protocol";
import {
  createDiscoverItemId,
  DISCOVER_SEMANTIC_TONE_OPTIONS,
  type DiscoverServiceEntry,
} from "../../types/discoverNative";
import { DEFAULT_SIDEBAR_BADGE_RULE, describeSidebarBadgeRule } from "../../types/sidebarMenu";
import DiscoverServiceEntryModal from "./DiscoverServiceEntryModal";

type Props = {
  entries: DiscoverServiceEntry[];
  onChange: (next: DiscoverServiceEntry[]) => void;
};

function actionSummary(uri: string): string {
  try {
    return describeAction(parseAction(uri));
  } catch {
    return uri;
  }
}

export default function DiscoverServiceGridSection({ entries, onChange }: Props) {
  const [modalOpen, setModalOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<DiscoverServiceEntry | null>(null);

  const move = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= entries.length) return;
    const copy = [...entries];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    onChange(copy);
  };

  const padEntries = () => {
    const next = [...entries];
    while (next.length < 4) {
      next.push({
        id: createDiscoverItemId("entry"),
        title: `常用入口 ${next.length + 1}`,
        subtitle: "点击配置说明与动作",
        tone: "sky",
        icon: "spark",
        badgeRule: { ...DEFAULT_SIDEBAR_BADGE_RULE },
        badgeVersion: 1,
        action: { default: "pm://action/open_page?page=downloads" },
      });
    }
    onChange(next.slice(0, 4));
  };

  return (
    <div className="space-y-3">
      <div className="text-xs pisa-text-secondary">
        固定 4 个服务入口：手机端呈 2×2 网格，桌面端呈 4 列单排。支持配置语义色、图标、定时红点与跳转动作。
      </div>

      {entries.length !== 4 && (
        <Alert
          type="warning"
          showIcon
          message={`当前仅配置了 ${entries.length} 个入口，开启「服务与常用入口」模块时必须满足 4 个。`}
          action={
            <Button size="small" type="primary" icon={<PlusOutlined />} onClick={padEntries}>
              补齐至 4 个
            </Button>
          }
        />
      )}

      <div className="divide-y divide-[var(--pisa-page-line)]">
        {entries.map((entry, idx) => {
          const toneMeta = DISCOVER_SEMANTIC_TONE_OPTIONS.find((o) => o.value === entry.tone);
          const rule = entry.badgeRule ?? DEFAULT_SIDEBAR_BADGE_RULE;
          return (
            <div
              key={entry.id}
              className="flex flex-wrap items-center justify-between gap-2 py-2.5"
            >
              <div className="min-w-0 flex-1 space-y-1">
                <div className="flex flex-wrap items-center gap-1.5">
                  <Typography.Text strong>
                    {idx + 1}. {entry.title}
                  </Typography.Text>
                  <Tag color={toneMeta?.tagColor ?? "cyan"} style={{ marginInlineEnd: 0 }}>
                    {toneMeta?.label ?? entry.tone}
                  </Tag>
                  <Tag style={{ marginInlineEnd: 0 }}>图标: {entry.icon}</Tag>
                  {rule.mode !== "off" && (
                    <Tag color="magenta" style={{ marginInlineEnd: 0 }}>
                      红点: {describeSidebarBadgeRule(rule)}
                    </Tag>
                  )}
                </div>
                {entry.subtitle && (
                  <div className="text-xs pisa-text-secondary">{entry.subtitle}</div>
                )}
                <div className="text-xs pisa-text-secondary truncate">
                  点击动作：{actionSummary(entry.action.default)}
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
                    disabled={idx === entries.length - 1}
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
                      setEditingItem(entry);
                      setModalOpen(true);
                    }}
                  />
                </Tooltip>
              </Space>
            </div>
          );
        })}
      </div>

      <DiscoverServiceEntryModal
        open={modalOpen}
        initialItem={editingItem}
        onCancel={() => setModalOpen(false)}
        onSubmit={(submitted) => {
          onChange(entries.map((e) => (e.id === submitted.id ? submitted : e)));
          setModalOpen(false);
        }}
      />
    </div>
  );
}
