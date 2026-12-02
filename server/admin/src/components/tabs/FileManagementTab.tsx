import { useEffect, useState } from "react";
import {
  Button,
  Card,
  Input,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  EyeOutlined,
  ReloadOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import type { FileRecordInfo } from "../../types/config";
import { fileUsageText as usageText, fileAssetTypeText as assetTypeText } from "../../utils/fileRecords";

const { Text } = Typography;

export type FileFilters = {
  status: "uploaded" | "deleted" | "pending" | "all";
  usageType: FileRecordInfo["usageType"] | "all";
  provider: FileRecordInfo["provider"] | "all";
  keyword: string;
};

type Props = {
  files: FileRecordInfo[];
  total: number;
  offset: number;
  limit: number;
  filters: FileFilters;
  loading: boolean;
  deletingId: string | null;
  themeColor: string;
  onFilterChange: (filters: FileFilters) => void;
  onPageChange: (offset: number) => void;
  onRefresh: () => void;
  onView: (file: FileRecordInfo) => void;
  onDelete: (file: FileRecordInfo) => void;
};

export function formatFileSize(size: number): string {
  if (!Number.isFinite(size) || size <= 0) return "-";
  const mb = size / 1024 / 1024;
  if (mb >= 1) return `${mb.toFixed(mb >= 10 ? 1 : 2)} MB`;
  return `${Math.max(1, Math.round(size / 1024))} KB`;
}

export function formatDate(ts: number | null): string {
  if (!ts) return "-";
  return new Date(ts).toLocaleString();
}

export function referencesText(file: FileRecordInfo): string {
  return file.referencedBy.length ? file.referencedBy.join("、") : "无引用";
}

function statusTag(file: FileRecordInfo) {
  if (file.status === "pending") {
    return <Tag color="warning">待上传</Tag>;
  }
  if (file.status === "uploaded") {
    return <Tag color="success">已上传</Tag>;
  }
  return <Tag color="default">已删除</Tag>;
}

export default function FileManagementTab({
  files,
  total,
  offset,
  limit,
  filters,
  loading,
  deletingId,
  onFilterChange,
  onPageChange,
  onRefresh,
  onView,
  onDelete,
}: Props) {
  const [localStatus, setLocalStatus] = useState(filters.status);
  const [localUsage, setLocalUsage] = useState(filters.usageType);
  const [localProvider, setLocalProvider] = useState(filters.provider);
  const [localKeyword, setLocalKeyword] = useState(filters.keyword);

  useEffect(() => {
    setLocalStatus(filters.status);
    setLocalUsage(filters.usageType);
    setLocalProvider(filters.provider);
    setLocalKeyword(filters.keyword);
  }, [filters]);

  const handleApplyFilter = () => {
    onFilterChange({
      status: localStatus,
      usageType: localUsage,
      provider: localProvider,
      keyword: localKeyword.trim(),
    });
  };

  const handleReset = () => {
    setLocalStatus("uploaded");
    setLocalUsage("all");
    setLocalProvider("all");
    setLocalKeyword("");
    onFilterChange({ status: "uploaded", usageType: "all", provider: "all", keyword: "" });
  };

  const columns: ColumnsType<FileRecordInfo> = [
    {
      title: "文件名 / 对象 Key",
      key: "file",
      width: 280,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong ellipsis className="max-w-[240px] text-slate-800" title={record.fileName}>
            {record.fileName || "-"}
          </Text>
          <Tooltip title={record.objectKey}>
            <Text type="secondary" className="block text-xs font-mono truncate max-w-[240px]">
              {record.objectKey || "-"}
            </Text>
          </Tooltip>
        </div>
      ),
    },
    {
      title: "用途",
      key: "usage",
      width: 140,
      render: (_, record) => {
        const text = usageText(record);
        const color =
          record.usageType === "desktop-update"
            ? "blue"
            : record.usageType === "cloud-music"
            ? "purple"
            : "cyan";
        return <Tag color={color}>{text}</Tag>;
      },
    },
    {
      title: "平台 / 版本",
      key: "version",
      width: 140,
      render: (_, record) => {
        const values = [record.platform, record.version].filter(Boolean);
        return <span className="font-mono text-xs text-slate-600">{values.length ? values.join(" / ") : "-"}</span>;
      },
    },
    {
      title: "资源类型",
      key: "assetType",
      width: 110,
      render: (_, record) => (
        <Tag color="geekblue">{assetTypeText(record)}</Tag>
      ),
    },
    {
      title: "大小",
      dataIndex: "fileSize",
      key: "fileSize",
      width: 110,
      render: (size: number) => (
        <Text className="font-mono text-xs text-slate-700">
          {formatFileSize(size)}
        </Text>
      ),
    },
    {
      title: "状态",
      key: "status",
      width: 100,
      align: "center",
      render: (_, record) => statusTag(record),
    },
    {
      title: "关联引用",
      key: "references",
      ellipsis: true,
      render: (_, record) => (
        <Tooltip title={referencesText(record)}>
          <span className="text-xs text-slate-500 truncate">
            {referencesText(record)}
          </span>
        </Tooltip>
      ),
    },
    {
      title: "时间",
      key: "time",
      width: 180,
      render: (_, record) => (
        <div className="text-xs text-slate-500">
          <div>上传：{formatDate(record.createdAt)}</div>
          {record.deletedAt && (
            <div className="text-red-400">删除：{formatDate(record.deletedAt)}</div>
          )}
        </div>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 90,
      render: (_, record) => (
        <Space size="small">
          <Tooltip title="查看文件详情">
            <Button
              type="link"
              size="small"
              icon={<EyeOutlined />}
              onClick={() => onView(record)}
            />
          </Tooltip>
          <Tooltip title={record.status === "deleted" ? "文件已删除" : "删除七牛文件与记录"}>
            <Popconfirm
              title="确认删除该七牛文件？"
              description={record.usageType === "faq-image" ? "已引用的常见问题图片不可删除；未引用图片登记回收。" : record.usageType === "playlist-cover" ? "歌单封面仅在没有歌单引用且超过七天保护期后允许删除。" : "删除后将从对象存储移除文件，并清理相关引用。"}
              onConfirm={() => onDelete(record)}
              disabled={record.status === "deleted" || deletingId === record.id || (record.usageType === "faq-image" && record.referencedBy.length > 0)}
              okText="确认删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                danger
                size="small"
                icon={<DeleteOutlined />}
                disabled={record.status === "deleted" || deletingId === record.id || (record.usageType === "faq-image" && record.referencedBy.length > 0)}
                loading={deletingId === record.id}
              />
            </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <div className="space-y-4 animate-fade-in-up">
      <Card
        bordered={false}
        className="shadow-sm rounded-2xl"
        title={
          <div>
            <span className="text-lg font-bold text-slate-800">文件管理</span>
            <span className="ml-2 text-xs font-normal text-slate-500">
              共 {total} 条对象文件记录
            </span>
          </div>
        }
        extra={
          <Button
            icon={<ReloadOutlined />}
            onClick={onRefresh}
            loading={loading}
          >
            刷新
          </Button>
        }
      >
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <Select
            value={localStatus}
            onChange={(val) => setLocalStatus(val)}
            className="w-36"
            options={[
              { label: "仅已上传", value: "uploaded" },
              { label: "仅待上传", value: "pending" },
              { label: "仅已删除", value: "deleted" },
              { label: "全部状态", value: "all" },
            ]}
          />

          <Select
            value={localUsage}
            onChange={(val) => setLocalUsage(val)}
            className="w-36"
            options={[
              { label: "全部用途", value: "all" },
              { label: "发布安装包", value: "release-package" },
              { label: "PC 自动更新", value: "desktop-update" },
              { label: "网盘音乐", value: "cloud-music" },
              { label: "App分享图标", value: "app-share-icon" },
              { label: "侧栏菜单图标", value: "sidebar-menu-icon" },
              { label: "歌单封面", value: "playlist-cover" },
              { label: "公告图片", value: "announcement-image" },
              { label: "反馈回复图片", value: "feedback-reply-image" },
              { label: "用户反馈图片", value: "feedback-image" },
              { label: "用户头像", value: "account-avatar" },
              { label: "常见问题图片", value: "faq-image" },
            ]}
          />

          <Select
            value={localProvider}
            onChange={setLocalProvider}
            className="w-36"
            options={[{ label: "全部存储", value: "all" }, { label: "七牛", value: "qiniu" }, { label: "Cloudflare R2", value: "r2" }]}
          />

          <Input
            placeholder="搜索文件名或对象路径"
            prefix={<SearchOutlined className="text-slate-400" />}
            value={localKeyword}
            onChange={(e) => setLocalKeyword(e.target.value)}
            onPressEnter={handleApplyFilter}
            allowClear
            className="w-full sm:w-64"
          />

          <Button type="primary" onClick={handleApplyFilter}>
            查询
          </Button>
          <Button onClick={handleReset}>
            重置
          </Button>
        </div>

        <Table<FileRecordInfo>
          rowKey="id"
          columns={columns}
          dataSource={files}
          loading={loading}
          size="middle"
          scroll={{ x: 1350 }}
          sticky={{ offsetHeader: 0 }}
          bordered
          pagination={{
            current: Math.floor(offset / limit) + 1,
            pageSize: limit,
            total,
            showTotal: (t) => `共 ${t} 条文件记录`,
            showQuickJumper: true,
            onChange: (page) => onPageChange((page - 1) * limit),
          }}
        />
      </Card>
    </div>
  );
}
