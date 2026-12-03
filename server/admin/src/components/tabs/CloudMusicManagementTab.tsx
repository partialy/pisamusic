import { useCallback, useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import {
  Alert,
  Avatar,
  Badge,
  Button,
  Image,
  Input,
  Modal,
  Popconfirm,
  Radio,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  AuditOutlined,
  ClearOutlined,
  DeleteOutlined,
  EditOutlined,
  PauseCircleOutlined,
  PictureOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import {
  cleanupCloudMusicTemp,
  deleteCloudMusic,
  fetchCloudMusicPreviewUrl,
  fetchCloudMusicTempSummary,
  fetchCloudMusicTracks,
} from "../../api/cloudMusic";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useCloudMusicUploadQueue } from "../../state/CloudMusicUploadQueueContext";
import type {
  CloudMusicListFilter,
  CloudMusicStatus,
  CloudMusicTempSummary,
  CloudMusicTrack,
  CloudMusicUploadState,
} from "../../types/cloudMusic";
import CloudMusicEditModal from "../modals/CloudMusicEditModal";
import CloudMusicReviewModal from "../modals/CloudMusicReviewModal";

const { Text } = Typography;

type Props = {
  themeColor: string;
};

type CloudMusicTabState = {
  keyword: string;
  appliedKeyword: string;
  statusFilter: CloudMusicStatus | "all";
  uploadStateFilter: CloudMusicUploadState | "all";
  offset: number;
  limit: number;
};

const UPLOAD_STATE_LABELS: Record<CloudMusicUploadState, string> = {
  reserved: "已预约",
  uploaded: "已上传",
  processing: "解析中",
  ready: "已就绪",
  failed: "失败",
};

function formatDuration(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${seconds.toString().padStart(2, "0")}`;
}

function formatFileSize(size: number): string {
  if (!Number.isFinite(size) || size <= 0) return "-";
  const mb = size / 1024 / 1024;
  if (mb >= 1) return `${mb.toFixed(mb >= 10 ? 1 : 2)} MB`;
  return `${Math.max(1, Math.round(size / 1024))} KB`;
}

function formatDate(ts: number | null): string {
  if (!ts) return "-";
  return new Date(ts).toLocaleString("zh-CN", { hour12: false });
}

function statusTag(status: CloudMusicStatus) {
  switch (status) {
    case "active":
      return (
        <Tag color="success" style={{ marginInlineEnd: 0 }}>
          可用
        </Tag>
      );
    case "disabled":
      return (
        <Tag color="warning" style={{ marginInlineEnd: 0 }}>
          禁用
        </Tag>
      );
    case "offline":
      return (
        <Tag color="default" style={{ marginInlineEnd: 0 }}>
          下架
        </Tag>
      );
    case "pending_review":
      return (
        <Tag color="processing" style={{ marginInlineEnd: 0 }}>
          待审核
        </Tag>
      );
    case "rejected":
      return (
        <Tag color="error" style={{ marginInlineEnd: 0 }}>
          已拒绝
        </Tag>
      );
    case "temp":
      return (
        <Tag color="purple" style={{ marginInlineEnd: 0 }}>
          临时未保存
        </Tag>
      );
    case "deleting":
      return (
        <Tag color="processing" style={{ marginInlineEnd: 0 }}>
          删除待完成
        </Tag>
      );
    case "deleted":
      return (
        <Tag color="default" style={{ marginInlineEnd: 0 }}>
          已删除
        </Tag>
      );
    default:
      return <Tag style={{ marginInlineEnd: 0 }}>{status}</Tag>;
  }
}

export default function CloudMusicManagementTab({ themeColor: _ }: Props) {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<CloudMusicTabState>("cloudMusic");
  const [searchParams, setSearchParams] = useSearchParams();
  const pendingReviewShortcut = searchParams.get("status") === "pending_review";

  const {
    stats: uploadStats,
    openUploadWizard,
    openQueueView,
    subscribeTrackCompleted,
  } = useCloudMusicUploadQueue();

  const [tracks, setTracks] = useState<CloudMusicTrack[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState<number>(() => pendingReviewShortcut ? 0 : savedState?.offset ?? 0);
  const [limit, setLimit] = useState<number>(() => savedState?.limit ?? 20);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [revision, setRevision] = useState(0);

  // Filters
  const [keyword, setKeyword] = useState<string>(
    () => pendingReviewShortcut ? "" : savedState?.keyword ?? "",
  );
  const [appliedKeyword, setAppliedKeyword] = useState<string>(
    () => pendingReviewShortcut ? "" : savedState?.appliedKeyword ?? "",
  );
  const [statusFilter, setStatusFilter] = useState<CloudMusicStatus | "all">(
    () => pendingReviewShortcut ? "pending_review" : savedState?.statusFilter ?? "all",
  );
  const [uploadStateFilter, setUploadStateFilter] = useState<
    CloudMusicUploadState | "all"
  >(() => pendingReviewShortcut ? "all" : savedState?.uploadStateFilter ?? "all");

  // Modals state
  const [editingTrack, setEditingTrack] = useState<CloudMusicTrack | null>(null);
  const [reviewingTrack, setReviewingTrack] = useState<CloudMusicTrack | null>(
    null,
  );
  const [showCleanupModal, setShowCleanupModal] = useState(false);
  const [tempSummary, setTempSummary] = useState<CloudMusicTempSummary | null>(
    null,
  );
  const [cleaningHours, setCleaningHours] = useState<0 | 24 | 72>(24);
  const [cleaning, setCleaning] = useState(false);
  const [cleanupResultMsg, setCleanupResultMsg] = useState("");

  // Audio preview player state
  const [activePreviewUuid, setActivePreviewUuid] = useState<string | null>(
    null,
  );
  const [previewAudioUrl, setPreviewAudioUrl] = useState<string | null>(null);
  const [loadingPreviewUuid, setLoadingPreviewUuid] = useState<string | null>(
    null,
  );

  const requestIdRef = useRef(0);
  // 仪表盘快捷入口覆盖旧筛选，消费参数后继续沿用工作区筛选、分页状态。
  useEffect(() => {
    if (!pendingReviewShortcut) return;
    setKeyword("");
    setAppliedKeyword("");
    setStatusFilter("pending_review");
    setUploadStateFilter("all");
    setOffset(0);
    const next = new URLSearchParams(searchParams);
    next.delete("status");
    setSearchParams(next, { replace: true });
  }, [pendingReviewShortcut, searchParams, setSearchParams]);

  useEffect(() => {
    setTabState<CloudMusicTabState>("cloudMusic", {
      keyword,
      appliedKeyword,
      statusFilter,
      uploadStateFilter,
      offset,
      limit,
    });
  }, [
    appliedKeyword,
    keyword,
    limit,
    offset,
    setTabState,
    statusFilter,
    uploadStateFilter,
  ]);

  const loadTracks = useCallback(async () => {
    const reqId = ++requestIdRef.current;
    setLoading(true);
    setError("");
    try {
      const filter: CloudMusicListFilter = {
        keyword: appliedKeyword.trim() || undefined,
        status: statusFilter,
        uploadState: uploadStateFilter,
        offset,
        limit,
      };
      const res = await fetchCloudMusicTracks(filter);
      if (reqId !== requestIdRef.current) return;
      setTracks(res.list);
      setTotal(res.total);
    } catch (err) {
      if (reqId !== requestIdRef.current) return;
      setError(err instanceof Error ? err.message : "获取网盘音乐列表失败");
    } finally {
      if (reqId === requestIdRef.current) setLoading(false);
    }
  }, [appliedKeyword, limit, offset, statusFilter, uploadStateFilter]);

  useEffect(() => {
    void loadTracks();
  }, [loadTracks, revision]);

  const triggerReload = useCallback(() => {
    setRevision((v) => v + 1);
  }, []);

  useEffect(() => {
    registerPageActions({ refresh: triggerReload });
    return () => registerPageActions(null);
  }, [registerPageActions, triggerReload]);

  useEffect(() => {
    return subscribeTrackCompleted(() => {
      setRevision((v) => v + 1);
    });
  }, [subscribeTrackCompleted]);

  const handleSearch = () => {
    setOffset(0);
    setAppliedKeyword(keyword.trim());
  };

  const handleReset = () => {
    setKeyword("");
    setAppliedKeyword("");
    setStatusFilter("all");
    setUploadStateFilter("all");
    setOffset(0);
  };

  const handleOpenCleanup = async () => {
    setShowCleanupModal(true);
    setCleanupResultMsg("");
    try {
      const summary = await fetchCloudMusicTempSummary();
      setTempSummary(summary);
    } catch {
      setTempSummary(null);
    }
  };

  const handleExecuteCleanup = async () => {
    setCleaning(true);
    setCleanupResultMsg("");
    try {
      const res = await cleanupCloudMusicTemp(cleaningHours);
      setCleanupResultMsg(
        `清理完成：扫描 ${res.scanned} 条，已删除 ${res.deleted} 条${res.failed.length > 0 ? `，失败 ${res.failed.length} 条` : ""}`,
      );
      const summary = await fetchCloudMusicTempSummary();
      setTempSummary(summary);
      triggerReload();
    } catch (err) {
      setCleanupResultMsg(
        `清理失败：${err instanceof Error ? err.message : String(err)}`,
      );
    } finally {
      setCleaning(false);
    }
  };

  const handleDelete = async (track: CloudMusicTrack) => {
    try {
      await deleteCloudMusic(track.uuid);
      void message.success(`已删除《${track.title || "未命名"}》`);
      if (activePreviewUuid === track.uuid) {
        setActivePreviewUuid(null);
        setPreviewAudioUrl(null);
      }
      triggerReload();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "删除失败");
    }
  };

  const handlePlayPreview = async (track: CloudMusicTrack) => {
    if (activePreviewUuid === track.uuid) {
      setActivePreviewUuid(null);
      setPreviewAudioUrl(null);
      return;
    }

    setLoadingPreviewUuid(track.uuid);
    try {
      const urls = await fetchCloudMusicPreviewUrl(track.uuid);
      setActivePreviewUuid(track.uuid);
      setPreviewAudioUrl(urls.audioUrl);
    } catch (err) {
      void message.error(
        err instanceof Error ? err.message : "获取试听地址失败",
      );
    } finally {
      setLoadingPreviewUuid(null);
    }
  };

  const hasCustomFilter =
    Boolean(appliedKeyword) ||
    statusFilter !== "all" ||
    uploadStateFilter !== "all";

  const activePreviewTrack = tracks.find(
    (item) => item.uuid === activePreviewUuid,
  );

  const columns: ColumnsType<CloudMusicTrack> = [
    {
      title: "封面",
      key: "cover",
      width: 74,
      align: "center",
      render: (_, record) => {
        const coverUrl = record.cover?.url;
        return (
          <div className="flex justify-center">
            {coverUrl ? (
              <Image
                src={coverUrl}
                width={44}
                height={44}
                className="rounded-md object-cover"
                style={{ border: "1px solid var(--pisa-page-line)" }}
                alt={record.title}
              />
            ) : (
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
            )}
          </div>
        );
      },
    },
    {
      title: "歌曲信息",
      key: "songInfo",
      width: 240,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong ellipsis className="block max-w-[216px]" title={record.title}>
            {record.title || "未命名"}
          </Text>
          <Text
            type="secondary"
            ellipsis
            className="block text-xs max-w-[216px]"
            title={`${record.artist}${record.album ? ` · ${record.album}` : ""}`}
          >
            {record.artist}
            {record.album ? ` · ${record.album}` : ""}
          </Text>
          <Tooltip title={record.uuid}>
            <span className="pisa-mono pisa-text-tertiary block truncate max-w-[216px]">
              {record.uuid}
            </span>
          </Tooltip>
        </div>
      ),
    },
    {
      title: "状态",
      key: "status",
      width: 136,
      render: (_, record) => (
        <div className="flex flex-col gap-1 items-start">
          {statusTag(record.status)}
          {record.statusReason ? (
            <Tooltip title={record.statusReason}>
              <span className="text-xs pisa-text-tertiary truncate max-w-[116px] block">
                {record.statusReason}
              </span>
            </Tooltip>
          ) : null}
          {record.uploadState !== "ready" ? (
            <Tag style={{ marginInlineEnd: 0 }}>
              {UPLOAD_STATE_LABELS[record.uploadState] ?? record.uploadState}
            </Tag>
          ) : null}
        </div>
      ),
    },
    {
      title: "格式 / 大小",
      key: "formatSpecs",
      width: 112,
      render: (_, record) => (
        <div className="space-y-0.5">
          <Tag
            color="geekblue"
            className="pisa-mono"
            style={{ marginInlineEnd: 0 }}
          >
            {record.format ? record.format.toUpperCase() : "-"}
          </Tag>
          <div className="pisa-mono pisa-text-tertiary">
            {record.audioFile ? formatFileSize(record.audioFile.fileSize) : "-"}
          </div>
        </div>
      ),
    },
    {
      title: "时长",
      dataIndex: "durationMs",
      key: "duration",
      width: 80,
      align: "right",
      render: (ms: number) => (
        <span className="pisa-mono pisa-text-secondary">
          {formatDuration(ms)}
        </span>
      ),
    },
    {
      title: "歌词",
      key: "lyrics",
      width: 80,
      align: "center",
      render: (_, record) =>
        record.lyrics ? (
          <Tag
            color="success"
            className="pisa-mono"
            style={{ marginInlineEnd: 0 }}
          >
            {record.lyrics.format.toUpperCase()}
          </Tag>
        ) : (
          <span className="text-xs pisa-text-tertiary">无</span>
        ),
    },
    {
      title: "所有者",
      key: "owner",
      width: 120,
      render: (_, record) => (
        <span className="text-xs font-medium pisa-text-primary">
          {record.owner?.displayName || "未知"}
        </span>
      ),
    },
    {
      title: "更新时间",
      dataIndex: "updatedAt",
      key: "updatedAt",
      width: 168,
      render: (ts: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatDate(ts)}</span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 144,
      align: "right",
      render: (_, record) => {
        const isPlaying = activePreviewUuid === record.uuid;
        const isLoadingPreview = loadingPreviewUuid === record.uuid;
        return (
          <Space size={4}>
            <Tooltip title={isPlaying ? "停止试听" : "试听音乐"}>
              <Button
                type="link"
                size="small"
                aria-label={isPlaying ? "停止试听" : "试听音乐"}
                icon={
                  isPlaying ? <PauseCircleOutlined /> : <PlayCircleOutlined />
                }
                disabled={record.uploadState !== "ready"}
                loading={isLoadingPreview}
                onClick={() => void handlePlayPreview(record)}
              />
            </Tooltip>

            {record.status !== "deleted" ? (
              <Tooltip
                title={
                  record.status === "pending_review"
                    ? "审核曲目"
                    : record.status === "rejected"
                      ? "重审 / 改态"
                      : "修改状态"
                }
              >
                <Button
                  type="link"
                  size="small"
                  aria-label="审核或修改状态"
                  icon={<AuditOutlined />}
                  onClick={() => setReviewingTrack(record)}
                />
              </Tooltip>
            ) : null}

            <Tooltip title="编辑曲目">
              <Button
                type="link"
                size="small"
                aria-label="编辑曲目"
                icon={<EditOutlined />}
                onClick={() => setEditingTrack(record)}
              />
            </Tooltip>

            <Tooltip title="删除曲目及文件">
              <Popconfirm
                title={`确认删除《${record.title || "未命名"}》？`}
                description="关联的对象存储音频、封面和歌词文件将被物理删除！"
                onConfirm={() => void handleDelete(record)}
                okText="确认删除"
                cancelText="取消"
                okButtonProps={{ danger: true }}
              >
                <Button
                  type="link"
                  danger
                  size="small"
                  aria-label="删除曲目"
                  icon={<DeleteOutlined />}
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
            <h1 className="pisa-page-title">网盘音乐</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">
            管理自托管网盘曲目、元数据编辑、审核流转与后台批量上传队列；筛选与分页跨标签保留
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button icon={<ClearOutlined />} onClick={() => void handleOpenCleanup()}>
            清理临时文件
          </Button>
          <Badge
            count={
              uploadStats.active > 0
                ? uploadStats.active
                : uploadStats.failed > 0
                  ? uploadStats.failed
                  : 0
            }
            color={uploadStats.failed > 0 ? "red" : "blue"}
            size="small"
          >
            <Button icon={<UnorderedListOutlined />} onClick={openQueueView}>
              上传任务
              {uploadStats.total > 0
                ? ` (${uploadStats.completed}/${uploadStats.total})`
                : ""}
            </Button>
          </Badge>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={openUploadWizard}
          >
            批量上传音乐
          </Button>
          <Button
            icon={<ReloadOutlined />}
            onClick={triggerReload}
            loading={loading}
          >
            刷新
          </Button>
        </div>
      </header>

      {error ? <Alert type="error" showIcon message={error} /> : null}

      {uploadStats.active > 0 ? (
        <Alert
          type="info"
          showIcon
          message={
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <span>
                后台正在上传网盘音乐：进行中{" "}
                <strong>{uploadStats.uploading}</strong> 首，等待中{" "}
                <strong>{uploadStats.queued}</strong> 首，已完成{" "}
                <strong>{uploadStats.completed}</strong> / {uploadStats.total} 首
              </span>
              <Button size="small" type="link" onClick={openQueueView}>
                查看进度明细
              </Button>
            </div>
          }
        />
      ) : null}

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                placeholder="搜索歌名、歌手、专辑或 UUID"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                onPressEnter={handleSearch}
                allowClear
                onClear={() => {
                  setKeyword("");
                  setAppliedKeyword("");
                  setOffset(0);
                }}
                style={{ width: 256 }}
              />

              <Select
                aria-label="业务状态筛选"
                value={statusFilter}
                onChange={(val) => {
                  setStatusFilter(val);
                  setOffset(0);
                }}
                style={{ width: 136 }}
                options={[
                  { label: "全部业务状态", value: "all" },
                  { label: "可用", value: "active" },
                  { label: "待审核", value: "pending_review" },
                  { label: "禁用", value: "disabled" },
                  { label: "下架", value: "offline" },
                  { label: "临时未保存", value: "temp" },
                  { label: "已拒绝", value: "rejected" },
                ]}
              />

              <Select
                aria-label="上传状态筛选"
                value={uploadStateFilter}
                onChange={(val) => {
                  setUploadStateFilter(val);
                  setOffset(0);
                }}
                style={{ width: 136 }}
                options={[
                  { label: "全部上传状态", value: "all" },
                  { label: "已就绪", value: "ready" },
                  { label: "解析中", value: "processing" },
                  { label: "已上传", value: "uploaded" },
                  { label: "已预约", value: "reserved" },
                  { label: "失败", value: "failed" },
                ]}
              />

              <Button type="primary" onClick={handleSearch}>
                查询
              </Button>
              {hasCustomFilter ? (
                <Button onClick={handleReset}>重置</Button>
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              <span className="text-xs pisa-text-tertiary">共 {total} 首曲目</span>
            </div>
          </div>

          <Table<CloudMusicTrack>
            rowKey="uuid"
            columns={columns}
            dataSource={tracks}
            loading={loading}
            size="middle"
            scroll={{ x: 1320 }}
            bordered
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showTotal: (t) => `共 ${t} 首曲目`,
              showQuickJumper: true,
              showSizeChanger: true,
              pageSizeOptions: ["10", "20", "50", "100"],
              onChange: (nextPage, pageSize) => {
                if (pageSize !== limit) {
                  setLimit(pageSize);
                  setOffset(0);
                } else {
                  setOffset((nextPage - 1) * limit);
                }
              },
            }}
          />

          {activePreviewUuid && previewAudioUrl ? (
            <div
              className="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-lg px-3.5 py-2.5"
              style={{
                border: "1px solid var(--pisa-page-line)",
                background: "var(--pisa-page-subtle)",
              }}
            >
              <div className="flex flex-wrap items-center gap-3 min-w-0">
                <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                  正在试听
                </Tag>
                {activePreviewTrack ? (
                  <span className="text-xs font-medium pisa-text-primary truncate max-w-[240px]">
                    {activePreviewTrack.title} · {activePreviewTrack.artist}
                  </span>
                ) : null}
                <audio controls src={previewAudioUrl} autoPlay className="h-8" />
              </div>
              <Button
                size="small"
                onClick={() => {
                  setActivePreviewUuid(null);
                  setPreviewAudioUrl(null);
                }}
              >
                关闭试听
              </Button>
            </div>
          ) : null}
        </div>
      </section>

      {editingTrack ? (
        <CloudMusicEditModal
          track={editingTrack}
          themeColor=""
          onClose={() => setEditingTrack(null)}
          onSaved={() => {
            setEditingTrack(null);
            void message.success("网盘歌曲信息已保存");
            triggerReload();
          }}
        />
      ) : null}

      {reviewingTrack ? (
        <CloudMusicReviewModal
          track={reviewingTrack}
          themeColor=""
          onClose={() => setReviewingTrack(null)}
          onReviewed={() => {
            setReviewingTrack(null);
            void message.success("审核状态已更新");
            triggerReload();
          }}
        />
      ) : null}

      {showCleanupModal ? (
        <Modal
          open
          centered
          title={
            <ModalTitle
              icon={<ClearOutlined style={{ color: "#faad14" }} />}
              title="清理临时网盘文件"
            />
          }
          width={MODAL_WIDTH.sm}
          onCancel={() => setShowCleanupModal(false)}
          footer={[
            <Button key="close" onClick={() => setShowCleanupModal(false)}>
              关闭
            </Button>,
            <Button
              key="clean"
              type="primary"
              danger={cleaningHours === 0}
              loading={cleaning}
              onClick={() => void handleExecuteCleanup()}
            >
              确认清理
            </Button>,
          ]}
          destroyOnClose
        >
          <div className={MODAL_BODY_SCROLL_CLASS}>
            <p className="text-xs pisa-text-secondary m-0">
              清理上传中断或未保存的临时曲目及其关联对象存储文件，释放存储空间。
            </p>

            {tempSummary ? (
              <div
                className="rounded-lg p-3 space-y-1.5 pisa-mono"
                style={{
                  border: "1px solid var(--pisa-page-line)",
                  background: "var(--pisa-page-subtle)",
                }}
              >
                <div className="flex justify-between">
                  <span className="pisa-text-secondary">全部临时曲目</span>
                  <span className="font-semibold pisa-text-primary">
                    {tempSummary.total.count} 个（
                    {formatFileSize(tempSummary.total.bytes)}）
                  </span>
                </div>
                <div className="flex justify-between">
                  <span className="pisa-text-secondary">24 小时前临时曲目</span>
                  <span className="font-semibold" style={{ color: "#d48806" }}>
                    {tempSummary.olderThan24h.count} 个（
                    {formatFileSize(tempSummary.olderThan24h.bytes)}）
                  </span>
                </div>
                <div className="flex justify-between">
                  <span className="pisa-text-secondary">72 小时前临时曲目</span>
                  <span
                    className="font-semibold"
                    style={{ color: "var(--pisa-page-danger)" }}
                  >
                    {tempSummary.olderThan72h.count} 个（
                    {formatFileSize(tempSummary.olderThan72h.bytes)}）
                  </span>
                </div>
              </div>
            ) : null}

            <div>
              <div className="mb-2 text-xs font-medium pisa-text-primary">
                选择清理范围
              </div>
              <Radio.Group
                value={cleaningHours}
                onChange={(e) => setCleaningHours(e.target.value)}
                className="w-full"
              >
                <Space direction="vertical" className="w-full">
                  <Radio value={24}>24 小时前（推荐）</Radio>
                  <Radio value={72}>72 小时前</Radio>
                  <Radio value={0}>
                    <span
                      className="font-semibold"
                      style={{ color: "var(--pisa-page-danger)" }}
                    >
                      全部临时记录（立即删除）
                    </span>
                  </Radio>
                </Space>
              </Radio.Group>
            </div>

            {cleanupResultMsg ? (
              <Alert type="info" showIcon message={cleanupResultMsg} />
            ) : null}
          </div>
        </Modal>
      ) : null}
    </div>
  );
}
