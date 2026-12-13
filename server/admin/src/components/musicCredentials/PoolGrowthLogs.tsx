import { useEffect, useState } from "react";
import { Button, Input, Select, Space, Table, Tag, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { getGrowthLogs, type GrowthLog } from "../../api/musicCredentials";
import { musicSourceFullLabel } from "../../constants/musicSourceMeta";

export default function PoolGrowthLogs({ version }: { version: number }) {
  const [rows, setRows] = useState<GrowthLog[]>([]);
  const [page, setPage] = useState(1);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [user, setUser] = useState("");
  const [day, setDay] = useState("");
  const [source, setSource] = useState<string>();
  const [status, setStatus] = useState<string>();
  const [rev, setRev] = useState(0);

  useEffect(() => {
    let active = true;
    setLoading(true);
    const q = new URLSearchParams({ offset: String((page - 1) * 20), limit: "20" });
    if (user.trim()) q.set("userId", user.trim());
    if (day.trim()) q.set("day", day.trim());
    if (source) q.set("source", source);
    if (status) q.set("status", status);
    getGrowthLogs(q)
      .then((r) => {
        if (active) {
          setRows(r.list);
          setTotal(r.total);
        }
      })
      .catch((e) => {
        if (active) message.error(e.message);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [page, user, day, source, status, rev, version]);

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <h3 className="pisa-panel-title">成长值每日结算明细</h3>
        <Button icon={<ReloadOutlined />} loading={loading} onClick={() => setRev((v) => v + 1)}>
          刷新
        </Button>
      </div>
      <div className="pisa-panel-body space-y-3">
        <Space wrap>
          <Input.Search allowClear placeholder="用户编号" onSearch={(v) => { setUser(v); setPage(1); }} />
          <Input.Search allowClear placeholder="YYYY-MM-DD" onSearch={(v) => { setDay(v); setPage(1); }} />
          <Select
            allowClear
            placeholder="音源"
            style={{ width: 150 }}
            value={source}
            onChange={(v) => { setSource(v); setPage(1); }}
            options={[
              { value: "kg-lite", label: musicSourceFullLabel("kg-lite") },
              { value: "kg", label: musicSourceFullLabel("kg") },
              { value: "wy", label: musicSourceFullLabel("wy") },
              { value: "qq", label: musicSourceFullLabel("qq") },
            ]}
          />
          <Select
            allowClear
            placeholder="结算状态"
            style={{ width: 130 }}
            value={status}
            onChange={(v) => { setStatus(v); setPage(1); }}
            options={[
              { value: "settled", label: "已结算" },
              { value: "pending", label: "待结算" },
            ]}
          />
        </Space>
        <Table<GrowthLog>
          rowKey={(r) => `${r.credential_id}:${r.day_key}`}
          size="small"
          bordered
          loading={loading}
          dataSource={rows}
          scroll={{ x: 1050 }}
          columns={[
            { title: "日期", dataIndex: "day_key" },
            {
              title: "用户",
              render: (_, r) => (
                <div>
                  {r.display_name || r.username || "历史用户"}
                  <div className="pisa-mono text-xs">{r.user_id}</div>
                </div>
              ),
            },
            { title: "音源", dataIndex: "source", render: (v: string) => musicSourceFullLabel(v) },
            { title: "有效请求", dataIndex: "request_count" },
            { title: "比例", dataIndex: "ratio_bps", render: (v) => Number(v) / 10000 },
            { title: "已结算请求", dataIndex: "settled_count" },
            { title: "已结算成长值", dataIndex: "settled_growth_units", render: (v) => Number(v) / 10000 },
            {
              title: "待结算成长值",
              render: (_, r) => ((Number(r.request_count) - Number(r.settled_count)) * Number(r.ratio_bps)) / 10000,
            },
            {
              title: "状态",
              render: (_, r) =>
                Number(r.request_count) === Number(r.settled_count) ? (
                  <Tag color="success">已结算</Tag>
                ) : (
                  <Tag color="warning">待结算</Tag>
                ),
            },
            {
              title: "最后结算时间",
              dataIndex: "settled_at",
              render: (v) => (v ? new Date(Number(v)).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false }) : "—"),
            },
          ]}
          pagination={{ current: page, total, pageSize: 20, onChange: setPage, showSizeChanger: false }}
        />
      </div>
    </section>
  );
}
