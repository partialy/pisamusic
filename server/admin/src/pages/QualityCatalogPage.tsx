import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Alert,
  Button,
  Empty,
  Input,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CopyOutlined,
  ReloadOutlined,
  SettingOutlined,
} from "@ant-design/icons";
import {
  fetchQualityCatalogOverview,
  type QualityCatalogOverviewResponse,
  type QualityCatalogSourceOverview,
  type QualityCatalogTierOverview,
  type QualityQueryMode,
} from "../api/qualityCatalog";
import { useAdminLayout } from "../layouts/AdminLayoutContext";

type QualityCatalogRow = QualityCatalogTierOverview & {
  rowKey: string;
  sourceId: string;
  sourceName: string;
  sourceShortTag: string;
  sourceEnabled: boolean;
  sourceDownloadEnabled: boolean;
  queryMode: QualityQueryMode;
};

const QUERY_MODE_META: Record<QualityQueryMode, { label: string; color: string }> = {
  native_dynamic: { label: "官方直连动态", color: "green" },
  server_catalog: { label: "服务端目录", color: "blue" },
  preview_only: { label: "仅试听", color: "gold" },
  disabled: { label: "未开放", color: "default" },
};

const CATEGORY_META: Record<QualityCatalogTierOverview["category"], { label: string; color: string }> = {
  basic: { label: "标准/有损", color: "default" },
  lossless: { label: "无损/Hi-Res", color: "cyan" },
  master_effect: { label: "母带/全景声/特效", color: "purple" },
  preview: { label: "试听片段", color: "orange" },
};

