import { useCallback, useEffect, useMemo, useState } from "react";
import {
  Alert, Button, Card, Input, Modal, Popconfirm, Space, Table, Tag, Tooltip, Typography, message,
} from "antd";
import { DeleteOutlined, ReloadOutlined, StopOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import dayjs from "dayjs";
import { clearMusicCache, deleteMusicCacheEntries, requestMusicCacheEntries } from "../../api/musicCache";
import { adminCardClasses } from "../../constants/theme";
import { musicSourceNames, type MusicSourceId } from "../../types/musicSources";
import type { MusicCacheEntry, MusicCacheEntryResponse } from "../../types/musicCache";

const percent = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 });
const sourceLabel = (source: MusicSourceId | "cloud" | "unknown") => {
  if (source === "cloud") return "网盘";
  if (source === "unknown") return "未知";
  return musicSourceNames[source] ?? source;
};
const qualityLabel = (entry: MusicCacheEntry) => {
  if (!entry.quality) return "—";
  if (entry.variant === "br") return `${Number(entry.quality) / 1000} kbps`;
  if (entry.variant === "quality" && /^\d+$/.test(entry.quality)) return `${entry.quality} kbps`;
  return entry.quality;
};
const remainingLabel = (ms: number) => {
  if (ms <= 0) return "已过期";
  const minutes = Math.floor(ms / 60_000);
  if (minutes >= 60) return `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分`;
  if (minutes >= 1) return `${minutes} 分钟`;
  return "不足 1 分钟";
};
const timeLabel = (value: number | null) => value ? dayjs(value).format("MM-DD HH:mm:ss") : "—";

type MusicCacheEntryCardProps = {
  reloadToken: number;
  onMutated: () => void;
};

/**
 * 内存取链缓存明细：包含尚未命中的新写入条目，全部一次拉取后在前端分页。
 * 删除会同时失效进程内存、Redis 共享层与酷狗持久层，避免旧值被立即读回。
 */
