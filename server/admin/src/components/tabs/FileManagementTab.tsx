import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Button,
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
  CloudServerOutlined,
  DeleteOutlined,
  EyeOutlined,
  PictureOutlined,
  ReloadOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import type { FileRecordInfo } from "../../types/config";
import { canCompressFile, formatFileSize, isImageCompressionBackup, fileUsageText as usageText, fileAssetTypeText as assetTypeText } from "../../utils/fileRecords";
import FileAvatarOwner from "../modals/FileAvatarOwner";
export { formatFileSize } from "../../utils/fileRecords";

const { Text } = Typography;

export type FileFilters = {
  status: "uploaded" | "deleted" | "pending" | "all";
  usageType: FileRecordInfo["usageType"] | "im-image" | "im-file" | "all";
  provider: FileRecordInfo["provider"] | "all";
  keyword: string;
  sort?: "size-asc" | "size-desc";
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
  onDeleteBatch: (files: FileRecordInfo[]) => void;
  onCompress: (file: FileRecordInfo) => void;
  onCompressBatch: (files: FileRecordInfo[]) => void;
  onMigrate: (files: FileRecordInfo[]) => void;
  onMigrationHistory: () => void;
};

export function formatDate(ts: number | null): string {
  if (!ts) return "-";
  return new Date(ts).toLocaleString("zh-CN", { hour12: false });
}

export function referencesText(file: FileRecordInfo): string {
  return file.referencedBy.length ? file.referencedBy.join("、") : "无引用";
}

function statusTag(file: FileRecordInfo) {
  if (file.status === "pending") {
    return <Tag color="warning" style={{ marginInlineEnd: 0 }}>待上传</Tag>;
  }
  if (file.status === "uploaded") {
    return <Tag color="success" style={{ marginInlineEnd: 0 }}>已上传</Tag>;
  }
  return <Tag color="default" style={{ marginInlineEnd: 0 }}>已删除</Tag>;
}

function providerTag(provider: FileRecordInfo["provider"]) {
  if (provider === "r2") {
    return <Tag color="orange" style={{ marginInlineEnd: 0 }}>Cloudflare R2</Tag>;
  }
  return <Tag color="blue" style={{ marginInlineEnd: 0 }}>七牛</Tag>;
}

