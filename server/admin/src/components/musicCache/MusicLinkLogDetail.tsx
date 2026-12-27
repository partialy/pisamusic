import {useOpenDetail} from "../detail/detailContext";
import { useEffect, useState } from "react";
import {
  Alert,
  Button,
  Descriptions,
  Drawer,
  Skeleton,
  Space,
  Tag,
  Timeline,
  Typography,
  message,
} from "antd";
import { DownloadOutlined, ReloadOutlined } from "@ant-design/icons";
import {
  fetchLinkLogDetail,
  fetchLinkLogRawResponse,
  type MusicLinkLogDetail as Detail,
} from "../../api/musicLinkLogs";

export const linkLogTime = (value?: number | null) =>
  value == null
    ? "—"
    : new Intl.DateTimeFormat("zh-CN", {
        timeZone: "Asia/Shanghai",
        dateStyle: "short",
        timeStyle: "medium",
        hour12: false,
      }).format(Number(value));

export const linkLogStatus: Record<string, string> = {
  processing: "处理中",
  success: "成功",
  failed: "失败",
  rejected: "拒绝",
  interrupted: "疑似中断",
};

export const linkLogStatusColor: Record<string, string> = {
  processing: "processing",
  success: "success",
  failed: "error",
  rejected: "warning",
  interrupted: "default",
};

export const linkLogPurpose: Record<string, string> = {
  play: "播放",
  download: "下载",
  web: "官网试听",
  unknown: "未知",
};

export const linkLogDevice: Record<string, string> = {
  android: "Android",
  desktop: "PC",
  web: "Web",
};

export const linkLogCache: Record<string, string> = {
  memory: "内存",
  redis: "Redis",
  db: "数据库",
  origin: "回源",
  coalesced: "合并等待",
  hot: "热缓存",
};

const eventNames: Record<string, string> = {
  request: "收到请求",
  identity: "身份校验",
  account: "账号状态",
  quality: "音质归一化",
  quota: "配额校验",
  cache_lookup: "缓存查询",
  operation: "共享任务",
  node_dispatch: "取链执行节点",
  refresh_lock: "刷新锁等待",
  upstream: "上游回源",
  credential: "凭据尝试",
  credential_attempt: "凭据尝试",
  media_probe: "媒体探测",
  media_url: "媒体链接",
  probe_policy: "探测配置",
  download_attempt: "下载尝试",
  fallback: "降级尝试",
  cache_write: "缓存写入",
  error: "异常",
  finish: "请求结束",
};

export const linkLogStage: Record<string, string> = {
  request: "请求参数",
  identity: "身份校验",
  quality: "音质校验",
  quota: "配额校验",
  cache_lookup: "缓存查询",
  upstream: "上游回源",
  media_probe: "媒体探测",
  issuance: "链接发放",
  download_plan: "下载计划",
  download_attempt: "下载尝试",
};

export const logLabel = (map: Record<string, string>, value?: string | null) =>
  value ? map[value] || value : "—";

type ParsedResponseEnvelope = {
  req?: string;
  method?: string;
  params?: unknown;
  upstreamStatus?: number;
  upstreamRequestId?: string;
  clientInput?: unknown;
  res?: unknown;
};

function parseResponseEnvelope(raw: string | null): ParsedResponseEnvelope | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw);
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      const obj = parsed as Record<string, unknown>;
      if ("req" in obj || "res" in obj || "upstreamRequestId" in obj || "clientInput" in obj || "params" in obj) {
        return obj as ParsedResponseEnvelope;
      }
    }
    return null;
  } catch {
    return null;
  }
}

function pretty(raw: string | null) {
  try {
    return raw ? JSON.stringify(JSON.parse(raw), null, 2) : "—";
  } catch {
    return raw || "—";
  }
}

function parseTrace(raw: string | null) {
  try {
    const parsed = JSON.parse(raw || "{}");
    return {
      events: (Array.isArray(parsed.events) ? parsed.events : []) as {
        type: string;
        at: number;
        data: Record<string, unknown>;
      }[],
      truncated: Boolean(parsed.truncated),
    };
  } catch {
    return { events: [], truncated: false };
  }
}

