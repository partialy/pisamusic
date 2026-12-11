import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState } from "react";
import {
  Avatar,
  Button,
  Image,
  Input,
  Popconfirm,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CopyOutlined,
  ExportOutlined,
  PictureOutlined,
  ReloadOutlined,
  SearchOutlined,
  StopOutlined,
} from "@ant-design/icons";
import type {
  AdminShareFilter,
  AdminShareListItem,
  ShareType,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";
import { buildMusicShareWebLink } from "../../utils/shareLink";
import { resolveSongCoverUrl } from "../../utils/songCover";

const { Text } = Typography;

type Props = {
  items: AdminShareListItem[];
  total: number;
  offset: number;
  limit: number;
  filter: AdminShareFilter;
  loading: boolean;
  invalidatingId: string | null;
  themeColor: string;
  onFilterChange: (filter: AdminShareFilter) => void;
  onPageChange: (offset: number) => void;
  onRefresh: () => void;
  onInvalidate: (item: AdminShareListItem) => void;
};

const SHARE_TYPE_LABELS: Record<ShareType, string> = {
  song: "歌曲",
  playlist: "歌单",
};

export default function ShareManagementTab({
  items,
  total,
  offset,
  limit,
  filter,
  loading,
  invalidatingId,
  onFilterChange,
  onPageChange,
  onRefresh,
  onInvalidate,
}: Props) {
  const [localType, setLocalType] = useState<string>(filter.type ?? "");
  const [localValid, setLocalValid] = useState<string>(filter.valid ?? "all");
  const [localSharer, setLocalSharer] = useState<string>(filter.sharer ?? "");

  useEffect(() => {
    setLocalType(filter.type ?? "");
    setLocalValid(filter.valid ?? "all");
    setLocalSharer(filter.sharer ?? "");
  }, [filter]);

  const applyFilters = (overrides?: {
    type?: string;
    valid?: string;
    sharer?: string;
  }) => {
    const nextType = overrides?.type !== undefined ? overrides.type : localType;
    const nextValid =
      overrides?.valid !== undefined ? overrides.valid : localValid;
    const nextSharer =
      overrides?.sharer !== undefined ? overrides.sharer : localSharer;
    onFilterChange({
      type: (nextType || undefined) as ShareType | undefined,
      valid: nextValid as AdminShareFilter["valid"],
      sharer: nextSharer.trim() || undefined,
    });
  };

  const handleReset = () => {
    setLocalType("");
    setLocalValid("all");
    setLocalSharer("");
    onFilterChange({ valid: "all" });
  };

  const hasCustomFilter = Boolean(
    filter.type ||
      (filter.valid && filter.valid !== "all") ||
      filter.sharer,
  );

  const copyShareLink = async (item: AdminShareListItem) => {
    try {
      await navigator.clipboard.writeText(buildMusicShareWebLink(item.uuid));
      void message.success("分享链接已复制到剪贴板");
    } catch {
      void message.error("复制分享链接失败，请检查浏览器剪贴板权限");
    }
  };

  const columns: ColumnsType<AdminShareListItem> = [
    {
      title: "封面",
      key: "cover",
      width: 74,
      align: "center",
      render: (_, record) => {
        const coverSrc = resolveSongCoverUrl(record.coverUrl, 240);
        if (!coverSrc) {
          return (
            <Avatar
              shape="square"
              size={44}
              icon={<PictureOutlined />}
              style={{
                background: "var(--pisa-page-subtle)",
                color: "var(--pisa-page-tertiary)",
                border: "1px solid var(--pisa-page-line)",
              }}
            />
          );
        }
        return (
          <Image
            src={coverSrc}
            width={44}
            height={44}
            className="rounded-md object-cover"
            style={{ border: "1px solid var(--pisa-page-line)" }}
            alt={record.title}
          />
        );
      },
    },
    {
      title: "分享内容",
      key: "content",
      width: 280,
      render: (_, record) => (
        <div className="min-w-0">
          <Text
            strong
            ellipsis
            className="block max-w-[250px]"
            title={record.title}
          >
            {record.title || "未命名分享"}
          </Text>
          <Text
            type="secondary"
            ellipsis
            className="block text-xs max-w-[250px]"
            title={record.description}
          >
            {record.description || `${record.source}:${record.sourceId}`}
          </Text>
          <Tooltip title={record.uuid}>
            <Text
              copyable={{ text: record.uuid }}
              className="block pisa-mono pisa-text-tertiary truncate max-w-[250px]"
            >
              {record.uuid}
            </Text>
          </Tooltip>
        </div>
      ),
    },
    {
      title: "类型",
      dataIndex: "type",
      key: "type",
      width: 88,
      align: "center",
      render: (type: ShareType) => (
        <Tag
          color={type === "playlist" ? "purple" : "cyan"}
          style={{ marginInlineEnd: 0 }}
        >
          {SHARE_TYPE_LABELS[type] || type}
        </Tag>
      ),
    },
    {
      title: "分享人",
      key: "sharer",
      width: 156,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong className="text-xs block truncate">
            {record.sharer?.nickname?.trim() || record.sharer?.username || "-"}
          </Text>
          {record.sharer?.id ? (
            <Text
              copyable={{ text: record.sharer.id }}
              className="pisa-mono pisa-text-tertiary block truncate"
            >
              {record.sharer.id}
            </Text>
          ) : null}
        </div>
      ),
    },
    {
      title: "访问次数",
      dataIndex: "accessCount",
      key: "accessCount",
      width: 100,
      align: "right",
      render: (count: number) => (
        <span className="pisa-mono font-semibold pisa-text-primary">
          {count}
        </span>
      ),
    },
    {
      title: "创建时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 164,
      render: (ts: number) => (
        <span className="pisa-mono pisa-text-tertiary">
          {formatTimestamp(ts)}
        </span>
      ),
    },
    {
      title: "状态",
      key: "status",
      width: 132,
      render: (_, record) => (
        <div className="space-y-0.5">
          <Tag
            color={record.valid ? "success" : "default"}
            style={{ marginInlineEnd: 0 }}
          >
            {record.valid ? "有效" : "已失效"}
          </Tag>
          {!record.valid && record.invalidatedAt ? (
            <div className="pisa-mono pisa-text-tertiary">
              {formatTimestamp(record.invalidatedAt)}
            </div>
          ) : null}
        </div>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 112,
      align: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="在新窗口打开公开页">
            <Button
              type="link"
              size="small"
              aria-label="打开公开页"
              icon={<ExportOutlined />}
              href={buildMusicShareWebLink(record.uuid)}
              target="_blank"
            />
          </Tooltip>

          <Tooltip title="复制公开分享链接">
            <Button
              type="link"
              size="small"
              aria-label="复制分享链接"
              icon={<CopyOutlined />}
              onClick={() => void copyShareLink(record)}
            />
          </Tooltip>

          <Tooltip title={record.valid ? "标记为失效" : "已失效"}>
            <Popconfirm
              title="确认将该分享标记为失效？"
              description="标记失效后，公开访问链接将无法继续查看或播放该分享内容，历史记录仍保留。"
              onConfirm={() => onInvalidate(record)}
              disabled={!record.valid || invalidatingId === record.uuid}
              okText="确认失效"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                danger
                size="small"
                aria-label="标记失效"
                icon={<StopOutlined />}
                disabled={!record.valid || invalidatingId === record.uuid}
                loading={invalidatingId === record.uuid}
              />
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
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">分享管理</h1>
            <Tag style={{ marginInlineEnd: 0 }}>互动与治理</Tag>
          </div>
          <p className="pisa-page-desc">
            管理用户创建的歌曲与歌单分享链接，支持公开页预览、复制链接及单向标记失效（保留历史记录）
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<ReloadOutlined />}
            onClick={onRefresh}
            loading={loading}
          >
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Select
                aria-label="分享类型筛选"
                value={localType}
                onChange={(val) => {
                  setLocalType(val);
                  applyFilters({ type: val });
                }}
                style={{ width: 120 }}
                options={[
                  { label: "全部类型", value: "" },
                  { label: "歌曲", value: "song" },
                  { label: "歌单", value: "playlist" },
                ]}
              />

              <Select
                aria-label="有效性筛选"
                value={localValid}
                onChange={(val) => {
                  setLocalValid(val);
                  applyFilters({ valid: val });
                }}
                style={{ width: 120 }}
                options={[
                  { label: "全部状态", value: "all" },
                  { label: "有效", value: "true" },
                  { label: "已失效", value: "false" },
                ]}
              />

              <Input
                placeholder="搜索分享人 ID、用户名或邮箱"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={localSharer}
                onChange={(e) => setLocalSharer(e.target.value)}
                onPressEnter={() => applyFilters()}
                allowClear
                onClear={() => {
                  setLocalSharer("");
                  applyFilters({ sharer: "" });
                }}
                style={{ width: 256 }}
              />

              <Button type="primary" onClick={() => applyFilters()}>
                查询
              </Button>
              {hasCustomFilter ? (
                <Button onClick={handleReset}>重置</Button>
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              <span className="text-xs pisa-text-tertiary">共 {total} 条分享</span>
            </div>
          </div>

          <RawRecordTable<AdminShareListItem> rawEntity="share" rawActions={r=>[{key:"link",label:"复制分享链接",run:()=>void copyShareLink(r)}]}
            rowKey="uuid"
            columns={columns}
            dataSource={items}
            loading={loading}
            size="middle"
            scroll={{ x: 1180 }}
            bordered
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showTotal: (t) => `共 ${t} 条分享`,
              showQuickJumper: true,
              onChange: (page) => onPageChange((page - 1) * limit),
            }}
          />
        </div>
      </section>
    </div>
  );
}
