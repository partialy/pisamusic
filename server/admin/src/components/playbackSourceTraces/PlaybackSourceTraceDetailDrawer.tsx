import { useEffect, useMemo, useState } from "react";
import {
  Alert,
  Button,
  Collapse,
  Descriptions,
  Drawer,
  Skeleton,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { CopyOutlined, ReloadOutlined } from "@ant-design/icons";
import {
  fetchPlaybackSourceTraceDetail,
  type PlaybackSourceTraceDetail,
} from "../../api/playbackSourceTraces";
import {
  formatDurationSec,
  formatTraceTime,
  labelOf,
  METADATA_CACHE_STATUS_LABELS,
  METADATA_SOURCE_LABELS,
  OUTCOME_COLORS,
  OUTCOME_LABELS,
  PLATFORM_LABELS,
  POLICY_MODE_LABELS,
  REJECT_REASON_LABELS,
  SKIP_REASON_LABELS,
  sourceLabel,
  STAGE_LABELS,
  STEP_STATUS_COLORS,
  STEP_STATUS_LABELS,
  TRIGGER_REASON_LABELS,
} from "./playbackSourceTraceMeta";

type Props = {
  traceId: string | null;
  onClose: () => void;
};

type ArtistPairRow = {
  originArtist?: string;
  candidateArtist?: string;
  score?: number;
  matchedBy?: string;
  aliasEvidence?: string | null;
};

type SearchAttemptRow = {
  query?: string;
  route?: string | null;
  resultCount?: number | null;
  elapsedMs?: number;
  outcome?: string;
  error?: string | null;
};

type CandidateRow = {
  playRef?: string;
  title?: string;
  artist?: string;
  score?: number;
  titleSim?: number;
  artistSim?: number;
  durationDiffSec?: number | null;
  durationDiffMs?: number | null;
  sameVersionClass?: boolean;
  matchedTitleVariant?: string | null;
  versionConflict?: string | null;
  aliasEvidence?: string[];
  artistPairs?: ArtistPairRow[];
  reason?: string;
};

type UrlAttemptRow = {
  candidateId?: string;
  requestedQualityKey?: string;
  effectiveQualityKey?: string | null;
  fromMatchCache?: boolean;
  outcome?: string;
  durationMs?: number;
  urlHost?: string | null;
  error?: string | null;
};

function asObj(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function asArr<T>(value: unknown): T[] {
  return Array.isArray(value) ? (value as T[]) : [];
}

function prettyJson(value: unknown): string {
  try {
    return JSON.stringify(value ?? null, null, 2);
  } catch {
    return String(value);
  }
}

function JsonBlock({ label, value }: { label: string; value: unknown }) {
  return (
    <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5">
      <div className="mb-1 text-xs font-medium pisa-text-secondary">{label}</div>
      <pre className="m-0 max-h-60 overflow-auto whitespace-pre-wrap break-all pisa-mono text-xs leading-5 pisa-text-primary">
        {prettyJson(value)}
      </pre>
    </div>
  );
}

const candidateColumns: ColumnsType<CandidateRow> = [
  {
    title: "候选 ID",
    dataIndex: "playRef",
    width: 120,
    ellipsis: true,
    render: (v) => <span className="pisa-mono">{v || "—"}</span>,
  },
  {
    title: "歌名 / 歌手",
    render: (_, r) => (
      <div className="leading-5">
        <div className="pisa-text-primary">{r.title || "—"}</div>
        <div className="text-xs pisa-text-secondary">{r.artist || "—"}</div>
        {r.matchedTitleVariant || (r.aliasEvidence && r.aliasEvidence.length > 0) ? (
          <div className="mt-0.5 flex flex-wrap gap-1">
            {r.matchedTitleVariant ? (
              <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                变体：{r.matchedTitleVariant}
              </Tag>
            ) : null}
            {r.aliasEvidence?.map((ev, idx) => (
              <Tag key={idx} color="cyan" style={{ marginInlineEnd: 0 }}>
                别名：{ev}
              </Tag>
            ))}
          </div>
        ) : null}
      </div>
    ),
  },
  {
    title: "综合分",
    width: 82,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono">
        {typeof r.score === "number" ? `${(r.score * 100).toFixed(1)}%` : "—"}
      </span>
    ),
  },
  {
    title: "名/唱相似度",
    width: 112,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono text-xs">
        {typeof r.titleSim === "number" ? r.titleSim.toFixed(2) : "—"} /{" "}
        {typeof r.artistSim === "number" ? r.artistSim.toFixed(2) : "—"}
      </span>
    ),
  },
  {
    title: "时长差",
    width: 84,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono text-xs">
        {r.durationDiffMs != null
          ? `${(r.durationDiffMs / 1000).toFixed(2)}s`
          : r.durationDiffSec == null
            ? "—"
            : `${r.durationDiffSec}s`}
      </span>
    ),
  },
];

