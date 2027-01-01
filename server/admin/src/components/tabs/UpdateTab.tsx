import RawRecordTable from "../table/RawRecordTable";
import {
  Alert,
  Badge,
  Button,
  Dropdown,
  Popconfirm,
  Progress,
  Segmented,
  Space,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  ClearOutlined,
  CloudUploadOutlined,
  DeleteOutlined,
  DownOutlined,
  DownloadOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  ThunderboltOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import type { ReleasePlatform, UpdateHistoryItem } from "../../types/config";
import { RELEASE_PLATFORM_LABELS, RELEASE_PLATFORM_TAG_COLORS, supportsMinimumReleaseVersion } from "../../utils/releaseFormHelpers";
import type { ReleasePublishTaskItem } from "../../state/ReleasePublishQueueContext";

const { Text } = Typography;

export type UpdateHistoryPlatformFilter = "all" | ReleasePlatform;

type Props = {
  items: UpdateHistoryItem[];
  total: number;
  page: number;
  pageSize: number;
  loading: boolean;
  platformFilter: UpdateHistoryPlatformFilter;
  exporting: boolean;
  error?: string;
  onRetry: () => void;
  publishTasks: ReleasePublishTaskItem[];
  publishQueueStats: {
    total: number;
    active: number;
    failed: number;
  };
  onPlatformFilterChange: (platform: UpdateHistoryPlatformFilter) => void;
  onPageChange: (page: number, pageSize: number) => void;
  onRefresh: () => void;
  onExport: (format: "json" | "csv") => void;
  onOpenQueueModal: () => void;
  onOpenProxyConfig: () => void;
  proxyReady: boolean;
  onPublishNew: () => void;
  onEdit: (item: UpdateHistoryItem) => void;
  onDeletePackage: (item: UpdateHistoryItem) => void;
  deletingPackageHistoryId: string | null;
  onDeleteHistory: (item: UpdateHistoryItem) => void;
  deletingHistoryId: string | null;
};

function getFileSourceText(item: UpdateHistoryItem): string {
  if (item.releaseFile?.status === "uploaded") return item.releaseFile.provider === "r2" ? "R2 上传" : "七牛上传";
  if (item.releaseFile?.status === "deleted") return "安装包已删除";
  if (item.downloadUrl) return "直链地址";
  return "未配置安装包";
}

function getFileSourceTagColor(item: UpdateHistoryItem): string {
  if (item.releaseFile?.status === "uploaded") return "cyan";
  if (item.releaseFile?.status === "deleted") return "error";
  if (item.downloadUrl) return "purple";
  return "default";
}

export default function UpdateTab({
  items,
  total,
  page,
  pageSize,
  loading,
  error,
  onRetry,
  platformFilter,
  exporting,
  publishTasks,
  publishQueueStats,
  onPlatformFilterChange,
  onPageChange,
  onRefresh,
  onExport,
  onOpenQueueModal,
  onOpenProxyConfig,
  proxyReady,
  onPublishNew,
  onEdit,
  onDeletePackage,
  deletingPackageHistoryId,
  onDeleteHistory,
  deletingHistoryId,
}: Props) {
  const runningTask =
    publishTasks.find((t) => t.state === "running") ??
    publishTasks.find((t) => t.state === "queued");
  const latestFailedTask = publishTasks.find((t) => t.state === "failed");

  const columns: ColumnsType<UpdateHistoryItem> = [
    {
      title: "版本类型 / 平台",
      key: "statusPlatform",
      width: 170,
      render: (_, record) => {
        const isCurrent = Boolean(record.isCurrent);
        return (
          <Space size={4} wrap>
            <Tag color={isCurrent ? "gold" : "default"}>
              {isCurrent ? "当前版本" : "历史版本"}
            </Tag>
            <Tag color={RELEASE_PLATFORM_TAG_COLORS[record.platform]}>
              {RELEASE_PLATFORM_LABELS[record.platform]}
            </Tag>
          </Space>
        );
      },
    },
    {
      title: "版本号",
      dataIndex: "version",
      key: "version",
      width: 120,
      render: (ver: string) => (
        <Text strong className="font-mono text-sm pisa-text-primary">
          {ver}
        </Text>
      ),
    },
    {
      title: "更新模式",
      dataIndex: "forceUpdate",
      key: "forceUpdate",
      width: 160,
      align: "center",
      render: (force: boolean, record) => supportsMinimumReleaseVersion(record.platform) && record.minSupportedVersion && !force
        ? <Tag color="orange">低于 {record.minSupportedVersion} 强制更新</Tag>
        : (
        <Tag color={force ? "error" : "success"}>
          {force ? "强制更新" : "普通更新"}
        </Tag>
      ),
    },
    {
      title: "安装包来源",
      key: "fileSource",
      width: 130,
      align: "center",
      render: (_, record) => (
        <Tag color={getFileSourceTagColor(record)}>
          {getFileSourceText(record)}
        </Tag>
      ),
    },
    {
      title: "更新日志",
      dataIndex: "updateContent",
      key: "updateContent",
      ellipsis: true,
      render: (content: string) => (
        <Tooltip title={content} placement="topLeft">
          <span className="pisa-text-secondary text-xs truncate">{content || "-"}</span>
        </Tooltip>
      ),
    },
    {
      title: "发布时间",
      dataIndex: "updateTime",
      key: "updateTime",
      width: 180,
      render: (time: string) => (
        <Text type="secondary" className="text-xs">
          {time}
        </Text>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 160,
      render: (_, record) => {
        const isCurrent = Boolean(record.isCurrent);
        const hasUploadedFile = record.releaseFile?.status === "uploaded";
        return (
          <Space size="small">
            <Tooltip title="编辑版本">
              <Button
                type="link"
                size="small"
                icon={<EditOutlined />}
                onClick={() => onEdit(record)}
              />
            </Tooltip>

            {hasUploadedFile && (
              <Tooltip title="删除安装包（仅物理删除安装包对象，保留版本记录）">
                <Popconfirm
                  title="确认删除安装包？"
                  description="将从实际对象存储删除安装包，清理发布引用和当前下载状态，保留发布记录。"
                  onConfirm={() => onDeletePackage(record)}
                  okText="确定删除"
                  cancelText="取消"
                  okButtonProps={{ danger: true }}
                >
                  <Button
                    type="link"
                    danger
                    size="small"
                    icon={<ClearOutlined />}
                    loading={deletingPackageHistoryId === record.id}
                  />
                </Popconfirm>
              </Tooltip>
            )}

            {isCurrent ? (
              <Tooltip title="当前发布版本不可删除，请先发布替代版本">
                <span className="inline-block cursor-not-allowed">
                  <Button
                    type="link"
                    disabled
                    size="small"
                    icon={<DeleteOutlined />}
                  />
                </span>
              </Tooltip>
            ) : (
              <Tooltip title="删除版本记录">
                <Button
                  type="link"
                  danger
                  size="small"
                  icon={<DeleteOutlined />}
                  loading={deletingHistoryId === record.id}
                  onClick={() => onDeleteHistory(record)}
                />
              </Tooltip>
            )}
          </Space>
        );
      },
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">版本发布</h1>
          <p className="pisa-page-desc">管理各平台的发布记录、安装包及后台发布队列。</p>
        </div>
        <Space wrap>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={onRefresh}>刷新</Button>
          <Dropdown menu={{ items: [{ key: "json", label: "导出全部 JSON" }, { key: "csv", label: "导出全部 CSV" }], onClick: ({ key }) => onExport(key as "json" | "csv") }} disabled={exporting}>
            <Button icon={<DownloadOutlined />} loading={exporting}>导出记录 <DownOutlined /></Button>
          </Dropdown>
          <Badge dot={proxyReady} status="success">
            <Button icon={<ThunderboltOutlined />} onClick={onOpenProxyConfig}>加速代理配置</Button>
          </Badge>
          <Badge count={publishQueueStats.active || publishQueueStats.failed} size="small">
            <Button icon={<UnorderedListOutlined />} onClick={onOpenQueueModal}>发布队列</Button>
          </Badge>
          <Button type="primary" icon={<PlusOutlined />} onClick={onPublishNew}>发布新版本</Button>
        </Space>
      </header>
      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar-filters">
            <Segmented value={platformFilter} onChange={(val) => onPlatformFilterChange(val as UpdateHistoryPlatformFilter)}
              options={[{ label: "全部平台", value: "all" }, ...Object.entries(RELEASE_PLATFORM_LABELS).map(([value, label]) => ({ value, label }))]} />
            <Text type="secondary">共 {total} 个版本</Text>
          </div>
          {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={onRetry}>重试</Button>} />}
        {(runningTask || latestFailedTask) && (
          <Alert
            className="!mb-4"
            type={runningTask ? "info" : "error"}
            showIcon
            icon={<CloudUploadOutlined />}
            message={
              runningTask ? (
                <div className="flex flex-col gap-1.5 sm:flex-row sm:items-center sm:justify-between">
                  <div className="min-w-0 flex-1">
                    <div className="text-xs font-semibold pisa-text-primary">
                      正在后台{runningTask.mode === "create" ? "发布" : "更新"}{" "}
                      {RELEASE_PLATFORM_LABELS[runningTask.draft.platform]}{" "}
                      <span className="font-mono">{runningTask.draft.version}</span>（
                      {runningTask.phase === "activating"
                        ? "启用 PC 自动更新"
                        : runningTask.phase === "publishing"
                        ? "提交发布配置"
                        : "上传安装包中"}{" "}
                      {runningTask.overallPercent}%）
                    </div>
                    <Progress
                      percent={runningTask.overallPercent}
                      size="small"
                      status="active"
                      className="!mb-0 !mt-1 max-w-md"
                    />
                  </div>
                  <Button size="small" type="link" onClick={onOpenQueueModal}>
                    查看任务进度
                  </Button>
                </div>
              ) : (
                <div className="flex items-center justify-between gap-2 text-xs">
                  <span>
                    最近任务 {latestFailedTask!.draft.version} 执行失败：
                    {latestFailedTask!.errorMessage || "未知错误"}
                  </span>
                  <Button size="small" type="link" danger onClick={onOpenQueueModal}>
                    查看并重试
                  </Button>
                </div>
              )
            }
          />
        )}
        <RawRecordTable<UpdateHistoryItem> rawEntity="update-history" rawActions={r=>[{key:"edit",label:"编辑版本",run:()=>onEdit(r)}]}
          rowKey="id"
          loading={loading}
          columns={columns}
          dataSource={items}
          size="middle"
          scroll={{ x: 1200 }}
          sticky={{ offsetHeader: 0 }}
          bordered
          pagination={{
            current: page,
            pageSize,
            total,
            showSizeChanger: true,
            pageSizeOptions: [10, 15, 20, 50],
            showTotal: (t) => `共 ${t} 个版本`,
            showQuickJumper: true,
            onChange: onPageChange,
          }}
        />
        </div>
      </section>
    </div>
  );
}
