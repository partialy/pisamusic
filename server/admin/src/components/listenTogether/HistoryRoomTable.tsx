import { useEffect, useState } from "react";
import {
  Avatar,
  Button,
  DatePicker,
  Image,
  Input,
  Select,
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
  UserOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import type { AdminRoomHistoryListItem } from "../../api/listenTogetherAdmin";
import {
  formatDurationHuman,
  formatSeconds,
  formatTimestampFull,
} from "../../utils/date";

const { Text } = Typography;
const { RangePicker } = DatePicker;

type HistoryFilterPayload = {
  keyword?: string;
  endReason?: string;
  startFrom?: number;
  startTo?: number;
};

type Props = {
  items: AdminRoomHistoryListItem[];
  total: number;
  offset: number;
  limit: number;
  keyword: string;
  endReason: string;
  startFrom?: number;
  startTo?: number;
  loading: boolean;
  onFilterChange: (filter: HistoryFilterPayload) => void;
  onPageChange: (offset: number) => void;
  onViewDetail: (room: AdminRoomHistoryListItem) => void;
};

const END_REASON_MAP: Record<string, { label: string; color: string }> = {
  empty: { label: "全员离开", color: "default" },
  host_left: { label: "房主离开", color: "warning" },
  admin_dissolved: { label: "管理员安全解散", color: "error" },
  server_restart: { label: "服务重启回收", color: "blue" },
  timeout: { label: "超时自动归档", color: "volcano" },
};

export default function HistoryRoomTable({
  items,
  total,
  offset,
  limit,
  keyword,
  endReason,
  startFrom,
  startTo,
  loading,
  onFilterChange,
  onPageChange,
  onViewDetail,
}: Props) {
  const [localKeyword, setLocalKeyword] = useState(keyword);
  const [localEndReason, setLocalEndReason] = useState(endReason);
  const [dateRange, setDateRange] = useState<
    [dayjs.Dayjs, dayjs.Dayjs] | null
  >(() =>
    startFrom && startTo ? [dayjs(startFrom), dayjs(startTo)] : null,
  );

  useEffect(() => {
    setLocalKeyword(keyword);
    setLocalEndReason(endReason);
    setDateRange(
      startFrom && startTo ? [dayjs(startFrom), dayjs(startTo)] : null,
    );
  }, [endReason, keyword, startFrom, startTo]);

  const applyFilter = (overrides?: {
    keyword?: string;
    endReason?: string;
    range?: [dayjs.Dayjs, dayjs.Dayjs] | null;
  }) => {
    const nextKw =
      overrides?.keyword !== undefined ? overrides.keyword : localKeyword;
    const nextReason =
      overrides?.endReason !== undefined ? overrides.endReason : localEndReason;
    const nextRange =
      overrides?.range !== undefined ? overrides.range : dateRange;

    onFilterChange({
      keyword: nextKw.trim() || undefined,
      endReason: nextReason || undefined,
      startFrom: nextRange?.[0]?.valueOf(),
      startTo: nextRange?.[1]?.valueOf(),
    });
  };

  const handleReset = () => {
    setLocalKeyword("");
    setLocalEndReason("");
    setDateRange(null);
    onFilterChange({});
  };

  const hasCustomFilter = Boolean(keyword || endReason || startFrom || startTo);

  const columns: ColumnsType<AdminRoomHistoryListItem> = [
    {
      title: "房间记录",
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
          <div className="mt-0.5">
            <Text
              copyable={{ text: r.recordId }}
              className="pisa-mono pisa-text-tertiary"
            >
              {r.recordId.slice(0, 8)}…
            </Text>
          </div>
        </div>
      ),
    },
    {
      title: "房主",
      key: "host",
      width: 160,
      render: (_, r) => {
        const host = r.finalHost || r.initialHost;
        const displayName = host.nickname || host.username || "匿名";
        const changed =
          r.finalHost &&
          r.initialHost &&
          r.finalHost.userId !== r.initialHost.userId;
        return (
          <div className="flex items-center gap-2 min-w-0">
            <Avatar
              src={host.avatarUrl}
              icon={<UserOutlined />}
              size={34}
              className="shrink-0"
              style={{ border: "1px solid var(--pisa-page-line)" }}
            />
            <div className="min-w-0 flex-1">
              <div className="flex items-center gap-1">
                <span
                  className="font-medium text-xs pisa-text-primary truncate max-w-[76px]"
                  title={displayName}
                >
                  {displayName}
                </span>
                <Text
                  copyable={{
                    text: host.userId,
                    tooltips: ["复制房主 ID", "已复制"],
                  }}
                />
              </div>
              {changed ? (
                <Tag color="cyan" style={{ marginInlineEnd: 0, marginTop: 2 }}>
                  曾转让
                </Tag>
              ) : null}
            </div>
          </div>
        );
      },
    },
    {
      title: "结束时曲目",
      key: "song",
      minWidth: 230,
      render: (_, r) => {
        if (!r.lastSong) {
          return <span className="text-xs pisa-text-tertiary">无曲目记录</span>;
        }
        return (
          <div className="flex items-center gap-2.5 min-w-0">
            {r.lastSong.cover ? (
              <Image
                src={r.lastSong.cover.replace("{size}", "120")}
                width={40}
                height={40}
                className="rounded-md object-cover shrink-0"
                style={{ border: "1px solid var(--pisa-page-line)" }}
                fallback="/static/account-avatars/default.jpg"
              />
            ) : (
              <div
                className="w-10 h-10 rounded-md flex items-center justify-center shrink-0"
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
                <Text
                  strong
                  ellipsis
                  className="text-xs max-w-[138px]"
                  title={r.lastSong.name}
                >
                  {r.lastSong.name}
                </Text>
                <Tag
                  color="geekblue"
                  className="pisa-mono"
                  style={{ marginInlineEnd: 0 }}
                >
                  {r.lastSong.source.toUpperCase()}
                </Tag>
              </div>
              <div className="text-xs pisa-text-secondary mt-0.5 truncate">
                {r.lastSong.singer}
              </div>
              <div className="pisa-mono pisa-text-tertiary mt-0.5">
                {formatSeconds(r.finalPosition)} /{" "}
                {formatSeconds(r.lastSong.duration)}
              </div>
            </div>
          </div>
        );
      },
    },
    {
      title: "统计指标",
      key: "stats",
      width: 176,
      render: (_, r) => (
        <div className="text-xs leading-5 pisa-text-secondary">
          <div>
            峰值：<span className="pisa-mono font-semibold pisa-text-primary">{r.peakPeople}</span> 人
          </div>
          <div>
            累计入房：<span className="pisa-mono font-semibold pisa-text-primary">{r.totalJoinCount}</span> 人次
          </div>
          <div>
            独立访客：<span className="pisa-mono font-semibold pisa-text-primary">{r.uniquePeople}</span> 人
          </div>
        </div>
      ),
    },
    {
      title: "结束原因",
      key: "endReason",
      width: 156,
      render: (_, r) => {
        if (!r.endReason) return <Tag style={{ marginInlineEnd: 0 }}>活跃中</Tag>;
        const conf = END_REASON_MAP[r.endReason] ?? {
          label: r.endReason,
          color: "default",
        };
        return (
          <div className="space-y-0.5">
            <Tag color={conf.color} style={{ marginInlineEnd: 0 }}>
              {conf.label}
            </Tag>
            {r.endedByAdmin ? (
              <div className="text-xs pisa-text-tertiary truncate">
                操作人：{r.endedByAdmin}
              </div>
            ) : null}
          </div>
        );
      },
    },
    {
      title: "持续与结束时间",
      key: "time",
      width: 192,
      render: (_, r) => (
        <div className="space-y-1">
          <div className="text-xs">
            <span className="pisa-text-tertiary">持续：</span>
            <Tag color="blue" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
              {formatDurationHuman(r.durationMs)}
            </Tag>
          </div>
          <div className="pisa-mono pisa-text-tertiary">
            结束：{r.endedAt ? formatTimestampFull(r.endedAt) : "-"}
          </div>
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 72,
      fixed: "right",
      align: "right",
      render: (_, r) => (
        <Tooltip title="查看历史房间详情">
          <Button
            type="link"
            size="small"
            aria-label="查看历史房间详情"
            icon={<EyeOutlined />}
            onClick={() => onViewDetail(r)}
          />
        </Tooltip>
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
            onPressEnter={() => applyFilter()}
            prefix={<SearchOutlined className="pisa-text-tertiary" />}
            style={{ width: 224 }}
            allowClear
            onClear={() => {
              setLocalKeyword("");
              applyFilter({ keyword: "" });
            }}
          />
          <Select
            aria-label="结束原因筛选"
            placeholder="全部结束原因"
            value={localEndReason || undefined}
            onChange={(val) => {
              const next = val ?? "";
              setLocalEndReason(next);
              applyFilter({ endReason: next });
            }}
            style={{ width: 148 }}
            allowClear
            options={[
              { label: "全员离开", value: "empty" },
              { label: "房主离开", value: "host_left" },
              { label: "管理员安全解散", value: "admin_dissolved" },
              { label: "服务重启回收", value: "server_restart" },
              { label: "超时自动归档", value: "timeout" },
            ]}
          />
          <RangePicker
            value={dateRange}
            onChange={(dates) => {
              const nextRange =
                dates && dates[0] && dates[1]
                  ? ([dates[0], dates[1]] as [dayjs.Dayjs, dayjs.Dayjs])
                  : null;
              setDateRange(nextRange);
              applyFilter({ range: nextRange });
            }}
            showTime
            placeholder={["创建起始时间", "创建截止时间"]}
          />
          <Button type="primary" onClick={() => applyFilter()}>
            查询
          </Button>
          {hasCustomFilter ? (
            <Button onClick={handleReset}>重置</Button>
          ) : null}
        </div>
      </div>

      <Table
        dataSource={items}
        columns={columns}
        rowKey="recordId"
        size="middle"
        bordered
        scroll={{ x: 1160 }}
        loading={loading}
        pagination={{
          current: Math.floor(offset / limit) + 1,
          pageSize: limit,
          total,
          showTotal: (t) => `共 ${t} 条历史记录`,
          onChange: (page) => onPageChange((page - 1) * limit),
          showSizeChanger: false,
        }}
      />
    </>
  );
}
