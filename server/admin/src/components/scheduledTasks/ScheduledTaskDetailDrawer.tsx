import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState, type ReactNode } from "react";
import { Alert, Button, Descriptions, Drawer, Empty, Skeleton, Space, Tag, Typography } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { getTaskDetail, getTaskRuns, type TaskRow, type TaskRun, type ProbeSession } from "../../api/scheduledTasks";
import { formatRefreshInterval } from "./CredentialRefreshScheduleFields";

const labels: Record<string, string> = { waiting: "等待中", running: "执行中", paused: "已暂停", completed: "已结束", failed: "异常结束", stopped: "已停止", success: "成功", failure: "失败", interrupted: "中断", unavailable: "链接不可用", probe_error: "连续探测异常", manual_stop: "手动停止" };
const colors: Record<string, string> = { running: "processing", paused: "warning", completed: "success", failed: "error", stopped: "default", success: "success", failure: "error", interrupted: "warning" };
export const taskTypeName = (v: string) => v === "COOKIE_REFRESH"
  ? "Cookie 刷新"
  : v === "LINK_HEALTH_CHECK"
    ? "链接健康检测"
    : v === "CREDENTIAL_VIP_CHECK"
      ? "号池每日巡检与奖励结算"
      : v === "CREDENTIAL_REWARD_SETTLEMENT"
        ? "投稿下载次数结算（历史任务）"
        : v === "CREDENTIAL_GROWTH_SETTLEMENT" ? "萤火成长值结算" : "未知任务类型";
export const taskStatusTag = (v: string) => <Tag color={colors[v] || "default"}>{labels[v] || "未知状态"}</Tag>;
export const formatTaskDate = (v: number | null) => v == null ? "—" : new Date(Number(v)).toLocaleString("zh-CN", { hour12: false });
function countGaps(value: string) {
  try { const gaps: unknown = JSON.parse(value); return Array.isArray(gaps) ? gaps.length : "—"; } catch { return "—"; }
}
function intervalText(task: TaskRow) {
  if (task.schedule_type === "once") return "单次执行";
  const interval = task.type === "COOKIE_REFRESH" ? formatRefreshInterval : (ms: number | null) => ms == null ? "—" : (ms / 1000) + " 秒";
  return task.schedule_type === "random" ? interval(task.min_interval_ms) + " 至 " + interval(task.max_interval_ms) : interval(task.interval_ms);
}
const PAGE_SIZE = 20;

const pauseLabels: Record<string, string> = {
  credential: "凭证已停用", manual: "管理员暂停", reauthorize: "需要重新授权",
  configuration: "服务配置异常", retry_exhausted: "已达到重试上限",
};

