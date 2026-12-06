import { useCallback, useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { Button, Descriptions, Empty, Segmented, Select, Spin, Table, Tag, Typography, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { ReloadOutlined } from "@ant-design/icons";
import {
  fetchAdminUserDetail,
  fetchAdminUserLibrary,
  fetchAdminUserSyncLogs,
  fetchAdminUsers,
} from "../../api/client";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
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
import UserSyncLogsPanel from "../../components/user/UserSyncLogsPanel";

const { Text } = Typography;

type AssetTab = AdminUserLibraryKind | "syncLogs";

type UserAssetsTabState = {
  userId?: string;
  activeTab: AssetTab;
  libraryStatus: AdminUserLibraryStatus;
  syncLogsFilter: AdminUserSyncLogFilter;
};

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
    qq: "QQ",
    soda: "汽水",
    migu: "咪咕",
    cloud: "云盘",
    local: "本地",
  };
  return map[source] ?? source ?? "-";
}

export default function UserAssetsPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<UserAssetsTabState>("userAssets");

  const urlUserId = searchParams.get("userId") ?? undefined;
  const [users, setUsers] = useState<Array<{ value: string; label: string }>>([]);
  const [usersLoading, setUsersLoading] = useState(false);
  const [userId, setUserId] = useState<string | undefined>(() => urlUserId ?? savedState?.userId);
  const [detail, setDetail] = useState<AdminUserDetail | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [activeTab, setActiveTab] = useState<AssetTab>(() => savedState?.activeTab ?? "favoriteSongs");
  const [libraryStatus, setLibraryStatus] = useState<AdminUserLibraryStatus>(
    () => savedState?.libraryStatus ?? "active",
  );
  const [libraryPage, setLibraryPage] = useState<AdminUserLibraryPage>(EMPTY_LIBRARY);
  const [libraryLoading, setLibraryLoading] = useState(false);
  const [syncLogsPage, setSyncLogsPage] = useState<AdminUserSyncLogsPage>(EMPTY_SYNC_LOGS);
  const [syncLogsLoading, setSyncLogsLoading] = useState(false);
  const [syncLogsFilter, setSyncLogsFilter] = useState<AdminUserSyncLogFilter>(
    () => savedState?.syncLogsFilter ?? {},
  );

  const restoredRef = useRef(false);

  useEffect(() => {
    if (urlUserId && urlUserId !== userId) {
      setUserId(urlUserId);
    }
  }, [urlUserId, userId]);

  useEffect(() => {
    setTabState<UserAssetsTabState>("userAssets", {
      userId,
      activeTab,
      libraryStatus,
      syncLogsFilter,
    });
  }, [activeTab, libraryStatus, setTabState, syncLogsFilter, userId]);

  useEffect(() => {
    setUsersLoading(true);
    fetchAdminUsers({ offset: 0, limit: 100 })
      .then((result) =>
        setUsers(
          result.list.map((user) => ({
            value: user.id,
            label: `${user.nickname?.trim() || user.username || "未命名账号"} (@${user.username})${user.email ? ` · ${user.email}` : ""}`,
          })),
        ),
      )
      .catch(() => setUsers([]))
      .finally(() => setUsersLoading(false));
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
      } catch (e) {
        void message.error(e instanceof Error ? e.message : "加载用户曲库失败");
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
      } catch (e) {
        void message.error(e instanceof Error ? e.message : "加载同步日志失败");
      } finally {
        setSyncLogsLoading(false);
      }
    },
    [],
  );

  const loadUserAll = useCallback(
    async (targetId: string, tab: AssetTab, status: AdminUserLibraryStatus, filter: AdminUserSyncLogFilter) => {
      setDetailLoading(true);
      try {
        const next = await fetchAdminUserDetail(targetId);
        setDetail(next);
        if (tab === "syncLogs") {
          await loadSyncLogs(next.id, filter, 0);
        } else {
          await loadLibrary(next.id, tab, 0, status);
        }
      } catch (e) {
        setDetail(null);
        void message.error(e instanceof Error ? e.message : "读取用户详情失败");
      } finally {
        setDetailLoading(false);
      }
    },
    [loadLibrary, loadSyncLogs],
  );

  useEffect(() => {
    if (!userId) {
      setDetail(null);
      setLibraryPage(EMPTY_LIBRARY);
      setSyncLogsPage(EMPTY_SYNC_LOGS);
      return;
    }
    const isInitialRestore = !restoredRef.current;
    restoredRef.current = true;
    const nextTab: AssetTab = isInitialRestore ? activeTab : "favoriteSongs";
    const nextStatus: AdminUserLibraryStatus = isInitialRestore ? libraryStatus : "active";
    if (!isInitialRestore) {
      setActiveTab("favoriteSongs");
      setLibraryStatus("active");
    }
    void loadUserAll(userId, nextTab, nextStatus, syncLogsFilter);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [userId]);

  const handleRefresh = useCallback(async () => {
    if (!userId) return;
    await loadUserAll(userId, activeTab, libraryStatus, syncLogsFilter);
  }, [activeTab, libraryStatus, loadUserAll, syncLogsFilter, userId]);

  useEffect(() => {
    registerPageActions({ refresh: handleRefresh });
    return () => registerPageActions(null);
  }, [handleRefresh, registerPageActions]);

  const handleSelectUser = (nextId?: string) => {
    setUserId(nextId);
    const nextParams = new URLSearchParams(searchParams);
    if (nextId) nextParams.set("userId", nextId);
    else nextParams.delete("userId");
    setSearchParams(nextParams, { replace: true });
  };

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
      render: (subtitle: string) => (
        <span className="text-xs pisa-text-secondary">{subtitle || "-"}</span>
      ),
    },
    {
      title: "来源",
      dataIndex: "source",
      key: "source",
      width: 88,
      render: (source: string) => (
        <Tag color="blue" style={{ marginInlineEnd: 0 }}>
          {sourceText(source)}
        </Tag>
      ),
    },
    {
      title: "状态",
      key: "deleted",
      width: 84,
      align: "center",
      render: (_, item) =>
        item.deleted ? (
          <Tag color="error" style={{ marginInlineEnd: 0 }}>墓碑</Tag>
        ) : (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>存活</Tag>
        ),
    },
    {
      title: "服务端更新",
      dataIndex: "serverUpdatedAt",
      key: "serverUpdatedAt",
      width: 168,
      render: (value: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatTimestamp(value)}</span>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">用户资产与同步</h1>
            <Tag style={{ marginInlineEnd: 0 }}>账号治理</Tag>
          </div>
          <p className="pisa-page-desc">
            按账号分页查看分类曲库（含存活与墓碑记录）并只读排查同步变更日志与 syncLogFloor
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<ReloadOutlined />}
            disabled={!userId}
            loading={detailLoading || libraryLoading || syncLogsLoading}
            onClick={() => void handleRefresh()}
          >
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-4">
          <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
            <div className="pisa-toolbar-filters">
              <Select
                allowClear
                showSearch
                placeholder="选择或搜索要排查的用户账号"
                value={userId}
                loading={usersLoading}
                options={users}
                optionFilterProp="label"
                style={{ width: 360, maxWidth: "100%" }}
                onChange={handleSelectUser}
              />
            </div>
            {detail ? (
              <div className="pisa-toolbar-extra">
                <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
                  同步 v{detail.syncVersion}
                </Tag>
                <Tag className="pisa-mono" style={{ marginInlineEnd: 0 }}>
                  日志下限 v{detail.syncLogFloor ?? 0}
                </Tag>
              </div>
            ) : null}
          </div>

          {detailLoading && !detail ? (
            <div className="py-12 flex justify-center">
              <Spin />
            </div>
          ) : detail ? (
            <Descriptions
              bordered
              size="small"
              column={{ xxl: 4, xl: 4, lg: 2, md: 2, sm: 1, xs: 1 }}
            >
              <Descriptions.Item label="昵称">
                <Text strong>{detail.nickname?.trim() || detail.username || "未命名账号"}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="登录名">
                <span className="pisa-mono">{detail.username || "-"}</span>
              </Descriptions.Item>
              <Descriptions.Item label="邮箱">
                <span className="pisa-mono">{detail.email || "-"}</span>
              </Descriptions.Item>
              <Descriptions.Item label="注册时间">
                <span className="pisa-mono">{formatTimestamp(detail.createdAt)}</span>
              </Descriptions.Item>
              <Descriptions.Item label="最后登录">
                <span className="pisa-mono">
                  {detail.lastLoginAt ? formatTimestamp(detail.lastLoginAt) : "-"}
                </span>
              </Descriptions.Item>
            </Descriptions>
          ) : (
            <div className="py-10">
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description="请先选择一个用户查看曲库资产与同步日志"
              />
            </div>
          )}
        </div>
      </section>

      {detail ? (
        <section className="pisa-panel">
          <div className="pisa-panel-body space-y-4">
            <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
              <div className="pisa-toolbar-filters">
                <Segmented<AssetTab>
                  aria-label="资产分类切换"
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
              </div>

              {activeTab !== "syncLogs" ? (
                <div className="pisa-toolbar-extra">
                  <Segmented<AdminUserLibraryStatus>
                    aria-label="曲库记录状态"
                    size="small"
                    value={libraryStatus}
                    onChange={handleLibraryStatusChange}
                    options={[
                      { label: "仅存活", value: "active" },
                      { label: "仅墓碑", value: "deleted" },
                      { label: "全部", value: "all" },
                    ]}
                  />
                </div>
              ) : null}
            </div>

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
                size="middle"
                bordered
                scroll={{ x: 760 }}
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
        </section>
      ) : null}
    </div>
  );
}
