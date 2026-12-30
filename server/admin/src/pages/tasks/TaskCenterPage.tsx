import { useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Button,
  Empty,
  Popconfirm,
  Progress,
  Segmented,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  ClearOutlined,
  CloudUploadOutlined,
  DeleteOutlined,
  EyeOutlined,
  RedoOutlined,
  RocketOutlined,
  StopOutlined,
} from "@ant-design/icons";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useCloudMusicUploadQueue } from "../../state/CloudMusicUploadQueueContext";
import { useReleasePublishQueue } from "../../state/ReleasePublishQueueContext";
import type { CloudMusicUploadTaskPhase } from "../../types/cloudMusic";
import type { ReleasePublishTaskPhase } from "../../state/ReleasePublishQueueContext";
import { RELEASE_PLATFORM_LABELS } from "../../utils/releaseFormHelpers";
import FileMigrationTasksPanel from "./FileMigrationTasksPanel";

const { Text } = Typography;

type TaskKindFilter = "all" | "cloud-upload" | "release-publish";
type TaskStatusFilter = "all" | "active" | "completed" | "failed";
type TaskCenterView = "session-queues" | "file-migration";

type TaskCenterTabState = {
  view?: TaskCenterView;
  kindFilter: TaskKindFilter;
  statusFilter: TaskStatusFilter;
};

type UnifiedTaskRow = {
  rowKey: string;
  id: string;
  kind: "cloud-upload" | "release-publish";
  title: string;
  subtitle: string;
  phaseText: string;
  percent: number;
  status: "queued" | "running" | "completed" | "failed";
  errorMessage?: string;
  createdAt: number;
  finishedAt?: number;
};

const CLOUD_PHASE_LABEL: Record<CloudMusicUploadTaskPhase, string> = {
  waiting: "排队等待",
  reserving: "申请上传凭证",
  audio: "上传音频",
  cover: "上传封面",
  lyrics: "上传歌词",
  saving: "写入曲库信息",
  done: "已完成",
  error: "上传失败",
};

const RELEASE_PHASE_LABEL: Record<ReleasePublishTaskPhase, string> = {
  waiting: "排队等待",
  compressing: "压缩 WebP 图片",
  uploading: "直传发布文件",
  activating: "激活桌面端更新",
  publishing: "写入版本配置",
  done: "发布完成",
  error: "发布失败",
};

function formatTime(ts?: number): string {
  if (!ts) return "-";
  return new Date(ts).toLocaleTimeString("zh-CN", { hour12: false });
}

function statusTag(status: UnifiedTaskRow["status"]) {
  if (status === "running") {
    return <Tag color="processing" style={{ marginInlineEnd: 0 }}>执行中</Tag>;
  }
  if (status === "queued") {
    return <Tag color="blue" style={{ marginInlineEnd: 0 }}>排队中</Tag>;
  }
  if (status === "completed") {
    return <Tag color="success" style={{ marginInlineEnd: 0 }}>已完成</Tag>;
  }
  return <Tag color="error" style={{ marginInlineEnd: 0 }}>失败</Tag>;
}

