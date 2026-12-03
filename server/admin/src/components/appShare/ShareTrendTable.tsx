import { Table } from "antd";
import type { ShareTrend } from "../../types/appShareRecords";

export default function ShareTrendTable({ items }: { items: ShareTrend[] }) {
  return <Table rowKey="day" size="small" bordered dataSource={items} pagination={{ size: "small", pageSize: 10, showSizeChanger: false, showTotal: t => `共 ${t} 天` }} scroll={{ x: 650 }} columns={[
    { title: "日期（北京时间）", dataIndex: "day" },
    { title: "访问 PV", dataIndex: "visitCount", align: "right" },
    { title: "日 UV", dataIndex: "visitUv", align: "right" },
    { title: "Android 下载触发", dataIndex: "androidDownloadCount", align: "right" },
    { title: "Windows 下载触发", dataIndex: "desktopDownloadCount", align: "right" },
    { title: "总下载触发", dataIndex: "downloadCount", align: "right" },
  ]} />;
}
