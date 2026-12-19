import { useCallback, useEffect, useState } from "react";
import { Alert, Button,  Descriptions, Table, Tag, message } from "antd";
import { PlayCircleOutlined, ReloadOutlined } from "@ant-design/icons";
import { getPoolTasks, runPoolTask, type PoolTaskItem, type PoolTaskRun } from "../../api/musicCredentials";

const statusLabels: Record<string, string> = {
  waiting: "等待中",
  running: "执行中",
  paused: "已暂停",
  completed: "已结束",
  failed: "异常结束",
  stopped: "已停止",
  success: "成功",
  failure: "失败",
  interrupted: "中断",
};
const statusColors: Record<string, string> = {
  waiting: "default",
  running: "processing",
  paused: "warning",
  completed: "success",
  failed: "error",
  success: "success",
  failure: "error",
  interrupted: "warning",
};
const formatTime = (value: number | null) => value ? new Date(value).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false }) : "—";

const detailKeyLabels: Record<string, string> = {
  mode: "执行模式",
  settled:"结算明细数",requests:"结算请求数",units:"成长值单位（×10000）",hasMore:"剩余积压",
  checked: "检验总数",
  passed: "有效通过",
  pendingRetry: "待复试",
  disabled: "已禁用",
  adminChecked: "自建检测",
  adminDisabled: "自建禁用",
  queuedRemaining: "队列待检",
  rewarded: "结算账号数",
  granted: "发放下载次数",
  rewardFailures: "发放失败",
  skippedUnsupported: "跳过未支持",
  skipped: "跳过原因",
};

const detailValueLabels: Record<string, string> = {
  patrol: "每日巡检",
  patrol_step: "错峰巡检",
  retry: "异常复试",
  manual: "手动执行",
  disabled: "定时巡检未启用",
};

function formatDetailSummary(raw: string | null) {
  if (!raw) return "—";
  try {
    const parsed = JSON.parse(raw) as Record<string, unknown>;
    const entries = Object.entries(parsed).filter(([key]) => key !== "taskRevision");
    return entries.length
      ? entries.map(([k, v]) => `${detailKeyLabels[k] ?? k}: ${typeof v === "string" ? (detailValueLabels[v] ?? v) : String(v)}`).join(" · ")
      : "—";
  } catch {
    return raw;
  }
}

export default function PoolTasksPanel() {
  const [tasks, setTasks] = useState<PoolTaskItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [runningKind, setRunningKind] = useState<string>();
  const [error, setError] = useState<string>();

  const load = useCallback(async () => {
    setLoading(true);
    setError(undefined);
    try {
      const res = await getPoolTasks();
      setTasks(res.list);
    } catch (err) {
      setError(err instanceof Error ? err.message : "加载任务记录失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function trigger(kind: "check" | "growth") {
    setRunningKind(kind);
    try {
      const res = await runPoolTask(kind);
      message.success(res.message);
      await load();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "触发任务失败");
    } finally {
      setRunningKind(undefined);
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex justify-end">
        <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>刷新任务状态</Button>
      </div>
      {error && <Alert type="error" showIcon message={error} />}
      {tasks.map((task) => {
        const kind = task.type === "CREDENTIAL_VIP_CHECK" ? "check" : "growth";
        return (
          <section key={task.id} className="pisa-panel">
            <div className="pisa-panel-head">
              <div className="flex items-center gap-2 flex-wrap">
                <h3 className="pisa-panel-title">{task.name}</h3>
                <Tag color={statusColors[task.status] ?? "default"} style={{ marginInlineEnd: 0 }}>{statusLabels[task.status] ?? "未知"}</Tag>
              </div>
              <Button
                type="primary"
                size="small"
                icon={<PlayCircleOutlined />}
                loading={runningKind === kind}
                onClick={() => void trigger(kind)}
              >
                立即执行
              </Button>
            </div>
            <div className="pisa-panel-body space-y-3">
            <Descriptions size="small" column={{ xs: 1, sm: 3 }} style={{ marginBottom: 12 }} items={[
              { key: "enabled", label: "启用状态", children: task.enabled ? "已启用" : "未启用" },
              { key: "last", label: "上次执行", children: formatTime(task.lastRunAt) },
              { key: "next", label: "下次执行", children: formatTime(task.nextRunAt) },
            ]} />
            <Table<PoolTaskRun>
              rowKey="id"
              size="small"
              bordered
              pagination={false}
              dataSource={task.runs}
              columns={[
                { title: "开始时间", dataIndex: "started_at", width: 170, render: (v: number) => formatTime(v) },
                { title: "结束时间", dataIndex: "finished_at", width: 170, render: (v: number | null) => formatTime(v) },
                { title: "结果", dataIndex: "outcome", width: 90, render: (v: string) => <Tag color={statusColors[v] ?? "default"}>{statusLabels[v] ?? v}</Tag> },
                { title: "执行明细", dataIndex: "detail_json", render: (v: string | null) => <span className="pisa-mono text-xs">{formatDetailSummary(v)}</span> },
              ]}
            />
            </div>
          </section>
        );
      })}
    </div>
  );
}