export default function TaskCenterPage() {
  const navigate = useNavigate();
  const { getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<TaskCenterTabState>("tasks");

  const {
    tasks: cloudTasks,
    stats: uploadStats,
    openQueueView,
    openUploadWizard,
    retryTask: retryCloudTask,
    retryAllFailed: retryAllCloudFailed,
    removeTask: removeCloudTask,
    clearCompletedTasks: clearCloudCompleted,
  } = useCloudMusicUploadQueue();

  const {
    tasks: releaseTasks,
    stats: releaseStats,
    openQueueModal,
    retryTask: retryReleaseTask,
    cancelUpload: cancelReleaseUpload,
    removeTask: removeReleaseTask,
    clearCompletedTasks: clearReleaseCompleted,
  } = useReleasePublishQueue();

  const [kindFilter, setKindFilter] = useState<TaskKindFilter>(() => savedState?.kindFilter ?? "all");
  const [statusFilter, setStatusFilter] = useState<TaskStatusFilter>(() => savedState?.statusFilter ?? "all");
  const [view, setView] = useState<TaskCenterView>(() => savedState?.view ?? "session-queues");

  useEffect(() => {
    setTabState<TaskCenterTabState>("tasks", { view, kindFilter, statusFilter });
  }, [view, kindFilter, statusFilter, setTabState]);

  const unifiedRows = useMemo<UnifiedTaskRow[]>(() => {
    const mappedCloud: UnifiedTaskRow[] = cloudTasks.map((task) => ({
      rowKey: `cloud:${task.id}`,
      id: task.id,
      kind: "cloud-upload",
      title: task.draft.title || task.draft.audioFile.name,
      subtitle: [task.draft.artist, task.draft.audioFile.name].filter(Boolean).join(" · "),
      phaseText: CLOUD_PHASE_LABEL[task.phase] ?? task.phase,
      percent: task.percent,
      status: task.state === "uploading" ? "running" : task.state,
      errorMessage: task.errorMessage,
      createdAt: task.createdAt,
      finishedAt: task.finishedAt,
    }));

    const mappedRelease: UnifiedTaskRow[] = releaseTasks.map((task) => {
      const platformLabel = RELEASE_PLATFORM_LABELS[task.draft.platform];
      const modeLabel = task.mode === "create" ? "新版本发布" : "编辑版本更新";
      return {
        rowKey: `release:${task.id}`,
        id: task.id,
        kind: "release-publish",
        title: `${platformLabel} ${task.draft.version || "未命名版本"}`,
        subtitle: modeLabel,
        phaseText: RELEASE_PHASE_LABEL[task.phase] ?? task.phase,
        percent: task.overallPercent,
        status: task.state,
        errorMessage: task.errorMessage,
        createdAt: task.createdAt,
        finishedAt: task.finishedAt,
      };
    });

    return [...mappedRelease, ...mappedCloud].sort((a, b) => b.createdAt - a.createdAt);
  }, [cloudTasks, releaseTasks]);

  const filteredRows = useMemo(() => {
    return unifiedRows.filter((row) => {
      if (kindFilter !== "all" && row.kind !== kindFilter) return false;
      if (statusFilter === "active") return row.status === "queued" || row.status === "running";
      if (statusFilter === "completed") return row.status === "completed";
      if (statusFilter === "failed") return row.status === "failed";
      return true;
    });
  }, [kindFilter, statusFilter, unifiedRows]);

  const totalCount = uploadStats.total + releaseStats.total;
  const activeCount = uploadStats.active + releaseStats.active;
  const completedCount = uploadStats.completed + releaseStats.completed;
  const failedCount = uploadStats.failed + releaseStats.failed;

  const handleRetryAllFailed = () => {
    if (uploadStats.failed > 0) {
      retryAllCloudFailed();
    }
    for (const task of releaseTasks) {
      if (task.state === "failed") {
        retryReleaseTask(task.id);
      }
    }
  };

  const handleClearCompleted = () => {
    if (uploadStats.completed > 0) clearCloudCompleted();
    if (releaseStats.completed > 0) clearReleaseCompleted();
  };

  const columns: ColumnsType<UnifiedTaskRow> = [
    {
      title: "队列类型",
      dataIndex: "kind",
      key: "kind",
      width: 112,
      render: (kind: UnifiedTaskRow["kind"]) =>
        kind === "cloud-upload" ? (
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>网盘上传</Tag>
        ) : (
          <Tag color="cyan" style={{ marginInlineEnd: 0 }}>版本发布</Tag>
        ),
    },
    {
      title: "任务名称",
      key: "title",
      width: 280,
      render: (_, row) => (
        <div className="min-w-0">
          <Text strong ellipsis className="block max-w-[260px]" title={row.title}>
            {row.title}
          </Text>
          <Text type="secondary" className="block text-xs truncate max-w-[260px]" title={row.subtitle}>
            {row.subtitle}
          </Text>
        </div>
      ),
    },
    {
      title: "当前阶段",
      key: "phase",
      width: 200,
      render: (_, row) => (
        <div className="min-w-0">
          <span className="text-xs pisa-text-secondary">{row.phaseText}</span>
          {row.errorMessage ? (
            <Tooltip title={row.errorMessage}>
              <div
                className="text-xs truncate max-w-[180px]"
                style={{ color: "var(--pisa-page-danger)" }}
              >
                {row.errorMessage}
              </div>
            </Tooltip>
          ) : null}
        </div>
      ),
    },
    {
      title: "进度",
      key: "progress",
      width: 190,
      render: (_, row) => (
        <Progress
          percent={row.percent}
          size="small"
          status={
            row.status === "failed"
              ? "exception"
              : row.status === "completed"
                ? "success"
                : row.status === "running"
                  ? "active"
                  : "normal"
          }
          style={{ marginBottom: 0 }}
        />
      ),
    },
    {
      title: "状态",
      dataIndex: "status",
      key: "status",
      width: 92,
      align: "center",
      render: (status: UnifiedTaskRow["status"]) => statusTag(status),
    },
    {
      title: "时间",
      key: "time",
      width: 150,
      render: (_, row) => (
        <div className="pisa-mono pisa-text-tertiary leading-5">
          <div>入队：{formatTime(row.createdAt)}</div>
          {row.finishedAt ? <div>结束：{formatTime(row.finishedAt)}</div> : null}
        </div>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 112,
      align: "right",
      render: (_, row) => {
        const isRunning = row.status === "running";
        return (
          <Space size={4}>
            {row.status === "failed" ? (
              <Tooltip title="重试任务">
                <Button
                  type="link"
                  size="small"
                  aria-label="重试任务"
                  icon={<RedoOutlined />}
                  onClick={() => {
                    if (row.kind === "cloud-upload") retryCloudTask(row.id);
                    else retryReleaseTask(row.id);
                  }}
                />
              </Tooltip>
            ) : null}

            {row.kind === "release-publish" && isRunning ? (
              <Tooltip title="取消上传">
                <Popconfirm
                  title="确定取消当前上传任务？"
                  onConfirm={() => cancelReleaseUpload(row.id)}
                  okText="确认取消"
                  cancelText="继续上传"
                  okButtonProps={{ danger: true }}
                >
                  <Button
                    type="link"
                    danger
                    size="small"
                    aria-label="取消上传"
                    icon={<StopOutlined />}
                  />
                </Popconfirm>
              </Tooltip>
            ) : null}

            <Tooltip title={row.kind === "cloud-upload" ? "打开网盘上传队列弹窗" : "打开发布队列弹窗"}>
              <Button
                type="link"
                size="small"
                aria-label="查看队列详情"
                icon={<EyeOutlined />}
                onClick={() => {
                  if (row.kind === "cloud-upload") openQueueView();
                  else openQueueModal();
                }}
              />
            </Tooltip>

            {!isRunning ? (
              <Tooltip title="移除记录">
                <Popconfirm
                  title="确定从队列移除该任务记录？"
                  onConfirm={() => {
                    if (row.kind === "cloud-upload") removeCloudTask(row.id);
                    else removeReleaseTask(row.id);
                  }}
                  okText="移除"
                  cancelText="取消"
                  okButtonProps={{ danger: true }}
                >
                  <Button
                    type="link"
                    danger
                    size="small"
                    aria-label="移除记录"
                    icon={<DeleteOutlined />}
                  />
                </Popconfirm>
              </Tooltip>
            ) : null}
          </Space>
        );
      },
    },
  ];

  const sessionQueues = (
    <div className="pisa-page">
      <div className="pisa-kpi-row">
        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${statusFilter === "all" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => setStatusFilter("all")}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">全部任务</span>
            <Tag style={{ marginInlineEnd: 0 }}>会话队列</Tag>
          </div>
          <div className="pisa-kpi-value">{totalCount}</div>
          <p className="pisa-kpi-sub">
            网盘上传 {uploadStats.total} · 版本发布 {releaseStats.total}
          </p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${statusFilter === "active" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => setStatusFilter("active")}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">进行中</span>
            <Tag color={activeCount > 0 ? "processing" : "default"} style={{ marginInlineEnd: 0 }}>
              {activeCount > 0 ? "执行中" : "空闲"}
            </Tag>
          </div>
          <div className={`pisa-kpi-value ${activeCount > 0 ? "pisa-kpi-value--accent" : ""}`}>
            {activeCount}
          </div>
          <p className="pisa-kpi-sub">
            网盘 {uploadStats.active} · 发布 {releaseStats.active}
          </p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${statusFilter === "completed" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => setStatusFilter("completed")}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">已完成</span>
            <Tag color="success" style={{ marginInlineEnd: 0 }}>成功</Tag>
          </div>
          <div className={`pisa-kpi-value ${completedCount > 0 ? "pisa-kpi-value--success" : ""}`}>
            {completedCount}
          </div>
          <p className="pisa-kpi-sub">
            网盘 {uploadStats.completed} · 发布 {releaseStats.completed}
          </p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${
            failedCount > 0 ? "pisa-kpi-card--danger" : ""
          } ${statusFilter === "failed" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => setStatusFilter("failed")}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">失败待处理</span>
            <Tag color={failedCount > 0 ? "error" : "default"} style={{ marginInlineEnd: 0 }}>
              {failedCount > 0 ? "需重试" : "正常"}
            </Tag>
          </div>
          <div className={`pisa-kpi-value ${failedCount > 0 ? "pisa-kpi-value--danger" : ""}`}>
            {failedCount}
          </div>
          <p className="pisa-kpi-sub">
            网盘 {uploadStats.failed} · 发布 {releaseStats.failed}
          </p>
        </button>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Segmented<TaskKindFilter>
                aria-label="队列类型筛选"
                value={kindFilter}
                onChange={(val) => setKindFilter(val)}
                options={[
                  { label: `全部 (${totalCount})`, value: "all" },
                  { label: `网盘上传 (${uploadStats.total})`, value: "cloud-upload" },
                  { label: `版本发布 (${releaseStats.total})`, value: "release-publish" },
                ]}
              />

              <Select<TaskStatusFilter>
                aria-label="任务状态筛选"
                value={statusFilter}
                onChange={(val) => setStatusFilter(val)}
                style={{ width: 124 }}
                options={[
                  { label: "全部状态", value: "all" },
                  { label: "进行中", value: "active" },
                  { label: "已完成", value: "completed" },
                  { label: "失败", value: "failed" },
                ]}
              />
            </div>

            <div className="pisa-toolbar-extra">
              {failedCount > 0 ? (
                <Button icon={<RedoOutlined />} onClick={handleRetryAllFailed}>
                  重试全部失败
                </Button>
              ) : null}
              {completedCount > 0 ? (
                <Button icon={<ClearOutlined />} onClick={handleClearCompleted}>
                  清理已完成
                </Button>
              ) : null}
              <Button onClick={openQueueView}>网盘队列弹窗</Button>
              <Button onClick={openQueueModal}>发布队列弹窗</Button>
            </div>
          </div>

          <Table<UnifiedTaskRow>
            rowKey="rowKey"
            columns={columns}
            dataSource={filteredRows}
            size="middle"
            bordered
            scroll={{ x: 1080 }}
            pagination={{
              pageSize: 15,
              hideOnSinglePage: true,
              showTotal: (t) => `共 ${t} 项任务`,
            }}
            locale={{
              emptyText: (
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description={totalCount === 0 ? "当前会话暂无后台任务" : "当前筛选条件下暂无任务"}
                >
                  {totalCount === 0 ? (
                    <Space>
                      <Button type="primary" size="small" onClick={openUploadWizard}>
                        批量上传网盘音乐
                      </Button>
                      <Button size="small" onClick={() => navigate("/updates")}>
                        前往版本发布
                      </Button>
                    </Space>
                  ) : (
                    <Button
                      size="small"
                      onClick={() => {
                        setKindFilter("all");
                        setStatusFilter("all");
                      }}
                    >
                      查看全部任务
                    </Button>
                  )}
                </Empty>
              ),
            }}
          />
        </div>
      </section>
    </div>
  );

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">任务中心</h1>
          </div>
          <p className="pisa-page-desc">查看网盘上传、版本发布和文件迁移的后台任务</p>
        </div>
        <div className="pisa-page-actions">
          {view === "file-migration" ? (
            <Button onClick={() => navigate("/files")}>前往文件管理</Button>
          ) : (
            <>
              <Button icon={<CloudUploadOutlined />} onClick={openUploadWizard}>批量上传网盘音乐</Button>
              <Button icon={<RocketOutlined />} onClick={() => navigate("/updates")}>前往版本发布</Button>
            </>
          )}
        </div>
      </header>
      <Tabs activeKey={view} onChange={key => setView(key === "file-migration" ? key : "session-queues")} destroyOnHidden items={[
        { key: "session-queues", label: "上传与发布", children: sessionQueues },
        { key: "file-migration", label: "文件迁移", children: <FileMigrationTasksPanel /> },
      ]} />
    </div>
  );
}
