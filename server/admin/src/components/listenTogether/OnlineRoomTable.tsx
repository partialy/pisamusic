import { useEffect, useState } from "react";
import {
  Avatar,
  Badge,
  Button,
  Image,
  Input,
  Space,
  Switch,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  EyeOutlined,
  SearchOutlined,
  SoundOutlined,
  StopOutlined,
  SyncOutlined,
  UserOutlined,
} from "@ant-design/icons";
import type { AdminOnlineRoomListItem } from "../../api/listenTogetherAdmin";
import { formatSeconds, formatTimestamp } from "../../utils/date";

const { Text } = Typography;

type Props = {
  items: AdminOnlineRoomListItem[];
  total: number;
  offset: number;
  limit: number;
  keyword: string;
  loading: boolean;
  autoRefresh: boolean;
  onKeywordChange: (keyword: string) => void;
  onPageChange: (offset: number) => void;
  onAutoRefreshChange: (enabled: boolean) => void;
  onViewDetail: (room: AdminOnlineRoomListItem) => void;
  onDissolve: (room: AdminOnlineRoomListItem) => void;
};

const PLAYBACK_STATUS_MAP: Record<string, { label: string; color: string }> = {
  playing: { label: "播放中", color: "success" },
  paused: { label: "暂停", color: "warning" },
  ended: { label: "已放完", color: "default" },
};

