import RawRecordTable from "../../components/table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Segmented, Tag, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { FileSearchOutlined, ReloadOutlined, RightOutlined, SettingOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { fetchClientLogOverview } from "../../api/clientLogs";
import type { ClientLogBatchItem, ClientLogOverview } from "../../types/clientLogs";

const CATEGORY_LABELS: Record<string, string> = {
  network: "网络请求",
  crash: "代码报错",
  playback: "播放错误",
  download: "下载错误",
  search: "搜索(旧)",
  source_match: "换源(旧)",
  system: "系统(旧)",
  webview: "WebView(旧)",
};

const ACTIVE_DIAGNOSTIC_TABS = new Set(["network", "crash", "playback", "download"]);

export default function ClientLogOverviewPage() {
  const navigate = useNavigate();
  const [rangeDays, setRangeDays] = useState<1 | 7 | 30>(7);
  const [loading, setLoading] = useState(false);
  const [data, setData] = useState<ClientLogOverview>();

  const load = useCallback(async (isActive?: () => boolean) => {
    setLoading(true);
    try {
      const result = await fetchClientLogOverview(rangeDays);
      if (!isActive || isActive()) {
        setData(result);
      }
    } catch (err) {
      if (!isActive || isActive()) {
        message.error(err instanceof Error ? err.message : "加载日志概览失败");
      }
    } finally {
      if (!isActive || isActive()) {
        setLoading(false);
      }
    }
  }, [rangeDays]);

  useEffect(() => {
    let active = true;
    void load(() => active);
    return () => { active = false; };
  }, [load]);

  const openCategoryDiagnostics = (category: string) => {
    const tab = ACTIVE_DIAGNOSTIC_TABS.has(category) ? category : "all";
    navigate(`/client-logs/diagnostics?tab=${tab}`);
  };

  const batchCols: ColumnsType<ClientLogBatchItem> = [
    { title: "批次 ID", dataIndex: "batch_id", ellipsis: true, width: 200 },
    { title: "平台 / 版本", width: 140, render: (_, r) => `${r.platform} · ${r.app_version}` },
    { title: "设备 ID", dataIndex: "device_id", ellipsis: true, width: 140 },
    {
      title: "触发方式",
      dataIndex: "trigger_mode",
      width: 90,
      render: (v: string) => <Tag color={v === "auto" ? "blue" : "default"}>{v === "auto" ? "自动" : "手动"}</Tag>,
    },
    { title: "接收 / 重复", width: 120, render: (_, r) => `${r.accepted_count} / ${r.duplicate_count}` },
    { title: "上报时间", dataIndex: "created_at", width: 170, render: (v: number) => dayjs(v).format("YYYY-MM-DD HH:mm:ss") },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">客户端日志概览</h1>
            <Tag style={{ marginInlineEnd: 0 }}>客户端日志</Tag>
          </div>
          <p className="pisa-page-desc">查看已上报至服务端的诊断事件总量、模块分布与最近批次。</p>
        </div>
        <div className="pisa-page-actions">
          <Segmented
            value={rangeDays}
            onChange={(v) => setRangeDays(v as 1 | 7 | 30)}
            options={[
              { label: "近 24 小时", value: 1 },
              { label: "近 7 天", value: 7 },
              { label: "近 30 天", value: 30 },
            ]}
          />
          <Button icon={<FileSearchOutlined />} onClick={() => navigate("/client-logs/diagnostics?tab=all")}>
            诊断日志
          </Button>
          <Button icon={<SettingOutlined />} onClick={() => navigate("/client-logs/config")}>
            日志配置
          </Button>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>
            刷新
          </Button>
        </div>
      </header>

      <Alert
        type="info"
        showIcon
        message="以下统计仅基于客户端已上报至服务端的诊断日志数据，不等同于全量设备本地日志或真实故障率。"
      />

      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
        <div className="pisa-kpi-card">
          <span className="pisa-kpi-label">已上报事件总数</span>
          <div className="pisa-kpi-value">{loading && !data ? "—" : (data?.totalEvents ?? 0).toLocaleString()}</div>
        </div>
        <div className="pisa-kpi-card">
          <span className="pisa-kpi-label">涉及设备数</span>
          <div className="pisa-kpi-value">{loading && !data ? "—" : (data?.deviceCount ?? 0).toLocaleString()}</div>
        </div>
        <div className="pisa-kpi-card">
          <span className="pisa-kpi-label">ERROR / FATAL 条数</span>
          <div className={`pisa-kpi-value ${(data?.errorCount ?? 0) > 0 ? "pisa-kpi-value--danger" : ""}`}>
            {loading && !data ? "—" : (data?.errorCount ?? 0).toLocaleString()}
          </div>
        </div>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">模块事件分布</h2>
          <Button type="link" size="small" onClick={() => navigate("/client-logs/diagnostics?tab=all")}>
            排查明细 <RightOutlined />
          </Button>
        </div>
        <div className="pisa-panel-body">
          {(data?.byCategory ?? []).length > 0 ? (
            <div className="flex flex-wrap gap-2">
              {(data?.byCategory ?? []).map((item) => (
                <Tag
                  key={item.category}
                  color={ACTIVE_DIAGNOSTIC_TABS.has(item.category) ? "processing" : "default"}
                  style={{ marginInlineEnd: 0, cursor: "pointer" }}
                  onClick={() => openCategoryDiagnostics(item.category)}
                >
                  {CATEGORY_LABELS[item.category] ?? item.category}：{item.count}
                </Tag>
              ))}
            </div>
          ) : (
            <span className="text-xs pisa-text-tertiary">所选周期内暂无上报事件</span>
          )}
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">最近上报批次</h2>
          <Button type="link" size="small" onClick={() => navigate("/client-logs/diagnostics?tab=batches")}>
            查看全部 <RightOutlined />
          </Button>
        </div>
        <div className="pisa-panel-body">
          <RawRecordTable
            rawEntity="client-log-batch"
            rowKey="batch_id"
            size="middle"
            bordered
            loading={loading}
            columns={batchCols}
            dataSource={data?.recentBatches ?? []}
            pagination={false}
          />
        </div>
      </section>
    </div>
  );
}
