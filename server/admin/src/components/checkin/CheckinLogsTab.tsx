import RawRecordTable from "../table/RawRecordTable";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Alert,
  Button,
  DatePicker,
  Input,
  Select,
  Space,
  Tag,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import {
  fetchAdminCheckinLogs,
  fetchAdminCheckinStats,
  type AdminCheckinLogItem,
  type AdminCheckinStats,
  type CheckinRewardType,
} from "../../api/checkin";

const { Text } = Typography;

function formatTs(ts: number): string {
  return ts > 0 ? dayjs(ts).format("YYYY-MM-DD HH:mm:ss") : "-";
}

function renderRewardTypeTag(type: CheckinRewardType) {
  if (type === "vip") return <Tag color="gold">VIP 时长</Tag>;
  if (type === "both") return <Tag color="purple">次数 + VIP</Tag>;
  return <Tag color="blue">下载次数</Tag>;
}

export type CheckinLogFilters = {
  page: number;
  pageSize: number;
  keywordInput: string;
  keyword: string;
  day: string;
  rewardType: string;
};

export const DEFAULT_CHECKIN_FILTERS: CheckinLogFilters = {
  page: 1, pageSize: 20, keywordInput: "", keyword: "", day: "", rewardType: "all",
};

type Props = {
  filters: CheckinLogFilters;
  onFiltersChange: (filters: CheckinLogFilters) => void;
  refreshVersion: number;
};