export default function ScheduledTaskDetailDrawer({ id, onClose, taskActions, actionError }: {
  id: string; onClose: () => void; taskActions?: (task: TaskRow) => ReactNode; actionError?: string;
}) {
  const [detail, setDetail] = useState<{ task: TaskRow; session: ProbeSession | null; probeUrl?: string | null }>();
  const [detailError, setDetailError] = useState<string>();
  const [detailLoading, setDetailLoading] = useState(true);
  const [detailRevision, setDetailRevision] = useState(0);
  const [runs, setRuns] = useState<TaskRun[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [runLoading, setRunLoading] = useState(true);
  const [runError, setRunError] = useState<string>();
  const [runRevision, setRunRevision] = useState(0);

  useEffect(() => {
    let active = true;
    setDetailLoading(true);
    setDetailError(undefined);
    void getTaskDetail(id).then(data => { if (active) setDetail(data); }).catch((error: unknown) => {
      if (active) setDetailError(error instanceof Error ? error.message : "读取任务详情失败");
    }).finally(() => { if (active) setDetailLoading(false); });
    return () => { active = false; };
  }, [id, detailRevision]);
  useEffect(() => {
    let active = true;
    setRunLoading(true);
    setRunError(undefined);
    void getTaskRuns(id, page, PAGE_SIZE).then(data => {
      if (!active) return;
      const last = Math.max(1, Math.ceil(data.total / PAGE_SIZE));
      if (page > last) { setPage(last); return; }
      setRuns(data.list); setTotal(data.total);
    }).catch((error: unknown) => {
      if (active) { setRuns([]); setTotal(0); setRunError(error instanceof Error ? error.message : "读取执行记录失败"); }
    }).finally(() => { if (active) setRunLoading(false); });
    return () => { active = false; };
  }, [id, page, runRevision]);

  const task = detail?.task;
  const session = detail?.session;
  const start = session?.fetched_at ?? session?.first_checked_at;
  return <Drawer open title={task?.name || "任务详情"} width="min(880px, 100vw)" onClose={onClose}
    extra={<Space>{task && taskActions?.(task)}<Button icon={<ReloadOutlined />} onClick={() => { setDetailRevision(v => v + 1); setRunRevision(v => v + 1); }}>刷新详情</Button></Space>}>
    <div className="space-y-4">
      {actionError && <Alert type="error" showIcon message={actionError} />}
      {detailError && <Alert type="error" showIcon message={detailError} action={<Button size="small" onClick={() => setDetailRevision(v => v + 1)}>重试</Button>} />}
      {detailLoading && !task ? <Skeleton active /> : task && <section className="pisa-panel">
        <div className="pisa-panel-head"><h3 className="pisa-panel-title">基本信息</h3></div>
        <div className="pisa-panel-body"><Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} items={[
          { key: "type", label: "类型", children: taskTypeName(task.type) },
          { key: "status", label: "状态", children: taskStatusTag(task.status) },
          { key: "interval", label: "执行间隔", children: intervalText(task) },
          { key: "enabled", label: "启用", children: task.enabled ? "是" : "否" },
          { key: "last", label: "上次执行", children: formatTaskDate(task.last_run_at) },
          { key: "next", label: task.config.phase === "verify" ? "下次登录复验" : Number(task.config.failures) > 0 ? "下次重试" : "下次执行", children: formatTaskDate(task.next_run_at) },
          ...(task.status === "paused" && task.config.pauseReason ? [{ key: "pause", label: "暂停原因", children: pauseLabels[String(task.config.pauseReason)] ?? "已暂停" }] : []),
        ]} /></div>
      </section>}
      {task?.type === "LINK_HEALTH_CHECK" && <section className="pisa-panel">
        <div className="pisa-panel-head"><h3 className="pisa-panel-title">链接健康检测</h3></div>
        <div className="pisa-panel-body space-y-3"><Descriptions bordered size="small" column={1} items={[{key:"url",label:"原始音频链接",children:detail?.probeUrl?<Typography.Paragraph copyable className="!mb-0 break-all whitespace-pre-wrap">{detail.probeUrl}</Typography.Paragraph>:"尚未获取链接"}]}/>{session ? <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} items={[
          { key: "start", label: session.fetched_at ? "首次取链" : "首次检测", children: formatTaskDate(start ?? null) },
          { key: "ok", label: "最后成功", children: formatTaskDate(session.last_success_at) },
          { key: "bad", label: "当前失败区间起点", children: formatTaskDate(session.first_failed_at) },
          { key: "end", label: "结束时间", children: formatTaskDate(session.completed_at) },
          { key: "duration", label: "已观测有效时长下限", children: start != null && session.last_success_at != null ? Math.floor(Math.max(0, Number(session.last_success_at) - Number(start)) / 1000) + " 秒" : "尚无成功记录" },
          { key: "reason", label: "结束原因", children: session.end_reason ? labels[session.end_reason] || session.end_reason : "—" },
          { key: "counts", label: "成功 / 失败", children: session.success_count + " / " + session.failure_count },
          { key: "gaps", label: "探测中断次数", children: countGaps(session.gaps_json) },
        ]} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="尚无探测记录" />}</div>
      </section>}
      <section className="pisa-panel">
        <div className="pisa-panel-head"><h3 className="pisa-panel-title">执行记录</h3><Button size="small" onClick={() => setRunRevision(v => v + 1)}>刷新记录</Button></div>
        <div className="pisa-panel-body space-y-3">
          {runError && <Alert type="error" showIcon message={runError} action={<Button size="small" onClick={() => setRunRevision(v => v + 1)}>重试</Button>} />}
          <RawRecordTable<TaskRun> rawEntity="scheduled-task-run"  rowKey="id" size="small" bordered loading={runLoading} dataSource={runs} scroll={{ x: 650 }}
            pagination={{ current: page, pageSize: PAGE_SIZE, total, showSizeChanger: false, onChange: setPage }}
            columns={[
              { title: "执行时间", dataIndex: "started_at", width: 165, render: formatTaskDate },
              { title: "结果", dataIndex: "outcome", width: 95, render: taskStatusTag },
              { title: "结束时间", dataIndex: "finished_at", width: 165, render: formatTaskDate },
              { title: "详情", dataIndex: "detail_json", render: (v: string | null) => v ? <Typography.Paragraph className="!mb-0 break-all whitespace-pre-wrap" ellipsis={{ rows: 3, expandable: true, symbol: "展开" }}>{v}</Typography.Paragraph> : "—" },
            ]} />
        </div>
      </section>
    </div>
  </Drawer>;
}