export default function OnlineRoomTable({
  items,
  total,
  offset,
  limit,
  keyword,
  loading,
  autoRefresh,
  onKeywordChange,
  onPageChange,
  onAutoRefreshChange,
  onViewDetail,
  onDissolve,
}: Props) {
  const [localKeyword, setLocalKeyword] = useState(keyword);

  useEffect(() => {
    setLocalKeyword(keyword);
  }, [keyword]);

  const handleSearch = () => {
    onKeywordChange(localKeyword.trim());
  };

  const handleReset = () => {
    setLocalKeyword("");
    onKeywordChange("");
  };

  const columns: ColumnsType<AdminOnlineRoomListItem> = [
    {
      title: "房间信息",
      key: "roomInfo",
      width: 210,
      render: (_, r) => (
        <div className="min-w-0">
          <Text strong ellipsis className="block max-w-[186px]" title={r.roomName}>
            {r.roomName}
          </Text>
          <div className="flex items-center gap-1.5 mt-1">
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              房号
            </Tag>
            <Text copyable={{ text: r.roomId }} className="pisa-mono">
              {r.roomId}
            </Text>
          </div>
        </div>
      ),
    },
    {
      title: "房主",
      key: "host",
      width: 156,
      render: (_, r) => {
        const displayName = r.host.nickname || r.host.username || "匿名";
        return (
          <div className="flex items-center gap-2 min-w-0">
            <Avatar
              src={r.host.avatarUrl}
              icon={<UserOutlined />}
              size={34}
              className="shrink-0"
              style={{ border: "1px solid var(--pisa-page-line)" }}
            />
            <div className="min-w-0 flex-1 flex items-center gap-1">
              <span
                className="font-medium text-xs pisa-text-primary truncate max-w-[78px]"
                title={displayName}
              >
                {displayName}
              </span>
              <Text
                copyable={{
                  text: r.host.userId,
                  tooltips: ["复制房主 ID", "已复制"],
                }}
              />
            </div>
          </div>
        );
      },
    },
    {
      title: "当前播放曲目",
      key: "song",
      minWidth: 240,
      render: (_, r) => {
        if (!r.song) {
          return <span className="text-xs pisa-text-tertiary">无曲目点播</span>;
        }
        const statusConfig = PLAYBACK_STATUS_MAP[r.playbackStatus] ?? {
          label: r.playbackStatus,
          color: "default",
        };
        return (
          <div className="flex items-center gap-2.5 min-w-0">
            {r.song.cover ? (
              <Image
                src={r.song.cover.replace("{size}", "120")}
                width={42}
                height={42}
                className="rounded-md object-cover shrink-0"
                style={{ border: "1px solid var(--pisa-page-line)" }}
                fallback="/static/account-avatars/default.jpg"
              />
            ) : (
              <div
                className="w-[42px] h-[42px] rounded-md flex items-center justify-center shrink-0"
                style={{
                  background: "var(--pisa-page-subtle)",
                  border: "1px solid var(--pisa-page-line)",
                }}
              >
                <SoundOutlined className="pisa-text-tertiary" />
              </div>
            )}
            <div className="min-w-0 flex-1">
              <div className="flex items-center gap-1.5 min-w-0">
                <Text strong ellipsis className="text-xs max-w-[148px]" title={r.song.name}>
                  {r.song.name}
                </Text>
                <Tag
                  color="geekblue"
                  className="pisa-mono"
                  style={{ marginInlineEnd: 0 }}
                >
                  {r.song.source.toUpperCase()}
                </Tag>
              </div>
              <div className="text-xs pisa-text-secondary mt-0.5 truncate">
                {r.song.singer}
              </div>
              <div className="flex items-center gap-1.5 mt-0.5">
                <Tag color={statusConfig.color} style={{ marginInlineEnd: 0 }}>
                  {statusConfig.label}
                </Tag>
                <span className="pisa-mono pisa-text-tertiary">
                  {formatSeconds(r.position)} / {formatSeconds(r.song.duration)}
                </span>
              </div>
            </div>
          </div>
        );
      },
    },
    {
      title: "人数状态",
      key: "people",
      width: 210,
      render: (_, r) => (
        <div className="space-y-0.5">
          <div className="text-xs">
            <Badge status="processing" color="green" />
            <span
              className="pisa-mono font-semibold"
              style={{ color: "var(--pisa-page-success)" }}
            >
              {r.onlinePeople}
            </span>
            <span className="pisa-text-secondary"> 在线 / 入房 </span>
            <span className="pisa-mono font-semibold pisa-text-primary">
              {r.currentPeople}
            </span>
            <span className="pisa-text-tertiary"> / 上限 {r.maxPeople}</span>
          </div>
          <div className="pisa-mono pisa-text-tertiary">
            峰值 {r.peakPeople} 人 · 访客 {r.uniquePeople} 人
          </div>
        </div>
      ),
    },
    {
      title: "点歌权限",
      dataIndex: "memberOperation",
      key: "memberOperation",
      width: 96,
      align: "center",
      render: (memberOp: boolean) =>
        memberOp ? (
          <Tag color="cyan" style={{ marginInlineEnd: 0 }}>
            全员可控
          </Tag>
        ) : (
          <Tag color="purple" style={{ marginInlineEnd: 0 }}>
            仅房主
          </Tag>
        ),
    },
    {
      title: "创建 / 活跃时间",
      key: "time",
      width: 192,
      render: (_, r) => (
        <div className="pisa-mono leading-5">
          <div className="pisa-text-secondary">创建：{formatTimestamp(r.createdAt)}</div>
          <div className="pisa-text-tertiary">活跃：{formatTimestamp(r.updatedAt)}</div>
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 84,
      fixed: "right",
      align: "right",
      render: (_, r) => (
        <Space size={4}>
          <Tooltip title="查看房间详情">
            <Button
              type="link"
              size="small"
              aria-label="查看房间详情"
              icon={<EyeOutlined />}
              onClick={() => onViewDetail(r)}
            />
          </Tooltip>
          <Tooltip title="安全解散房间">
            <Button
              type="link"
              danger
              size="small"
              aria-label="安全解散房间"
              icon={<StopOutlined />}
              onClick={() => onDissolve(r)}
            />
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <>
      <div className="pisa-toolbar">
        <div className="pisa-toolbar-filters">
          <Input
            placeholder="搜索房号 / 房间名 / 房主"
            value={localKeyword}
            onChange={(e) => setLocalKeyword(e.target.value)}
            onPressEnter={handleSearch}
            prefix={<SearchOutlined className="pisa-text-tertiary" />}
            style={{ width: 256 }}
            allowClear
            onClear={handleReset}
          />
          <Button type="primary" onClick={handleSearch}>
            查询
          </Button>
          {keyword ? <Button onClick={handleReset}>重置</Button> : null}
        </div>

        <div className="pisa-toolbar-extra">
          <Tooltip title="开启后每 5 秒自动拉取最新在线房间与播放状态">
            <span className="text-xs pisa-text-secondary">
              <SyncOutlined spin={autoRefresh} className="mr-1.5" />
              自动刷新 (5s)
            </span>
          </Tooltip>
          <Switch size="small" checked={autoRefresh} onChange={onAutoRefreshChange} />
        </div>
      </div>

      <Table
        dataSource={items}
        columns={columns}
        rowKey="recordId"
        size="middle"
        bordered
        scroll={{ x: 1120 }}
        loading={loading}
        pagination={{
          current: Math.floor(offset / limit) + 1,
          pageSize: limit,
          total,
          showTotal: (t) => `共 ${t} 个在线房间`,
          onChange: (page) => onPageChange((page - 1) * limit),
          showSizeChanger: false,
        }}
      />
    </>
  );
}