const rejectedColumns: ColumnsType<CandidateRow> = [
  {
    title: "歌名 / 歌手",
    render: (_, r) => (
      <div className="leading-5">
        <div className="pisa-text-primary">{r.title || "—"}</div>
        <div className="text-xs pisa-text-secondary">{r.artist || "—"}</div>
        {r.aliasEvidence && r.aliasEvidence.length > 0 ? (
          <div className="mt-0.5 flex flex-wrap gap-1">
            {r.aliasEvidence.map((ev, idx) => (
              <Tag key={idx} color="cyan" style={{ marginInlineEnd: 0 }}>
                别名：{ev}
              </Tag>
            ))}
          </div>
        ) : null}
      </div>
    ),
  },
  {
    title: "拒绝原因",
    width: 210,
    render: (_, r) => (
      <div className="space-y-0.5">
        <Tag color="warning" style={{ marginInlineEnd: 0 }}>
          {labelOf(REJECT_REASON_LABELS, r.reason)}
        </Tag>
        {r.versionConflict ? (
          <div className="text-xs pisa-mono pisa-text-tertiary">{r.versionConflict}</div>
        ) : null}
      </div>
    ),
  },
  {
    title: "名/唱相似度",
    width: 108,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono text-xs">
        {typeof r.titleSim === "number" ? r.titleSim.toFixed(2) : "—"} /{" "}
        {typeof r.artistSim === "number" ? r.artistSim.toFixed(2) : "—"}
      </span>
    ),
  },
  {
    title: "时长差 / 分数",
    width: 120,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono text-xs">
        {r.durationDiffMs != null
          ? `${(r.durationDiffMs / 1000).toFixed(2)}s`
          : r.durationDiffSec == null
            ? "—"
            : `${r.durationDiffSec}s`}
        {" · "}
        {typeof r.score === "number" ? `${(r.score * 100).toFixed(0)}%` : "—"}
      </span>
    ),
  },
];

const searchAttemptColumns: ColumnsType<SearchAttemptRow> = [
  {
    title: "搜索词",
    dataIndex: "query",
    render: (v) => <span className="pisa-mono text-xs">{v || "—"}</span>,
  },
  {
    title: "结果数",
    width: 76,
    align: "right",
    render: (_, r) => <span className="pisa-mono text-xs">{r.resultCount ?? "—"}</span>,
  },
  {
    title: "耗时",
    width: 76,
    align: "right",
    render: (_, r) => <span className="pisa-mono text-xs">{r.elapsedMs ?? "—"}ms</span>,
  },
  {
    title: "状态",
    width: 112,
    render: (_, r) => (
      <div className="text-xs">
        <Tag color={r.outcome === "ok" ? "success" : "warning"} style={{ marginInlineEnd: 0 }}>
          {r.outcome || "—"}
        </Tag>
        {r.error ? <div className="text-red-500 mt-0.5">{r.error}</div> : null}
      </div>
    ),
  },
];

