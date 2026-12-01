import { useCallback, useEffect, useState } from "react";
import { getHostUserProfile, requestHostLogin, requestHostSystemApi } from "../utils/hostBridge";
import { getSimulatedCheckinHistory, useAdminPreviewContext } from "../utils/previewBridge";

export type CheckinHistoryItem = {
  id: string;
  checkinDay: string;
  streakDays: number;
  cycleDay: number;
  rewardType: string;
  extraQuotaGranted: number;
  vipDaysGranted: number;
  vipLevelGranted: number;
  rewardLabel: string;
  createdAt: number;
};

type CheckinHistoryResponse = {
  list: CheckinHistoryItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

const PAGE_LIMIT = 20;

export function formatCheckinTime(ts: number): string {
  if (!ts || ts <= 0) return "";
  const d = new Date(ts + 8 * 3600_000);
  const hh = String(d.getUTCHours()).padStart(2, "0");
  const mm = String(d.getUTCMinutes()).padStart(2, "0");
  return `${hh}:${mm}`;
}

export function useCheckinHistory() {
  const { isPreview, state: previewState, profile: previewSim } = useAdminPreviewContext();

  const [isLoggedIn, setIsLoggedIn] = useState<boolean>(() => (isPreview ? previewSim.isLoggedIn : false));
  const [items, setItems] = useState<CheckinHistoryItem[]>(() =>
    isPreview ? getSimulatedCheckinHistory(previewState.preset) : [],
  );
  const [total, setTotal] = useState<number>(() =>
    isPreview ? getSimulatedCheckinHistory(previewState.preset).length : 0,
  );
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState<boolean>(() => !isPreview);
  const [loadingMore, setLoadingMore] = useState(false);
  const [errorMsg, setErrorMsg] = useState("");

  const fetchPage = useCallback(
    async (offset: number, append: boolean, forceProfileRefresh = false) => {
      if (isPreview) return;
      if (append) {
        setLoadingMore(true);
      } else {
        setLoading(true);
        setErrorMsg("");
      }

      try {
        if (!append) {
          const profile = await getHostUserProfile(forceProfileRefresh);
          const loggedIn = Boolean(profile?.isLoggedIn);
          setIsLoggedIn(loggedIn);
          if (!loggedIn) {
            setItems([]);
            setTotal(0);
            setHasMore(false);
            return;
          }
        }

        const data = await requestHostSystemApi<CheckinHistoryResponse>({
          method: "GET",
          path: `/api/checkin/history?offset=${offset}&limit=${PAGE_LIMIT}`,
        });
        setItems((prev) => (append ? [...prev, ...data.list] : data.list));
        setTotal(data.total);
        setHasMore(Boolean(data.hasMore));
      } catch (err) {
        setErrorMsg(err instanceof Error && err.message ? err.message : "加载签到记录失败");
      } finally {
        setLoading(false);
        setLoadingMore(false);
      }
    },
    [isPreview],
  );

  useEffect(() => {
    if (isPreview) {
      const simList = getSimulatedCheckinHistory(previewState.preset);
      setIsLoggedIn(previewSim.isLoggedIn);
      setItems(previewSim.isLoggedIn ? simList : []);
      setTotal(previewSim.isLoggedIn ? simList.length : 0);
      setHasMore(false);
      setLoading(false);
      setErrorMsg("");
      return;
    }
    void fetchPage(0, false, false);
  }, [isPreview, previewState.preset, previewSim.isLoggedIn, fetchPage]);

  useEffect(() => {
    if (isPreview) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const onAuthChanged = () => {
      if (timer !== undefined) clearTimeout(timer);
      timer = setTimeout(() => {
        timer = undefined;
        void fetchPage(0, false, true);
      }, 150);
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => {
      if (timer !== undefined) clearTimeout(timer);
      window.removeEventListener("pmAuthChanged", onAuthChanged);
    };
  }, [isPreview, fetchPage]);

  return {
    isPreview,
    isLoggedIn,
    items,
    total,
    hasMore,
    loading,
    loadingMore,
    errorMsg,
    reload: () => fetchPage(0, false, true),
    loadMore: () => fetchPage(items.length, true, false),
    triggerLogin: requestHostLogin,
  };
}
