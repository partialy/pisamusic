import RawRecordTable from "../components/table/RawRecordTable";
import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, DatePicker, Input, Modal, Select, Space, Switch, Tag, Tooltip, Typography, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { CopyOutlined, DownloadOutlined, EyeOutlined, ReloadOutlined, StopOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { exportShareRecords, fetchShareRecords, invalidateShareRecord } from "../api/appShareRecords";
import type { ShareFilter, ShareRecord, ShareRecordPage } from "../types/appShareRecords";
import ShareRecordDetail, { shareTime } from "../components/appShare/ShareRecordDetail";
import ShareTrendTable from "../components/appShare/ShareTrendTable";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../layouts/AdminLayoutContext";

const PAGE_SIZE = 20;
const INITIAL_FILTER: ShareFilter = { deviceKind: "all", valid: "all", timeField: "createdAt", sort: "createdAt" };

type Workspace = {
  filter: ShareFilter;
  keywordInput: string;
  offset: number;
  autoRefresh: boolean;
};

export default function AppShareRecordsPage() {
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>("appShareRecords", {
    filter: INITIAL_FILTER, offset: 0, autoRefresh: false, keywordInput: "",
  });
  const { filter, offset, autoRefresh, keywordInput } = snapshot;
  const [result, setResult] = useState<{ filter: ShareFilter; offset: number; data: ShareRecordPage }>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [revision, setRevision] = useState(0);
  const [exporting, setExporting] = useState(false);
  const [detailId, setDetailId] = useState<string>();
  const controllerRef = useRef<AbortController | null>(null);
  const [messageApi, messageHolder] = message.useMessage();
  const [modal, modalHolder] = Modal.useModal();

  const updateFilter = (values: Partial<ShareFilter>) => {
    update({ filter: { ...read().filter, ...values }, offset: 0 });
  };

  const load = useCallback(async () => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;
    setLoading(true);
    setError(undefined);
    try {
      const data = await fetchShareRecords(filter, offset, controller.signal);
      if (!controller.signal.aborted) setResult({ filter, offset, data });
    } catch (error) {
      if (!controller.signal.aborted) setError(error instanceof Error ? error.message : "加载分享记录失败");
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }, [filter, offset]);

  useEffect(() => {
    void load();
    return () => controllerRef.current?.abort();
  }, [load, revision]);

  useEffect(() => {
    registerPageActions({ refresh: () => setRevision((value) => value + 1) });
    return () => registerPageActions(null);
  }, [registerPageActions]);

  useEffect(() => {
    if (!autoRefresh) return;
    let timer: ReturnType<typeof setInterval> | undefined;
    function reset() {
      if (timer) clearInterval(timer);
      if (!document.hidden) timer = setInterval(() => setRevision((value) => value + 1), 30000);
    }
    reset();
    document.addEventListener("visibilitychange", reset);
    return () => {
      if (timer) clearInterval(timer);
      document.removeEventListener("visibilitychange", reset);
    };
  }, [autoRefresh]);

  function invalidate(record: ShareRecord) {
    modal.confirm({
      title: "标记推广链接失效",
      okText: "确认失效",
      cancelText: "取消",
      okButtonProps: { danger: true },
      autoFocusButton: "cancel",
      content: (
        <div className="space-y-2">
          <p>{record.userName || "游客"} · {record.deviceName || (record.deviceKind === "desktop" ? "PC" : "Android")} · {record.code}</p>
          <p>失效后旧链接停止产生推广统计，历史数据保留。此操作无法恢复，同一身份再次分享会创建新短码。</p>
        </div>
      ),
      onOk: async () => {
        try {
          await invalidateShareRecord(record.id);
          setRevision((value) => value + 1);
          void messageApi.success("链接已失效");
        } catch (error) {
          void messageApi.error(error instanceof Error ? error.message : "操作失败");
          throw error;
        }
      },
    });
  }

  async function exportRecords() {
    if (exporting) return;
    setExporting(true);
    try {
      await exportShareRecords(filter);
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "导出失败");
    } finally {
      setExporting(false);
    }
  }

  async function copyLink(url: string) {
    try {
      await navigator.clipboard.writeText(url);
      void messageApi.success("链接已复制");
    } catch {
      void messageApi.error("复制失败，请从详情复制链接");
    }
  }

  const scopedData = result?.filter === filter ? result.data : undefined;
  const rows = result?.offset === offset ? scopedData?.list : undefined;
  const summary = scopedData?.summary;
  const isFiltered = !!filter.keyword || filter.from !== undefined || filter.to !== undefined
    || filter.valid !== "all" || filter.deviceKind !== "all";
  const metrics = [
    { label: "分享链接", value: summary?.total, detail: summary ? "有效 " + summary.validCount + " / 失效 " + summary.invalidCount : undefined },
    { label: "访问 PV", value: summary?.visitCount },
    { label: isFiltered ? "所选短码累计日 UV" : "全站累计日 UV", value: summary?.visitUv },
    { label: "下载触发", value: summary?.downloadCount },
    { label: "下载触发 / PV", value: summary?.visitCount ? ((summary.downloadCount / summary.visitCount) * 100).toFixed(1) + "%" : undefined },
  ];

  const columns: ColumnsType<ShareRecord> = [
    {
      title: "分享人",
      width: 170,
      render: (_, record) => (
        <div>
          <div>{record.userName || (record.userId ? "账号" : "游客")}{record.userMissing && <Tag>已注销</Tag>}</div>
          <Typography.Text type="secondary" className="text-xs">{record.userId || "未登录"}</Typography.Text>
        </div>
      ),
    },
    {
      title: "分享来源",
      dataIndex: "deviceKind",
      width: 100,
      render: (kind: ShareRecord["deviceKind"]) => <Tag color={kind === "desktop" ? "blue" : "green"}>{kind === "desktop" ? "PC" : "Android"}</Tag>,
    },
    {
      title: "设备",
      width: 170,
      render: (_, record) => (
        <div>
          {record.deviceName || (record.deviceKind === "desktop" ? "PC" : "Android")}
          {record.deviceMissing && <Tag>设备不存在</Tag>}
          <div className="text-xs pisa-text-secondary" title={record.deviceId}>
            {record.deviceId.length > 12 ? record.deviceId.slice(0, 12) + "…" : record.deviceId}
          </div>
        </div>
      ),
    },
    { title: "短码", dataIndex: "code", width: 95 },
    {
      title: "状态", dataIndex: "valid", width: 85,
      render: (valid: boolean) => <Tag color={valid ? "success" : "default"}>{valid ? "有效" : "已失效"}</Tag>,
    },
    { title: "首次分享", dataIndex: "createdAt", width: 170, render: shareTime },
    { title: "最近访问", dataIndex: "lastVisitAt", width: 170, render: shareTime },
    { title: "最近下载", dataIndex: "lastDownloadAt", width: 170, render: shareTime },
    { title: "PV", dataIndex: "visitCount", width: 80, align: "right" },
    { title: "累计日 UV", dataIndex: "visitUv", width: 100, align: "right" },
    { title: "Android 下载", dataIndex: "androidDownloadCount", width: 110, align: "right" },
    { title: "Windows 下载", dataIndex: "desktopDownloadCount", width: 110, align: "right" },
    { title: "总下载触发", dataIndex: "downloadCount", width: 110, align: "right" },
    {
      title: "操作", width: 120, fixed: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="查看详情">
            <Button type="link" size="small" aria-label="查看分享详情" icon={<EyeOutlined />} onClick={() => setDetailId(record.id)} />
          </Tooltip>
          <Tooltip title="复制分享链接">
            <Button type="link" size="small" aria-label="复制分享链接" icon={<CopyOutlined />} onClick={() => void copyLink(record.url)} />
          </Tooltip>
          <Tooltip title={record.valid ? "标记失效" : "已失效"}>
            <Button type="link" size="small" danger aria-label="标记失效" disabled={!record.valid} icon={<StopOutlined />} onClick={() => invalidate(record)} />
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      {messageHolder}{modalHolder}
      <header className="pisa-page-header">
        <div>
          <h2 className="pisa-panel-title">分享记录</h2>
          <p className="pisa-page-desc">查看 App 推广链接的访问、安装包下载触发与每日趋势。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} onClick={refreshCurrentPage}>刷新</Button>
          <Button icon={<DownloadOutlined />} loading={exporting} onClick={() => void exportRecords()}>导出 CSV</Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar !mb-0">
            <div className="pisa-toolbar-filters">
              <Input.Search allowClear aria-label="搜索分享记录" placeholder="短码 / 用户名 / 账号 ID / 设备名 / ID"
                style={{ width: 270, maxWidth: "100%" }} value={keywordInput}
                onChange={(event) => update({ keywordInput: event.target.value })}
                onSearch={(keyword) => updateFilter({ keyword: keyword.trim() })} />
              <Select<NonNullable<ShareFilter["deviceKind"]>> aria-label="分享来源" value={filter.deviceKind} style={{ width: 116 }}
                onChange={(deviceKind) => updateFilter({ deviceKind })}
                options={[{ value: "all", label: "全部来源" }, { value: "android", label: "Android" }, { value: "desktop", label: "PC" }]} />
              <Select<NonNullable<ShareFilter["valid"]>> aria-label="有效状态" value={filter.valid} style={{ width: 116 }}
                onChange={(valid) => updateFilter({ valid })}
                options={[{ value: "all", label: "全部状态" }, { value: "true", label: "有效" }, { value: "false", label: "已失效" }]} />
              <Select<NonNullable<ShareFilter["timeField"]>> aria-label="时间维度" value={filter.timeField} style={{ width: 133 }}
                onChange={(timeField) => updateFilter({ timeField })}
                options={[
                  { value: "createdAt", label: "首次创建时间" },
                  { value: "lastVisitAt", label: "最近访问时间" },
                  { value: "lastDownloadAt", label: "最近下载时间" },
                ]} />
              <DatePicker.RangePicker showTime className="max-w-full" placeholder={["开始时间", "结束时间"]}
                value={[filter.from === undefined ? null : dayjs(filter.from), filter.to === undefined ? null : dayjs(filter.to)]}
                onChange={(range) => updateFilter({ from: range?.[0]?.valueOf(), to: range?.[1]?.valueOf() })} />
              <Select<NonNullable<ShareFilter["sort"]>> aria-label="排序" value={filter.sort} style={{ width: 135 }}
                onChange={(sort) => updateFilter({ sort })}
                options={[
                  { value: "createdAt", label: "创建时间倒序" },
                  { value: "visitCount", label: "访问数倒序" },
                  { value: "downloadCount", label: "下载触发倒序" },
                  { value: "lastActiveAt", label: "最近活跃倒序" },
                ]} />
            </div>
            <Space size={6}>
              <Switch aria-label="30 秒自动刷新" size="small" checked={autoRefresh} onChange={(autoRefresh) => update({ autoRefresh })} />
              <span className="text-xs pisa-text-secondary">30 秒自动刷新</span>
            </Space>
          </div>
          <p className="m-0 text-xs pisa-text-secondary">
            范围按浏览器本地时间输入，记录按北京时间展示。范围筛选选出匹配的链接，汇总和趋势展示这些链接的全部历史。
          </p>
        </div>
      </section>

      <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-5">
        {metrics.map(({ label, value, detail }) => (
          <div className="pisa-kpi-card" key={label}>
            <span className="pisa-kpi-label">{label}</span>
            <span className="pisa-kpi-value">{typeof value === "number" ? value.toLocaleString("zh-CN") : value ?? "—"}</span>
            {detail && <p className="pisa-kpi-sub">{detail}</p>}
          </div>
        ))}
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">链接列表</h2></div>
        <div className="pisa-panel-body space-y-3">
          {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => void load()}>重试</Button>} />}
          <RawRecordTable<ShareRecord> rawEntity="app-share" rawActions={r=>[{key:"detail",label:"查看分享详情",run:()=>setDetailId(r.id)},{key:"link",label:"复制分享链接",run:()=>void copyLink(r.url)}]}
            rowKey="id"
            loading={loading}
            dataSource={rows ?? []}
            columns={columns}
            size="middle"
            bordered
            scroll={{ x: 1730 }}
            pagination={{
              current: offset / PAGE_SIZE + 1,
              pageSize: PAGE_SIZE,
              total: scopedData?.total ?? 0,
              showSizeChanger: false,
              showTotal: (total) => "共 " + total + " 条",
              onChange: (page) => update({ offset: (page - 1) * PAGE_SIZE }),
            }}
          />
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <div>
            <h2 className="pisa-panel-title">每日趋势与下载平台</h2>
            <p className="pisa-page-desc">
              访问仅统计分享页的有效上报。筛选后的 UV 按短码逐日相加。下载触发表示进入安装包下载跳转。
            </p>
          </div>
        </div>
        <div className="pisa-panel-body"><ShareTrendTable items={scopedData?.trend ?? []} /></div>
      </section>
      {detailId && <ShareRecordDetail key={detailId} id={detailId} revision={revision} onClose={() => setDetailId(undefined)} />}
    </div>
  );
}
