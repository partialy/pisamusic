import { useCallback, useEffect, useState } from "react";
import { Button, Segmented, Tag, message } from "antd";
import {
  ClockCircleOutlined,
  FireOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import {
  dissolveAdminOnlineRoom,
  fetchAdminOnlineRooms,
  fetchAdminRoomHistory,
  type AdminOnlineRoomListItem,
  type AdminRoomHistoryListItem,
} from "../api/listenTogetherAdmin";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import OnlineRoomTable from "../components/listenTogether/OnlineRoomTable";
import HistoryRoomTable from "../components/listenTogether/HistoryRoomTable";
import RoomDetailModal from "../components/listenTogether/RoomDetailModal";
import DissolveRoomModal from "../components/listenTogether/DissolveRoomModal";

type ListenTogetherView = "online" | "history";

type HistoryFilter = {
  keyword?: string;
  endReason?: string;
  startFrom?: number;
  startTo?: number;
};

type ListenTogetherTabState = {
  activeTab: ListenTogetherView;
  onlineKeyword: string;
  onlineOffset: number;
  onlineAutoRefresh: boolean;
  historyFilter: HistoryFilter;
  historyOffset: number;
};

export default function ListenTogetherManagementPage() {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<ListenTogetherTabState>("listenTogether");

  const [activeTab, setActiveTab] = useState<ListenTogetherView>(
    () => savedState?.activeTab ?? "online",
  );

  // Online state
  const [onlineItems, setOnlineItems] = useState<AdminOnlineRoomListItem[]>([]);
  const [onlineTotal, setOnlineTotal] = useState(0);
  const [onlineOffset, setOnlineOffset] = useState<number>(
    () => savedState?.onlineOffset ?? 0,
  );
  const [onlineLimit] = useState(20);
  const [onlineKeyword, setOnlineKeyword] = useState<string>(
    () => savedState?.onlineKeyword ?? "",
  );
  const [onlineLoading, setOnlineLoading] = useState(false);
  const [onlineAutoRefresh, setOnlineAutoRefresh] = useState<boolean>(
    () => savedState?.onlineAutoRefresh ?? true,
  );

  // History state
  const [historyItems, setHistoryItems] = useState<AdminRoomHistoryListItem[]>(
    [],
  );
  const [historyTotal, setHistoryTotal] = useState(0);
  const [historyOffset, setHistoryOffset] = useState<number>(
    () => savedState?.historyOffset ?? 0,
  );
  const [historyLimit] = useState(20);
  const [historyFilter, setHistoryFilter] = useState<HistoryFilter>(
    () => savedState?.historyFilter ?? {},
  );
  const [historyLoading, setHistoryLoading] = useState(false);

  // Detail Modal state
  const [detailModalOpen, setDetailModalOpen] = useState(false);
  const [detailModalType, setDetailModalType] = useState<
    "online" | "history" | null
  >(null);
  const [detailRecordId, setDetailRecordId] = useState<string | null>(null);

  // Dissolve Modal state
  const [dissolveModalOpen, setDissolveModalOpen] = useState(false);
  const [dissolvingRoom, setDissolvingRoom] =
    useState<AdminOnlineRoomListItem | null>(null);
  const [dissolveLoading, setDissolveLoading] = useState(false);

  useEffect(() => {
    setTabState<ListenTogetherTabState>("listenTogether", {
      activeTab,
      onlineKeyword,
      onlineOffset,
      onlineAutoRefresh,
      historyFilter,
      historyOffset,
    });
  }, [
    activeTab,
    historyFilter,
    historyOffset,
    onlineAutoRefresh,
    onlineKeyword,
    onlineOffset,
    setTabState,
  ]);

  const loadOnlineRooms = useCallback(
    async (silent = false) => {
      if (!silent) setOnlineLoading(true);
      try {
        const result = await fetchAdminOnlineRooms({
          keyword: onlineKeyword || undefined,
          offset: onlineOffset,
          limit: onlineLimit,
        });
        setOnlineItems(Array.isArray(result?.list) ? result.list : []);
        setOnlineTotal(Number(result?.total || 0));
      } catch (e) {
        if (!silent) {
          void message.error(
            e instanceof Error ? e.message : "加载在线房间失败",
          );
        }
      } finally {
        if (!silent) setOnlineLoading(false);
      }
    },
    [onlineKeyword, onlineOffset, onlineLimit],
  );

  const loadHistoryRooms = useCallback(async () => {
    setHistoryLoading(true);
    try {
      const result = await fetchAdminRoomHistory({
        keyword: historyFilter.keyword,
        endReason: historyFilter.endReason,
        startFrom: historyFilter.startFrom,
        startTo: historyFilter.startTo,
        offset: historyOffset,
        limit: historyLimit,
      });
      setHistoryItems(Array.isArray(result?.list) ? result.list : []);
      setHistoryTotal(Number(result?.total || 0));
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "加载历史房间失败");
    } finally {
      setHistoryLoading(false);
    }
  }, [historyFilter, historyOffset, historyLimit]);

  const handleRefreshCurrent = useCallback(async () => {
    if (activeTab === "online") {
      await loadOnlineRooms();
    } else {
      await loadHistoryRooms();
    }
  }, [activeTab, loadHistoryRooms, loadOnlineRooms]);

  useEffect(() => {
    registerPageActions({ refresh: handleRefreshCurrent });
    return () => registerPageActions(null);
  }, [handleRefreshCurrent, registerPageActions]);

  // Initial load & Tab switch
  useEffect(() => {
    if (activeTab === "online") {
      void loadOnlineRooms();
    } else {
      void loadHistoryRooms();
    }
  }, [activeTab, loadOnlineRooms, loadHistoryRooms]);

  // Online auto refresh timer
  useEffect(() => {
    if (activeTab !== "online" || !onlineAutoRefresh) return;
    const timer = setInterval(() => {
      void loadOnlineRooms(true);
    }, 5000);
    return () => clearInterval(timer);
  }, [activeTab, onlineAutoRefresh, loadOnlineRooms]);

  const handleOnlineKeywordChange = (kw: string) => {
    setOnlineKeyword(kw);
    setOnlineOffset(0);
  };

  const handleOpenOnlineDetail = (room: AdminOnlineRoomListItem) => {
    setDetailModalType("online");
    setDetailRecordId(room.recordId);
    setDetailModalOpen(true);
  };

  const handleOpenDissolve = (room: AdminOnlineRoomListItem) => {
    setDissolvingRoom(room);
    setDissolveModalOpen(true);
  };

  const handleConfirmDissolve = async (recordId: string) => {
    setDissolveLoading(true);
    try {
      await dissolveAdminOnlineRoom(recordId);
      void message.success("房间已安全解散，并已通知在房成员");
      setDissolveModalOpen(false);
      setDissolvingRoom(null);
      await loadOnlineRooms();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "解散房间失败");
    } finally {
      setDissolveLoading(false);
    }
  };

  const handleHistoryFilterChange = (filter: HistoryFilter) => {
    setHistoryFilter(filter);
    setHistoryOffset(0);
  };

  const handleOpenHistoryDetail = (room: AdminRoomHistoryListItem) => {
    setDetailModalType("history");
    setDetailRecordId(room.recordId);
    setDetailModalOpen(true);
  };

  const handleCloseDetail = () => {
    setDetailModalOpen(false);
    setDetailModalType(null);
    setDetailRecordId(null);
  };

  const totalOnlineListeners = (onlineItems || []).reduce(
    (sum, r) => sum + (r?.onlinePeople || 0),
    0,
  );

  const currentLoading = activeTab === "online" ? onlineLoading : historyLoading;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">一起听管理</h1>
            <Tag style={{ marginInlineEnd: 0 }}>互动与治理</Tag>
            <Tag
              color={onlineTotal > 0 ? "success" : "default"}
              icon={<FireOutlined />}
              style={{ marginInlineEnd: 0 }}
            >
              在线 {onlineTotal} 间 · 当前页听众 {totalOnlineListeners} 人
            </Tag>
          </div>
          <p className="pisa-page-desc">
            实时查看在线一起听房间播放状态与成员列表，支持安全解散房间及追溯历史房间流水
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<ReloadOutlined />}
            loading={currentLoading}
            onClick={() => void handleRefreshCurrent()}
          >
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <Segmented<ListenTogetherView>
            aria-label="房间视图切换"
            value={activeTab}
            onChange={(value) => setActiveTab(value)}
            options={[
              {
                label: `在线房间 (${onlineTotal})`,
                value: "online",
                icon: <FireOutlined />,
              },
              {
                label:
                  historyTotal > 0
                    ? `历史流水 (${historyTotal})`
                    : "历史流水",
                value: "history",
                icon: <ClockCircleOutlined />,
              },
            ]}
          />
          <span className="text-xs pisa-text-tertiary">
            {activeTab === "online"
              ? `共 ${onlineTotal} 个在线房间`
              : `共 ${historyTotal} 条历史记录`}
          </span>
        </div>

        <div className="pisa-panel-body">
          {activeTab === "online" ? (
            <OnlineRoomTable
              items={onlineItems}
              total={onlineTotal}
              offset={onlineOffset}
              limit={onlineLimit}
              keyword={onlineKeyword}
              loading={onlineLoading}
              autoRefresh={onlineAutoRefresh}
              onKeywordChange={handleOnlineKeywordChange}
              onPageChange={setOnlineOffset}
              onAutoRefreshChange={setOnlineAutoRefresh}
              onViewDetail={handleOpenOnlineDetail}
              onDissolve={handleOpenDissolve}
            />
          ) : (
            <HistoryRoomTable
              items={historyItems}
              total={historyTotal}
              offset={historyOffset}
              limit={historyLimit}
              keyword={historyFilter.keyword ?? ""}
              endReason={historyFilter.endReason ?? ""}
              startFrom={historyFilter.startFrom}
              startTo={historyFilter.startTo}
              loading={historyLoading}
              onFilterChange={handleHistoryFilterChange}
              onPageChange={setHistoryOffset}
              onViewDetail={handleOpenHistoryDetail}
            />
          )}
        </div>
      </section>

      <RoomDetailModal
        open={detailModalOpen}
        type={detailModalType}
        recordId={detailRecordId}
        onClose={handleCloseDetail}
      />

      <DissolveRoomModal
        open={dissolveModalOpen}
        room={dissolvingRoom}
        loading={dissolveLoading}
        onConfirm={handleConfirmDissolve}
        onCancel={() => {
          setDissolveModalOpen(false);
          setDissolvingRoom(null);
        }}
      />
    </div>
  );
}