const urlAttemptColumns: ColumnsType<UrlAttemptRow> = [
  {
    title: "候选 ID",
    dataIndex: "candidateId",
    width: 120,
    ellipsis: true,
    render: (v) => <span className="pisa-mono">{v || "—"}</span>,
  },
  {
    title: "请求 / 生效音质",
    width: 164,
    render: (_, r) => (
      <div className="pisa-mono text-xs leading-5">
        <div>{r.requestedQualityKey || "—"}</div>
        {r.effectiveQualityKey && r.effectiveQualityKey !== r.requestedQualityKey ? (
          <div className="pisa-text-tertiary">→ {r.effectiveQualityKey}</div>
        ) : null}
      </div>
    ),
  },
  {
    title: "结果",
    width: 112,
    render: (_, r) => (
      <Space size={4} wrap>
        <Tag
          color={STEP_STATUS_COLORS[r.outcome ?? ""] ?? "default"}
          style={{ marginInlineEnd: 0 }}
        >
          {labelOf(STEP_STATUS_LABELS, r.outcome)}
        </Tag>
        {r.fromMatchCache ? <Tag color="cyan" style={{ marginInlineEnd: 0 }}>映射缓存</Tag> : null}
      </Space>
    ),
  },
  {
    title: "耗时",
    width: 72,
    align: "right",
    render: (_, r) => (
      <span className="pisa-mono">{r.durationMs == null ? "—" : `${r.durationMs}ms`}</span>
    ),
  },
  {
    title: "Host / 错误信息",
    render: (_, r) => (
      <div className="text-xs break-all">
        {r.urlHost ? <div className="pisa-mono pisa-text-secondary">{r.urlHost}</div> : null}
        {r.error ? <div className="text-red-500">{r.error}</div> : null}
        {!r.urlHost && !r.error ? <span className="pisa-text-tertiary">—</span> : null}
      </div>
    ),
  },
];

function SourcePanelBody({ data }: { data: Record<string, unknown> }) {
  const capability = asObj(data.capability);
  const matchCache = asObj(data.matchCache);
  const search = asObj(data.search);
  const searchAttempts = asArr<SearchAttemptRow>(data.searchAttempts);
  const match = asObj(data.match);
  const selected = asArr<CandidateRow>(match?.selected);
  const rejected = asArr<CandidateRow>(match?.rejectedSample);
  const urlAttempts = asArr<UrlAttemptRow>(data.urlAttempts);

  return (
    <div className="space-y-3">
      <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }}>
        <Descriptions.Item label="能力校验">
          {capability
            ? capability.allowed === false
              ? `未通过（${String(capability.reason ?? "禁用")}）`
              : "可用"
            : "—"}
        </Descriptions.Item>
        <Descriptions.Item label="匹配缓存">
          {matchCache
            ? `${matchCache.checked ? "已查" : "未查"} · ${String(matchCache.result ?? "—")}`
            : "—"}
        </Descriptions.Item>
        {search ? (
          <>
            <Descriptions.Item label="搜索词 / 路由">
              <span className="pisa-mono text-xs">
                {String(search.query ?? "—")}
                {search.route ? ` (${String(search.route)})` : ""}
              </span>
            </Descriptions.Item>
            <Descriptions.Item label="搜索返回 / 耗时">
              <span className="pisa-mono text-xs">
                {search.rawCount == null ? "—" : `${String(search.rawCount)} 条`} ·{" "}
                {search.durationMs == null ? "—" : `${String(search.durationMs)}ms`}
              </span>
              {search.error ? (
                <div className="text-xs text-red-500 mt-0.5">{String(search.error)}</div>
              ) : null}
            </Descriptions.Item>
          </>
        ) : null}
      </Descriptions>

      {searchAttempts.length > 0 ? (
        <div>
          <div className="mb-1.5 text-xs font-medium pisa-text-secondary">
            多轮搜索记录（共 {searchAttempts.length} 次）
          </div>
          <Table
            size="small"
            bordered
            pagination={false}
            rowKey={(r, i) => `${r.query ?? "q"}-${i}`}
            columns={searchAttemptColumns}
            dataSource={searchAttempts}
          />
        </div>
      ) : null}

      {selected.length > 0 ? (
        <div>
          <div className="mb-1.5 text-xs font-medium pisa-text-secondary">
            入选候选（共 {selected.length} 条）
          </div>
          <Table
            size="small"
            bordered
            pagination={false}
            rowKey={(r, i) => `${r.playRef ?? "sel"}-${i}`}
            columns={candidateColumns}
            dataSource={selected}
          />
        </div>
      ) : null}

      {rejected.length > 0 ? (
        <div>
          <div className="mb-1.5 text-xs font-medium pisa-text-secondary">
            被拒代表样本（前 {rejected.length} 条）
          </div>
          <Table
            size="small"
            bordered
            pagination={false}
            rowKey={(r, i) => `${r.playRef ?? "rej"}-${i}`}
            columns={rejectedColumns}
            dataSource={rejected}
          />
        </div>
      ) : null}

      {urlAttempts.length > 0 ? (
        <div>
          <div className="mb-1.5 text-xs font-medium pisa-text-secondary">
            取链尝试（{urlAttempts.length} 次）
          </div>
          <Table
            size="small"
            bordered
            pagination={false}
            rowKey={(r, i) => `${r.candidateId ?? "url"}-${i}`}
            columns={urlAttemptColumns}
            dataSource={urlAttempts}
          />
        </div>
      ) : null}

      <Collapse
        size="small"
        items={[
          {
            key: "raw",
            label: <span className="text-xs pisa-text-secondary">查看本源原始 JSON</span>,
            children: <JsonBlock label="原始数据" value={data} />,
          },
        ]}
      />
    </div>
  );
}

