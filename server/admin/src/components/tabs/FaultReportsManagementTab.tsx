import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState } from "react";
import {
  Alert,
  Button,
  Input,
  Popconfirm,
  Select,
  Space,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  EyeOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import type {
  AdminFaultReportFilter,
  AdminFaultReportListItem,
  FaultReportScene,
  FaultReportStatus,
} from "../../types/config";
import {
  FAULT_REPORT_SCENE_LABELS,
  FAULT_REPORT_STATUS_LABELS,
  formatFaultReportTime,
} from "../../utils/faultReports";

const { Text } = Typography;

type Props = {
  items: AdminFaultReportListItem[];
  filter: AdminFaultReportFilter;
  lockedScene?: FaultReportScene;
  offset: number;
  limit: number;
  total: number;
  loading: boolean;
  error?: string;
  busy: boolean;
  deletingId?: string;
  onFilterChange: (filter: AdminFaultReportFilter) => void;
  onPageChange: (offset: number) => void;
  onRefresh: () => void;
  onView: (id: string) => void;
  onDelete: (id: string) => Promise<void>;
};

function formatEnvironment(item: AdminFaultReportListItem) {
  if (item.platform === "desktop") {
    return `${item.brand || "PC"} ${item.osVersion} · ${item.model} ${item.arch}`.trim();
  }
  return `Android ${item.osVersion} · ${item.brand} ${item.model}`.trim();
}

export default function FaultReportsManagementTab({
  items, filter, lockedScene, offset, limit, total, loading, error, busy, deletingId,
  onFilterChange, onPageChange, onRefresh, onView, onDelete,
}: Props) {
  const [localStatus, setLocalStatus] = useState<FaultReportStatus | "">(filter.status ?? "");
  const [localScene, setLocalScene] = useState<FaultReportScene | "">(lockedScene ?? filter.scene ?? "");
  const [localKeyword, setLocalKeyword] = useState(filter.keyword ?? "");
  useEffect(() => {
    setLocalStatus(filter.status ?? "");
    setLocalScene(lockedScene ?? filter.scene ?? "");
    setLocalKeyword(filter.keyword ?? "");
  }, [filter, lockedScene]);

  const handleApplyFilter = () => {
    onFilterChange({
      status: localStatus || undefined,
      scene: (lockedScene ?? localScene) || undefined,
      keyword: localKeyword.trim() || undefined,
    });
  };

  const handleReset = () => {
    setLocalStatus("");
    setLocalScene(lockedScene ?? "");
    setLocalKeyword("");
    onFilterChange(lockedScene ? { scene: lockedScene } : {});
  };

  const columns: ColumnsType<AdminFaultReportListItem> = [
    {
      title: "场景 / 报告 ID",
      key: "scene",
      width: 220,
      render: (_, record) => {
        const tagColor = record.scene === "app_crash"
          ? "red"
          : record.scene === "desktop_network"
            ? "blue"
            : "cyan";
        return (
          <div className="min-w-0">
            <Tag color={tagColor}>
              {FAULT_REPORT_SCENE_LABELS[record.scene] || record.scene}
            </Tag>
            <Tooltip title={record.id}>
              <Text copyable={{ text: record.id }} className="mt-1 block max-w-[200px] truncate pisa-mono text-[11px] pisa-text-secondary">
                {record.id}
              </Text>
            </Tooltip>
          </div>
        );
      },
    },
    {
      title: "上报用户",
      dataIndex: "userId",
      key: "userId",
      width: 140,
      render: (userId: string | null) =>
        userId ? (
          <Text copyable={{ text: userId }} className="pisa-mono text-xs">
            {userId}
          </Text>
        ) : (
          <span className="text-xs pisa-text-secondary">匿名用户</span>
        ),
    },
    {
      title: "App / 系统环境",
      key: "appEnv",
      width: 240,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong className="pisa-mono text-xs">
            {record.appVersion}
            {record.appVersionCode > 0 ? ` (${record.appVersionCode})` : ""}
          </Text>
          <span className="block truncate text-xs pisa-text-secondary" title={formatEnvironment(record)}>
            {formatEnvironment(record)}
          </span>
        </div>
      ),
    },
    {
      title: "日志条数",
      dataIndex: "logCount",
      key: "logCount",
      width: 100,
      align: "center",
      render: (count: number) => (
        <Tag color="geekblue" className="font-bold">
          {count} 条
        </Tag>
      ),
    },
    {
      title: "提交时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 170,
      render: (ts: number) => (
        <Text type="secondary" className="text-xs">
          {formatFaultReportTime(ts)}
        </Text>
      ),
    },
    {
      title: "处理状态",
      dataIndex: "status",
      key: "status",
      width: 100,
      align: "center",
      render: (status: FaultReportStatus) => (
        <Tag color={status === "processed" ? "success" : "warning"}>
          {FAULT_REPORT_STATUS_LABELS[status] || status}
        </Tag>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 90,
      render: (_, record) => (
        <Space size="small">
          <Tooltip title="查看故障详情">
            <Button
              type="link"
              size="small"
              aria-label="查看故障详情"
              icon={<EyeOutlined />}
              disabled={busy}
              onClick={() => onView(record.id)}
            />
          </Tooltip>
          <Tooltip title="删除故障报告">
              <Popconfirm
                title="确认删除该故障上报？"
                description="删除后将永久清理该故障报告及其全部子日志。"
                onConfirm={() => onDelete(record.id)}
                okText="确定删除"
                cancelText="取消"
                okButtonProps={{ danger: true }}
              >
                <Button
                  type="link"
                  danger
                  size="small"
                  aria-label="删除故障报告"
                  disabled={busy}
                  loading={deletingId === record.id}
                  icon={<DeleteOutlined />}
                />
              </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-body space-y-3">
        <div className="pisa-toolbar-filters">
          <Select<FaultReportStatus | "">
            aria-label="故障处理状态"
            value={localStatus}
            onChange={(val) => setLocalStatus(val)}
            className="w-32"
            options={[
              { label: "全部状态", value: "" },
              { label: "待处理", value: "pending" },
              { label: "已处理", value: "processed" },
            ]}
          />

          {!lockedScene && (
            <Select<FaultReportScene | "">
              aria-label="故障场景"
              value={localScene}
              onChange={(val) => setLocalScene(val)}
              className="w-36"
              options={[
                { label: "全部场景", value: "" },
                { label: "获取播放地址", value: "play_url" },
                { label: "PC 网络请求", value: "desktop_network" },
                { label: "应用崩溃", value: "app_crash" },
              ]}
            />
          )}

          <Input
            aria-label="搜索故障"
            placeholder="报告 ID、用户 ID、版本、接口路径或错误信息"
            prefix={<SearchOutlined />}
            value={localKeyword}
            onChange={(e) => setLocalKeyword(e.target.value)}
            onPressEnter={handleApplyFilter}
            allowClear
            className="w-full sm:w-80"
          />

          <Button type="primary" onClick={handleApplyFilter}>
            查询
          </Button>
          <Button onClick={handleReset}>
            重置
          </Button>
        </div>

        {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={onRefresh}>重试</Button>} />}
        <RawRecordTable<AdminFaultReportListItem> rawEntity="fault-report" rawActions={r=>[{key:"detail",label:"查看详情",disabled:busy,run:()=>onView(r.id)}]}
          rowKey="id"
          columns={columns}
          dataSource={items}
          loading={loading}
          size="middle"
          scroll={{ x: 1100 }}
          bordered
          pagination={{
            current: Math.floor(offset / limit) + 1,
            pageSize: limit,
            total,
            showSizeChanger: false,
            showTotal: (t) => `共 ${t} 条报告`,
            showQuickJumper: true,
            onChange: (page) => onPageChange((page - 1) * limit),
          }}
        />
      </div>
    </section>
  );
}
