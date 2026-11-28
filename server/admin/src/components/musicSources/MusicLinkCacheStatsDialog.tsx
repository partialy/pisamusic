import { useEffect, useState } from "react";
import { Alert, Button, Modal, Space, Spin, Statistic, Table, Typography } from "antd";
import { BarChartOutlined, ReloadOutlined } from "@ant-design/icons";
import { requestMusicLinkCacheStats } from "../../api/musicSources";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { musicSourceNames, type MusicLinkCacheStats, type MusicLinkCacheTopRow } from "../../types/musicSources";
import { ModalTitle } from "../ui/ModalTitle";

const percent = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 2 });
const formatRate = (rate: number | null) => rate === null ? "—" : percent.format(rate);
const formatQuality = (row: MusicLinkCacheTopRow) => {
  if (row.variant === "br") return `${Number(row.quality) / 1000} kbps`;
  if (row.variant === "quality" && /^\d+$/.test(row.quality)) return `${row.quality} kbps`;
  return row.quality;
};

export default function MusicLinkCacheStatsDialog() {
  const [open, setOpen] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [snapshot, setSnapshot] = useState<MusicLinkCacheStats>();

  useEffect(() => {
    if (!open) return;
    const controller = new AbortController();
    requestMusicLinkCacheStats(controller.signal)
      .then(data => { if (!controller.signal.aborted) setSnapshot(data); })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "加载缓存统计失败");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [open, attempt]);

  function refresh() {
    setError("");
    setLoading(true);
    setAttempt(value => value + 1);
  }

  return <>
    <Button icon={<BarChartOutlined />} onClick={() => {
      setSnapshot(undefined);
      setOpen(true);
      refresh();
    }}>查看缓存统计</Button>
    <Modal open={open} width={MODAL_WIDTH.lg}
      title={<ModalTitle icon={<BarChartOutlined />} title="取链缓存统计" />}
      onCancel={() => setOpen(false)}
      footer={[
        <Button key="reload" icon={<ReloadOutlined />} loading={loading} onClick={refresh}>刷新</Button>,
        <Button key="close" type="primary" onClick={() => setOpen(false)}>关闭</Button>,
      ]}
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        {error && <Alert showIcon type="error" message={error} />}
        <Spin spinning={loading} wrapperClassName="min-h-24">
          {snapshot && <Space direction="vertical" size="middle" className="w-full">
            <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
              <Statistic title="总体命中率" value={formatRate(snapshot.hitRate)} />
              <Statistic title="取链请求" value={snapshot.requests} />
              <Statistic title="命中次数" value={snapshot.hits} />
              <Statistic title="未命中次数" value={snapshot.misses} />
            </div>
            <Typography.Text type="secondary">只统计进入缓存流程的取链请求。缓存直链探测通过才计为命中。</Typography.Text>
            <Typography.Title level={5}>缓存命中 Top 10</Typography.Title>
            <Table<MusicLinkCacheTopRow> size="small" bordered rowKey="key" pagination={false}
              dataSource={snapshot.top} scroll={{ x: 610 }}
              locale={{ emptyText: "暂无缓存命中记录" }}
              columns={[
                { title: "音源", dataIndex: "source", width: 110, render: (_, row) => row.source === "cloud" ? "网盘" : musicSourceNames[row.source] },
                { title: "歌曲 ID / Hash", dataIndex: "songId", ellipsis: true },
                { title: "音质", key: "quality", width: 110, render: (_, row) => formatQuality(row) },
                { title: "命中次数", dataIndex: "hits", width: 88, align: "right" },
                { title: "请求次数", dataIndex: "requests", width: 88, align: "right" },
                { title: "命中率", dataIndex: "hitRate", width: 80, align: "right", render: (_, row) => formatRate(row.hitRate) },
              ]} />
          </Space>}
        </Spin>
      </div>
    </Modal>
  </>;
}
