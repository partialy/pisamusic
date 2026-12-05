import { useState } from "react";
import { Alert, Button, Collapse, Drawer, Pagination, Popconfirm, Space, Spin, Table, Tag, Typography, message } from "antd";
import {
  performMigrationAction, VERIFIED_MIGRATION_STATES, type FileMigrationJob, type MigrationAction, type MigrationItem,
} from "../../api/fileMigrations";
import { useFileMigrationJobs } from "../../hooks/useFileMigrationJobs";
import { fileProviderName } from "../../utils/fileRecords";
import { formatDate } from "../tabs/FileManagementTab";

const PAGE_SIZE = 8;
const stateText = {
  queued: "待复制", copying: "复制及校验中", ready: "等待自动切换", failed: "迁移失败",
  switched: "已切换 · 原仓保留", rolled_back: "已回滚", source_delete_queued: "待删原仓", source_deleting: "正在删除原仓",
  source_deleted: "原仓已删除", cancelled: "已取消", superseded: "已被后续迁移取代",
};

export default function FileMigrationHistoryDrawer({ jobId, onClose, onChanged }: {
  jobId?: string;
  onClose: () => void;
  onChanged?: () => void;
}) {
  const [page, setPage] = useState(1);
  const [busy, setBusy] = useState(false);
  const { jobs, total, loading, error, refresh, replaceJob } = useFileMigrationJobs((page - 1) * PAGE_SIZE, PAGE_SIZE, jobId, busy);

  async function run(jobId: string, action: MigrationAction, fileIds?: string[]) {
    if (busy) return;
    setBusy(true);
    try {
      const updated = await performMigrationAction(jobId, action, fileIds);
      replaceJob(updated);
      onChanged?.();
      void message.success(action === "delete-source" ? "删原仓已进入后台队列" : "迁移已回滚");
    } catch (cause) {
      void message.error(cause instanceof Error ? cause.message : "操作失败");
    } finally {
      setBusy(false);
    }
  }

  function renderDeleteSource(jobId: string, files: MigrationItem[], mode: "batch" | "single") {
    const single = mode === "single" ? files[0] : undefined;
    const disabled = busy || !files.length;
    const oldLinks = files.some(item => item.hasOldLink);
    const detail = single ? `将永久删除原仓中的「${single.fileName}」。` : `将永久删除本批次 ${files.length} 个已切换文件的原仓副本。`;
    return <Popconfirm
      title={single ? "删除这个文件的原仓副本？" : "删除本批次已切换文件的原仓副本？"}
      description={`请确认已在 App 验证资源。${detail}${oldLinks ? "已发出的旧仓直链可能失效。" : ""}`}
      okText="删原仓" cancelText="保留" okButtonProps={{ danger: true }} disabled={disabled}
      onConfirm={() => run(jobId, "delete-source", files.map(item => item.fileId))}>
      <Button size="small" type={single ? "link" : "default"} disabled={disabled} danger
        aria-label={single ? `删除 ${single.fileName} 的原仓副本` : undefined}>
        {single ? "删原仓" : "批量删原仓"}
      </Button>
    </Popconfirm>;
  }

  function renderActions(job: FileMigrationJob) {
    const switched = job.items.filter(item => item.state === "switched");
    const canRollback = switched.length > 0 && job.items.every(item => ["switched", "failed", "cancelled", "rolled_back"].includes(item.state));
    return <Space wrap>
      <Popconfirm title="回滚本批次？" description="已切换的文件会恢复从原仓读取。"
        onConfirm={() => run(job.id, "rollback")} disabled={busy || !canRollback}>
        <Button size="small" disabled={busy || !canRollback}>回滚</Button>
      </Popconfirm>
      {renderDeleteSource(job.id, switched, "batch")}
    </Space>;
  }

  return (
    <Drawer open title={jobId ? "文件迁移详情" : "文件迁移记录"} width="min(880px, 96vw)" onClose={onClose}>
      <Space direction="vertical" size="middle" style={{ display: "flex" }}>
        {error && <Alert type="error" showIcon message={error}
          action={<Button size="small" onClick={refresh}>重试</Button>} />}
        {loading && <Spin />}
        {!loading && !jobs.length && !error && <Typography.Text type="secondary">暂无迁移记录</Typography.Text>}
        {jobs.length > 0 && <Collapse defaultActiveKey={[jobs[0].id]} items={jobs.map(job => {
          const first = job.items[0];
          const verified = job.items.filter(item => VERIFIED_MIGRATION_STATES.has(item.state)).length;
          return {
            key: job.id,
            label: `${fileProviderName(first.sourceProvider)} → ${fileProviderName(first.targetProvider)} · 校验 ${verified}/${job.items.length} · ${formatDate(job.createdAt)}`,
            children: <Space direction="vertical" className="w-full" size="middle">
              {renderActions(job)}
              <Table<MigrationItem> rowKey="fileId" dataSource={job.items} size="small" bordered pagination={false}
              scroll={{ x: 585 }} columns={[
                { title: "文件", dataIndex: "fileName", ellipsis: true },
                { title: "状态", width: 200, render: (_, item) => <Space direction="vertical" size={2}>
                  <Tag color={item.state === "failed" ? "error" : item.state === "ready" ? "processing" : "default"}>{stateText[item.state]}</Tag>
                  {item.error && <Typography.Text type="danger">{item.error}</Typography.Text>}
                  {item.sourceDeletedAt > 0 && <Typography.Text type="secondary">
                    {formatDate(item.sourceDeletedAt)} · {item.sourceDeletedBy}
                  </Typography.Text>}
                </Space> },
                {
                  title: "操作", width: 100,
                  render: (_, item) => item.state === "switched" ? renderDeleteSource(job.id, [item], "single") : null,
                },
              ]} />
            </Space>,
          };
        })} />}
        {!jobId && total > PAGE_SIZE && <Pagination current={page} total={total} pageSize={PAGE_SIZE}
          showSizeChanger={false} onChange={setPage} />}
      </Space>
    </Drawer>
  );
}
