import { useEffect, useMemo, useState } from "react";
import { Descriptions, Drawer, Spin, Tag, Timeline, Typography, message } from "antd";
import dayjs from "dayjs";
import { fetchClientLogTrace } from "../../api/clientLogs";
import { fetchLinkLogDetail, type MusicLinkLogDetail } from "../../api/musicLinkLogs";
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

const LINK_STATUS_COLORS: Record<string, string> = {
  success: "green",
  failed: "red",
  rejected: "orange",
  processing: "blue",
  interrupted: "default",
};

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

type ParsedLinkResponseEnvelope = {
  req?: string;
  method?: string;
  params?: unknown;
  upstreamStatus?: number;
  upstreamRequestId?: string;
  clientInput?: unknown;
  res?: unknown;
};

type Props = {
  open: boolean;
  item: ClientLogEventItem | null;
  onClose: () => void;
};

function safeJsonFormat(value: unknown): string {
  if (typeof value === "string") return value;
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

export default function ClientLogTraceDrawer({ open, item, onClose }: Props) {
  const [traceEvents, setTraceEvents] = useState<ClientLogEventItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [linkLog, setLinkLog] = useState<MusicLinkLogDetail | null>(null);
  const [linkLogLoading, setLinkLogLoading] = useState(false);

  const parsedPayload = useMemo<Record<string, unknown> | null>(() => {
    if (!item?.payload_json) return null;
    try {
      const parsed = JSON.parse(item.payload_json);
      return parsed && typeof parsed === "object" && !Array.isArray(parsed)
        ? (parsed as Record<string, unknown>)
        : null;
    } catch {
      return null;
    }
  }, [item?.payload_json]);

  const serverRequestId = useMemo(() => {
    const raw = parsedPayload?.server_request_id;
    return typeof raw === "string" && raw.trim() ? raw.trim() : null;
  }, [parsedPayload]);

  const parsedLinkEnvelope = useMemo<ParsedLinkResponseEnvelope | null>(() => {
    if (!linkLog?.response_json) return null;
    try {
      const parsed = JSON.parse(linkLog.response_json);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        const obj = parsed as Record<string, unknown>;
        if ("req" in obj || "res" in obj || "upstreamRequestId" in obj || "clientInput" in obj || "params" in obj) {
          return obj as ParsedLinkResponseEnvelope;
        }
        return { res: obj };
      }
      return { res: parsed };
    } catch {
      return { res: linkLog.response_json };
    }
  }, [linkLog?.response_json]);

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

  useEffect(() => {
    if (!open || !serverRequestId || !UUID_RE.test(serverRequestId)) {
      setLinkLog(null);
      setLinkLogLoading(false);
      return;
    }
    let active = true;
    const controller = new AbortController();
    setLinkLogLoading(true);
    void fetchLinkLogDetail(serverRequestId, controller.signal)
      .then((detail) => {
        if (active) setLinkLog(detail);
      })
      .catch(() => {
        // 非取链接口或取链日志已清理时静默忽略
        if (active) setLinkLog(null);
      })
      .finally(() => {
        if (active) setLinkLogLoading(false);
      });
    return () => {
      active = false;
      controller.abort();
    };
  }, [open, serverRequestId]);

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
      width={760}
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
            {serverRequestId ? (
              <Descriptions.Item label="Server Request ID" span={2}>
                <Typography.Text copyable>{serverRequestId}</Typography.Text>
              </Descriptions.Item>
            ) : null}
            <Descriptions.Item label="摘要消息" span={2}>{item.message || "-"}</Descriptions.Item>
          </Descriptions>

          {serverRequestId && (linkLogLoading || linkLog) ? (
            <div className="space-y-3 rounded-lg border border-slate-200/80 p-3 dark:border-white/10">
              <div className="flex items-center justify-between">
                <Typography.Title level={5} style={{ margin: 0 }}>
                  关联服务端取链与上游日志
                </Typography.Title>
                {linkLog ? (
                  <Tag color={LINK_STATUS_COLORS[linkLog.status] ?? "default"}>
                    {linkLog.status}
                    {linkLog.http_status != null ? ` · HTTP ${linkLog.http_status}` : ""}
                  </Tag>
                ) : null}
              </div>

              {linkLogLoading ? (
                <Spin size="small" />
              ) : linkLog ? (
                <>
                  <Descriptions size="small" bordered column={2}>
                    <Descriptions.Item label="音源 / 歌曲">
                      {linkLog.source || "-"} · {linkLog.song_id || "-"}
                    </Descriptions.Item>
                    <Descriptions.Item label="音质（请求 / 实际）">
                      {linkLog.requested_quality || "-"} / {linkLog.effective_quality || "-"}
                    </Descriptions.Item>
                    <Descriptions.Item label="缓存 / 耗时">
                      {linkLog.cache_status || "-"} · {linkLog.duration_ms != null ? `${linkLog.duration_ms} ms` : "-"}
                    </Descriptions.Item>
                    <Descriptions.Item label="失败阶段 / 错误码">
                      {linkLog.error_stage || "-"} / {linkLog.error_code || "-"}
                    </Descriptions.Item>
                    {linkLog.error_message ? (
                      <Descriptions.Item label="服务端错误" span={2}>
                        {linkLog.error_message}
                      </Descriptions.Item>
                    ) : null}
                    {parsedLinkEnvelope?.upstreamRequestId ? (
                      <Descriptions.Item label="上游追踪 ID" span={2}>
                        <Typography.Text copyable code>
                          {parsedLinkEnvelope.upstreamRequestId}
                        </Typography.Text>
                      </Descriptions.Item>
                    ) : null}
                    {parsedLinkEnvelope?.req ? (
                      <Descriptions.Item label="请求上游路径" span={2}>
                        <Typography.Text copyable className="break-all font-mono text-xs">
                          {parsedLinkEnvelope.method ? `${parsedLinkEnvelope.method} ` : ""}
                          {parsedLinkEnvelope.req}
                        </Typography.Text>
                      </Descriptions.Item>
                    ) : null}
                  </Descriptions>

                  {parsedLinkEnvelope?.params !== undefined ? (
                    <div>
                      <Typography.Text strong className="text-xs">请求上游参数</Typography.Text>
                      <pre className="mt-1 max-h-48 overflow-auto rounded bg-slate-900/5 p-2.5 text-xs dark:bg-white/5">
                        {safeJsonFormat(parsedLinkEnvelope.params)}
                      </pre>
                    </div>
                  ) : null}

                  {parsedLinkEnvelope?.clientInput !== undefined ? (
                    <div>
                      <Typography.Text strong className="text-xs">客户端发给 Server 的入参</Typography.Text>
                      <pre className="mt-1 max-h-48 overflow-auto rounded bg-slate-900/5 p-2.5 text-xs dark:bg-white/5">
                        {safeJsonFormat(parsedLinkEnvelope.clientInput)}
                      </pre>
                    </div>
                  ) : null}

                  {parsedLinkEnvelope?.res !== undefined && parsedLinkEnvelope.res !== null ? (
                    <div>
                      <Typography.Text strong className="text-xs">
                        上游返回响应
                        {parsedLinkEnvelope.upstreamStatus != null ? ` (HTTP ${parsedLinkEnvelope.upstreamStatus})` : ""}
                      </Typography.Text>
                      <pre className="mt-1 max-h-60 overflow-auto rounded bg-slate-900/5 p-2.5 text-xs dark:bg-white/5">
                        {safeJsonFormat(parsedLinkEnvelope.res)}
                      </pre>
                    </div>
                  ) : null}
                </>
              ) : null}
            </div>
          ) : null}

          <div>
            <Typography.Title level={5}>Payload JSON</Typography.Title>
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