export default function PlaybackSourceTraceDetailDrawer({ traceId, onClose }: Props) {
  const [detail, setDetail] = useState<PlaybackSourceTraceDetail | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [revision, setRevision] = useState(0);
  const [messageApi, holder] = message.useMessage();

  useEffect(() => {
    if (!traceId) {
      setDetail(null);
      setError("");
      return;
    }
    const controller = new AbortController();
    setLoading(true);
    setError("");
    fetchPlaybackSourceTraceDetail(traceId, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setDetail(data);
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(e instanceof Error ? e.message : "加载换源详情失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [traceId, revision]);

  const orderedSources = useMemo(() => {
    if (!detail) return [];
    const map: Record<string, Record<string, unknown> | null> = {
      kw: detail.kwInfo,
      wy: detail.wyInfo,
      qq: detail.qqInfo,
      kg: detail.kgInfo,
    };
    const extra = asObj(detail.extraSources);
    if (extra) {
      for (const [k, v] of Object.entries(extra)) {
        const parsed = asObj(v);
        if (parsed) map[k.toLowerCase()] = parsed;
      }
    }
    const planned = detail.tryOrder
      .split(",")
      .map((s) => s.trim().toLowerCase())
      .filter(Boolean);
    const orderedKeys: string[] = [];
    for (const k of [...planned, "kw", "wy", "qq", "kg", ...Object.keys(map)]) {
      if (!orderedKeys.includes(k)) orderedKeys.push(k);
    }
    return orderedKeys.map((key) => ({
      source: key,
      data: map[key] ?? null,
    }));
  }, [detail]);

  const defaultExpandedKeys = useMemo(() => {
    if (!detail) return ["origin"];
    const keys: string[] = ["origin"];
    for (const entry of orderedSources) {
      if (!entry.data) continue;
      const status = String(entry.data.status ?? "");
      const isWinner = detail.actualSource?.toLowerCase() === entry.source;
      const isFailure = ["failed", "error", "timeout", "no_match"].includes(status);
      if (isWinner || isFailure) keys.push(`src:${entry.source}`);
    }
    return keys;
  }, [detail, orderedSources]);

  const copyFullJson = async () => {
    if (!detail) return;
    try {
      await navigator.clipboard.writeText(prettyJson(detail));
      void messageApi.success("完整 JSON 已复制到剪贴板");
    } catch {
      void messageApi.error("复制失败，请手动选中复制");
    }
  };

  return (
    <Drawer
      open={Boolean(traceId)}
      onClose={onClose}
      width="min(100vw, 880px)"
      title={
        <div className="flex flex-wrap items-center gap-2">
          <span>换源流程详情</span>
          {detail ? (
            <>
              <Tag
                color={OUTCOME_COLORS[detail.finalOutcome] ?? "default"}
                style={{ marginInlineEnd: 0 }}
              >
                {labelOf(OUTCOME_LABELS, detail.finalOutcome)}
              </Tag>
              <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                {labelOf(PLATFORM_LABELS, detail.platform)}
              </Tag>
            </>
          ) : null}
        </div>
      }
      extra={
        <Space size={8}>
          <Button
            size="small"
            icon={<CopyOutlined />}
            disabled={!detail}
            onClick={() => void copyFullJson()}
          >
            复制完整 JSON
          </Button>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={() => setRevision((n) => n + 1)}
          >
            刷新
          </Button>
        </Space>
      }
    >
      {holder}
      {error ? (
        <Alert
          type="error"
          showIcon
          message={error}
          action={
            <Button size="small" onClick={() => setRevision((n) => n + 1)}>
              重试
            </Button>
          }
        />
      ) : null}

      {loading && !detail ? <Skeleton active paragraph={{ rows: 10 }} /> : null}

      {detail ? (
        <div className="space-y-4">
          <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }}>
            <Descriptions.Item label="Trace ID" span={2}>
              <Typography.Text copyable className="pisa-mono text-xs">
                {detail.traceId}
              </Typography.Text>
            </Descriptions.Item>
            <Descriptions.Item label="原歌曲">
              <div className="leading-5">
                <strong>{detail.originTitle || "—"}</strong>
                <span className="pisa-text-secondary"> · {detail.originArtist || "—"}</span>
                <div className="text-xs pisa-mono pisa-text-tertiary">
                  {sourceLabel(detail.originSource)} / {detail.originSongId} · 时长{" "}
                  {formatDurationSec(detail.originDurationSec)}
                </div>
              </div>
            </Descriptions.Item>
            <Descriptions.Item label="最终落点">
              <div className="leading-5">
                <Space size={4} wrap>
                  <Tag color={detail.isSwitched ? "success" : "default"} style={{ marginInlineEnd: 0 }}>
                    {detail.actualSource
                      ? `${detail.originSource.toUpperCase()} → ${detail.actualSource.toUpperCase()}`
                      : "无命中"}
                  </Tag>
                  {detail.fromPhysicalCache ? (
                    <Tag color="cyan" style={{ marginInlineEnd: 0 }}>物理缓存</Tag>
                  ) : null}
                  {detail.fromMatchCache ? (
                    <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>映射缓存</Tag>
                  ) : null}
                </Space>
                <div className="text-xs pisa-mono pisa-text-tertiary mt-0.5">
                  {detail.actualSongId || "—"} · {detail.actualQualityKey || "—"}
                </div>
              </div>
            </Descriptions.Item>
            <Descriptions.Item label="策略与触发">
              {labelOf(POLICY_MODE_LABELS, detail.policyMode)} · v{detail.policyRevision} ·{" "}
              {labelOf(TRIGGER_REASON_LABELS, detail.triggerReason)}
              <div className="text-xs pisa-text-tertiary mt-0.5">
                计划顺序：{detail.tryOrder ? detail.tryOrder.toUpperCase().replace(/,/g, " → ") : "—"}
              </div>
            </Descriptions.Item>
            <Descriptions.Item label="是否进入换源 / 耗时">
              <Space size={6}>
                <Tag color={detail.enteredFallback ? "processing" : "default"} style={{ marginInlineEnd: 0 }}>
                  {detail.enteredFallback ? "已走换源" : "未进入换源"}
                </Tag>
                <span className="pisa-mono">{detail.totalDurationMs}ms</span>
              </Space>
              {detail.skipReason ? (
                <div className="text-xs pisa-text-tertiary mt-0.5">
                  跳过原因：{labelOf(SKIP_REASON_LABELS, detail.skipReason)}
                </div>
              ) : null}
            </Descriptions.Item>
            <Descriptions.Item label="发生 / 入库时间">
              <div className="pisa-mono text-xs leading-5">
                <div>发生：{formatTraceTime(detail.occurredAt)}</div>
                <div className="pisa-text-tertiary">入库：{formatTraceTime(detail.receivedAt)}</div>
              </div>
            </Descriptions.Item>
            <Descriptions.Item label="客户端与用户">
              <div className="text-xs leading-5">
                <div>
                  {detail.appVersion || "—"} ({detail.appVersionCode}) · {detail.osVersion || "—"} ·{" "}
                  {detail.deviceModel || "—"} · {detail.networkType || "—"}
                </div>
                <div className="pisa-mono pisa-text-tertiary">
                  用户：{detail.userName || detail.userId || "游客"} · 设备：{detail.deviceId || "—"}
                </div>
              </div>
            </Descriptions.Item>
            {detail.failedStage || detail.errorSummary ? (
              <Descriptions.Item label="故障卡点与摘要" span={2}>
                <Space size={6} wrap>
                  {detail.failedStage ? (
                    <Tag color="error" style={{ marginInlineEnd: 0 }}>
                      {labelOf(STAGE_LABELS, detail.failedStage)}
                    </Tag>
                  ) : null}
                  <span className="text-xs">{detail.errorSummary || "—"}</span>
                </Space>
              </Descriptions.Item>
            ) : null}
          </Descriptions>

          <Collapse
            key={detail.traceId}
            defaultActiveKey={defaultExpandedKeys}
            items={[
              {
                key: "origin",
                label: (
                  <Space size={8}>
                    <strong>初始信息快照与校正元数据</strong>
                    <Tag style={{ marginInlineEnd: 0 }}>{sourceLabel(detail.originSource)}</Tag>
                  </Space>
                ),
                children: (() => {
                  const originObj = asObj(detail.originInfo);
                  const meta = asObj(originObj?.matchingMetadata);
                  const titleAliases = asArr<string>(meta?.titleAliases);
                  const featured = asArr<string>(meta?.featuredArtists);
                  const artists = asArr<Record<string, unknown>>(meta?.artists);
                  return (
                    <div className="space-y-3">
                      {meta ? (
                        <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }}>
                          <Descriptions.Item label="元数据来源">
                            <Space size={4} wrap>
                              <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                                {labelOf(METADATA_SOURCE_LABELS, String(meta.source ?? ""))}
                              </Tag>
                              {meta.identityVerified ? (
                                <Tag color="success" style={{ marginInlineEnd: 0 }}>身份已校验</Tag>
                              ) : (
                                <Tag style={{ marginInlineEnd: 0 }}>未校验</Tag>
                              )}
                            </Space>
                          </Descriptions.Item>
                          <Descriptions.Item label="缓存状态 / 耗时">
                            <span>{labelOf(METADATA_CACHE_STATUS_LABELS, String(meta.cacheStatus ?? ""))}</span>
                            <span className="pisa-mono text-xs pisa-text-tertiary ml-1.5">
                              {typeof meta.elapsedMs === "number" ? `${meta.elapsedMs}ms` : ""}
                            </span>
                            {meta.failureReason ? (
                              <div className="text-xs text-red-500 mt-0.5">{String(meta.failureReason)}</div>
                            ) : null}
                          </Descriptions.Item>
                          <Descriptions.Item label="核心歌名">
                            <span>{String(meta.primaryTitle ?? "—")}</span>
                            {titleAliases.length > 0 ? (
                              <div className="text-xs pisa-text-secondary mt-0.5">
                                译名：{titleAliases.join(" / ")}
                              </div>
                            ) : null}
                          </Descriptions.Item>
                          <Descriptions.Item label="校正时长 / 合作">
                            <span className="pisa-mono text-xs">
                              {typeof meta.durationMs === "number"
                                ? `${(meta.durationMs / 1000).toFixed(2)}s (${meta.durationMs}ms)`
                                : "—"}
                            </span>
                            {featured.length > 0 ? (
                              <div className="text-xs pisa-text-secondary mt-0.5">
                                合作：{featured.join("、")}
                              </div>
                            ) : null}
                          </Descriptions.Item>
                          {artists.length > 0 ? (
                            <Descriptions.Item label="歌手与官方别名" span={2}>
                              <div className="space-y-1 text-xs">
                                {artists.map((a, idx) => {
                                  const ev = asArr<string>(a.aliasEvidence);
                                  const aliases = asArr<string>(a.aliases);
                                  return (
                                    <div key={idx} className="flex flex-wrap items-center gap-1.5">
                                      <span className="font-medium pisa-text-primary">{String(a.name ?? "—")}</span>
                                      {a.sourceArtistId ? (
                                        <span className="pisa-mono pisa-text-tertiary">#{String(a.sourceArtistId)}</span>
                                      ) : null}
                                      {ev.length > 0
                                        ? ev.map((item, eIdx) => (
                                            <Tag key={eIdx} color="cyan" style={{ marginInlineEnd: 0 }}>
                                              {item}
                                            </Tag>
                                          ))
                                        : aliases.map((item, aIdx) => (
                                            <Tag key={aIdx} style={{ marginInlineEnd: 0 }}>
                                              {item}
                                            </Tag>
                                          ))}
                                    </div>
                                  );
                                })}
                              </div>
                            </Descriptions.Item>
                          ) : null}
                        </Descriptions>
                      ) : null}
                      <JsonBlock label="originInfo" value={detail.originInfo} />
                    </div>
                  );
                })(),
              },
              ...orderedSources.map(({ source, data }) => {
                const status = data ? String(data.status ?? "attempted") : "not_triggered";
                const durationMs =
                  data && typeof data.totalDurationMs === "number" ? data.totalDurationMs : null;
                const summary =
                  data && typeof data.summary === "string" && data.summary ? data.summary : null;
                const isWinner = detail.actualSource?.toLowerCase() === source;
                return {
                  key: `src:${source}`,
                  collapsible: data ? undefined : ("disabled" as const),
                  label: (
                    <div className="flex flex-wrap items-center justify-between gap-2 pr-2">
                      <Space size={6} wrap>
                        <strong className={data ? "" : "pisa-text-tertiary"}>
                          {sourceLabel(source)}
                        </strong>
                        <Tag
                          color={STEP_STATUS_COLORS[status] ?? "default"}
                          style={{ marginInlineEnd: 0 }}
                        >
                          {labelOf(STEP_STATUS_LABELS, status)}
                        </Tag>
                        {isWinner ? (
                          <Tag color="success" style={{ marginInlineEnd: 0 }}>
                            最终播放源
                          </Tag>
                        ) : null}
                        {summary ? (
                          <span className="text-xs pisa-text-secondary">{summary}</span>
                        ) : null}
                      </Space>
                      {durationMs != null ? (
                        <span className="pisa-mono text-xs pisa-text-tertiary">
                          {durationMs}ms
                        </span>
                      ) : null}
                    </div>
                  ),
                  children: data ? <SourcePanelBody data={data} /> : null,
                };
              }),
              {
                key: "timeline",
                label: (
                  <Space size={8}>
                    <strong>完整事件时间线</strong>
                    <Tag style={{ marginInlineEnd: 0 }}>
                      {Array.isArray(detail.timeline) ? `${detail.timeline.length} 步` : "0 步"}
                    </Tag>
                  </Space>
                ),
                children: <JsonBlock label="timeline" value={detail.timeline ?? []} />,
              },
            ]}
          />
        </div>
      ) : null}
    </Drawer>
  );
}