function usageColor(usageType: FileRecordInfo["usageType"]): string {
  if (usageType === "desktop-update" || usageType === "release-package") return "blue";
  if (usageType === "cloud-music") return "purple";
  if (usageType === "lyric-font") return "gold";
  if (usageType === "im-attachment") return "green";
  if (usageType === "faq-image" || usageType === "announcement-image" || usageType === "discover-image") return "geekblue";
  return "cyan";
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
  onDeleteBatch,
  onCompress,
  onCompressBatch,
  onMigrate,
  onMigrationHistory,
}: Props) {
  const navigate = useNavigate();
  const [localStatus, setLocalStatus] = useState(filters.status);
  const [localUsage, setLocalUsage] = useState(filters.usageType);
  const [localProvider, setLocalProvider] = useState(filters.provider);
  const [localKeyword, setLocalKeyword] = useState(filters.keyword);
  const [selectedIds, setSelectedIds] = useState<React.Key[]>([]);
  const selected = files.filter(file => file.status === "uploaded" && selectedIds.includes(file.id));
  const compressible = selected.filter(canCompressFile);
  const sourceProvider = selected[0]?.provider;
  const canMigrate = selected.length > 0 && selected.every(file => file.provider === sourceProvider);

  useEffect(() => { setSelectedIds([]); }, [files]);

  useEffect(() => {
    setLocalStatus(filters.status);
    setLocalUsage(filters.usageType);
    setLocalProvider(filters.provider);
    setLocalKeyword(filters.keyword);
  }, [filters]);

  const applyFilters = (overrides?: Partial<FileFilters>) => {
    onFilterChange({
      status: overrides?.status ?? localStatus,
      usageType: overrides?.usageType ?? localUsage,
      provider: overrides?.provider ?? localProvider,
      keyword: (overrides?.keyword ?? localKeyword).trim(),
      sort: filters.sort,
    });
  };

  const handleReset = () => {
    setLocalStatus("uploaded");
    setLocalUsage("all");
    setLocalProvider("all");
    setLocalKeyword("");
    onFilterChange({ status: "uploaded", usageType: "all", provider: "all", keyword: "" });
  };

  const hasCustomFilters =
    filters.status !== "uploaded" ||
    filters.usageType !== "all" ||
    filters.provider !== "all" ||
    filters.keyword.length > 0 ||
    Boolean(filters.sort);

  const columns: ColumnsType<FileRecordInfo> = [
    {
      title: "文件名 / 对象 Key",
      key: "file",
      width: 280,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong ellipsis className="block max-w-[250px]" title={record.fileName}>
            {record.fileName || "-"}
          </Text>
          {isImageCompressionBackup(record) && <Tag>压缩前原图</Tag>}
          <Tooltip title={record.objectKey}>
            <Text type="secondary" className="pisa-mono block truncate max-w-[250px]">
              {record.objectKey || "-"}
            </Text>
          </Tooltip>
        </div>
      ),
    },
    {
      title: "存储",
      dataIndex: "provider",
      key: "provider",
      width: 124,
      render: (provider: FileRecordInfo["provider"]) => providerTag(provider),
    },
    {
      title: "用途",
      key: "usage",
      width: 136,
      render: (_, record) => (
        <Tag color={usageColor(record.usageType)} style={{ marginInlineEnd: 0 }}>
          {usageText(record)}
        </Tag>
      ),
    },
    {
      title: "平台 / 版本",
      key: "version",
      width: 132,
      render: (_, record) => {
        const values = [record.platform, record.version].filter(Boolean);
        return (
          <span className="pisa-mono pisa-text-secondary">
            {values.length ? values.join(" / ") : "-"}
          </span>
        );
      },
    },
    {
      title: "关联用户",
      key: "avatarOwner",
      width: 170,
      render: (_, file) => <FileAvatarOwner file={file} />,
    },
    {
      title: "资源类型",
      key: "assetType",
      width: 104,
      render: (_, record) => (
        <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>
          {assetTypeText(record)}
        </Tag>
      ),
    },
    {
      title: "大小",
      dataIndex: "fileSize",
      key: "fileSize",
      width: 100,
      align: "right",
      sorter: true,
      sortOrder: filters.sort === "size-asc" ? "ascend" : filters.sort === "size-desc" ? "descend" : null,
      render: (size: number) => (
        <span className="pisa-mono pisa-text-primary">{formatFileSize(size)}</span>
      ),
    },
    {
      title: "状态",
      key: "status",
      width: 88,
      align: "center",
      render: (_, record) => statusTag(record),
    },
    {
      title: "关联引用",
      key: "references",
      ellipsis: true,
      render: (_, record) => (
        <Tooltip title={referencesText(record)}>
          <span className="text-xs pisa-text-secondary">{referencesText(record)}</span>
        </Tooltip>
      ),
    },
    {
      title: "时间",
      key: "time",
      width: 184,
      render: (_, record) => (
        <div className="pisa-mono pisa-text-tertiary leading-5">
          <div>上传：{formatDate(record.createdAt)}</div>
          {record.deletedAt ? (
            <div style={{ color: "var(--pisa-page-danger)" }}>
              删除：{formatDate(record.deletedAt)}
            </div>
          ) : null}
        </div>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 106,
      align: "right",
      render: (_, record) => {
        const compressionBackup = isImageCompressionBackup(record);
        const faqReferenced = record.usageType === "faq-image" && record.referencedBy.length > 0;
        const themeProtected = record.usageType === "player-theme" && !compressionBackup;
        const lyricFontProtected = record.usageType === "lyric-font";
        const deleteDisabled = record.status === "deleted" || deletingId === record.id || faqReferenced || themeProtected || lyricFontProtected;
        const deleteTooltip =
          record.status === "deleted"
            ? "文件已删除"
            : lyricFontProtected
              ? "歌词字体资源须在歌词字体管理中处理"
              : themeProtected ? "主题历史版本资源不可直接删除" : faqReferenced
                ? "已引用的常见问题图片不可删除"
                : "删除对象存储文件与记录";
        const deleteDesc = compressionBackup
          ? "删除压缩前的原图，正在使用的压缩图将继续保留。"
          : record.usageType === "cloud-music" && record.referencedBy.length
            ? "删除关联文件将删除整首网盘曲目及其资产。"
            : record.usageType === "faq-image"
            ? "已引用的常见问题图片不可删除；未引用图片将回收。"
            : record.usageType === "playlist-cover"
              ? "歌单封面仅在没有歌单引用且超过七天保护期后允许删除。"
              : "删除后将从对象存储移除文件，并清理相关引用。";

        return (
          <Space size={4}>
            <Tooltip title="查看详情">
              <Button
                type="link"
                size="small"
                aria-label="查看详情"
                icon={<EyeOutlined />}
                onClick={() => onView(record)}
              />
            </Tooltip>
            {canCompressFile(record) && <Tooltip title="压缩并替换图片">
              <Button type="link" size="small" aria-label="压缩并替换图片" icon={<PictureOutlined />}
                onClick={() => onCompress(record)} />
            </Tooltip>}
            <Tooltip title={deleteTooltip}>
              <Popconfirm
                title="确认删除该对象文件？"
                description={deleteDesc}
                onConfirm={() => onDelete(record)}
                disabled={deleteDisabled}
                okText="确认删除"
                cancelText="取消"
                okButtonProps={{ danger: true }}
              >
                <Button
                  type="link"
                  danger
                  size="small"
                  aria-label="删除"
                  icon={<DeleteOutlined />}
                  disabled={deleteDisabled}
                  loading={deletingId === record.id}
                />
              </Popconfirm>
            </Tooltip>
          </Space>
        );
      },
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">文件管理</h1>
            <Tag style={{ marginInlineEnd: 0 }}>对象存储</Tag>
          </div>
          <p className="pisa-page-desc">
            查看七牛与 Cloudflare R2 对象文件记录、引用状态与清理回收；筛选与分页在切换标签时自动保留
          </p>
        </div>
        <div className="pisa-page-actions">
          <Button onClick={onMigrationHistory}>迁移记录</Button>
          <Button
            icon={<CloudServerOutlined />}
            onClick={() => navigate("/system/storage?section=provider")}
          >
            存储策略配置
          </Button>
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
                aria-label="文件状态"
                value={localStatus}
                onChange={(val) => {
                  setLocalStatus(val);
                  applyFilters({ status: val });
                }}
                style={{ width: 124 }}
                options={[
                  { label: "仅已上传", value: "uploaded" },
                  { label: "仅待上传", value: "pending" },
                  { label: "仅已删除", value: "deleted" },
                  { label: "全部状态", value: "all" },
                ]}
              />

              <Select
                aria-label="文件用途"
                value={localUsage}
                onChange={(val) => {
                  setLocalUsage(val);
                  applyFilters({ usageType: val });
                }}
                style={{ width: 148 }}
                options={[
                  { label: "全部用途", value: "all" },
                  { label: "发布安装包", value: "release-package" },
                  { label: "PC 自动更新", value: "desktop-update" },
                  { label: "网盘音乐", value: "cloud-music" },
                  { label: "App分享图标", value: "app-share-icon" },
                  { label: "侧栏菜单图标", value: "sidebar-menu-icon" },
                  { label: "发现页图片", value: "discover-image" },
                  { label: "歌单封面", value: "playlist-cover" },
                  { label: "公告图片", value: "announcement-image" },
                  { label: "反馈回复图片", value: "feedback-reply-image" },
                  { label: "用户反馈图片", value: "feedback-image" },
                  { label: "用户头像", value: "account-avatar" },
                  { label: "聊天图片", value: "im-image" },
                  { label: "聊天文件", value: "im-file" },
                  { label: "常见问题图片", value: "faq-image" },
                  { label: "播放器主题", value: "player-theme" },
                  { label: "歌词字体", value: "lyric-font" },
                ]}
              />

              <Select
                aria-label="存储供应商"
                value={localProvider}
                onChange={(val) => {
                  setLocalProvider(val);
                  applyFilters({ provider: val });
                }}
                style={{ width: 140 }}
                options={[
                  { label: "全部存储", value: "all" },
                  { label: "七牛", value: "qiniu" },
                  { label: "Cloudflare R2", value: "r2" },
                ]}
              />

              <Input
                placeholder="搜索文件名或对象 Key"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={localKeyword}
                onChange={(e) => setLocalKeyword(e.target.value)}
                onPressEnter={() => applyFilters()}
                allowClear
                onClear={() => applyFilters({ keyword: "" })}
                style={{ width: 228 }}
              />

              <Button type="primary" onClick={() => applyFilters()}>
                查询
              </Button>
              {hasCustomFilters ? <Button onClick={handleReset}>重置</Button> : null}
            </div>

            <div className="pisa-toolbar-extra">
              <Button icon={<PictureOutlined />} disabled={loading || !compressible.length} onClick={() => onCompressBatch(compressible)}>
                压缩所选{compressible.length > 0 ? `（${compressible.length}）` : ""}
              </Button>
              <Button danger disabled={!selected.length} onClick={() => onDeleteBatch(selected)}>
                删除所选{selected.length > 0 ? `（${selected.length}）` : ""}
              </Button>
              <Button type="primary" disabled={!canMigrate} onClick={() => onMigrate(selected)}>
                迁移所选{selected.length > 0 ? `（${selected.length}）` : ""}
              </Button>
              <span className="text-xs pisa-text-tertiary">共 {total} 条记录</span>
            </div>
          </div>

          <RawRecordTable<FileRecordInfo> rawEntity="file" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>onView(r)}]}
            rowKey="id"
            rowSelection={{
              selectedRowKeys: selectedIds,
              onChange: setSelectedIds,
              getCheckboxProps: file => ({ disabled: file.status !== "uploaded" }),
            }}
            columns={columns}
            dataSource={files}
            loading={loading}
            size="middle"
            scroll={{ x: 1610 }}
            bordered
            onChange={(pagination, _, sorter, info) => {
              if (info.action === "sort") {
                const order = Array.isArray(sorter) ? sorter[0]?.order : sorter.order;
                onFilterChange({ ...filters, sort: order === "ascend" ? "size-asc" : order === "descend" ? "size-desc" : undefined });
              } else if (info.action === "paginate") {
                onPageChange(((pagination.current ?? 1) - 1) * limit);
              }
            }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showTotal: (t) => `共 ${t} 条文件记录`,
              showQuickJumper: true,
            }}
          />
        </div>
      </section>
    </div>
  );
}
