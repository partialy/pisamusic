import { useEffect, useState } from "react";
import {
  Avatar,
  Badge,
  Button,
  Col,
  Descriptions,
  Empty,
  Image,
  Modal,
  Row,
  Skeleton,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CustomerServiceOutlined,
  SoundOutlined,
  UserOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import {
  fetchAdminOnlineRoomDetail,
  fetchAdminRoomHistoryDetail,
  type AdminOnlineRoomDetail,
  type AdminOnlineRoomMember,
  type AdminRoomHistoryDetail,
  type AdminRoomMemberHistoryItem,
} from "../../api/listenTogetherAdmin";
import {
  formatDurationHuman,
  formatSeconds,
  formatTimestamp,
  formatTimestampFull,
} from "../../utils/date";

const { Text } = Typography;

type Props = {
  open: boolean;
  type: "online" | "history" | null;
  recordId: string | null;
  onClose: () => void;
};

const PLAYBACK_STATUS_MAP: Record<string, { label: string; color: string }> = {
  playing: { label: "播放中", color: "success" },
  paused: { label: "暂停中", color: "warning" },
  ended: { label: "已放完", color: "default" },
};

const LEAVE_REASON_MAP: Record<string, { label: string; color: string }> = {
  left: { label: "主动退出", color: "blue" },
  offline_timeout: { label: "掉线超时退出", color: "warning" },
  kicked: { label: "被房主踢出", color: "error" },
  room_closed: { label: "房间正常结束", color: "default" },
  admin_dissolved: { label: "管理员解散", color: "magenta" },
  replace_existing: { label: "换房退出", color: "purple" },
};

const END_REASON_MAP: Record<string, { label: string; color: string }> = {
  empty: { label: "全员离开自动结束", color: "default" },
  host_left: { label: "房主离开解散", color: "warning" },
  admin_dissolved: { label: "管理员安全解散", color: "error" },
  server_restart: { label: "服务端重启回收", color: "blue" },
  timeout: { label: "超时结束", color: "volcano" },
};

export default function RoomDetailModal({
  open,
  type,
  recordId,
  onClose,
}: Props) {
  const [loading, setLoading] = useState(false);
  const [onlineDetail, setOnlineDetail] =
    useState<AdminOnlineRoomDetail | null>(null);
  const [historyDetail, setHistoryDetail] =
    useState<AdminRoomHistoryDetail | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    if (!open || !recordId || !type) {
      setOnlineDetail(null);
      setHistoryDetail(null);
      setErrorMsg(null);
      return;
    }

    let isMounted = true;
    setLoading(true);
    setErrorMsg(null);

    const loadData = async () => {
      try {
        if (type === "online") {
          const data = await fetchAdminOnlineRoomDetail(recordId);
          if (isMounted) setOnlineDetail(data);
        } else {
          const data = await fetchAdminRoomHistoryDetail(recordId);
          if (isMounted) setHistoryDetail(data);
        }
      } catch (err) {
        if (isMounted) {
          setErrorMsg(err instanceof Error ? err.message : "获取房间详情失败");
        }
      } finally {
        if (isMounted) setLoading(false);
      }
    };

    void loadData();

    return () => {
      isMounted = false;
    };
  }, [open, type, recordId]);

  const isOnline = type === "online" && onlineDetail != null;
  const isHistory = type === "history" && historyDetail != null;

  const onlineMemberColumns: ColumnsType<AdminOnlineRoomMember> = [
    {
      title: "成员",
      key: "user",
      render: (_, m) => (
        <div className="flex items-center gap-2 min-w-0">
          <Avatar
            src={m.avatarUrl}
            icon={<UserOutlined />}
            size="small"
            className="shrink-0"
          />
          <div className="min-w-0">
            <div className="font-medium pisa-text-primary truncate">
              {m.nickname || m.username || "匿名"}
            </div>
            <span className="pisa-mono pisa-text-tertiary">{m.userId}</span>
          </div>
        </div>
      ),
    },
    {
      title: "身份",
      dataIndex: "role",
      key: "role",
      width: 88,
      align: "center",
      render: (role: string) =>
        role === "host" ? (
          <Tag color="gold" style={{ marginInlineEnd: 0 }}>
            房主
          </Tag>
        ) : (
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>
            成员
          </Tag>
        ),
    },
    {
      title: "在线状态",
      dataIndex: "online",
      key: "online",
      width: 136,
      align: "center",
      render: (online: boolean) =>
        online ? (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>
            在线
          </Tag>
        ) : (
          <Tooltip title="用户断开连接，保留 30 秒重连宽限期">
            <Tag style={{ marginInlineEnd: 0 }}>离线保留</Tag>
          </Tooltip>
        ),
    },
    {
      title: "入房时间",
      dataIndex: "joinedAt",
      key: "joinedAt",
      width: 156,
      render: (t: number) => (
        <span className="pisa-mono pisa-text-secondary">{formatTimestamp(t)}</span>
      ),
    },
    {
      title: "最近活跃",
      dataIndex: "lastSeenAt",
      key: "lastSeenAt",
      width: 156,
      render: (t: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatTimestamp(t)}</span>
      ),
    },
  ];

  const historyMemberColumns: ColumnsType<AdminRoomMemberHistoryItem> = [
    {
      title: "参与成员",
      key: "user",
      render: (_, m) => (
        <div className="flex items-center gap-2 min-w-0">
          <Avatar
            src={m.avatarUrl}
            icon={<UserOutlined />}
            size="small"
            className="shrink-0"
          />
          <div className="min-w-0">
            <div className="font-medium pisa-text-primary truncate">
              {m.nickname || m.username || "匿名"}
            </div>
            <span className="pisa-mono pisa-text-tertiary">{m.userId}</span>
          </div>
        </div>
      ),
    },
    {
      title: "身份",
      dataIndex: "role",
      key: "role",
      width: 80,
      align: "center",
      render: (role: string) =>
        role === "host" ? (
          <Tag color="gold" style={{ marginInlineEnd: 0 }}>
            房主
          </Tag>
        ) : (
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>
            成员
          </Tag>
        ),
    },
    {
      title: "入房时间",
      dataIndex: "joinedAt",
      key: "joinedAt",
      width: 168,
      render: (t: number) => (
        <span className="pisa-mono pisa-text-secondary">
          {formatTimestampFull(t)}
        </span>
      ),
    },
    {
      title: "离房时间",
      dataIndex: "leftAt",
      key: "leftAt",
      width: 168,
      render: (t: number | null) =>
        t ? (
          <span className="pisa-mono pisa-text-tertiary">
            {formatTimestampFull(t)}
          </span>
        ) : (
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>
            在房至结束
          </Tag>
        ),
    },
    {
      title: "停留时长",
      dataIndex: "durationSeconds",
      key: "durationSeconds",
      width: 112,
      render: (s: number) => (
        <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
          {formatDurationHuman(s * 1000)}
        </Tag>
      ),
    },
    {
      title: "离开原因",
      dataIndex: "leaveReason",
      key: "leaveReason",
      width: 132,
      render: (reason: string | null) => {
        if (!reason) return <span className="pisa-text-tertiary">-</span>;
        const conf = LEAVE_REASON_MAP[reason] ?? {
          label: reason,
          color: "default",
        };
        return (
          <Tag color={conf.color} style={{ marginInlineEnd: 0 }}>
            {conf.label}
          </Tag>
        );
      },
    },
  ];

  return (
    <Modal
      centered
      title={
        <ModalTitle
          icon={
            <CustomerServiceOutlined
              style={{ color: "var(--pisa-shell-accent, #1677ff)" }}
            />
          }
          title={
            type === "online"
              ? "在线房间实时状态与信令详情"
              : "房间生命周期历史与流水详情"
          }
          idText={recordId ?? undefined}
        />
      }
      open={open}
      onCancel={onClose}
      footer={[
        <Button key="close" type="primary" onClick={onClose}>
          关闭
        </Button>,
      ]}
      width={MODAL_WIDTH.xl}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        {loading ? (
          <Skeleton active paragraph={{ rows: 10 }} />
        ) : errorMsg ? (
          <Empty description={errorMsg} className="my-10" />
        ) : isOnline && onlineDetail ? (
          <>
            <Descriptions bordered size="small" column={{ xs: 1, sm: 2, md: 3 }}>
              <Descriptions.Item label="房间名称" span={2}>
                <Text strong>{onlineDetail.roomName}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="房间号">
                <Text copyable={{ text: onlineDetail.roomId }} className="pisa-mono">
                  {onlineDetail.roomId}
                </Text>
              </Descriptions.Item>

              <Descriptions.Item label="房主用户" span={2}>
                <div className="flex items-center gap-2 flex-wrap">
                  <Avatar
                    src={onlineDetail.host.avatarUrl}
                    icon={<UserOutlined />}
                    size="small"
                    className="shrink-0"
                  />
                  <span>
                    {onlineDetail.host.nickname ||
                      onlineDetail.host.username ||
                      "未知"}
                  </span>
                  <Text
                    type="secondary"
                    copyable={{ text: onlineDetail.host.userId }}
                    className="pisa-mono"
                  >
                    {onlineDetail.host.userId}
                  </Text>
                </div>
              </Descriptions.Item>
              <Descriptions.Item label="房间人数">
                <Badge status="processing" color="green" />
                <span className="pisa-mono">
                  在线 <b>{onlineDetail.onlinePeople}</b> / 入房{" "}
                  <b>{onlineDetail.currentPeople}</b> / 上限{" "}
                  {onlineDetail.maxPeople} 人
                </span>
              </Descriptions.Item>

              <Descriptions.Item label="切歌点歌权限">
                {onlineDetail.memberOperation ? (
                  <Tag color="cyan" style={{ marginInlineEnd: 0 }}>
                    允许所有成员控制
                  </Tag>
                ) : (
                  <Tag color="purple" style={{ marginInlineEnd: 0 }}>
                    仅房主可控制
                  </Tag>
                )}
              </Descriptions.Item>
              <Descriptions.Item label="创建时间">
                <span className="pisa-mono">
                  {formatTimestamp(onlineDetail.createdAt)}
                </span>
              </Descriptions.Item>
              <Descriptions.Item label="最近心跳 / 操作">
                <span className="pisa-mono">
                  {formatTimestamp(onlineDetail.updatedAt)}
                </span>
              </Descriptions.Item>

              <Descriptions.Item label="累计统计" span={3}>
                <Space size="large" wrap>
                  <span>
                    历史峰值：<b className="pisa-mono">{onlineDetail.peakPeople}</b> 人
                  </span>
                  <span>
                    累计进房：<b className="pisa-mono">{onlineDetail.totalJoinCount}</b> 人次
                  </span>
                  <span>
                    独立访客：<b className="pisa-mono">{onlineDetail.uniquePeople}</b> 人
                  </span>
                  <span>
                    协议版本：<span className="pisa-mono">v{onlineDetail.version}</span>
                  </span>
                </Space>
              </Descriptions.Item>
            </Descriptions>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h4 className="pisa-panel-title">当前播放曲目</h4>
              </div>
              <div className="pisa-panel-body">
                {onlineDetail.song ? (
                  <Row align="middle" gutter={16}>
                    <Col>
                      {onlineDetail.song.cover ? (
                        <Image
                          src={onlineDetail.song.cover.replace("{size}", "120")}
                          width={52}
                          height={52}
                          className="rounded-md object-cover shrink-0"
                          style={{ border: "1px solid var(--pisa-page-line)" }}
                          fallback="/static/account-avatars/default.jpg"
                        />
                      ) : (
                        <div
                          className="w-[52px] h-[52px] rounded-md flex items-center justify-center"
                          style={{
                            background: "var(--pisa-page-subtle)",
                            border: "1px solid var(--pisa-page-line)",
                          }}
                        >
                          <SoundOutlined className="text-lg pisa-text-tertiary" />
                        </div>
                      )}
                    </Col>
                    <Col flex="auto">
                      <div className="flex flex-wrap items-center gap-2">
                        <Text strong className="text-sm">
                          {onlineDetail.song.name}
                        </Text>
                        <Tag
                          color="geekblue"
                          className="pisa-mono"
                          style={{ marginInlineEnd: 0 }}
                        >
                          {onlineDetail.song.source.toUpperCase()}
                        </Tag>
                        {PLAYBACK_STATUS_MAP[onlineDetail.playbackStatus] ? (
                          <Tag
                            color={
                              PLAYBACK_STATUS_MAP[onlineDetail.playbackStatus]
                                .color
                            }
                            style={{ marginInlineEnd: 0 }}
                          >
                            {
                              PLAYBACK_STATUS_MAP[onlineDetail.playbackStatus]
                                .label
                            }
                          </Tag>
                        ) : null}
                      </div>
                      <div className="pisa-text-secondary mt-1 text-xs">
                        歌手：{onlineDetail.song.singer} · 专辑：
                        {onlineDetail.song.album || "-"}
                      </div>
                      <div className="pisa-mono pisa-text-tertiary mt-0.5">
                        进度：{formatSeconds(onlineDetail.position)} /{" "}
                        {formatSeconds(onlineDetail.song.duration)}
                      </div>
                    </Col>
                  </Row>
                ) : (
                  <Empty
                    image={Empty.PRESENTED_IMAGE_SIMPLE}
                    description="当前未点播歌曲"
                    className="!my-2"
                  />
                )}
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h4 className="pisa-panel-title">房间内成员列表</h4>
                <span className="text-xs pisa-text-tertiary">
                  共 {onlineDetail.members.length} 人
                </span>
              </div>
              <div className="pisa-panel-body">
                <Table
                  dataSource={onlineDetail.members}
                  columns={onlineMemberColumns}
                  rowKey="userId"
                  size="small"
                  pagination={false}
                  bordered
                  scroll={{ x: 680 }}
                />
              </div>
            </section>
          </>
        ) : isHistory && historyDetail ? (
          <>
            <Descriptions bordered size="small" column={{ xs: 1, sm: 2, md: 3 }}>
              <Descriptions.Item label="房间名称" span={2}>
                <Text strong>{historyDetail.roomName}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="房间号">
                <Text copyable={{ text: historyDetail.roomId }} className="pisa-mono">
                  {historyDetail.roomId}
                </Text>
              </Descriptions.Item>

              <Descriptions.Item label="初始房主">
                <div className="flex items-center gap-1.5">
                  <Avatar
                    src={historyDetail.initialHost.avatarUrl}
                    icon={<UserOutlined />}
                    size="small"
                  />
                  <span>
                    {historyDetail.initialHost.nickname ||
                      historyDetail.initialHost.username ||
                      "未知"}
                  </span>
                </div>
              </Descriptions.Item>
              <Descriptions.Item label="最终房主">
                <div className="flex items-center gap-1.5">
                  <Avatar
                    src={historyDetail.finalHost.avatarUrl}
                    icon={<UserOutlined />}
                    size="small"
                  />
                  <span>
                    {historyDetail.finalHost.nickname ||
                      historyDetail.finalHost.username ||
                      "未知"}
                  </span>
                </div>
              </Descriptions.Item>
              <Descriptions.Item label="生命周期状态">
                <Tag style={{ marginInlineEnd: 0 }}>已结束归档</Tag>
              </Descriptions.Item>

              <Descriptions.Item label="创建时间">
                <span className="pisa-mono">
                  {formatTimestampFull(historyDetail.createdAt)}
                </span>
              </Descriptions.Item>
              <Descriptions.Item label="结束时间">
                <span className="pisa-mono">
                  {formatTimestampFull(historyDetail.endedAt)}
                </span>
              </Descriptions.Item>
              <Descriptions.Item label="房间持续时长">
                <Tag
                  color="blue"
                  className="pisa-mono"
                  style={{ marginInlineEnd: 0 }}
                >
                  {formatDurationHuman(historyDetail.durationMs)}
                </Tag>
              </Descriptions.Item>

              <Descriptions.Item label="结束原因" span={2}>
                {historyDetail.endReason &&
                END_REASON_MAP[historyDetail.endReason] ? (
                  <Tag
                    color={END_REASON_MAP[historyDetail.endReason].color}
                    style={{ marginInlineEnd: 0 }}
                  >
                    {END_REASON_MAP[historyDetail.endReason].label}
                  </Tag>
                ) : (
                  <Tag style={{ marginInlineEnd: 0 }}>-</Tag>
                )}
                {historyDetail.endedByAdmin ? (
                  <Text type="secondary" className="ml-2 text-xs">
                    操作管理员：{historyDetail.endedByAdmin}
                  </Text>
                ) : null}
              </Descriptions.Item>
              <Descriptions.Item label="人数上限">
                <span className="pisa-mono">{historyDetail.maxPeople} 人</span>
              </Descriptions.Item>

              <Descriptions.Item label="生命周期统计" span={3}>
                <Space size="large" wrap>
                  <span>
                    历史最高峰值：<b className="pisa-mono">{historyDetail.peakPeople}</b> 人
                  </span>
                  <span>
                    累计进房人次：<b className="pisa-mono">{historyDetail.totalJoinCount}</b> 人次
                  </span>
                  <span>
                    独立参与人数：<b className="pisa-mono">{historyDetail.uniquePeople}</b> 人
                  </span>
                  <span>
                    结束时留存人数：<b className="pisa-mono">{historyDetail.finalPeople}</b> 人
                  </span>
                </Space>
              </Descriptions.Item>
            </Descriptions>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h4 className="pisa-panel-title">结束时播放曲目</h4>
              </div>
              <div className="pisa-panel-body">
                {historyDetail.lastSong ? (
                  <Row align="middle" gutter={16}>
                    <Col>
                      {historyDetail.lastSong.cover ? (
                        <Image
                          src={historyDetail.lastSong.cover.replace(
                            "{size}",
                            "120",
                          )}
                          width={52}
                          height={52}
                          className="rounded-md object-cover shrink-0"
                          style={{ border: "1px solid var(--pisa-page-line)" }}
                          fallback="/static/account-avatars/default.jpg"
                        />
                      ) : (
                        <div
                          className="w-[52px] h-[52px] rounded-md flex items-center justify-center"
                          style={{
                            background: "var(--pisa-page-subtle)",
                            border: "1px solid var(--pisa-page-line)",
                          }}
                        >
                          <SoundOutlined className="text-lg pisa-text-tertiary" />
                        </div>
                      )}
                    </Col>
                    <Col flex="auto">
                      <div className="flex flex-wrap items-center gap-2">
                        <Text strong className="text-sm">
                          {historyDetail.lastSong.name}
                        </Text>
                        <Tag
                          color="geekblue"
                          className="pisa-mono"
                          style={{ marginInlineEnd: 0 }}
                        >
                          {historyDetail.lastSong.source.toUpperCase()}
                        </Tag>
                        {PLAYBACK_STATUS_MAP[
                          historyDetail.finalPlaybackStatus
                        ] ? (
                          <Tag
                            color={
                              PLAYBACK_STATUS_MAP[
                                historyDetail.finalPlaybackStatus
                              ].color
                            }
                            style={{ marginInlineEnd: 0 }}
                          >
                            {
                              PLAYBACK_STATUS_MAP[
                                historyDetail.finalPlaybackStatus
                              ].label
                            }
                          </Tag>
                        ) : null}
                      </div>
                      <div className="pisa-text-secondary mt-1 text-xs">
                        歌手：{historyDetail.lastSong.singer} · 专辑：
                        {historyDetail.lastSong.album || "-"}
                      </div>
                      <div className="pisa-mono pisa-text-tertiary mt-0.5">
                        播放进度：{formatSeconds(historyDetail.finalPosition)} /{" "}
                        {formatSeconds(historyDetail.lastSong.duration)}
                      </div>
                    </Col>
                  </Row>
                ) : (
                  <Empty
                    image={Empty.PRESENTED_IMAGE_SIMPLE}
                    description="无播放曲目记录"
                    className="!my-2"
                  />
                )}
              </div>
            </section>

            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h4 className="pisa-panel-title">成员参与流水分段</h4>
                <span className="text-xs pisa-text-tertiary">
                  共 {historyDetail.members.length} 条记录
                </span>
              </div>
              <div className="pisa-panel-body">
                <Table
                  dataSource={historyDetail.members}
                  columns={historyMemberColumns}
                  rowKey="id"
                  size="small"
                  pagination={{ pageSize: 10, size: "small" }}
                  bordered
                  scroll={{ x: 760 }}
                />
              </div>
            </section>
          </>
        ) : null}
      </div>
    </Modal>
  );
}
