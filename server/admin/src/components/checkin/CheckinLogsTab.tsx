import { useCallback, useEffect, useState } from "react";
import {
  Button,
  Card,
  Col,
  DatePicker,
  Input,
  Row,
  Select,
  Space,
  Statistic,
  Table,
  Tag,
  Typography,
  message,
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
import { adminCardClasses } from "../../constants/theme";

const { Text } = Typography;

function formatTs(ts: number): string {
  return ts > 0 ? dayjs(ts).format("YYYY-MM-DD HH:mm:ss") : "-";
}

function renderRewardTypeTag(type: CheckinRewardType) {
  if (type === "vip") return <Tag color="gold">VIP 时长</Tag>;
  if (type === "both") return <Tag color="purple">次数 + VIP</Tag>;
  return <Tag color="blue">下载次数</Tag>;
}

export default function CheckinLogsTab() {
  const [stats, setStats] = useState<AdminCheckinStats | null>(null);
  const [logs, setLogs] = useState<AdminCheckinLogItem[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [loading, setLoading] = useState(false);

  const [keywordInput, setKeywordInput] = useState("");
  const [keyword, setKeyword] = useState("");
  const [day, setDay] = useState<string>("");
  const [rewardType, setRewardType] = useState<string>("all");

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [statsRes, logsRes] = await Promise.all([
        fetchAdminCheckinStats(),
        fetchAdminCheckinLogs({
          offset: (page - 1) * pageSize,
          limit: pageSize,
          keyword: keyword || undefined,
          day: day || undefined,
          rewardType,
        }),
      ]);
      setStats(statsRes);
      setLogs(logsRes.list);
      setTotal(logsRes.total);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "读取签到记录失败");
    } finally {
      setLoading(false);
    }
  }, [page, pageSize, keyword, day, rewardType]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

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
          <Tag className="text-xs">{row.deviceKind || "unknown"}</Tag>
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
      <Row gutter={[12, 12]}>
        <Col xs={12} sm={8} md={4}>
          <Card bordered={false} className={adminCardClasses}>
            <Statistic title="今日签到" value={stats?.todayCount ?? 0} suffix="人" />
          </Card>
        </Col>
        <Col xs={12} sm={8} md={5}>
          <Card bordered={false} className={adminCardClasses}>
            <Statistic title="近 7 天签到" value={stats?.recent7DaysCount ?? 0} suffix="人次" />
          </Card>
        </Col>
        <Col xs={12} sm={8} md={5}>
          <Card bordered={false} className={adminCardClasses}>
            <Statistic title="累计签到" value={stats?.totalCheckins ?? 0} suffix="人次" />
          </Card>
        </Col>
        <Col xs={12} sm={12} md={5}>
          <Card bordered={false} className={adminCardClasses}>
            <Statistic title="累计发放下载次数" value={stats?.totalExtraQuotaGranted ?? 0} suffix="次" />
          </Card>
        </Col>
        <Col xs={12} sm={12} md={5}>
          <Card bordered={false} className={adminCardClasses}>
            <Statistic title="累计发放 VIP" value={stats?.totalVipDaysGranted ?? 0} suffix="天" />
          </Card>
        </Col>
      </Row>

      <Card bordered={false} className={adminCardClasses}>
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <Space wrap size="small">
            <Input
              allowClear
              style={{ width: 240 }}
              placeholder="搜用户名 / 邮箱 / 用户ID / 设备ID"
              value={keywordInput}
              onChange={(e) => setKeywordInput(e.target.value)}
              onPressEnter={() => {
                setPage(1);
                setKeyword(keywordInput.trim());
              }}
              prefix={<SearchOutlined className="text-slate-400" />}
            />
            <DatePicker
              allowClear
              placeholder="按签到日期筛选"
              value={day ? dayjs(day) : null}
              onChange={(d) => {
                setPage(1);
                setDay(d ? d.format("YYYY-MM-DD") : "");
              }}
            />
            <Select
              style={{ width: 135 }}
              value={rewardType}
              onChange={(v) => {
                setPage(1);
                setRewardType(v);
              }}
              options={[
                { label: "全部奖励", value: "all" },
                { label: "下载次数", value: "extra_quota" },
                { label: "VIP 时长", value: "vip" },
                { label: "次数 + VIP", value: "both" },
              ]}
            />
            <Button
              type="primary"
              onClick={() => {
                setPage(1);
                setKeyword(keywordInput.trim());
              }}
            >
              查询
            </Button>
          </Space>

          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void loadData()}>
            刷新
          </Button>
        </div>

        <Table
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
            onChange: (nextPage, nextSize) => {
              setPage(nextPage);
              setPageSize(nextSize);
            },
          }}
        />
      </Card>
    </div>
  );
}
