import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import type { AdminShareFilter, AdminShareListItem } from "../types/config";
import { fetchAdminShares, invalidateAdminShare } from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import ShareManagementTab from "../components/tabs/ShareManagementTab";

type SharesTabState = {
  filter: AdminShareFilter;
  offset: number;
};

const DEFAULT_FILTER: AdminShareFilter = { valid: "all" };

export default function ShareManagementPage() {
  const { themeColor, registerPageActions, getTabState, setTabState } =
    useAdminLayout();
  const savedState = getTabState<SharesTabState>("shares");

  const [shareItems, setShareItems] = useState<AdminShareListItem[]>([]);
  const [shareTotal, setShareTotal] = useState(0);
  const [shareOffset, setShareOffset] = useState<number>(
    () => savedState?.offset ?? 0,
  );
  const [shareLimit] = useState(20);
  const [shareFilter, setShareFilter] = useState<AdminShareFilter>(
    () => savedState?.filter ?? DEFAULT_FILTER,
  );
  const [shareLoading, setShareLoading] = useState(false);
  const [invalidatingShareId, setInvalidatingShareId] = useState<string | null>(
    null,
  );

  useEffect(() => {
    setTabState<SharesTabState>("shares", {
      filter: shareFilter,
      offset: shareOffset,
    });
  }, [setTabState, shareFilter, shareOffset]);

  const loadShares = useCallback(async () => {
    setShareLoading(true);
    try {
      const result = await fetchAdminShares({
        ...shareFilter,
        offset: shareOffset,
        limit: shareLimit,
      });
      setShareItems(result.list);
      setShareTotal(result.total);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "加载分享记录失败");
    } finally {
      setShareLoading(false);
    }
  }, [shareFilter, shareOffset, shareLimit]);

  useEffect(() => {
    registerPageActions({ refresh: loadShares });
    return () => registerPageActions(null);
  }, [loadShares, registerPageActions]);

  useEffect(() => {
    void loadShares();
  }, [loadShares]);

  const handleShareFilterChange = (next: AdminShareFilter) => {
    setShareFilter(next);
    setShareOffset(0);
  };

  const handleInvalidateShare = async (share: AdminShareListItem) => {
    if (!share.valid) return;
    setInvalidatingShareId(share.uuid);
    try {
      await invalidateAdminShare(share.uuid);
      void message.success(`已将分享“${share.title || share.uuid}”标记为失效`);
      await loadShares();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "标记分享失效失败");
    } finally {
      setInvalidatingShareId(null);
    }
  };

  return (
    <ShareManagementTab
      items={shareItems}
      total={shareTotal}
      offset={shareOffset}
      limit={shareLimit}
      filter={shareFilter}
      loading={shareLoading}
      invalidatingId={invalidatingShareId}
      themeColor={themeColor}
      onFilterChange={handleShareFilterChange}
      onPageChange={setShareOffset}
      onRefresh={() => void loadShares()}
      onInvalidate={(share) => void handleInvalidateShare(share)}
    />
  );
}
