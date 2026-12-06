import { useState } from "react";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  EditOutlined,
  ImportOutlined,
  PlusOutlined,
} from "@ant-design/icons";
import { Button, Empty, Popconfirm, Space, Tag, Tooltip, Typography } from "antd";
import { describeAction, parseAction } from "../../shared/pmAction/protocol";
import {
  DISCOVER_NOTICE_TONE_OPTIONS,
  type DiscoverNoticeItem,
} from "../../types/discoverNative";
import AnnouncementImportModal from "./AnnouncementImportModal";
import DiscoverNoticeModal from "./DiscoverNoticeModal";

type Props = {
  notices: DiscoverNoticeItem[];
  onChange: (next: DiscoverNoticeItem[]) => void;
};

function actionSummary(uri: string): string {
  try {
    return describeAction(parseAction(uri));
  } catch {
    return uri;
  }
}

export default function DiscoverNoticeSection({ notices, onChange }: Props) {
  const [editOpen, setEditOpen] = useState(false);
  const [importOpen, setImportOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<DiscoverNoticeItem | null>(null);

  const atLimit = notices.length >= 2;

  const move = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= notices.length) return;
    const copy = [...notices];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    onChange(copy);
  };

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs pisa-text-secondary">
          最多配置 2 条单行公告（当前 {notices.length}/2）。支持从「公告管理」导入后二次独立修改。
        </span>
        <Space size={8}>
          <Button
            icon={<ImportOutlined />}
            disabled={atLimit}
            onClick={() => setImportOpen(true)}
          >
            从公告管理导入
          </Button>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            disabled={atLimit}
            onClick={() => {
              setEditingItem(null);
              setEditOpen(true);
            }}
          >
            新增公告
          </Button>
        </Space>
      </div>

      {!notices.length ? (
        <Empty description="暂无发现页公告" image={Empty.PRESENTED_IMAGE_SIMPLE} />
      ) : (
        <div className="divide-y divide-[var(--pisa-page-line)]">
          {notices.map((item, idx) => {
            const toneMeta = DISCOVER_NOTICE_TONE_OPTIONS.find((o) => o.value === item.tone);
            return (
              <div
                key={item.id}
                className="flex flex-wrap items-center justify-between gap-2 py-2.5"
              >
                <div className="min-w-0 flex-1 space-y-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <Tag color={toneMeta?.tagColor ?? "blue"} style={{ marginInlineEnd: 0 }}>
                      {item.badge}
                    </Tag>
                    <Typography.Text strong>{item.title}</Typography.Text>
                    {item.sourceAnnouncementId && (
                      <Tag style={{ marginInlineEnd: 0 }}>已导入</Tag>
                    )}
                  </div>
                  <div className="text-xs pisa-text-secondary truncate">
                    点击动作：{actionSummary(item.action.default)}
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
                      disabled={idx === notices.length - 1}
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
                        setEditOpen(true);
                      }}
                    />
                  </Tooltip>
                  <Tooltip title="删除">
                    <Popconfirm
                      title="确认删除该公告条？"
                      onConfirm={() => onChange(notices.filter((n) => n.id !== item.id))}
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

      <DiscoverNoticeModal
        open={editOpen}
        initialItem={editingItem}
        onCancel={() => setEditOpen(false)}
        onSubmit={(submitted) => {
          const exists = notices.some((n) => n.id === submitted.id);
          onChange(
            exists
              ? notices.map((n) => (n.id === submitted.id ? submitted : n))
              : [...notices, submitted].slice(0, 2),
          );
          setEditOpen(false);
        }}
      />

      <AnnouncementImportModal
        open={importOpen}
        onCancel={() => setImportOpen(false)}
        onImport={(imported) => {
          setImportOpen(false);
          setEditingItem(imported);
          setEditOpen(true);
        }}
      />
    </div>
  );
}