export default function MusicCacheEntryCard({ reloadToken, onMutated }: MusicCacheEntryCardProps) {
  const [data, setData] = useState<MusicCacheEntryResponse>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [keyword, setKeyword] = useState("");
  const [selectedKeys, setSelectedKeys] = useState<string[]>([]);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [mutating, setMutating] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    requestMusicCacheEntries(controller.signal)
      .then(result => {
        if (controller.signal.aborted) return;
        setData(result);
        setSelectedKeys(current => current.filter(key => result.list.some(item => item.key === key)));
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "加载缓存列表失败");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [reloadToken, attempt]);

  const list = data?.list ?? [];
  const filtered = useMemo(() => {
    const text = keyword.trim().toLowerCase();
    if (!text) return list;
    return list.filter(entry => [entry.key, entry.songId, entry.host, sourceLabel(entry.source), qualityLabel(entry), entry.mediaUrl]
      .some(field => field?.toLowerCase().includes(text)));
  }, [keyword, list]);

  const refresh = useCallback(() => setAttempt(value => value + 1), []);

  async function removeKeys(keys: string[]) {
    setMutating(true);
    try {
      const result = await deleteMusicCacheEntries(keys);
      message.success(`已删除 ${result.requested} 条缓存`);
      setSelectedKeys(current => current.filter(key => !keys.includes(key)));
      refresh();
      onMutated();
    } catch (reason) {
      message.error(reason instanceof Error ? reason.message : "删除缓存失败");
    } finally {
      setMutating(false);
    }
  }

  function confirmClear() {
    Modal.confirm({
      title: "清空全部取链缓存",
      okText: "确认清空",
      okButtonProps: { danger: true },
      cancelText: "取消",
      content: <div className="space-y-1 text-sm">
        <div>将同时清空当前进程内存、Redis 共享层与酷狗持久层缓存。</div>
        <div>清空后所有取链请求会重新回源取链，可能短时增加上游压力；统计数据不受影响。</div>
      </div>,
      onOk: async () => {
        setMutating(true);
        try {
          const result = await clearMusicCache();
          message.success(`已清空缓存：内存 ${result.memory} 条 / 共享层 ${result.shared} 条 / 持久层 ${result.persistent} 条`);
          setSelectedKeys([]);
          refresh();
          onMutated();
        } catch (reason) {
          message.error(reason instanceof Error ? reason.message : "清空缓存失败");
        } finally {
          setMutating(false);
        }
      },
    });
  }

  const columns: ColumnsType<MusicCacheEntry> = [
    { title: "音源", dataIndex: "source", width: 96, render: (_, row) => sourceLabel(row.source) },
    {
      title: "歌曲 ID / Hash", dataIndex: "songId", width: 200, ellipsis: true,
      render: (_, row) => <Tooltip title={row.key}>
        <span className="font-mono text-xs">{row.songId || `${row.key.slice(0, 12)}…`}</span>
      </Tooltip>,
    },
    { title: "音质", key: "quality", width: 96, render: (_, row) => qualityLabel(row) },
    {
      title: "直链域名", dataIndex: "host", width: 180, ellipsis: true,
      render: (_, row) => <Tooltip title={row.mediaUrl}>
        <Typography.Text ellipsis className="max-w-[170px]">{row.host}</Typography.Text>
      </Tooltip>,
    },
    {
      title: "内存有效期", key: "status", width: 132,
      render: (_, row) => row.remainingMs > 0
        ? <Tag color="green">有效 · {remainingLabel(row.remainingMs)}</Tag>
        : <Tag>已过期</Tag>,
    },
    {
      title: "命中情况", key: "hits", width: 132,
      render: (_, row) => <Space size={4} wrap>
        <Tag color={row.hits > 0 ? "blue" : "default"}>{row.hits} 命中 / {row.requests} 请求</Tag>
        {row.hits === 0 && <Tag color="gold">未命中新缓存</Tag>}
      </Space>,
    },
    { title: "命中率", dataIndex: "hitRate", width: 80, align: "right", render: (_, row) => row.hitRate === null ? "—" : percent.format(row.hitRate) },
    { title: "写入时间", dataIndex: "fetchedAt", width: 128, render: (_, row) => timeLabel(row.fetchedAt) },
    { title: "上游过期时间", dataIndex: "expiresAt", width: 128, render: (_, row) => timeLabel(row.expiresAt) },
    {
      title: "操作", key: "action", width: 76, fixed: "right",
      render: (_, row) => <Popconfirm title="失效这条缓存？" okText="失效" cancelText="取消"
        onConfirm={() => removeKeys([row.key])}>
        <Button size="small" danger type="link" loading={mutating}>失效</Button>
      </Popconfirm>,
    },
  ];

  return <Card
    className={adminCardClasses}
    title="内存缓存明细"
    extra={<Space wrap>
      <Typography.Text type="secondary" className="text-xs">
        {data ? `内存 ${data.memory.size}/${data.memory.capacity} 条 · Redis ${data.redis.ready
          ? `${data.redis.keys}${data.redis.truncated ? "+" : ""} 键` : "未启用"}` : "加载中…"}
      </Typography.Text>
      <Input.Search allowClear placeholder="搜索音源 / 歌曲 ID / 域名" className="w-56"
        value={keyword} onChange={event => { setKeyword(event.target.value); setPage(1); }} />
      <Button icon={<ReloadOutlined />} loading={loading} onClick={refresh}>刷新</Button>
      <Button danger icon={<DeleteOutlined />} disabled={selectedKeys.length === 0} loading={mutating}
        onClick={() => Modal.confirm({
          title: `删除选中的 ${selectedKeys.length} 条缓存`,
          okText: "删除", okButtonProps: { danger: true }, cancelText: "取消",
          content: "将同时失效内存、Redis 共享层与持久层对应条目。",
          onOk: () => removeKeys(selectedKeys),
        })}>删除选中</Button>
      <Button danger icon={<StopOutlined />} loading={mutating} onClick={confirmClear}>全部清空</Button>
    </Space>}
  >
    {error && <Alert showIcon type="error" message={error} className="mb-3" />}
    <Table<MusicCacheEntry>
      size="small" rowKey="key" loading={loading} dataSource={filtered} columns={columns}
      scroll={{ x: 1300 }}
      rowSelection={{
        selectedRowKeys: selectedKeys,
        onChange: keys => setSelectedKeys(keys.map(String)),
        preserveSelectedRowKeys: true,
      }}
      pagination={{
        current: page,
        pageSize,
        total: filtered.length,
        showSizeChanger: true,
        pageSizeOptions: [20, 50, 100, 200],
        showTotal: total => `共 ${total} 条缓存`,
        onChange: (nextPage, nextSize) => { setPage(nextPage); setPageSize(nextSize); },
      }}
      locale={{ emptyText: data ? "当前进程内存中没有取链缓存" : "加载中…" }}
    />
  </Card>;
}
