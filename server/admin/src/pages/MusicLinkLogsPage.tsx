import RawRecordTable from "../components/table/RawRecordTable";
import {useOpenDetail} from "../components/detail/detailContext";
import { useCallback, useEffect, useState } from "react";
import {
  Alert,
  Button,
  DatePicker,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DatabaseOutlined,
  DeleteOutlined,
  EyeOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import { useNavigate } from "react-router-dom";
import {
  fetchLinkLogOverview,
  fetchLinkLogPolicy,
  fetchLinkLogs,
  saveLinkLogPolicy,
  type LinkLogFilter,
  type LogOverview,
  type LogPage,
  type MusicLinkLog,
} from "../api/musicLinkLogs";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { musicSourceIds, musicSourceNames } from "../types/musicSources";
import MusicLinkLogDetail, {
  linkLogCache,
  linkLogDevice,
  linkLogPurpose,
  linkLogStage,
  linkLogStatus,
  linkLogStatusColor,
  linkLogTime,
  logLabel,
} from "../components/musicCache/MusicLinkLogDetail";
import MusicLinkLogCleanup from "../components/musicCache/MusicLinkLogCleanup";

type MusicLinkLogsTabState = {
  filter: LinkLogFilter;
  keyword: string;
  offset: number;
  limit: number;
};

const options = (labels: Record<string, string>) =>
  Object.entries(labels).map(([value, label]) => ({ value, label }));

const percent = (n: number | null | undefined) =>
  n == null ? "—" : `${(n * 100).toFixed(2)}%`;

const formatCount = (n: number | null | undefined) =>
  n == null ? "—" : new Intl.NumberFormat("zh-CN").format(n);

export default function MusicLinkLogsPage() {
  const navigate = useNavigate();
  const openDetail=useOpenDetail();
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<MusicLinkLogsTabState>("musicLinkLogs");

  const [filter, setFilter] = useState<LinkLogFilter>(
    () => savedState?.filter ?? {},
  );
  const [keyword, setKeyword] = useState<string>(
    () => savedState?.keyword ?? "",
  );
  const [offset, setOffset] = useState<number>(() => savedState?.offset ?? 0);
  const [limit, setLimit] = useState<number>(() => savedState?.limit ?? 20);
  const [revision, setRevision] = useState(0);
  const [data, setData] = useState<LogPage>();
  const [summary, setSummary] = useState<LogOverview>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [detail, setDetail] = useState<string | null>(null);
  const [cleanup, setCleanup] = useState(false);
  const [settings, setSettings] = useState(false);
  const [retention, setRetention] = useState<number | null>(7);
  const [policyReady, setPolicyReady] = useState(false);
  const [saving, setSaving] = useState(false);
  const [messageApi, holder] = message.useMessage();

  useEffect(() => {
    setTabState<MusicLinkLogsTabState>("musicLinkLogs", {
      filter,
      keyword,
      offset,
      limit,
    });
  }, [filter, keyword, limit, offset, setTabState]);

  const patch = useCallback((values: Partial<LinkLogFilter>) => {
    setFilter((v) => ({ ...v, ...values }));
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
    Promise.all([
      fetchLinkLogs(filter, offset, limit, controller.signal),
      fetchLinkLogOverview(filter, controller.signal),
    ])
      .then(([page, overview]) => {
        if (!controller.signal.aborted) {
          setData(page);
          setSummary(overview);
        }
      })
      .catch((e) => {
        if (!controller.signal.aborted) {
          setError(e instanceof Error ? e.message : "加载取链日志失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [filter, offset, limit, revision]);

  useEffect(() => {
    if (!settings) return;
    let cancelled = false;
    setPolicyReady(false);
    fetchLinkLogPolicy()
      .then((policy) => {
        if (!cancelled) {
          setRetention(policy.retentionDays);
          setPolicyReady(true);
        }
      })
      .catch((e) => {
        if (!cancelled) {
          void messageApi.error(
            e instanceof Error ? e.message : "读取日志策略失败",
          );
        }
      });
    return () => {
      cancelled = true;
    };
  }, [settings, messageApi]);

  const save = async () => {
    if (
      !policyReady ||
      retention == null ||
      !Number.isInteger(retention) ||
      retention < 1 ||
      retention > 90
    ) {
      return;
    }
    setSaving(true);
    try {
      await saveLinkLogPolicy(retention);
      void messageApi.success("日志保留策略已保存");
      setSettings(false);
      refresh();
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  const handleReset = () => {
    setKeyword("");
    setFilter({});
    setOffset(0);
  };

  const hasCustomFilter = Boolean(
    filter.keyword ||
      filter.credentialId ||
      filter.source ||
      filter.purpose ||
      filter.status ||
      filter.deviceKind ||
      filter.cacheStatus ||
      filter.from ||
      filter.to,
  );

  const rangeValue: [dayjs.Dayjs, dayjs.Dayjs] | null =
    filter.from && filter.to ? [dayjs(filter.from), dayjs(filter.to)] : null;

  const failedCount = summary?.failed ?? 0;

  const columns: ColumnsType<MusicLinkLog> = [
    {
      title: "时间",
      width: 168,
      render: (_, r) => (
        <span className="pisa-mono pisa-text-secondary">
          {linkLogTime(r.created_at)}
        </span>
      ),
    },
    {
      title: "音源",
      width: 84,
      align: "center",
      render: (_, r) => (
        <Tag color="blue" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
          {r.source?.toUpperCase() || "—"}
        </Tag>
      ),
    },
    {
      title: "用途",
      width: 92,
      render: (_, r) => logLabel(linkLogPurpose, r.purpose),
    },
    {
      title: "用户",
      width: 184,
      render: (_, r) => (
        <div className="min-w-0">
          {r.user_id ? (
            <Button
              type="link"
              size="small"
              className="!p-0 !h-auto"
              onClick={() =>
                openDetail({type:"user",id:r.user_id!,tab:"assets"})
              }
            >
              {r.user_name || "账号"}
            </Button>
          ) : (
            <span className="text-xs pisa-text-tertiary">未登录或未验证</span>
          )}
          {r.user_id ? (
            <Typography.Text
              type="secondary"
              className="block pisa-mono truncate"
              ellipsis={{ tooltip: r.user_id }}
            >
              {r.user_id}
            </Typography.Text>
          ) : null}
        </div>
      ),
    },
    {
      title: "设备",
      width: 184,
      render: (_, r) => (
        <div className="min-w-0">
          <div className="text-xs pisa-text-primary">
            {logLabel(linkLogDevice, r.device_kind)}
          </div>
          <Typography.Text
            type="secondary"
            className="block pisa-mono truncate"
            ellipsis={{ tooltip: r.device_id ?? undefined }}
          >
            {r.device_id || "—"}
          </Typography.Text>
        </div>
      ),
    },
    {
      title: "歌曲 ID",
      dataIndex: "song_id",
      width: 172,
      ellipsis: true,
      render: (val: string | null) =>
        val ? (
          <span className="pisa-mono pisa-text-secondary">{val}</span>
        ) : (
          <span className="pisa-text-tertiary">—</span>
        ),
    },
    {
      title: "音质",
      width: 132,
      render: (_, r) => (
        <div className="pisa-mono leading-5">
          <div className="pisa-text-primary">{r.requested_quality || "—"}</div>
          {r.effective_quality && r.effective_quality !== r.requested_quality ? (
            <div className="pisa-text-tertiary">→ {r.effective_quality}</div>
          ) : null}
        </div>
      ),
    },
    {
      title: "缓存",
      width: 100,
      render: (_, r) => logLabel(linkLogCache, r.cache_status),
    },
    {
      title: "使用凭据",
      width: 210,
      render: (_, r) => {
        if (r.credential_id === "no") {
          return (
            <Tooltip title="命中缓存，本次未调用凭据">
              <Tag className="pisa-mono" style={{ marginInlineEnd: 0 }}>no</Tag>
            </Tooltip>
          );
        }
        const list = r.credentials ?? [];
        if (!list.length) return <span className="pisa-text-tertiary">—</span>;
        return (
          <div className="space-y-1 min-w-0">
            {list.map((cred, index) => (
              <div key={`${cred.id}-${index}`} className="flex items-center gap-1 min-w-0">
                {list.length > 1 ? (
                  <span className="text-[11px] pisa-text-tertiary shrink-0">{index + 1}.</span>
                ) : null}
                {cred.id === "anonymous" ? (
                  <Tag style={{ marginInlineEnd: 0 }}>匿名回源</Tag>
                ) : (
                  <Tooltip title={`点击按该凭据筛选 · ID: ${cred.id}`}>
                    <Button
                      type="link"
                      size="small"
                      className="!p-0 !h-auto text-xs max-w-full truncate"
                      onClick={() => {
                        setKeyword(cred.id);
                        patch({ keyword: cred.id });
                      }}
                    >
                      <span className="truncate">{cred.name || cred.id}</span>
                    </Button>
                  </Tooltip>
                )}
              </div>
            ))}
          </div>
        );
      },
    },
    {
      title: "结果",
      width: 148,
      render: (_, r) => (
        <div className="space-y-0.5">
          <Tag
            color={linkLogStatusColor[r.status]}
            style={{ marginInlineEnd: 0 }}
          >
            {logLabel(linkLogStatus, r.status)}
          </Tag>
          {r.error_stage ? (
            <div className="text-xs pisa-text-tertiary">
              {logLabel(linkLogStage, r.error_stage)}
            </div>
          ) : null}
        </div>
      ),
    },
    {
      title: "HTTP",
      dataIndex: "http_status",
      width: 76,
      align: "right",
      render: (val: number | null) => (
        <span className="pisa-mono">{val ?? "—"}</span>
      ),
    },
    {
      title: "耗时",
      width: 88,
      align: "right",
      render: (_, r) => (
        <span className="pisa-mono">
          {r.duration_ms == null ? "—" : `${r.duration_ms}ms`}
        </span>
      ),
    },
    {
      title: "操作",
      width: 72,
      fixed: "right",
      align: "right",
      render: (_, r) => (
        <Tooltip title="查看取链详情">
          <Button
            type="link"
            size="small"
            aria-label="查看取链详情"
            icon={<EyeOutlined />}
            onClick={() => setDetail(r.id)}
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
            <h1 className="pisa-page-title">取链日志</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">
            查看播放、下载、官网试听的取链耗时、缓存命中与媒体探测时间线；未选日期默认查询北京时间今天
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<DatabaseOutlined />}
            onClick={() => navigate("/music-cache")}
          >
            缓存管理
          </Button>
          <Button
            icon={<SettingOutlined />}
            onClick={() => setSettings(true)}
          >
            保留策略
          </Button>
          <Button
            danger
            icon={<DeleteOutlined />}
            onClick={() => setCleanup(true)}
          >
            清理日志
          </Button>
          <Button
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={refresh}
          >
            刷新
          </Button>
        </div>
      </header>

      {summary?.writeFailures ? (
        <Alert
          type="warning"
          showIcon
          message={`当前服务进程有 ${summary.writeFailures} 次日志写入失败，部分历史记录可能缺失。`}
        />
      ) : null}

      {error ? <Alert type="error" showIcon message={error} /> : null}

      <div className="pisa-kpi-row">
        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">查询请求</span>
            <Tag style={{ marginInlineEnd: 0 }}>当前条件</Tag>
          </div>
          <div className="pisa-kpi-value">{formatCount(summary?.total)}</div>
          <p className="pisa-kpi-sub">
            {filter.from && filter.to ? "按选定时间段统计" : "默认统计北京时间今日"}
          </p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">成功率</span>
            <Tag color="success" style={{ marginInlineEnd: 0 }}>
              健康度
            </Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--success">
            {percent(summary?.successRate)}
          </div>
          <p className="pisa-kpi-sub">成功发放可用媒体链接占比</p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">取链缓存命中率</span>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              缓存
            </Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--accent">
            {percent(summary?.cacheHitRate)}
          </div>
          <p className="pisa-kpi-sub">内存 / Redis / 持久层命中占比</p>
        </div>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${
            failedCount > 0 ? "pisa-kpi-card--danger" : ""
          } ${filter.status === "failed" ? "pisa-kpi-card--active" : ""}`}
          onClick={() =>
            patch({ status: filter.status === "failed" ? undefined : "failed" })
          }
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">失败请求</span>
            <Tag
              color={failedCount > 0 ? "error" : "default"}
              style={{ marginInlineEnd: 0 }}
            >
              {filter.status === "failed" ? "已筛选" : "点击筛选"}
            </Tag>
          </div>
          <div
            className={`pisa-kpi-value ${
              failedCount > 0 ? "pisa-kpi-value--danger" : ""
            }`}
          >
            {formatCount(summary?.failed)}
          </div>
          <p className="pisa-kpi-sub">快速筛选失败请求排查上游异常</p>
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
                  if (!val) patch({ keyword: undefined });
                }}
                onPressEnter={() => patch({ keyword: keyword.trim() || undefined })}
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                placeholder="精确匹配用户 / 设备 / 歌曲 / 日志 / 凭据 ID"
                style={{ width: 290 }}
              />
              <Select
                allowClear
                aria-label="音源筛选"
                placeholder="全部音源"
                value={filter.source}
                style={{ width: 124 }}
                onChange={(source) => patch({ source })}
                options={[
                  ...musicSourceIds.map((id) => ({
                    value: id,
                    label: musicSourceNames[id],
                  })),
                  { value: "cloud", label: "网盘" },
                ]}
              />
              <Select
                allowClear
                aria-label="用途筛选"
                placeholder="全部用途"
                value={filter.purpose}
                style={{ width: 112 }}
                onChange={(purpose) => patch({ purpose })}
                options={options(linkLogPurpose)}
              />
              <Select
                allowClear
                aria-label="结果筛选"
                placeholder="全部结果"
                value={filter.status}
                style={{ width: 112 }}
                onChange={(status) => patch({ status })}
                options={options(linkLogStatus)}
              />
              <Select
                allowClear
                aria-label="平台筛选"
                placeholder="全部平台"
                value={filter.deviceKind}
                style={{ width: 112 }}
                onChange={(deviceKind) => patch({ deviceKind })}
                options={options(linkLogDevice)}
              />
              <Select
                allowClear
                aria-label="缓存状态筛选"
                placeholder="全部缓存"
                value={filter.cacheStatus}
                style={{ width: 120 }}
                onChange={(cacheStatus) => patch({ cacheStatus })}
                options={options(linkLogCache).filter(
                  (item) => item.value !== "hot",
                )}
              />
              <DatePicker.RangePicker
                showTime
                value={rangeValue}
                placeholder={["开始时间", "结束时间"]}
                onChange={(range) =>
                  patch({
                    from: range?.[0]?.valueOf(),
                    to: range?.[1]?.valueOf(),
                  })
                }
              />
              <Button
                type="primary"
                onClick={() => patch({ keyword: keyword.trim() || undefined })}
              >
                查询
              </Button>
              {hasCustomFilter ? (
                <Button onClick={handleReset}>重置</Button>
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              <span className="text-xs pisa-text-tertiary">
                共 {formatCount(data?.total ?? 0)} 条记录
              </span>
            </div>
          </div>

          <div className="text-xs pisa-text-tertiary">
            时间范围按浏览器本地时区输入，表格记录统一按北京时间展示；ID 检索为精确匹配。
          </div>

          <RawRecordTable<MusicLinkLog> rawEntity="music-link-log" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setDetail(r.id)}]}
            rowKey="id"
            size="middle"
            bordered
            loading={loading}
            dataSource={data?.list ?? []}
            scroll={{ x: 1730 }}
            columns={columns}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total: data?.total ?? 0,
              showSizeChanger: true,
              pageSizeOptions: [20, 50, 100],
              showTotal: (n) => `共 ${n} 条`,
              onChange: (nextPage, size) => {
                setOffset(size === limit ? (nextPage - 1) * size : 0);
                setLimit(size);
              },
            }}
          />
        </div>
      </section>

      <MusicLinkLogDetail
        id={detail}
        onClose={() => setDetail(null)}
        onFilterDevice={(id) => {
          setKeyword(id);
          patch({ keyword: id });
          setDetail(null);
        }}
      />

      <MusicLinkLogCleanup
        open={cleanup}
        onClose={() => setCleanup(false)}
        onDone={() => {
          setOffset(0);
          refresh();
        }}
      />

      <Modal
        title="取链日志保留策略"
        open={settings}
        onCancel={() => {
          if (!saving) setSettings(false);
        }}
        onOk={() => void save()}
        confirmLoading={saving}
        okButtonProps={{ disabled: !policyReady || retention == null }}
        okText="保存"
        cancelText="取消"
      >
        <Space direction="vertical" className="pt-2">
          <Space>
            <span>自动保留</span>
            <InputNumber
              min={1}
              max={90}
              precision={0}
              disabled={!policyReady || saving}
              value={retention}
              onChange={setRetention}
              addonAfter="天"
            />
          </Space>
          <Typography.Text type="secondary" className="text-xs">
            默认 7 天，服务端每小时分批清理过期日志，不影响取链缓存和配额。
          </Typography.Text>
        </Space>
      </Modal>
    </div>
  );
}
