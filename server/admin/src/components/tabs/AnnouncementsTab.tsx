import RawRecordTable from "../table/RawRecordTable";
import { useState } from "react";
import dayjs from "dayjs";
import {
  Button,
  Alert,
  Input,
  Popconfirm,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  ReloadOutlined,
  SearchOutlined,
  PlusOutlined,
  ReadOutlined,
} from "@ant-design/icons";
import type { Announcement, AnnouncementPlatform } from "../../types/config";
import { extractPmDocPlainText } from "../../shared/pmDoc/protocol";
import AnnouncementPreviewModal from "../modals/AnnouncementPreviewModal";
import AnnouncementReadListModal from "../modals/AnnouncementReadListModal";

import {
  announcementPlatformLabels,
  announcementPlatformOptions,
  describeAnnouncementGoto,
  describeAnnouncementVersion,
} from "../../utils/announcementPresentation";

const { Text } = Typography;

function actionCount(announcement: Announcement): number {
  let count = 0;
  for (const block of announcement.content.blocks) {
    if (block.type === "paragraph") {
      count += block.inlines.filter((i) => i.type === "link" && i.target.kind === "action").length;
    } else if (block.type === "list") {
      for (const item of block.items) {
        count += item.filter((i) => i.type === "link" && i.target.kind === "action").length;
      }
    } else if (block.type === "callout" && block.action) {
      count += 1;
    } else if (block.type === "action_bar") {
      count += block.actions.length;
    }
  }
  return count;
}

function contentSummary(announcement: Announcement): string {
  return extractPmDocPlainText(announcement.content) || "（图片公告）";
}

export type AnnouncementListState = {
  query: string;
  platform: AnnouncementPlatform | "any";
  status: "any" | "enabled" | "disabled";
  page: number;
};

type Props = {
  announcements: Announcement[];
  list: AnnouncementListState;
  ready: boolean;
  loading: boolean;
  busy: boolean;
  deleting?: string;
  error?: string;
  onListChange: (list: AnnouncementListState) => void;
  onRefresh: () => void;
  onAdd: () => void;
  onEdit: (announcement: Announcement) => void;
  onDelete: (announcement: Announcement) => Promise<void>;
};

const PAGE_SIZE = 15;

