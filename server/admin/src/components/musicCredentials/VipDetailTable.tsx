import { Table, Tag } from "antd";
import type { ColumnsType } from "antd/es/table";
import type { VipDetailItem, VipDetailStatus } from "../../api/musicCredentials";

const statusLabels: Record<VipDetailStatus, { text: string; color: string }> = {
  active: { text: "有效", color: "success" },
  expired: { text: "已过期", color: "error" },
  inactive: { text: "未开通", color: "default" },
  unknown: { text: "待确认", color: "warning" },
};

const formatter = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

export const formatBeijingTime = (value: number) => formatter.format(new Date(value)).replace(/\//g, "-");

function validity(item: VipDetailItem): string {
  const start = item.startAt !== undefined ? formatBeijingTime(item.startAt) : "";
  const end = item.expiresAt !== null ? formatBeijingTime(item.expiresAt) : "";
  if (start && end) return `${start} ~ ${end}`;
  if (end) return `至 ${end}`;
  if (start) return `自 ${start}`;
  return "未提供到期时间";
}

const columns: ColumnsType<VipDetailItem> = [
  { title: "权益项", dataIndex: "label", width: 120, render: (value: string) => <span className="break-all">{value}</span> },
  {
    title: "状态",
    dataIndex: "status",
    width: 84,
    render: (value: VipDetailStatus) => <Tag color={statusLabels[value]?.color ?? "default"}>{statusLabels[value]?.text ?? "待确认"}</Tag>,
  },
  {
    title: "有效期（北京时间）",
    key: "validity",
    render: (_: unknown, item: VipDetailItem) => (
      <div className="space-y-0.5">
        <div className="pisa-mono text-xs break-all">{validity(item)}</div>
        {item.note && <div className="pisa-text-secondary text-xs break-all">{item.note}</div>}
      </div>
    ),
  },
];

export default function VipDetailTable({ items }: { items?: VipDetailItem[] }) {
  if (!items?.length) return <div className="pisa-text-secondary">未获取到 VIP 明细，请展开下方上游原始响应核对</div>;
  return <Table size="small" bordered pagination={false} rowKey={(item, index) => `${item.label}-${index}`} columns={columns} dataSource={items} />;
}
