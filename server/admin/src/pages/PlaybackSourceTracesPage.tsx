import { useCallback, useEffect, useState } from "react";
import {
  Alert,
  Button,
  DatePicker,
  Input,
  InputNumber,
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
  DeleteOutlined,
  EyeOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import { useNavigate } from "react-router-dom";
import {
  cleanupPlaybackSourceTraces,
  fetchPlaybackSourceTraces,
  type PlaybackSourceTraceFilter,
  type PlaybackSourceTraceListItem,
  type PlaybackSourceTracePage,
  type PlaybackTraceOutcome,
  type PlaybackTracePlatform,
} from "../api/playbackSourceTraces";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { musicSourceCode } from "../constants/musicSourceMeta";
import PlaybackSourceTraceDetailDrawer from "../components/playbackSourceTraces/PlaybackSourceTraceDetailDrawer";
import {
  formatDurationSec,
  formatTraceTime,
  labelOf,
  OUTCOME_COLORS,
  OUTCOME_LABELS,
  PLATFORM_LABELS,
  POLICY_MODE_LABELS,
  SKIP_REASON_LABELS,
  SOURCE_NAMES,
  STAGE_LABELS,
  STEP_STATUS_COLORS,
  STEP_STATUS_LABELS,
  TRIGGER_REASON_LABELS,
} from "../components/playbackSourceTraces/playbackSourceTraceMeta";

type TabState = {
  filter: PlaybackSourceTraceFilter;
  keyword: string;
  offset: number;
  limit: number;
};

const TRACE_SOURCES = ["kg-lite", "kw", "wy", "qq", "kg"];
const SOURCE_OPTIONS = TRACE_SOURCES.map((k) => ({
  value: k,
  label: `${SOURCE_NAMES[k]} (${musicSourceCode(k)})`,
}));

const OUTCOME_OPTIONS = Object.entries(OUTCOME_LABELS).map(([value, label]) => ({
  value,
  label,
}));

const PLATFORM_OPTIONS = Object.entries(PLATFORM_LABELS).map(([value, label]) => ({
  value,
  label,
}));

const formatCount = (n: number | null | undefined) =>
  n == null ? "—" : new Intl.NumberFormat("zh-CN").format(n);

const formatPercent = (num: number, den: number) =>
  den > 0 ? `${((num / den) * 100).toFixed(1)}%` : "—";

export default function PlaybackSourceTracesPage() {
  const navigate = useNavigate();
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const saved = getTabState<TabState>("playbackSourceTraces");

  const [filter, setFilter] = useState<PlaybackSourceTraceFilter>(() => saved?.filter ?? {});
  const [keyword, setKeyword] = useState<string>(() => saved?.keyword ?? "");
  const [offset, setOffset] = useState<number>(() => saved?.offset ?? 0);
  const [limit, setLimit] = useState<number>(() => saved?.limit ?? 20);
  const [revision, setRevision] = useState(0);
  const [page, setPage] = useState<PlaybackSourceTracePage>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [selectedTraceId, setSelectedTraceId] = useState<string | null>(null);
  const [cleanupOpen, setCleanupOpen] = useState(false);
  const [cleanupMode, setCleanupMode] = useState<"before_days" | "all">("before_days");
  const [cleanupDays, setCleanupDays] = useState<number>(30);
  const [cleaning, setCleaning] = useState(false);
  const [messageApi, holder] = message.useMessage();

  useEffect(() => {
    setTabState<TabState>("playbackSourceTraces", { filter, keyword, offset, limit });
  }, [filter, keyword, offset, limit, setTabState]);

  const patchFilter = useCallback((patch: Partial<PlaybackSourceTraceFilter>) => {
    setFilter((prev) => ({ ...prev, ...patch }));
    setOffset(0);
  }, []);

  const refresh = useCallback(() => {
    setRevision((n) => n + 1);
  }, []);

  useEffect(() => {
    registerPageActions({ refresh });
    return () => registerPageActions(null);
  }, [refresh, registerPageActions]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    fetchPlaybackSourceTraces(filter, offset, limit, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) setPage(res);
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(e instanceof Error ? e.message : "加载换源日志失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [filter, offset, limit, revision]);

  const handleReset = () => {
    setKeyword("");
    setFilter({});
    setOffset(0);
  };

  const handleCleanup = async () => {
    setCleaning(true);
    try {
      const result = await cleanupPlaybackSourceTraces(
        cleanupMode === "all"
          ? { mode: "all" }
          : { mode: "before_days", days: Math.max(1, Math.min(365, Math.trunc(cleanupDays || 30))) },
      );
      void messageApi.success(
        `已清理 ${result.deleted} 条记录${result.hasMore ? `（剩余 ${result.remaining} 条可继续清理）` : ""}`,
      );
      setCleanupOpen(false);
      setOffset(0);
      refresh();
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "清理失败");
    } finally {
      setCleaning(false);
    }
  };

  const summary = page?.summary;
  const total = summary?.total ?? 0;
  const entered = summary?.enteredFallbackCount ?? 0;
  const switched = summary?.switchedSuccessCount ?? 0;
  const noSource = summary?.noAvailableSourceCount ?? 0;
  const errCount = summary?.errorOrTimeoutCount ?? 0;
  const rangeValue: [dayjs.Dayjs, dayjs.Dayjs] | null =
    filter.from && filter.to ? [dayjs(filter.from), dayjs(filter.to)] : null;

  const hasCustomFilter = Boolean(
    filter.platform ||
      filter.finalOutcome ||
      filter.originSource ||
      filter.actualSource ||
      filter.enteredFallback !== undefined ||
      filter.policyRevision !== undefined ||
      filter.keyword ||
      filter.from ||
      filter.to,
  );

  const columns: ColumnsType<PlaybackSourceTraceListItem> = [
    {
      title: "发生时间",
      width: 164,
      render: (_, r) => (
        <span className="pisa-mono text-xs pisa-text-secondary">
          {formatTraceTime(r.occurredAt)}
        </span>
      ),
    },
    {
      title: "客户端",
      width: 148,
      render: (_, r) => (
        <div className="min-w-0 leading-5">
          <Space size={4}>
            <Tag color={r.platform === "android" ? "blue" : "purple"} style={{ marginInlineEnd: 0 }}>
              {r.platform === "android" ? "PM" : "Yixi"}
            </Tag>
            <span className="pisa-mono text-xs">{r.appVersion || "—"}</span>
          </Space>
          <Typography.Text
            type="secondary"
            className="block text-xs truncate"
            ellipsis={{ tooltip: `${r.userName || r.userId || "游客"} / ${r.deviceModel || "—"}` }}
          >
            {r.userName || r.userId || "游客"} · {r.networkType || "—"}
          </Typography.Text>
        </div>
      ),
    },
    {
      title: "歌曲",
      width: 210,
      render: (_, r) => (
        <div className="min-w-0 leading-5">
          <Typography.Text strong className="block truncate" ellipsis={{ tooltip: r.originTitle }}>
            {r.originTitle || "—"}
          </Typography.Text>
          <div className="flex items-center gap-1.5 text-xs pisa-text-secondary">
            <Tag style={{ marginInlineEnd: 0 }} className="pisa-mono">
              {r.originSource.toUpperCase()}
            </Tag>
            <span className="truncate">{r.originArtist || "—"}</span>
            <span className="pisa-mono pisa-text-tertiary shrink-0">
              {formatDurationSec(r.originDurationSec)}
            </span>
          </div>
        </div>
      ),
    },
    {
      title: "策略",
      width: 126,
      render: (_, r) => (
        <div className="leading-5 text-xs">
          <div>
            {labelOf(POLICY_MODE_LABELS, r.policyMode)}
            <span className="pisa-mono pisa-text-tertiary"> · v{r.policyRevision}</span>
          </div>
          <div className="pisa-text-tertiary">
            {labelOf(TRIGGER_REASON_LABELS, r.triggerReason)}
          </div>
        </div>
      ),
    },
    {
      title: "换源过程链路",
      width: 280,
      render: (_, r) => {
        if (!r.enteredFallback && r.sourceSteps.length === 0) {
          return (
            <Tag style={{ marginInlineEnd: 0 }}>
              未走换源：{labelOf(SKIP_REASON_LABELS, r.skipReason, "直接返回")}
            </Tag>
          );
        }
        return (
          <div className="flex flex-wrap items-center gap-1">
            {r.sourceSteps.map((step, idx) => (
              <span key={`${step.source}-${idx}`} className="inline-flex items-center gap-1">
                {idx > 0 ? <span className="text-xs pisa-text-tertiary">→</span> : null}
                <Tooltip
                  title={`${step.source.toUpperCase()} · ${labelOf(STEP_STATUS_LABELS, step.status)}${
                    step.durationMs != null ? ` (${step.durationMs}ms)` : ""
                  }${step.summary ? ` · ${step.summary}` : ""}`}
                >
                  <Tag
                    color={STEP_STATUS_COLORS[step.status] ?? "default"}
                    style={{ marginInlineEnd: 0 }}
                    className="pisa-mono text-xs"
                  >
                    {step.source.toUpperCase()} {labelOf(STEP_STATUS_LABELS, step.status)}
                  </Tag>
                </Tooltip>
              </span>
            ))}
          </div>
        );
      },
    },
    {
      title: "最终结果",
      width: 196,
      render: (_, r) => (
        <div className="space-y-0.5 leading-5">
          <Space size={4} wrap>
            <Tag color={OUTCOME_COLORS[r.finalOutcome] ?? "default"} style={{ marginInlineEnd: 0 }}>
              {labelOf(OUTCOME_LABELS, r.finalOutcome)}
            </Tag>
            {r.actualSource ? (
              <Tag color={r.isSwitched ? "green" : "default"} className="pisa-mono" style={{ marginInlineEnd: 0 }}>
                {musicSourceCode(r.originSource)}→{musicSourceCode(r.actualSource)}
              </Tag>
            ) : null}
            {r.fromPhysicalCache ? (
              <Tag color="cyan" style={{ marginInlineEnd: 0 }}>物理缓存</Tag>
            ) : r.fromMatchCache ? (
              <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>映射缓存</Tag>
            ) : null}
          </Space>
          {r.failedStage || r.errorSummary ? (
            <Typography.Text
              type="secondary"
              className="block text-xs truncate"
              ellipsis={{ tooltip: r.errorSummary || labelOf(STAGE_LABELS, r.failedStage) }}
            >
              {r.failedStage ? `[${labelOf(STAGE_LABELS, r.failedStage)}] ` : ""}
              {r.errorSummary || ""}
            </Typography.Text>
          ) : null}
        </div>
      ),
    },
    {
      title: "耗时",
      width: 80,
      align: "right",
      render: (_, r) => <span className="pisa-mono text-xs">{r.totalDurationMs}ms</span>,
    },
    {
      title: "操作",
      width: 68,
      fixed: "right",
      align: "center",
      render: (_, r) => (
        <Tooltip title="查看分源详情">
          <Button
            type="link"
            size="small"
            aria-label="查看分源详情"
            icon={<EyeOutlined />}
            onClick={() => setSelectedTraceId(r.traceId)}
          />
        </Tooltip>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      {holder}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">换源日志</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">
            排查客户端开启自动换源后的完整流程、各源匹配与取链卡点；服务端默认留存最近 30 天记录
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<SettingOutlined />}
            onClick={() => navigate("/download-quota?section=source-fallback")}
          >
            换源策略配置
          </Button>
          <Button danger icon={<DeleteOutlined />} onClick={() => setCleanupOpen(true)}>
            清理历史
          </Button>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={refresh}>
            刷新
          </Button>
        </div>
      </header>

      {error ? <Alert type="error" showIcon message={error} /> : null}

      <div className="pisa-kpi-row">
        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">总记录 / 进入换源</span>
            <Tag style={{ marginInlineEnd: 0 }}>当前筛选</Tag>
          </div>
          <div className="pisa-kpi-value">{formatCount(total)}</div>
          <p className="pisa-kpi-sub">
            进入换源 {formatCount(entered)} 条（占比 {formatPercent(entered, total)}）
          </p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">换源成功率</span>
            <Tag color="success" style={{ marginInlineEnd: 0 }}>平均 {summary?.avgDurationMs ?? 0}ms</Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--success">
            {formatPercent(switched, entered)}
          </div>
          <p className="pisa-kpi-sub">
            换源成功 {formatCount(switched)} · 原源成功 {formatCount(summary?.originSuccessCount)} · 缓存{" "}
            {formatCount(summary?.physicalCacheHitCount)}
          </p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">各源实际命中分布</span>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>按命中源</Tag>
          </div>
          <div className="mt-2 flex flex-wrap gap-1.5">
            {TRACE_SOURCES.map((src) => (
              <Tag
                key={src}
                color={filter.actualSource === src ? "processing" : "default"}
                className="cursor-pointer pisa-mono"
                style={{ marginInlineEnd: 0 }}
                onClick={() =>
                  patchFilter({ actualSource: filter.actualSource === src ? undefined : src })
                }
              >
                {musicSourceCode(src)} {formatCount(summary?.byActualSource?.[src] ?? 0)}
              </Tag>
            ))}
          </div>
          <p className="pisa-kpi-sub mt-1.5">点击标签可按最终命中源快速筛选</p>
        </div>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${
            noSource > 0 ? "pisa-kpi-card--danger" : ""
          } ${filter.finalOutcome === "no_available_source" ? "pisa-kpi-card--active" : ""}`}
          onClick={() =>
            patchFilter({
              finalOutcome:
                filter.finalOutcome === "no_available_source" ? undefined : "no_available_source",
            })
          }
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">无可用源 / 异常</span>
            <Tag color={noSource > 0 ? "error" : "default"} style={{ marginInlineEnd: 0 }}>
              {filter.finalOutcome === "no_available_source" ? "已筛选" : "点击筛选"}
            </Tag>
          </div>
          <div className={`pisa-kpi-value ${noSource > 0 ? "pisa-kpi-value--danger" : ""}`}>
            {formatCount(noSource)}
          </div>
          <p className="pisa-kpi-sub">
            超时/取消/终端异常 {formatCount(errCount)} · 一起听跳过{" "}
            {formatCount(summary?.skippedListenTogetherCount)}
          </p>
        </button>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
            <div className="pisa-toolbar-filters">
              <Input
                allowClear
                value={keyword}
                onChange={(e) => {
                  const val = e.target.value;
                  setKeyword(val);
                  if (!val) patchFilter({ keyword: undefined });
                }}
                onPressEnter={() => patchFilter({ keyword: keyword.trim() || undefined })}
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                placeholder="歌名 / 歌手 / 歌曲 ID / Trace / 用户"
                style={{ width: 250 }}
              />
              <Select
                allowClear
                placeholder="客户端"
                style={{ width: 140 }}
                value={filter.platform}
                options={PLATFORM_OPTIONS}
                onChange={(val) => patchFilter({ platform: val as PlaybackTracePlatform | undefined })}
              />
              <Select
                allowClear
                placeholder="最终结果"
                style={{ width: 140 }}
                value={filter.finalOutcome}
                options={OUTCOME_OPTIONS}
                onChange={(val) => patchFilter({ finalOutcome: val as PlaybackTraceOutcome | undefined })}
              />
              <Select
                allowClear
                placeholder="原音源"
                style={{ width: 132 }}
                value={filter.originSource}
                options={SOURCE_OPTIONS}
                onChange={(val) => patchFilter({ originSource: val })}
              />
              <Select
                allowClear
                placeholder="实际命中源"
                style={{ width: 136 }}
                value={filter.actualSource}
                options={SOURCE_OPTIONS}
                onChange={(val) => patchFilter({ actualSource: val })}
              />
              <Select
                allowClear
                placeholder="是否走换源"
                style={{ width: 128 }}
                value={
                  filter.enteredFallback === undefined
                    ? undefined
                    : filter.enteredFallback
                      ? "1"
                      : "0"
                }
                options={[
                  { value: "1", label: "已走换源" },
                  { value: "0", label: "未走换源" },
                ]}
                onChange={(val) =>
                  patchFilter({
                    enteredFallback: val === undefined ? undefined : val === "1",
                  })
                }
              />
              <DatePicker.RangePicker
                showTime
                value={rangeValue}
                onChange={(vals) => {
                  if (vals && vals[0] && vals[1]) {
                    patchFilter({ from: vals[0].valueOf(), to: vals[1].valueOf() });
                  } else {
                    patchFilter({ from: undefined, to: undefined });
                  }
                }}
              />
              <Button
                type="primary"
                icon={<SearchOutlined />}
                onClick={() => patchFilter({ keyword: keyword.trim() || undefined })}
              >
                查询
              </Button>
              {hasCustomFilter ? <Button onClick={handleReset}>重置</Button> : null}
            </div>
          </div>

          <Table
            size="middle"
            bordered
            rowKey="traceId"
            loading={loading}
            columns={columns}
            dataSource={page?.list ?? []}
            scroll={{ x: 1220 }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total: page?.total ?? 0,
              showSizeChanger: true,
              pageSizeOptions: [20, 50, 100],
              showTotal: (t) => `共 ${t} 条记录`,
              onChange: (nextPage, nextSize) => {
                setOffset((nextPage - 1) * nextSize);
                setLimit(nextSize);
              },
            }}
          />
        </div>
      </section>

      <PlaybackSourceTraceDetailDrawer
        traceId={selectedTraceId}
        onClose={() => setSelectedTraceId(null)}
      />

      <Modal
        open={cleanupOpen}
        title="清理换源日志"
        onCancel={() => !cleaning && setCleanupOpen(false)}
        footer={[
          <Button key="cancel" disabled={cleaning} onClick={() => setCleanupOpen(false)}>
            取消
          </Button>,
          <Popconfirm
            key="confirm"
            title={
              cleanupMode === "all"
                ? "确认清空服务端全部换源日志？"
                : `确认清理 ${cleanupDays} 天前的换源日志？`
            }
            description="该操作不可恢复，不会影响客户端本地记录与自动换源策略。"
            okText="确认清理"
            cancelText="取消"
            okButtonProps={{ danger: true }}
            onConfirm={() => void handleCleanup()}
          >
            <Button type="primary" danger loading={cleaning}>
              执行清理
            </Button>
          </Popconfirm>,
        ]}
      >
        <div className="space-y-4 py-2">
          <Radio.Group
            value={cleanupMode}
            onChange={(e) => setCleanupMode(e.target.value)}
            className="flex flex-col gap-3"
          >
            <Radio value="before_days">按入库时间保留最近天数（默认 30 天）</Radio>
            <Radio value="all">清空全部历史记录</Radio>
          </Radio.Group>

          {cleanupMode === "before_days" ? (
            <div className="flex items-center gap-2 pl-6">
              <span>清理早于</span>
              <InputNumber
                min={1}
                max={365}
                precision={0}
                value={cleanupDays}
                onChange={(val) => setCleanupDays(Number(val) || 30)}
              />
              <span>天前的换源日志</span>
            </div>
          ) : (
            <Alert
              type="warning"
              showIcon
              message="清空后所有历史换源排查记录将立即删除，仅保留后续新上报的数据。"
            />
          )}
        </div>
      </Modal>
    </div>
  );
}