export default function CheckinLogsTab({ filters, onFiltersChange, refreshVersion }: Props) {
  const { page, pageSize, keywordInput, keyword, day, rewardType } = filters;
  const [stats, setStats] = useState<AdminCheckinStats | null>(null);
  const [logs, setLogs] = useState<AdminCheckinLogItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [logError, setLogError] = useState<string>();
  const [statsError, setStatsError] = useState<string>();
  const statsRequest = useRef(0);
  const logRequest = useRef(0);

  const loadStats = useCallback(async () => {
    const request = ++statsRequest.current;
    setStatsError(undefined);
    try {
      const stats = await fetchAdminCheckinStats();
      if (request === statsRequest.current) setStats(stats);
    } catch (err) {
      if (request === statsRequest.current) setStatsError(err instanceof Error ? err.message : "读取签到统计失败");
    }
  }, []);

  const loadLogs = useCallback(async () => {
    const request = ++logRequest.current;
    setLoading(true);
    setLogError(undefined);
    try {
      const data = await fetchAdminCheckinLogs({
        offset: (page - 1) * pageSize,
        limit: pageSize,
        keyword: keyword || undefined,
        day: day || undefined,
        rewardType,
      });
      if (request !== logRequest.current) return;
      setLogs(data.list);
      setTotal(data.total);
    } catch (err) {
      if (request === logRequest.current) setLogError(err instanceof Error ? err.message : "读取签到记录失败");
    } finally {
      if (request === logRequest.current) setLoading(false);
    }
  }, [page, pageSize, keyword, day, rewardType]);

  useEffect(() => {
    void loadStats();
    return () => { statsRequest.current++; };
  }, [loadStats, refreshVersion]);

  useEffect(() => {
    void loadLogs();
    return () => { logRequest.current++; };
  }, [loadLogs, refreshVersion]);

  const submitSearch = () => onFiltersChange({ ...filters, page: 1, keyword: keywordInput.trim() });
  const metrics = [
    { label: "今日签到", value: stats?.todayCount, unit: "人" },
    { label: "近 7 天签到", value: stats?.recent7DaysCount, unit: "人次" },
    { label: "累计签到", value: stats?.totalCheckins, unit: "人次" },
    { label: "累计发放下载次数", value: stats?.totalExtraQuotaGranted, unit: "次" },
    { label: "累计发放 VIP", value: stats?.totalVipDaysGranted, unit: "天" },
  ];

  const columns: ColumnsType<AdminCheckinLogItem> = [
    {
      title: "签到日期",
      dataIndex: "checkinDay",
      width: 115,
      render: (v: string) => <Text className="font-mono text-xs">{v}</Text>,
    },
    {
      title: "用户",
      key: "user",
      width: 210,
      render: (_val, row) => (
        <div className="min-w-0">
          <div className="truncate font-medium">{row.username || row.userId}</div>
          <div className="truncate text-xs text-slate-400">{row.email || row.userId}</div>
        </div>
      ),
    },
    {
      title: "连签 / 周期",
      key: "streak",
      width: 120,
      render: (_val, row) => (
        <Space size={4}>
          <Tag>连签 {row.streakDays} 天</Tag>
          <Text type="secondary" className="text-xs">
            第 {row.cycleDay} 天
          </Text>
        </Space>
      ),
    },
    {
      title: "奖励类型",
      dataIndex: "rewardType",
      width: 105,
      render: (t: CheckinRewardType) => renderRewardTypeTag(t),
    },
    {
      title: "发放内容",
      dataIndex: "rewardLabel",
      width: 160,
      render: (label: string) => <Text strong>{label}</Text>,
    },
    {
      title: "设备",
      key: "device",
      width: 180,
      render: (_val, row) => (
        <div className="min-w-0">
          <Tag className="text-xs">{row.deviceKind || "未知"}</Tag>
          <Text type="secondary" className="font-mono text-xs">
            {row.deviceId ? row.deviceId.slice(0, 12) : "-"}
          </Text>
        </div>
      ),
    },
    {
      title: "IP",
      dataIndex: "clientIp",
      width: 130,
      render: (ip: string) => <Text className="font-mono text-xs">{ip || "-"}</Text>,
    },
    {
      title: "签到时间",
      dataIndex: "createdAt",
      width: 170,
      render: (ts: number) => <Text className="text-xs">{formatTs(ts)}</Text>,
    },
  ];

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-5">
        {metrics.map(({ label, value, unit }) => (
          <div className="pisa-kpi-card" key={label}>
            <span className="pisa-kpi-label">{label}</span>
            <span className="pisa-kpi-value">
              {value === undefined ? "—" : value.toLocaleString("zh-CN")}
              {value !== undefined && <small className="ml-1 text-xs pisa-text-secondary">{unit}</small>}
            </span>
          </div>
        ))}
      </div>
      {statsError && <Alert type="error" showIcon message={statsError} action={<Button size="small" onClick={() => void loadStats()}>重试统计</Button>} />}

      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">签到记录</h2></div>
        <div className="pisa-panel-body space-y-3">
        <div className="pisa-toolbar !mb-0">
          <Space wrap size="small">
            <Input
              allowClear
              style={{ width: 240 }}
              placeholder="搜用户名 / 邮箱 / 用户ID / 设备ID"
              value={keywordInput}
              onChange={(e) => onFiltersChange({ ...filters, keywordInput: e.target.value })}
              onPressEnter={submitSearch}
              prefix={<SearchOutlined className="text-slate-400" />}
            />
            <DatePicker
              allowClear
              placeholder="按签到日期筛选"
              value={day ? dayjs(day) : null}
              onChange={(d) => onFiltersChange({ ...filters, page: 1, day: d ? d.format("YYYY-MM-DD") : "" })}
            />
            <Select
              style={{ width: 135 }}
              value={rewardType}
              aria-label="按奖励类型筛选"
              onChange={(rewardType) => onFiltersChange({ ...filters, page: 1, rewardType })}
              options={[
                { label: "全部奖励", value: "all" },
                { label: "下载次数", value: "extra_quota" },
                { label: "VIP 时长", value: "vip" },
                { label: "次数 + VIP", value: "both" },
              ]}
            />
            <Button
              type="primary"
              onClick={submitSearch}
            >
              查询
            </Button>
          </Space>

          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void loadLogs()}>
            刷新记录
          </Button>
        </div>

        {logError && <Alert type="error" showIcon message={logError} action={<Button size="small" onClick={() => void loadLogs()}>重试记录</Button>} />}
        <RawRecordTable rawEntity="checkin-log"
          rowKey="id"
          size="middle"
          bordered
          loading={loading}
          columns={columns}
          dataSource={logs}
          scroll={{ x: 1050 }}
          pagination={{
            current: page,
            pageSize,
            total,
            showSizeChanger: true,
            showTotal: (t) => `共 ${t} 条签到记录`,
            onChange: (page, pageSize) => onFiltersChange({ ...filters, page, pageSize }),
          }}
        />
        </div>
      </section>
    </div>
  );
}
