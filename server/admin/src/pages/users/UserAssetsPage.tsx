import { useCallback, useEffect, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { Card, Descriptions, Segmented, Select, Space, Table, Tag, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import { UserOutlined } from "@ant-design/icons";
import {
  fetchAdminUserDetail,
  fetchAdminUserLibrary,
  fetchAdminUserSyncLogs,
  fetchAdminUsers,
} from "../../api/client";
import type {
  AdminUserDetail,
  AdminUserLibraryItem,
  AdminUserLibraryKind,
  AdminUserLibraryPage,
  AdminUserLibraryStatus,
  AdminUserSyncLogFilter,
  AdminUserSyncLogsPage,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";
import { adminCardClasses } from "../../constants/theme";
import UserSyncLogsPanel from "../../components/user/UserSyncLogsPanel";

const { Text } = Typography;

type AssetTab = AdminUserLibraryKind | "syncLogs";

const EMPTY_LIBRARY: AdminUserLibraryPage = {
  list: [],
  total: 0,
  offset: 0,
  limit: 30,
  hasMore: false,
};

const EMPTY_SYNC_LOGS: AdminUserSyncLogsPage = {
  list: [],
  total: 0,
  offset: 0,
  limit: 30,
  hasMore: false,
  syncVersion: 0,
  syncLogFloor: 0,
};

function sourceText(source: string): string {
  const map: Record<string, string> = {
    kg: "酷狗",
    wy: "网易",
    kw: "酷我",
    cloud: "云盘",
    local: "本地",
  };
  return map[source] ?? source ?? "-";
}

export default function UserAssetsPage() {
  const [searchParams] = useSearchParams();
  const [users, setUsers] = useState<Array<{ value: string; label: string }>>([]);
  const [userId, setUserId] = useState<string | undefined>(
    searchParams.get("userId") ?? undefined,
  );
  const [detail, setDetail] = useState<AdminUserDetail | null>(null);
  const [activeTab, setActiveTab] = useState<AssetTab>("favoriteSongs");
  const [libraryStatus, setLibraryStatus] = useState<AdminUserLibraryStatus>("active");
  const [libraryPage, setLibraryPage] = useState<AdminUserLibraryPage>(EMPTY_LIBRARY);
  const [libraryLoading, setLibraryLoading] = useState(false);
  const [syncLogsPage, setSyncLogsPage] = useState<AdminUserSyncLogsPage>(EMPTY_SYNC_LOGS);
  const [syncLogsLoading, setSyncLogsLoading] = useState(false);
  const [syncLogsFilter, setSyncLogsFilter] = useState<AdminUserSyncLogFilter>({});

  useEffect(() => {
    fetchAdminUsers({ offset: 0, limit: 100 })
      .then((result) =>
        setUsers(
          result.list.map((user) => ({
            value: user.id,
            label: `${user.username || "未命名账号"}${user.email ? ` · ${user.email}` : ""}`,
          })),
        ),
      )
      .catch(() => setUsers([]));
  }, []);

  const loadLibrary = useCallback(
    async (
      targetId: string,
      kind: AdminUserLibraryKind,
      offset: number,
      status: AdminUserLibraryStatus,
    ) => {
      setLibraryLoading(true);
      try {
        setLibraryPage(
          await fetchAdminUserLibrary(targetId, kind, offset, 30, { status }),
        );
      } finally {
        setLibraryLoading(false);
      }
    },
    [],
  );

  const loadSyncLogs = useCallback(
    async (targetId: string, filter: AdminUserSyncLogFilter, offset: number) => {
      setSyncLogsLoading(true);
      try {
        setSyncLogsPage(
          await fetchAdminUserSyncLogs(targetId, { ...filter, offset, limit: 30 }),
        );
      } finally {
        setSyncLogsLoading(false);
      }
    },
    [],
  );

  useEffect(() => {
    if (!userId) {
      setDetail(null);
      setLibraryPage(EMPTY_LIBRARY);
      setSyncLogsPage(EMPTY_SYNC_LOGS);
      return;
    }
    fetchAdminUserDetail(userId)
      .then((next) => {
        setDetail(next);
        setActiveTab("favoriteSongs");
        setLibraryStatus("active");
        void loadLibrary(next.id, "favoriteSongs", 0, "active");
      })
      .catch(() => setDetail(null));
  }, [userId, loadLibrary]);

  const handleTabChange = (kind: AssetTab) => {
    if (!detail) return;
    setActiveTab(kind);
    if (kind === "syncLogs") {
      void loadSyncLogs(detail.id, syncLogsFilter, 0);
    } else {
      void loadLibrary(detail.id, kind, 0, libraryStatus);
    }
  };

  const handleLibraryStatusChange = (status: AdminUserLibraryStatus) => {
    if (!detail || activeTab === "syncLogs") return;
    setLibraryStatus(status);
    void loadLibrary(detail.id, activeTab, 0, status);
  };

  const libraryColumns: ColumnsType<AdminUserLibraryItem> = [
    {
      title: "名称",
      dataIndex: "name",
      key: "name",
      ellipsis: true,
      render: (name: string) => <Text strong>{name || "-"}</Text>,
    },
    {
      title: "副标题",
      dataIndex: "subtitle",
      key: "subtitle",
      ellipsis: true,
      render: (subtitle: string) => <Text type="secondary">{subtitle || "-"}</Text>,
    },
    {
      title: "来源",
      dataIndex: "source",
      key: "source",
      width: 80,
      render: (source: string) => <Tag color="blue">{sourceText(source)}</Tag>,
    },
    {
      title: "状态",
      key: "deleted",
      width: 80,
      render: (_, item) =>
        item.deleted ? <Tag color="red">墓碑</Tag> : <Tag color="green">存活</Tag>,
    },
    {
      title: "服务端更新",
      dataIndex: "serverUpdatedAt",
      key: "serverUpdatedAt",
      width: 150,
      render: (value: number) => <Text type="secondary">{formatTimestamp(value)}</Text>,
    },
  ];

  return (
    <Card
      bordered={false}
      className={adminCardClasses}
      title={
        <div className="flex items-center gap-2">
          <UserOutlined className="text-blue-500 text-lg" />
          <span className="text-lg font-bold text-slate-800">用户资产与同步</span>
        </div>
      }
    >
      <div className="space-y-4">
        <Space wrap>
          <Select
            allowClear
            showSearch
            placeholder="选择用户"
            value={userId}
            options={users}
            optionFilterProp="label"
            style={{ width: 360, maxWidth: "100%" }}
            onChange={(value) => setUserId(value)}
          />
        </Space>

        {detail && (
          <>
            <Descriptions
              bordered
              size="small"
              column={{ xxl: 4, xl: 4, lg: 2, md: 2, sm: 1, xs: 1 }}
            >
              <Descriptions.Item label="邮箱">{detail.email || "-"}</Descriptions.Item>
              <Descriptions.Item label="同步版本">
                <Tag color="cyan">v{detail.syncVersion}</Tag>
                <Tag>日志下限 v{detail.syncLogFloor ?? 0}</Tag>
              </Descriptions.Item>
              <Descriptions.Item label="注册时间">
                {formatTimestamp(detail.createdAt)}
              </Descriptions.Item>
              <Descriptions.Item label="最后登录">
                {detail.lastLoginAt ? formatTimestamp(detail.lastLoginAt) : "-"}
              </Descriptions.Item>
            </Descriptions>

            <div className="rounded-xl border border-slate-200/80 bg-white p-4 space-y-3">
              <Segmented<AssetTab>
                value={activeTab}
                onChange={handleTabChange}
                options={[
                  { label: "收藏歌曲", value: "favoriteSongs" },
                  { label: "收藏歌单", value: "favoritePlaylists" },
                  { label: "自建歌单", value: "userPlaylists" },
                  { label: "歌单曲目", value: "playlistTracks" },
                  { label: "听歌历史", value: "listeningHistory" },
                  { label: "同步日志", value: "syncLogs" },
                ]}
              />

              {activeTab !== "syncLogs" && (
                <Segmented<AdminUserLibraryStatus>
                  value={libraryStatus}
                  onChange={handleLibraryStatusChange}
                  options={[
                    { label: "仅存活", value: "active" },
                    { label: "仅墓碑", value: "deleted" },
                    { label: "全部", value: "all" },
                  ]}
                />
              )}

              {activeTab === "syncLogs" ? (
                <UserSyncLogsPanel
                  page={syncLogsPage}
                  loading={syncLogsLoading}
                  filter={syncLogsFilter}
                  onFilterChange={(next) => {
                    setSyncLogsFilter(next);
                    void loadSyncLogs(detail.id, next, 0);
                  }}
                  onPageChange={(offset) => void loadSyncLogs(detail.id, syncLogsFilter, offset)}
                  onRefresh={() =>
                    void loadSyncLogs(detail.id, syncLogsFilter, syncLogsPage.offset)
                  }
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
                    current: Math.floor(libraryPage.offset / libraryPage.limit) + 1,
                    pageSize: libraryPage.limit,
                    total: libraryPage.total,
                    showTotal: (total) => `共 ${total} 项`,
                    onChange: (page) =>
                      void loadLibrary(
                        detail.id,
                        activeTab,
                        (page - 1) * libraryPage.limit,
                        libraryStatus,
                      ),
                  }}
                />
              )}
            </div>
          </>
        )}
      </div>
    </Card>
  );
}
