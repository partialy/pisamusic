import { useCallback, useEffect, useState } from "react";
import { Button } from "@heroui/react";
import { CalendarCheck2, Download } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { getHostUserProfile, requestHostLogin, requestHostSystemApi } from "../utils/hostBridge";
import { getSimulatedCheckinHistory, useAdminPreviewContext } from "../utils/previewBridge";

type CheckinHistoryItem = {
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

function formatTime(ts: number): string {
  if (!ts || ts <= 0) return "";
  const d = new Date(ts + 8 * 3600_000);
  const hh = String(d.getUTCHours()).padStart(2, "0");
  const mm = String(d.getUTCMinutes()).padStart(2, "0");
  return `${hh}:${mm}`;
}

export default function CheckinHistoryPage() {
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
    async (offset: number, append: boolean) => {
      if (isPreview) return;
      if (append) {
        setLoadingMore(true);
      } else {
        setLoading(true);
        setErrorMsg("");
      }

      try {
        if (!append) {
          const profile = await getHostUserProfile();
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
    void fetchPage(0, false);
  }, [isPreview, previewState.preset, previewSim.isLoggedIn, fetchPage]);

  useEffect(() => {
    if (isPreview) return;
    const onAuthChanged = () => {
      void fetchPage(0, false);
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [isPreview, fetchPage]);

  return (
    <H5HeaderLayout
      title="签到记录"
      subtitle={isLoggedIn ? `累计已签到 ${total} 次，展示每次获得的实际奖励` : "登录后查看个人历史签到流水"}
    >
      {loading ? (
        <div className="divide-y divide-separator border-t border-b border-separator">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="flex items-center justify-between py-3.5">
              <div className="space-y-1.5">
                <div className="h-4 w-24 animate-pulse rounded bg-surface-tertiary" />
                <div className="h-3 w-32 animate-pulse rounded bg-surface-tertiary" />
              </div>
              <div className="h-6 w-20 animate-pulse rounded-full bg-surface-tertiary" />
            </div>
          ))}
        </div>
      ) : !isLoggedIn ? (
        <section className="space-y-3 border-t border-b border-separator py-8 text-center">
          <p className="m-0 text-[13.5px] text-muted">登录后可查看完整历史签到记录</p>
          {!isPreview ? (
            <Button size="sm" className="rounded-full" onPress={() => requestHostLogin()}>
              前往登录
            </Button>
          ) : null}
        </section>
      ) : errorMsg && items.length === 0 ? (
        <section className="space-y-3 border-t border-b border-separator py-8 text-center">
          <p className="m-0 text-[13px] text-danger">{errorMsg}</p>
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void fetchPage(0, false)}>
            重新加载
          </Button>
        </section>
      ) : items.length === 0 ? (
        <section className="flex flex-col items-center gap-2 border-t border-b border-separator py-10 text-center">
          <CalendarCheck2 className="h-7 w-7 text-muted" />
          <p className="m-0 text-[13.5px] text-muted">暂无签到记录，快去签到领奖励吧</p>
        </section>
      ) : (
        <section className="space-y-3">
          <div className="divide-y divide-separator border-t border-b border-separator">
            {items.map((item) => (
              <div key={item.id} className="flex items-center justify-between gap-3 py-3.5">
                <div className="min-w-0 space-y-0.5">
                  <div className="text-[14.5px] font-medium text-foreground">{item.checkinDay}</div>
                  <div className="text-[12px] text-muted">
                    连续第 {item.streakDays} 天{item.createdAt ? ` · ${formatTime(item.createdAt)}` : ""}
                  </div>
                </div>

                <div className="flex shrink-0 flex-wrap items-center justify-end gap-1.5">
                  {item.extraQuotaGranted > 0 ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-accent-soft px-2.5 py-1 text-[12px] font-semibold text-accent-soft-foreground">
                      <Download className="h-3 w-3" />
                      <span>+{item.extraQuotaGranted}次</span>
                    </span>
                  ) : null}
                  {item.vipDaysGranted > 0 ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-warning-soft px-2.5 py-1 text-[12px] font-semibold text-warning-soft-foreground">
                      <span className="font-extrabold">V</span>
                      <span>+{item.vipDaysGranted}天</span>
                    </span>
                  ) : null}
                </div>
              </div>
            ))}
          </div>

          {hasMore ? (
            <div className="flex justify-center pt-1">
              <Button
                size="sm"
                variant="secondary"
                className="rounded-full px-6"
                isDisabled={loadingMore}
                onPress={() => void fetchPage(items.length, true)}
              >
                {loadingMore ? "加载中…" : "加载更多"}
              </Button>
            </div>
          ) : null}
        </section>
      )}
    </H5HeaderLayout>
  );
}
