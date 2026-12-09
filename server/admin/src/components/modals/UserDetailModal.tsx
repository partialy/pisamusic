import UserDeviceAuditPanel from "../user/UserDeviceAuditPanel";
import { useState } from "react";
import UserDeviceRelationsPanel from "../user/UserDeviceRelationsPanel";
import {
  Avatar,
  Button,
  Descriptions,
  Modal,
  Segmented,
  Space,
  Table,
  Tabs,
  Tag,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { UserOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  AdminUserDetail,
  AdminDirectMessagePage,
  AdminUserDetailTab,
  AdminUserLibraryItem,
  AdminUserLibraryPage,
  AdminUserLibraryStatus,
  AdminUserSyncLogFilter,
  AdminUserSyncLogsPage,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";
import UserDirectMessagesPanel from "../user/UserDirectMessagesPanel";
import UserSyncLogsPanel from "../user/UserSyncLogsPanel";

const { Text } = Typography;

type Props = {
  user: AdminUserDetail;
  activeKind: AdminUserDetailTab;
  libraryStatus: AdminUserLibraryStatus;
  playlistIdFilter?: string;
  libraryPage: AdminUserLibraryPage;
  libraryLoading: boolean;
  syncLogsPage: AdminUserSyncLogsPage;
  syncLogsLoading: boolean;
  syncLogsFilter: AdminUserSyncLogFilter;
  messagesPage: AdminDirectMessagePage;
  messagesLoading: boolean;
  themeColor: string;
  onKindChange: (kind: AdminUserDetailTab) => void;
  onLibraryStatusChange: (status: AdminUserLibraryStatus) => void;
  onInspectPlaylistTracks: (playlistId: string) => void;
  onClearPlaylistFilter: () => void;
  onSyncLogsFilterChange: (next: AdminUserSyncLogFilter) => void;
  onRefreshSyncLogs: () => void;
  onPageChange: (offset: number) => void;
  onDeleteMessage: (id: string) => void;
  onClose: () => void;
};

function sourceText(source: string): string {
  if (source === "kg") return "酷狗";
  if (source === "wy") return "网易";
  if (source === "kw") return "酷我";
  if (source === "cloud") return "云盘";
  if (source === "local") return "本地";
  return source || "-";
}

function formatDuration(ms?: number | null): string {
  if (!ms || ms <= 0) return "0 秒";
  const totalSeconds = Math.floor(ms / 1000);
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  if (hours > 0) {
    return `${hours} 小时 ${minutes} 分`;
  }
  if (minutes > 0) {
    return `${minutes} 分 ${seconds} 秒`;
  }
  return `${seconds} 秒`;
}

export default function UserDetailModal({
  user,
  activeKind,
  libraryStatus,
  playlistIdFilter,
  libraryPage,
  libraryLoading,
  syncLogsPage,
  syncLogsLoading,
  syncLogsFilter,
  messagesPage,
  messagesLoading,
  onKindChange,
  onLibraryStatusChange,
  onInspectPlaylistTracks,
  onClearPlaylistFilter,
  onSyncLogsFilterChange,
  onRefreshSyncLogs,
  onPageChange,
  onDeleteMessage,
  onClose,
}: Props) {
  const [deviceTab,setDeviceTab]=useState<"devices"|"related-users"|"auth-logs"|null>(null);
  const isVip = Boolean(
    user.vip ||
      (user.vipEnabled && user.vipExpiresAt && user.vipExpiresAt > Date.now())
  );

  const libraryColumns: ColumnsType<AdminUserLibraryItem> = activeKind === "listeningHistory"
    ? [
        {
          title: "歌曲名称",
          dataIndex: "name",
          key: "name",
          ellipsis: true,
          render: (name: string) => (
            <Text strong className="text-slate-800">
              {name || "-"}
            </Text>
          ),
        },
        {
          title: "歌手 / 专辑",
          dataIndex: "subtitle",
          key: "subtitle",
          ellipsis: true,
          render: (sub: string) => <span className="text-slate-600 text-xs">{sub || "-"}</span>,
        },
        {
          title: "来源",
          dataIndex: "source",
          key: "source",
          width: 80,
          align: "center",
          render: (source: string) => <Tag color="blue">{sourceText(source)}</Tag>,
        },
        {
          title: "累计收听",
          key: "listened",
          width: 130,
          render: (_, item) => (
            <Text className="text-xs text-slate-700 font-mono">
              {formatDuration(item.listenedMs)}
            </Text>
          ),
        },
        {
          title: "播放次数",
          key: "playCounts",
          width: 170,
          render: (_, item) => (
            <Space size={4}>
              <Tag color="cyan">播放 {item.playCount ?? 0}</Tag>
              <Tag color="green">完播 {item.completedCount ?? 0}</Tag>
            </Space>
          ),
        },
        {
          title: "最近收听",
          dataIndex: "lastListenedAt",
          key: "lastListenedAt",
          width: 160,
          render: (ts: number | undefined) => (
            <Text type="secondary" className="text-xs">
              {ts ? formatTimestamp(ts) : "-"}
            </Text>
          ),
        },
      ]
    : [
        {
          title: "名称",
          dataIndex: "name",
          key: "name",
          ellipsis: true,
          render: (name: string, item) => (
            <Space size={6}>
              <Text strong className={item.deleted ? "text-slate-400 line-through" : "text-slate-800"}>
                {name || "-"}
              </Text>
              {item.deleted ? <Tag color="red">墓碑</Tag> : null}
            </Space>
          ),
        },
        {
          title: "来源",
          dataIndex: "source",
          key: "source",
          width: 78,
          align: "center",
          render: (source: string) => <Tag color="blue">{sourceText(source)}</Tag>,
        },
        {
          title: "ID / 键值",
          key: "idKey",
          width: 175,
          ellipsis: true,
          render: (_, item) => (
            <Text copyable={{ text: item.itemKey }} className="font-mono text-xs text-slate-600">
              {item.itemId || item.itemKey}
            </Text>
          ),
        },
        {
          title: activeKind === "favoriteSongs" || activeKind === "playlistTracks" ? "歌手 / 专辑" : "描述 / 标签",
          dataIndex: "subtitle",
          key: "subtitle",
          ellipsis: true,
          render: (sub: string, item) => (
            <span className="text-slate-600 text-xs">
              {activeKind === "playlistTracks" && item.sortOrder != null ? `#${item.sortOrder} · ` : ""}
              {sub || "-"}
            </span>
          ),
        },
        {
          title: "版本 / 设备",
          key: "syncMeta",
          width: 145,
          ellipsis: true,
          render: (_, item) => (
            <div className="min-w-0">
              <Tag color="cyan" className="mr-1">v{item.serverVersion ?? "-"}</Tag>
              <div className="font-mono text-[11px] text-slate-400 truncate">{item.lastDeviceId || "-"}</div>
            </div>
          ),
        },
        {
          title: "更新时间",
          dataIndex: "serverUpdatedAt",
          key: "serverUpdatedAt",
          width: 155,
          render: (ts: number) => (
            <Text type="secondary" className="text-xs">
              {formatTimestamp(ts)}
            </Text>
          ),
        },
        ...(activeKind === "userPlaylists"
          ? [
              {
                title: "操作",
                key: "playlistAction",
                width: 86,
                align: "center" as const,
                render: (_: unknown, item: AdminUserLibraryItem) => (
                  <Button
                    type="link"
                    size="small"
                    onClick={() => onInspectPlaylistTracks(item.itemId)}
                  >
                    查看曲目
                  </Button>
                ),
              },
            ]
          : []),
      ];

  const isSyncEntityTab = activeKind === "favoriteSongs" || activeKind === "favoritePlaylists" || activeKind === "userPlaylists" || activeKind === "playlistTracks";

  const tabItems = [
    {
      key: "favoriteSongs",
      label: `收藏歌曲 (${user.stats.favoriteSongs})`,
    },
    {
      key: "favoritePlaylists",
      label: `收藏歌单 (${user.stats.favoritePlaylists})`,
    },
    {
      key: "userPlaylists",
      label: `自建歌单 (${user.stats.userPlaylists})`,
    },
    {
      key: "playlistTracks",
      label: "歌单曲目",
    },
    {
      key: "syncLogs",
      label: "同步日志",
    },
    {
      key: "listeningHistory",
      label: `听歌历史 (${user.stats.listeningTracks ?? 0})`,
    },
    {
      key: "messages",
      label: "留言记录",
    },
    { key:"devices",label:"关联设备" },
    { key:"related-users",label:"同设备账户" },
    { key:"auth-logs",label:"认证日志" },
  ];

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={
            <Avatar
              size={36}
              src={user.avatarUrl || user.avatar}
              icon={<UserOutlined />}
              className="border border-slate-200 shadow-sm"
            />
          }
          title={user.nickname?.trim() || user.username}
          idText={user.id}
        />
      }
      width={MODAL_WIDTH.xl}
      onCancel={onClose}
      footer={[
        <Button key="close" type="primary" onClick={onClose}>
          关闭
        </Button>,
      ]}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <Descriptions
          bordered
          size="small"
          column={{ xxl: 4, xl: 4, lg: 2, md: 2, sm: 1, xs: 1 }}
          className="bg-slate-50/50 rounded-xl overflow-hidden"
        >
          <Descriptions.Item label="昵称">{user.nickname?.trim() || user.username || "-"}</Descriptions.Item>
          <Descriptions.Item label="登录名">{user.username || "-"}</Descriptions.Item>
          <Descriptions.Item label="邮箱">{user.email || "-"}</Descriptions.Item>
          <Descriptions.Item label="同步版本">
            <Space size={4}>
              <Tag color="cyan">v{user.syncVersion}</Tag>
              <Tag color="default">日志下限 v{user.syncLogFloor ?? 0}</Tag>
            </Space>
          </Descriptions.Item>
          <Descriptions.Item label="VIP 状态">
            {isVip ? (
              <Tag color="gold">
                VIP (至 {formatTimestamp(user.vipExpiresAt)})
              </Tag>
            ) : (
              <Tag color="default">未开通</Tag>
            )}
          </Descriptions.Item>
          <Descriptions.Item label="注册时间">
            {formatTimestamp(user.createdAt)}
          </Descriptions.Item>
          <Descriptions.Item label="最后登录">
            {user.lastLoginAt ? formatTimestamp(user.lastLoginAt) : "-"}
          </Descriptions.Item>
          <Descriptions.Item label="资料更新">
            {formatTimestamp(user.updatedAt)}
          </Descriptions.Item>
          <Descriptions.Item label="累计听歌">
            <span className="font-mono text-slate-700">
              {formatDuration(user.stats.listeningTotalMs)}
            </span>
            <span className="text-slate-400 text-xs ml-1">
              ({user.stats.listeningTracks ?? 0} 首)
            </span>
          </Descriptions.Item>
        </Descriptions>

        <div className="rounded-xl border border-slate-200/80 bg-white p-4">
          <Tabs
            activeKey={deviceTab??activeKind}
            onChange={(key) => { if(key==="devices"||key==="related-users"||key==="auth-logs") setDeviceTab(key); else {setDeviceTab(null);onKindChange(key as AdminUserDetailTab);} }}
            items={tabItems}
          />
          {!deviceTab && isSyncEntityTab && (
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
              <Segmented
                value={libraryStatus}
                onChange={(val) => onLibraryStatusChange(val as AdminUserLibraryStatus)}
                options={[
                  { label: "仅存活", value: "active" },
                  { label: "仅墓碑", value: "deleted" },
                  { label: "全部", value: "all" },
                ]}
              />
              {activeKind === "playlistTracks" && playlistIdFilter ? (
                <Tag closable onClose={onClearPlaylistFilter} color="purple">
                  歌单过滤: {playlistIdFilter}
                </Tag>
              ) : null}
            </div>
          )}
          {deviceTab === "auth-logs" ? (
            <UserDeviceAuditPanel key={user.id} path={"/api/admin/users/"+encodeURIComponent(user.id)+"/auth-logs"}/>
          ) : deviceTab ? (
            <UserDeviceRelationsPanel key={user.id+":"+deviceTab} path={"/api/admin/users/"+encodeURIComponent(user.id)+"/"+deviceTab} mode={deviceTab==="devices"?"devices":"related"}/>
          ) : activeKind === "messages" ? (
            <UserDirectMessagesPanel
              page={messagesPage}
              loading={messagesLoading}
              onPageChange={onPageChange}
              onDelete={onDeleteMessage}
            />
          ) : activeKind === "syncLogs" ? (
            <UserSyncLogsPanel
              page={syncLogsPage}
              loading={syncLogsLoading}
              filter={syncLogsFilter}
              onFilterChange={onSyncLogsFilterChange}
              onPageChange={onPageChange}
              onRefresh={onRefreshSyncLogs}
            />
          ) : (
            <Table<AdminUserLibraryItem>
              rowKey="itemKey"
              columns={libraryColumns}
              dataSource={libraryPage.list}
              loading={libraryLoading}
              size="small"
              bordered
              pagination={{
                size: "small",
                current: Math.floor(libraryPage.offset / libraryPage.limit) + 1,
                pageSize: libraryPage.limit,
                total: libraryPage.total,
                showTotal: (total) => `共 ${total} 项`,
                showQuickJumper: true,
                onChange: (page) => onPageChange((page - 1) * libraryPage.limit),
              }}
            />
          )}
        </div>
      </div>
    </Modal>
  );
}
