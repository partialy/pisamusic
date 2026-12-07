import { useEffect, useState } from "react";
import { Descriptions, Drawer, Spin, Tag, Timeline, Typography, message } from "antd";
import dayjs from "dayjs";
import { fetchClientLogTrace } from "../../api/clientLogs";
import type { ClientLogEventItem } from "../../types/clientLogs";

const LEVEL_COLORS: Record<string, string> = {
  DEBUG: "default",
  INFO: "blue",
  WARN: "orange",
  ERROR: "red",
  FATAL: "magenta",
};

const CATEGORY_LABELS: Record<string, string> = {
  playback: "播放",
  download: "下载",
  search: "搜索",
  network: "网络",
  source_match: "换源",
  crash: "崩溃",
  system: "系统",
  webview: "WebView",
};

type Props = {
  open: boolean;
  item: ClientLogEventItem | null;
  onClose: () => void;
};

export default function ClientLogTraceDrawer({ open, item, onClose }: Props) {
  const [traceEvents, setTraceEvents] = useState<ClientLogEventItem[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!open || !item?.trace_id) {
      setTraceEvents([]);
      return;
    }
    let active = true;
    setLoading(true);
    void fetchClientLogTrace(item.trace_id)
      .then((list) => {
        if (active) setTraceEvents(list);
      })
      .catch((err) => {
        if (active) message.error(err instanceof Error ? err.message : "加载链路时间线失败");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [open, item?.trace_id]);

  let formattedPayload = item?.payload_json ?? "{}";
  try {
    formattedPayload = JSON.stringify(JSON.parse(formattedPayload), null, 2);
  } catch {
    // 保持原字符串
  }

  return (
    <Drawer
      title="诊断日志详情与链路"
      open={open}
      onClose={onClose}
      width={720}
      destroyOnClose
    >
      {item ? (
        <div className="space-y-4">
          <Descriptions size="small" bordered column={2}>
            <Descriptions.Item label="事件名称">{item.event_name}</Descriptions.Item>
            <Descriptions.Item label="分类 / 等级">
              <Tag>{CATEGORY_LABELS[item.category] ?? item.category}</Tag>
              <Tag color={LEVEL_COLORS[item.level] ?? "default"}>{item.level}</Tag>
            </Descriptions.Item>
            <Descriptions.Item label="平台 / 版本">{item.platform} · {item.app_version}</Descriptions.Item>
            <Descriptions.Item label="设备 ID">{item.device_id}</Descriptions.Item>
            <Descriptions.Item label="发生时间">{dayjs(item.occurred_at).format("YYYY-MM-DD HH:mm:ss.SSS")}</Descriptions.Item>
            <Descriptions.Item label="耗时">{item.duration_ms != null ? `${item.duration_ms} ms` : "-"}</Descriptions.Item>
            <Descriptions.Item label="Trace ID" span={2}>
              <Typography.Text copyable={Boolean(item.trace_id)}>{item.trace_id || "-"}</Typography.Text>
            </Descriptions.Item>
            <Descriptions.Item label="摘要消息" span={2}>{item.message || "-"}</Descriptions.Item>
          </Descriptions>

          <div>
            <Typography.Title level={5}>脱敏 Payload JSON</Typography.Title>
            <pre className="max-h-60 overflow-auto rounded bg-slate-900/5 p-3 text-xs dark:bg-white/5">
              {formattedPayload}
            </pre>
          </div>

          {item.trace_id ? (
            <div>
              <Typography.Title level={5}>同链路关联时间线（{traceEvents.length}）</Typography.Title>
              {loading ? (
                <Spin />
              ) : (
                <Timeline
                  items={traceEvents.map((evt) => ({
                    color: evt.level === "ERROR" || evt.level === "FATAL" ? "red" : "blue",
                    children: (
                      <div className="text-xs">
                        <span className="font-mono text-slate-500">
                          {dayjs(evt.occurred_at).format("HH:mm:ss.SSS")}
                        </span>{" "}
                        <Tag>{CATEGORY_LABELS[evt.category] ?? evt.category}</Tag>
                        <Tag color={LEVEL_COLORS[evt.level] ?? "default"}>{evt.level}</Tag>
                        <span className="font-medium">{evt.event_name}</span>
                        {evt.message ? <div className="text-slate-500">{evt.message}</div> : null}
                      </div>
                    ),
                  }))}
                />
              )}
            </div>
          ) : null}
        </div>
      ) : null}
    </Drawer>
  );
}