export default function AnnouncementsTab({
  announcements, list, ready, loading, busy, deleting, error, onListChange, onRefresh, onAdd, onEdit, onDelete,
}: Props) {
  const [previewAnnouncement, setPreviewAnnouncement] = useState<Announcement | null>(null);
  const [readAnnouncement, setReadAnnouncement] = useState<Announcement | null>(null);
  const disabled = busy || loading || !ready;
  const keyword = list.query.trim().toLowerCase();
  const filtered = announcements.filter((announcement) => (
    (list.platform === "any" || (announcement.platform ?? "all") === list.platform)
    && (list.status === "any" || (announcement.enabled !== false) === (list.status === "enabled"))
    && (!keyword || [announcement.id, announcement.publisher, contentSummary(announcement)]
      .some((value) => value?.toLowerCase().includes(keyword)))
  ));
  const sorted = filtered
    .map((announcement, index) => {
      const time = dayjs(announcement.time || "").valueOf();
      return { announcement, index, time: Number.isFinite(time) ? time : Number.MIN_SAFE_INTEGER };
    })
    .sort((a, b) =>
      Number(b.announcement.enabled !== false) - Number(a.announcement.enabled !== false)
      || b.time - a.time
      || b.index - a.index,
    )
    .map(({ announcement }) => announcement);
  const page = Math.min(list.page, Math.max(1, Math.ceil(filtered.length / PAGE_SIZE)));

  const columns: ColumnsType<Announcement> = [
    {
      title: "公告 ID",
      dataIndex: "id",
      key: "id",
      width: 180,
      render: (id: string) => (
        <Text copyable={{ text: id }} strong className="pisa-mono text-xs">
          {id}
        </Text>
      ),
    },
    {
      title: "发布人",
      dataIndex: "publisher",
      key: "publisher",
      width: 130,
      render: (publisher: string) => (
        <Text strong className="text-xs">
          {publisher || "-"}
        </Text>
      ),
    },
    {
      title: "展示时间",
      dataIndex: "time",
      key: "time",
      width: 160,
      render: (time: string) => (
        <span className="pisa-mono pisa-text-secondary text-xs">
          {time || "-"}
        </span>
      ),
    },
    {
      title: "按钮文案",
      dataIndex: "confirmText",
      key: "confirmText",
      width: 120,
      render: (text: string) => (
        <Tag color="default">{text || "知道了"}</Tag>
      ),
    },
    {
      title: "内容",
      key: "content",
      width: 260,
      render: (_, record) => (
        <div className="min-w-0">
          <Text ellipsis={{ tooltip: contentSummary(record) }} className="block max-w-[220px] text-xs">
            {contentSummary(record)}
          </Text>
          <div className="mt-1 flex flex-wrap gap-1">
            <Tag color="purple">{record.content.blocks.filter((block) => block.type === "image").length} 张图</Tag>
            <Tag color="orange">{actionCount(record)} 个动作</Tag>
          </div>
        </div>
      ),
    },
    {
      title: "投放与展示",
      key: "policies",
      width: 250,
      render: (_, record) => {
        const version = describeAnnouncementVersion(record.versionRule);
        const goto = describeAnnouncementGoto(record);
        const waitSeconds = record.waitSeconds ?? 0;
        return (
          <div className="space-y-1">
            <div className="flex flex-wrap gap-1">
              <Tag>V{record.announcementVersion ?? 1}</Tag>
              <Tag>{announcementPlatformLabels[record.platform ?? "all"]}</Tag>
              <Tag color={record.showEveryTime ? "processing" : "default"}>
                {record.showEveryTime ? "每次展示" : "仅展示一次"}
              </Tag>
              {waitSeconds > 0 && <Tag color="warning">等待 {waitSeconds} 秒</Tag>}
              {goto && <Tooltip title={goto}><Tag color="success">含前往动作</Tag></Tooltip>}
            </div>
            <Text ellipsis={{ tooltip: version }} className="block max-w-[215px] text-xs pisa-text-secondary">{version}</Text>
          </div>
        );
      },
    },
    {
      title: "状态",
      key: "enabled",
      width: 90,
      align: "center",
      render: (_, record) => (
        <Tag color={record.enabled !== false ? "success" : "default"}>
          {record.enabled !== false ? "已启用" : "已停用"}
        </Tag>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 150,
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="预览公告">
            <Button
              type="link"
              size="small"
              icon={<EyeOutlined />}
              aria-label="预览公告"
              onClick={() => setPreviewAnnouncement(record)}
            />
          </Tooltip>
          <Tooltip title="编辑公告">
            <Button
              type="link"
              size="small"
              icon={<EditOutlined />}
              aria-label="编辑公告"
              disabled={disabled}
              onClick={() => onEdit(record)}
            />
          </Tooltip>
          <Tooltip title="查看已读列表">
            <Button
              type="link"
              size="small"
              icon={<ReadOutlined />}
              aria-label="查看已读列表"
              onClick={() => setReadAnnouncement(record)}
            />
          </Tooltip>
          <Tooltip title="删除公告">
            <Popconfirm
              title="确认删除该条公告？"
              description="删除后客户端将不再弹窗展示此公告。"
              disabled={disabled}
              onConfirm={() => onDelete(record)}
              okText="确认删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button type="link" danger size="small" aria-label="删除公告" loading={deleting === record.id} disabled={disabled} icon={<DeleteOutlined />} />
            </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">公告管理</h1>
          <p className="pisa-page-desc">编辑客户端公告、设置投放条件和查看已读回执。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} disabled={busy} onClick={onRefresh}>
            {error && !ready ? "重试" : "刷新"}
          </Button>
          <Button type="primary" icon={<PlusOutlined />} disabled={disabled} onClick={onAdd}>发布新公告</Button>
        </div>
      </header>
      {error && <Alert showIcon type="error" message={error} />}
      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">公告列表</h2></div>
        <div className="pisa-panel-body space-y-4">
          <div className="flex flex-wrap gap-3">
            <Input allowClear aria-label="搜索公告" placeholder="搜索 ID、发布人或正文" prefix={<SearchOutlined />}
              className="w-full sm:w-72" value={list.query}
              onChange={(event) => onListChange({ ...list, query: event.target.value, page: 1 })} />
            <Select aria-label="按投放平台筛选" value={list.platform} className="w-36"
              options={[{ value: "any", label: "不限投放平台" }, ...announcementPlatformOptions]}
              onChange={(platform) => onListChange({ ...list, platform, page: 1 })} />
            <Select aria-label="按启用状态筛选" className="w-32" value={list.status}
              options={[{ value: "any", label: "不限状态" }, { value: "enabled", label: "已启用" }, { value: "disabled", label: "已停用" }]}
              onChange={(status) => onListChange({ ...list, status, page: 1 })} />
          </div>
          <RawRecordTable rawEntity="announcement" rawActions={r=>[{key:"preview",label:"预览公告",run:()=>setPreviewAnnouncement(r)},{key:"edit",label:"编辑公告",disabled,run:()=>onEdit(r)},{key:"read",label:"已读记录",run:()=>setReadAnnouncement(r)}]}
            rowKey="id"
            columns={columns}
            dataSource={sorted}
            loading={loading || (!ready && !error)}
            size="middle"
            scroll={{ x: 1200 }}
            bordered
            pagination={{
              current: page,
              pageSize: PAGE_SIZE,
              showSizeChanger: false,
              showTotal: (total) => `共 ${total} 条公告`,
              onChange: (page) => onListChange({ ...list, page }),
            }}
          />
        </div>
      </section>
      {previewAnnouncement && (
        <AnnouncementPreviewModal
          announcement={previewAnnouncement}
          open
          onClose={() => setPreviewAnnouncement(null)}
        />
      )}
      {readAnnouncement && (
        <AnnouncementReadListModal
          announcement={readAnnouncement}
          open
          onClose={() => setReadAnnouncement(null)}
        />
      )}
    </div>
  );
}