export default function QualityCatalogPage() {
  const navigate = useNavigate();
  const { registerPageActions } = useAdminLayout();
  const [data, setData] = useState<QualityCatalogOverviewResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [selectedSource, setSelectedSource] = useState<string>("all");
  const [queryModeFilter, setQueryModeFilter] = useState<string>("all");
  const [keyword, setKeyword] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setData(await fetchQualityCatalogOverview());
    } catch (error) {
      message.error(error instanceof Error ? error.message : "加载音质目录失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    registerPageActions({ refresh: load });
    return () => registerPageActions(null);
  }, [load, registerPageActions]);

  const rows = useMemo<QualityCatalogRow[]>(() => {
    if (!data) return [];
    const kw = keyword.trim().toLowerCase();
    const result: QualityCatalogRow[] = [];
    for (const src of data.sources) {
      if (selectedSource !== "all" && src.id !== selectedSource) continue;
      if (queryModeFilter !== "all" && src.queryMode !== queryModeFilter) continue;
      for (const tier of src.tiers) {
        if (kw) {
          const hay = [
            src.id,
            src.name,
            src.shortTag,
            tier.key,
            tier.value,
            tier.label,
            tier.configuredLabel ?? "",
            tier.shortLabel,
            tier.upstreamField ?? "",
            tier.format ?? "",
            tier.note ?? "",
          ]
            .join(" ")
            .toLowerCase();
          if (!hay.includes(kw)) continue;
        }
        result.push({
          ...tier,
          rowKey: `${src.id}:${tier.key}`,
          sourceId: src.id,
          sourceName: src.name,
          sourceShortTag: src.shortTag,
          sourceEnabled: src.enabled,
          sourceDownloadEnabled: src.downloadEnabled,
          queryMode: src.queryMode,
        });
      }
    }
    return result;
  }, [data, keyword, queryModeFilter, selectedSource]);

  const activeSourceMeta = useMemo<QualityCatalogSourceOverview | null>(() => {
    if (!data || selectedSource === "all") return null;
    return data.sources.find((s) => s.id === selectedSource) ?? null;
  }, [data, selectedSource]);

  const handleCopyMarkdown = useCallback(async () => {
    if (!rows.length) {
      message.warning("当前筛选结果为空");
      return;
    }
    const header = "| 音源 | 名称 | 协议键 | 枚举值 | 排序 | 可下载 | 上游字段/格式 |";
    const sep = "| --- | --- | --- | --- | --- | --- | --- |";
    const lines = rows.map((r) => {
      const ext = [r.upstreamField, r.format].filter(Boolean).join(" / ") || "-";
      return `| ${r.sourceName} (${r.sourceId}) | ${r.label} | \`${r.key}\` | \`${r.value}\` | ${r.rank} | ${r.downloadable ? "是" : "否"} | ${ext} |`;
    });
    await navigator.clipboard.writeText([header, sep, ...lines].join("\n"));
    message.success(`已复制 ${rows.length} 条音质枚举（Markdown）`);
  }, [rows]);

  const handleCopyJson = useCallback(async () => {
    if (!rows.length) {
      message.warning("当前筛选结果为空");
      return;
    }
    const payload = rows.map((r) => ({
      source: r.sourceId,
      sourceName: r.sourceName,
      key: r.key,
      value: r.value,
      label: r.label,
      configuredLabel: r.configuredLabel,
      shortLabel: r.shortLabel,
      rank: r.rank,
      downloadable: r.downloadable,
      upstreamField: r.upstreamField,
      format: r.format,
      spatial: r.spatial,
    }));
    await navigator.clipboard.writeText(JSON.stringify(payload, null, 2));
    message.success(`已复制 ${rows.length} 条音质枚举（JSON）`);
  }, [rows]);

  const columns: ColumnsType<QualityCatalogRow> = [
    {
      title: "音源",
      dataIndex: "sourceId",
      width: 150,
      render: (_value, row) => (
        <Space size={4} wrap>
          <Tag color={row.sourceEnabled ? "processing" : "default"}>{row.sourceShortTag}</Tag>
          <span className="font-medium">{row.sourceName}</span>
        </Space>
      ),
    },
    {
      title: "音质名称",
      dataIndex: "label",
      width: 170,
      render: (value: string, row) => (
        <Space direction="vertical" size={0}>
          <span className="font-medium">{value}</span>
          {row.configuredLabel && (
            <Typography.Text type="secondary" className="text-xs">
              后台配置显示：{row.configuredLabel}
            </Typography.Text>
          )}
        </Space>
      ),
    },
    {
      title: "协议键 (key)",
      dataIndex: "key",
      width: 190,
      render: (value: string) => (
        <Typography.Text code copyable={{ text: value }}>
          {value}
        </Typography.Text>
      ),
    },
    {
      title: "枚举值 (value)",
      dataIndex: "value",
      width: 150,
      render: (value: string) => (
        <Typography.Text code copyable={{ text: value }}>
          {value}
        </Typography.Text>
      ),
    },
    {
      title: "分类与特性",
      dataIndex: "category",
      width: 175,
      render: (cat: QualityCatalogTierOverview["category"], row) => {
        const meta = CATEGORY_META[cat];
        return (
          <Space size={4} wrap>
            <Tag color={meta.color}>{meta.label}</Tag>
            {row.spatial && <Tag color="magenta">空间音效</Tag>}
          </Space>
        );
      },
    },
    {
      title: "排序权重",
      dataIndex: "rank",
      width: 90,
      align: "center",
      render: (rank: number) => <span>{rank}</span>,
    },
    {
      title: "可下载",
      dataIndex: "downloadable",
      width: 90,
      align: "center",
      render: (ok: boolean, row) =>
        ok && row.sourceDownloadEnabled ? (
          <Tag color="success">支持</Tag>
        ) : (
          <Tag color="default">{ok ? "音源禁下载" : "仅试听"}</Tag>
        ),
    },
    {
      title: "上游字段 / 格式",
      key: "upstream",
      width: 190,
      render: (_value, row) => (
        <Space direction="vertical" size={0}>
          {row.upstreamField && <Typography.Text code>{row.upstreamField}</Typography.Text>}
          {row.format && (
            <Typography.Text type="secondary" className="text-xs">
              {row.format}
            </Typography.Text>
          )}
          {!row.upstreamField && !row.format && <Typography.Text type="secondary">—</Typography.Text>}
        </Space>
      ),
    },
    {
      title: "查询方式 / 状态",
      key: "mode",
      width: 190,
      render: (_value, row) => {
        const modeMeta = QUERY_MODE_META[row.queryMode];
        return (
          <Space size={4} wrap>
            <Tag color={modeMeta.color}>{modeMeta.label}</Tag>
            {row.inBootstrapCatalog ? (
              <Tag color="blue">已下发</Tag>
            ) : (
              <Tag color="geekblue">仅直连动态</Tag>
            )}
            {row.customOverride && <Tag color="gold">自定义</Tag>}
          </Space>
        );
      },
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">音质目录</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">
            只读汇总全系统所有音源支持的音质名称、协议键、枚举值及官方直连/服务端查询方式，便于排查与后续扩展。
          </p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<CopyOutlined />} onClick={() => void handleCopyMarkdown()}>
            复制 Markdown
          </Button>
          <Button icon={<CopyOutlined />} onClick={() => void handleCopyJson()}>
            复制 JSON
          </Button>
          <Button icon={<SettingOutlined />} onClick={() => navigate("/music-sources")}>
            前往音源配置
          </Button>
          <Button type="primary" icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>
            刷新
          </Button>
        </div>
      </header>

      {data && (
        <div className="pisa-kpi-row">
          <div className="pisa-kpi-card">
            <div className="pisa-kpi-head">
              <span className="pisa-kpi-label">登记音源总数</span>
              <Tag style={{ marginInlineEnd: 0 }}>全量</Tag>
            </div>
            <div className="pisa-kpi-value">
              {data.summary.totalSources}
              <span className="ml-1 text-sm font-normal pisa-text-tertiary">个</span>
            </div>
            <p className="pisa-kpi-sub">全系统已登记的音源数量</p>
          </div>
          <div className="pisa-kpi-card">
            <div className="pisa-kpi-head">
              <span className="pisa-kpi-label">直连动态查询音源</span>
              <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                直连
              </Tag>
            </div>
            <div className="pisa-kpi-value">
              {data.summary.dynamicSources}
              <span className="ml-1 text-sm font-normal pisa-text-tertiary">个</span>
            </div>
            <p className="pisa-kpi-sub">按客户端能力动态查询音质档位</p>
          </div>
          <div className="pisa-kpi-card">
            <div className="pisa-kpi-head">
              <span className="pisa-kpi-label">总音质枚举数</span>
              <Tag style={{ marginInlineEnd: 0 }}>目录</Tag>
            </div>
            <div className="pisa-kpi-value">
              {data.summary.totalTiers}
              <span className="ml-1 text-sm font-normal pisa-text-tertiary">档</span>
            </div>
            <p className="pisa-kpi-sub">含全部音源的音质档位汇总</p>
          </div>
          <div className="pisa-kpi-card">
            <div className="pisa-kpi-head">
              <span className="pisa-kpi-label">支持下载枚举</span>
              <Tag color="success" style={{ marginInlineEnd: 0 }}>
                下载
              </Tag>
            </div>
            <div className="pisa-kpi-value">
              {data.summary.downloadableTiers}
              <span className="ml-1 text-sm font-normal pisa-text-tertiary">档</span>
            </div>
            <p className="pisa-kpi-sub">音质与音源下载开关均允许</p>
          </div>
        </div>
      )}

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
            <div className="pisa-toolbar-filters">
              <Select
                style={{ width: 220 }}
                value={selectedSource}
                onChange={setSelectedSource}
                options={[
                  { label: `全部音源（${data?.summary.totalTiers ?? 0} 档）`, value: "all" },
                  ...(data?.sources ?? []).map((s) => ({
                    label: `${s.name} (${s.shortTag}) · ${s.tiers.length} 档`,
                    value: s.id,
                  })),
                ]}
              />
              <Select
                style={{ width: 170 }}
                value={queryModeFilter}
                onChange={setQueryModeFilter}
                options={[
                  { label: "全部查询方式", value: "all" },
                  { label: "官方直连动态", value: "native_dynamic" },
                  { label: "服务端目录", value: "server_catalog" },
                  { label: "仅试听", value: "preview_only" },
                ]}
              />
              <Input.Search
                allowClear
                style={{ width: 280 }}
                placeholder="搜索名称、key、枚举值或上游字段"
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
              />
            </div>
            <div className="pisa-toolbar-extra pisa-text-secondary text-xs">
              当前展示 {rows.length} 条枚举
            </div>
          </div>

          {activeSourceMeta && (
            <Alert
              type="info"
              showIcon
              message={`${activeSourceMeta.name}（${activeSourceMeta.id}）— ${QUERY_MODE_META[activeSourceMeta.queryMode].label}`}
              description={
                <div className="space-y-1 text-xs">
                  <div>
                    <span className="font-medium">查询接口：</span>
                    <Typography.Text code>{activeSourceMeta.queryEndpoint}</Typography.Text>
                  </div>
                  <div>{activeSourceMeta.notes}</div>
                </div>
              }
            />
          )}

          <Table<QualityCatalogRow>
            size="middle"
            bordered
            loading={loading}
            rowKey="rowKey"
            columns={columns}
            dataSource={rows}
            pagination={{ pageSize: 50, showSizeChanger: true, pageSizeOptions: ["20", "50", "100"] }}
            scroll={{ x: 1180 }}
            locale={{ emptyText: <Empty description="暂无匹配的音质枚举" /> }}
          />
        </div>
      </section>
    </div>
  );
}
