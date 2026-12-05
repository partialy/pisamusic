import { useState } from "react";
import { Alert, Button, Progress, Space, Table, Tag, Tooltip, Typography } from "antd";
import { EyeOutlined, ReloadOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import { VERIFIED_MIGRATION_STATES, type FileMigrationJob, type MigrationItem } from "../../api/fileMigrations";
import FileMigrationHistoryDrawer from "../../components/modals/FileMigrationHistoryDrawer";
import { formatDate } from "../../components/tabs/FileManagementTab";
import { useFileMigrationJobs } from "../../hooks/useFileMigrationJobs";
import { fileProviderName } from "../../utils/fileRecords";

const PAGE_SIZE = 15;
function jobStatus(items: MigrationItem[]) {
  if (items.some(item => item.state === "failed")) return { label: "有失败项", color: "error" };
  if (items.some(item => item.state === "source_delete_queued" || item.state === "source_deleting")) return { label: "正在删原仓", color: "processing" };
  if (items.some(item => item.state === "switched" && item.error)) return { label: "原仓删除有失败项", color: "error" };
  if (items.some(item => item.state === "copying")) return { label: "复制校验中", color: "processing" };
  if (items.some(item => item.state === "queued")) return { label: "待复制", color: "blue" };
  if (items.some(item => item.state === "ready")) return { label: "等待自动切换", color: "processing" };
  if (items.length && items.every(item => item.state === "cancelled")) return { label: "已取消", color: "default" };
  if (items.length && items.every(item => item.state === "rolled_back")) return { label: "已回滚", color: "default" };
  if (items.length && items.every(item => item.state === "source_deleted")) return { label: "原仓已删除", color: "success" };
  if (items.length && items.every(item => item.state === "switched" || item.state === "source_deleted")) {
    return { label: "已切换", color: "success" };
  }
  return { label: "已结束", color: "default" };
}

export default function FileMigrationTasksPanel() {
  const [page, setPage] = useState(1);
  const [selectedJobId, setSelectedJobId] = useState<string>();
  const { jobs, total, error, loading, refresh } = useFileMigrationJobs((page - 1) * PAGE_SIZE, PAGE_SIZE);
  const columns: ColumnsType<FileMigrationJob> = [
    {
      title: "迁移方向",
      key: "direction",
      width: 210,
      render: (_, job) => {
        const first = job.items[0];
        return first ? `${fileProviderName(first.sourceProvider)} → ${fileProviderName(first.targetProvider)}` : "-";
      },
    },
    {
      title: "文件",
      key: "files",
      ellipsis: true,
      render: (_, job) => {
        const first = job.items[0];
        if (!first) return "-";
        return job.items.length === 1 ? first.fileName : `${first.fileName} 等 ${job.items.length} 个文件`;
      },
    },
    {
      title: "复制校验进度",
      key: "progress",
      width: 175,
      render: (_, job) => {
        const count = job.items.length;
        const verified = job.items.filter(item => VERIFIED_MIGRATION_STATES.has(item.state)).length;
        return <Progress
          size="small"
          percent={count ? Math.round(verified / count * 100) : 0}
          format={() => `${verified}/${count}`}
          status={job.items.some(item => item.state === "failed") ? "exception" : undefined}
        />;
      },
    },
    {
      title: "状态",
      key: "status",
      width: 157,
      render: (_, job) => {
        const status = jobStatus(job.items);
        const failed = job.items.filter(item => item.state === "failed");
        return (
          <Space size={2} direction="vertical" style={{ maxWidth: "100%" }}>
            <Tag color={status.color}>{status.label}</Tag>
            {failed.length > 0 && <Typography.Text type="danger">{failed.length} 个文件失败</Typography.Text>}
          </Space>
        );
      },
    },
    { title: "创建时间", dataIndex: "createdAt", width: 170, render: (createdAt: number) => formatDate(createdAt) },
    { title: "发起人", dataIndex: "requestedBy", width: 130, ellipsis: true },
    {
      title: "操作",
      key: "actions",
      width: 72,
      fixed: "right",
      align: "right",
      render: (_, job) => (
        <Tooltip title="查看迁移详情">
          <Button type="link" size="small" aria-label="查看迁移详情" icon={<EyeOutlined />}
            onClick={() => setSelectedJobId(job.id)} />
        </Tooltip>
      ),
    },
  ];

  return (
    <section className="pisa-panel" aria-label="文件迁移任务">
      <div className="pisa-panel-body">
        <div className="pisa-toolbar">
          <div className="pisa-toolbar-extra">
            <Button icon={<ReloadOutlined />} loading={loading} onClick={refresh}>刷新</Button>
          </div>
        </div>
        {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
        <Table<FileMigrationJob>
          rowKey="id"
          columns={columns}
          dataSource={jobs}
          loading={loading}
          size="middle"
          bordered
          scroll={{ x: 1050 }}
          locale={{ emptyText: error ? "暂时无法读取迁移任务" : "暂无文件迁移任务" }}
          pagination={{
            current: page, pageSize: PAGE_SIZE, total, showSizeChanger: false, onChange: setPage,
            showTotal: count => `共 ${count} 项文件迁移`,
          }}
        />
      </div>
      {selectedJobId && <FileMigrationHistoryDrawer key={selectedJobId} jobId={selectedJobId}
        onClose={() => setSelectedJobId(undefined)} onChanged={refresh} />}
    </section>
  );
}
