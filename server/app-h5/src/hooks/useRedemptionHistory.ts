import { useCallback, useEffect, useRef, useState } from "react";
import { getHostUserProfile, requestHostLogin, requestHostSystemApi } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";

export type RedemptionHistoryItem = {
  id: string; code: string; rewardType: "vip" | "extra_downloads"; rewardAmount: number; createdAt: number;
};
type HistoryPage = { list: RedemptionHistoryItem[]; total: number; offset: number; limit: number; hasMore: boolean };
export function formatRedemptionTime(value: number) {
  // 避免旧版 Android WebView 对部分 Intl locale 实现不同。
  const date = new Date(value + 8 * 3600000);
  return date.toISOString().slice(0, 16).replace("T", " ");
}

export function useRedemptionHistory(open: boolean) {
  const { isPreview, profile } = useAdminPreviewContext();
  const previewLoggedIn = profile.isLoggedIn;
  const [items, setItems] = useState<RedemptionHistoryItem[]>([]);
  const [total, setTotal] = useState<number | null>(null);
  const [more, setMore] = useState(true);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [guest, setGuest] = useState(false);
  const ref = useRef({ generation: 0, offset: 0, busy: false, more: true, userId: "" });

  const reset = useCallback(() => {
    ref.current = { generation: ref.current.generation + 1, offset: 0, busy: false, more: true, userId: "" };
    setItems([]); setTotal(null); setMore(true); setLoading(false); setError(""); setGuest(false);
  }, []);

  const load = useCallback(async () => {
    if (!open || ref.current.busy || !ref.current.more) return;
    const request = ref.current;
    const current = () => ref.current === request;
    request.busy = true;
    setLoading(true); setError("");
    try {
      if (isPreview) {
        setGuest(!previewLoggedIn);
        const sample: RedemptionHistoryItem[] = previewLoggedIn ? [
          { id: "preview-1", code: "PISA****2026", rewardType: "extra_downloads", rewardAmount: 100, createdAt: Date.now() - 3600000 },
          { id: "preview-2", code: "VIP****8F2A", rewardType: "vip", rewardAmount: 30, createdAt: Date.now() - 86400000 },
        ] : [];
        setItems(sample); setTotal(sample.length); setMore(false); request.more = false;
        return;
      }
      const owner = await getHostUserProfile(true);
      if (!current()) return;
      if (!owner?.isLoggedIn || !owner.userId) { setItems([]); setTotal(null); setGuest(true); setMore(false); request.more = false; return; }
      if (request.userId && request.userId !== owner.userId) { reset(); setError("账号状态已变更，请重新加载"); return; }
      request.userId = owner.userId;
      setGuest(false);
      const page = await requestHostSystemApi<HistoryPage>({ method: "GET", path: `/api/redemption-codes/history?offset=${request.offset}&limit=20` });
      if (!current()) return;
      const latest = await getHostUserProfile(true);
      if (!current()) return;
      if (!latest?.isLoggedIn || latest.userId !== request.userId) { reset(); setError("账号状态已变更，请重新加载"); return; }
      setItems(prev => {
        const seen = new Set(prev.map(item => item.id));
        return [...prev, ...page.list.filter(item => !seen.has(item.id))];
      });
      request.offset = page.offset + page.list.length;
      request.more = page.hasMore && page.list.length > 0;
      setMore(request.more); setTotal(page.total);
    } catch (err) {
      if (current()) setError(err instanceof Error ? err.message : "加载兑换记录失败");
    } finally {
      if (current()) { request.busy = false; setLoading(false); }
    }
  }, [open, isPreview, previewLoggedIn, reset]);

  useEffect(() => {
    reset();
    if (open) void load();
    const onAuth = () => { reset(); if (open) void load(); };
    if (open && !isPreview) window.addEventListener("pmAuthChanged", onAuth);
    return () => {
      window.removeEventListener("pmAuthChanged", onAuth);
      ref.current = { generation: ref.current.generation + 1, offset: 0, busy: false, more: true, userId: "" };
    };
  }, [open, isPreview, load, reset]);

  return { items, total, more, loading, error, guest, load, login: requestHostLogin, isPreview };
}