export default function MusicLinkLogDetail({
  id,
  onClose,
  onFilterDevice,
}: {
  id: string | null;
  onClose: () => void;
  onFilterDevice: (id: string) => void;
}) {
  const openDetail=useOpenDetail();
  const [data, setData] = useState<Detail>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);
  const [downloadingRaw, setDownloadingRaw] = useState(false);
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    setData(undefined);
    setError("");
    if (!id) return;
    const controller = new AbortController();
    setLoading(true);
    fetchLinkLogDetail(id, controller.signal)
      .then((value) => {
        if (!controller.signal.aborted) setData(value);
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(e instanceof Error ? e.message : "读取日志详情失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [id, revision]);

  const trace = parseTrace(data?.trace_json ?? null);
  const envelope = parseResponseEnvelope(data?.response_json ?? null);
  const canDownloadRaw = Boolean(
    data && (data.has_raw_response ?? Boolean(data.response_json)),
  );

  async function handleDownloadRawResponse() {
    if (!data) return;
    setDownloadingRaw(true);
    try {
      const payload = await fetchLinkLogRawResponse(data.id);
      let content = payload.rawJson;
      try {
        content = JSON.stringify(JSON.parse(payload.rawJson), null, 2);
      } catch {
        // 非 JSON 文本保留原样下载
      }
      const blob = new Blob([content], {
        type: "application/json;charset=utf-8",
      });
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download =
        payload.filename || `music-link-response-${data.id}.json`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (err) {
      void message.error(
        err instanceof Error ? err.message : "下载原始响应失败",
      );
    } finally {
      setDownloadingRaw(false);
    }
  }

  return (
    <Drawer
      title={
        <div className="flex items-center gap-2 min-w-0">
          <span>取链详情</span>
          {data ? (
            <Tag
              color={linkLogStatusColor[data.status]}
              style={{ marginInlineEnd: 0 }}
            >
              {logLabel(linkLogStatus, data.status)}
            </Tag>
          ) : null}
        </div>
      }
      open={!!id}
      width="min(840px, 96vw)"
      onClose={onClose}
      destroyOnClose
      extra={
        <Button
          size="small"
          icon={<ReloadOutlined />}
          loading={loading}
          onClick={() => setRevision((n) => n + 1)}
        >
          刷新
        </Button>
      }
    >
      <div className="flex flex-col gap-4">
        {error ? <Alert showIcon type="error" message={error} /> : null}
        {loading && !data ? <Skeleton active paragraph={{ rows: 10 }} /> : null}

        {data ? (
          <>
            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h3 className="pisa-panel-title">基本信息</h3>
                <span className="pisa-mono pisa-text-tertiary">
                  {data.duration_ms == null ? "—" : `总耗时 ${data.duration_ms}ms`}
                </span>
              </div>
              <div className="pisa-panel-body">
                <Descriptions
                  size="small"
                  bordered
                  column={{ xxl: 2, xl: 2, lg: 2, md: 2, sm: 1, xs: 1 }}
                >
                  <Descriptions.Item label="日志 ID / Request ID" span={2}>
                    <Typography.Text copyable className="pisa-mono">
                      {data.id}
                    </Typography.Text>
                  </Descriptions.Item>
                  {envelope?.upstreamRequestId ? (
                    <Descriptions.Item label="上游追踪 ID" span={2}>
                      <Typography.Text copyable code className="pisa-mono">
                        {envelope.upstreamRequestId}
                      </Typography.Text>
                    </Descriptions.Item>
                  ) : null}
                  {envelope?.req ? (
                    <Descriptions.Item label="请求上游路径" span={2}>
                      <Typography.Text copyable className="pisa-mono break-all text-xs">
                        {envelope.method ? `${envelope.method} ` : ""}
                        {envelope.req}
                      </Typography.Text>
                    </Descriptions.Item>
                  ) : null}
                  <Descriptions.Item label="结果">
                    <Tag
                      color={linkLogStatusColor[data.status]}
                      style={{ marginInlineEnd: 0 }}
                    >
                      {logLabel(linkLogStatus, data.status)}
                    </Tag>
                  </Descriptions.Item>
                  <Descriptions.Item label="HTTP 状态">
                    <span className="pisa-mono">{data.http_status ?? "—"}</span>
                  </Descriptions.Item>
                  <Descriptions.Item label="开始时间">
                    <span className="pisa-mono">
                      {linkLogTime(data.created_at)}
                    </span>
                  </Descriptions.Item>
                  <Descriptions.Item label="总耗时">
                    <span className="pisa-mono">
                      {data.duration_ms == null ? "—" : `${data.duration_ms}ms`}
                    </span>
                  </Descriptions.Item>
                  <Descriptions.Item label="音源">
                    <Tag
                      color="blue"
                      className="pisa-mono"
                      style={{ marginInlineEnd: 0 }}
                    >
                      {data.source?.toUpperCase() || "—"}
                    </Tag>
                  </Descriptions.Item>
                  <Descriptions.Item label="用途">
                    {logLabel(linkLogPurpose, data.purpose)}
                  </Descriptions.Item>
                  <Descriptions.Item label="歌曲 ID" span={2}>
                    <Typography.Text
                      copyable={!!data.song_id}
                      className="pisa-mono"
                    >
                      {data.song_id || "—"}
                    </Typography.Text>
                  </Descriptions.Item>
                  <Descriptions.Item label="请求音质">
                    <span className="pisa-mono">
                      {data.requested_quality || "—"}
                    </span>
                  </Descriptions.Item>
                  <Descriptions.Item label="生效音质">
                    <span className="pisa-mono">
                      {data.effective_quality || "—"}
                    </span>
                  </Descriptions.Item>
                  <Descriptions.Item label="缓存">
                    {logLabel(linkLogCache, data.cache_status)}
                  </Descriptions.Item>
                  <Descriptions.Item label="失败阶段">
                    {logLabel(linkLogStage, data.error_stage)}
                  </Descriptions.Item>
                  <Descriptions.Item label="使用凭据" span={2}>
                    {data.credential_id === "no" ? (
                      <Space size={6}>
                        <Tag className="pisa-mono" style={{ marginInlineEnd: 0 }}>no</Tag>
                        <span className="text-xs pisa-text-tertiary">命中缓存，未消耗凭据</span>
                      </Space>
                    ) : data.credentials && data.credentials.length > 0 ? (
                      <Space direction="vertical" size={4} className="w-full">
                        {data.credentials.map((cred, index) => (
                          <Space key={`${cred.id}-${index}`} wrap size={6}>
                            {data.credentials!.length > 1 ? (
                              <Tag style={{ marginInlineEnd: 0 }}>第 {index + 1} 次</Tag>
                            ) : null}
                            {cred.id === "anonymous" ? (
                              <Tag style={{ marginInlineEnd: 0 }}>匿名回源</Tag>
                            ) : (
                              <>
                                <span className="font-medium">{cred.name || "已删除或未知凭据"}</span>
                                <Typography.Text copyable className="pisa-mono text-xs">
                                  {cred.id}
                                </Typography.Text>
                                <Button
                                  type="link"
                                  size="small"
                                  className="!p-0 !h-auto text-xs"
                                  onClick={() => onFilterDevice(cred.id)}
                                >
                                  筛选该凭据日志
                                </Button>
                              </>
                            )}
                          </Space>
                        ))}
                      </Space>
                    ) : (
                      <span className="pisa-text-tertiary">—</span>
                    )}
                  </Descriptions.Item>
                  <Descriptions.Item label="异常码">
                    <span className="pisa-mono">{data.error_code || "—"}</span>
                  </Descriptions.Item>
                  <Descriptions.Item label="异常说明">
                    {data.error_message || "—"}
                  </Descriptions.Item>
                  <Descriptions.Item label="缓存键" span={2}>
                    <Typography.Text
                      copyable={!!data.cache_key}
                      className="pisa-mono"
                    >
                      {data.cache_key || "—"}
                    </Typography.Text>
                  </Descriptions.Item>
                  <Descriptions.Item label="共享任务 ID" span={2}>
                    <Typography.Text
                      copyable={!!data.operation_id}
                      className="pisa-mono"
                    >
                      {data.operation_id || "—"}
                    </Typography.Text>
                  </Descriptions.Item>
                </Descriptions>
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h3 className="pisa-panel-title">用户与设备</h3>
              </div>
              <div className="pisa-panel-body">
                <Descriptions size="small" bordered column={1}>
                  <Descriptions.Item label="用户">
                    {data.user_id ? (
                      <Space wrap>
                        <Button
                          type="link"
                          size="small"
                          className="!p-0 !h-auto"
                          onClick={() =>
                            openDetail({type:"user",id:data.user_id!,tab:"assets"})
                          }
                        >
                          {data.user_name || "账号"}
                        </Button>
                        <Typography.Text copyable className="pisa-mono">
                          {data.user_id}
                        </Typography.Text>
                      </Space>
                    ) : (
                      <span className="pisa-text-tertiary">未登录或未验证</span>
                    )}
                  </Descriptions.Item>
                  <Descriptions.Item label="设备">
                    {data.device_id ? (
                      <Space wrap>
                        <Button
                          type="link"
                          size="small"
                          className="!p-0 !h-auto"
                          onClick={() => onFilterDevice(data.device_id!)}
                        >
                          查看该设备日志
                        </Button>
                        <Typography.Text copyable className="pisa-mono">
                          {data.device_id}
                        </Typography.Text>
                      </Space>
                    ) : (
                      "—"
                    )}
                  </Descriptions.Item>
                  <Descriptions.Item label="平台">
                    {logLabel(linkLogDevice, data.device_kind)}
                  </Descriptions.Item>
                  <Descriptions.Item label="IP">
                    <span className="pisa-mono">{data.client_ip || "—"}</span>
                  </Descriptions.Item>
                </Descriptions>
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h3 className="pisa-panel-title">取链时间线</h3>
                <span className="text-xs pisa-text-tertiary">
                  共 {trace.events.length} 个事件
                </span>
              </div>
              <div className="pisa-panel-body space-y-3">
                {trace.truncated ? (
                  <Alert type="warning" showIcon message="部分事件已截断" />
                ) : null}
                {trace.events.length ? (
                  <Timeline
                    items={trace.events.map((event) => ({
                      color: event.type === "error" ? "red" : undefined,
                      children: (
                        <div>
                          <div className="flex flex-wrap items-center gap-2">
                            <Typography.Text strong className="text-xs">
                              {logLabel(eventNames, event.type)}
                            </Typography.Text>
                            <span className="pisa-mono pisa-text-tertiary">
                              {linkLogTime(event.at)}
                            </span>
                          </div>
                          <pre
                            className="mt-1.5 mb-0 max-h-48 overflow-auto rounded-md p-2 pisa-mono pisa-text-secondary whitespace-pre-wrap break-all"
                            style={{
                              border: "1px solid var(--pisa-page-line)",
                              background: "var(--pisa-page-subtle)",
                            }}
                          >
                            {JSON.stringify(event.data, null, 2)}
                          </pre>
                        </div>
                      ),
                    }))}
                  />
                ) : (
                  <Typography.Text type="secondary" className="text-xs">
                    暂无完整事件，可能仍在处理中或已中断。
                  </Typography.Text>
                )}
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h3 className="pisa-panel-title">媒体链接</h3>
              </div>
              <div className="pisa-panel-body space-y-2">
                <div
                  className="rounded-md p-2.5 pisa-mono break-all"
                  style={{
                    border: "1px solid var(--pisa-page-line)",
                    background: "var(--pisa-page-subtle)",
                  }}
                >
                  <Typography.Paragraph
                    copyable={!!data.media_url}
                    className="!mb-0 pisa-mono break-all"
                  >
                    {data.media_url || "—"}
                  </Typography.Paragraph>
                </div>
                {data.media_url ? (
                  <Typography.Text type="secondary" className="text-xs">
                    链接可能包含短期访问签名或已经过期，请勿对外分享。
                  </Typography.Text>
                ) : null}
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h3 className="pisa-panel-title">上游请求与原始响应</h3>
                {canDownloadRaw ? (
                  <Button
                    size="small"
                    icon={<DownloadOutlined />}
                    loading={downloadingRaw}
                    onClick={() => void handleDownloadRawResponse()}
                  >
                    下载原始 JSON
                  </Button>
                ) : null}
              </div>
              <div className="pisa-panel-body space-y-3">
                {envelope?.params !== undefined ? (
                  <div>
                    <Typography.Text strong className="text-xs">请求上游参数</Typography.Text>
                    <div
                      className="mt-1.5 max-h-48 overflow-auto rounded-md p-2.5"
                      style={{
                        border: "1px solid var(--pisa-page-line)",
                        background: "var(--pisa-page-subtle)",
                      }}
                    >
                      <Typography.Paragraph
                        copyable
                        className="!mb-0 whitespace-pre-wrap break-all pisa-mono"
                      >
                        {typeof envelope.params === "string" ? envelope.params : JSON.stringify(envelope.params, null, 2)}
                      </Typography.Paragraph>
                    </div>
                  </div>
                ) : null}

                {envelope?.clientInput !== undefined ? (
                  <div>
                    <Typography.Text strong className="text-xs">客户端入参</Typography.Text>
                    <div
                      className="mt-1.5 max-h-48 overflow-auto rounded-md p-2.5"
                      style={{
                        border: "1px solid var(--pisa-page-line)",
                        background: "var(--pisa-page-subtle)",
                      }}
                    >
                      <Typography.Paragraph
                        copyable
                        className="!mb-0 whitespace-pre-wrap break-all pisa-mono"
                      >
                        {typeof envelope.clientInput === "string" ? envelope.clientInput : JSON.stringify(envelope.clientInput, null, 2)}
                      </Typography.Paragraph>
                    </div>
                  </div>
                ) : null}

                <div>
                  <Typography.Text strong className="text-xs">
                    完整原始记录
                    {envelope?.upstreamStatus != null ? ` (上游 HTTP ${envelope.upstreamStatus})` : ""}
                  </Typography.Text>
                  <div
                    className="mt-1.5 max-h-72 overflow-auto rounded-md p-2.5"
                    style={{
                      border: "1px solid var(--pisa-page-line)",
                      background: "var(--pisa-page-subtle)",
                    }}
                  >
                    <Typography.Paragraph
                      copyable={!!data.response_json}
                      className="!mb-0 whitespace-pre-wrap break-all pisa-mono"
                    >
                      {pretty(data.response_json)}
                    </Typography.Paragraph>
                  </div>
                </div>
              </div>
            </section>
          </>
        ) : null}
      </div>
    </Drawer>
  );
}
