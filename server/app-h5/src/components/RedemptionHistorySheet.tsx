import { useEffect, useRef, useState } from "react";
import { Button } from "@heroui/react";
import { formatRedemptionTime, useRedemptionHistory } from "../hooks/useRedemptionHistory";

export default function RedemptionHistorySheet() {
  const [open, setOpen] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  const history = useRedemptionHistory(open);
  useEffect(() => {
    const node = dialog.current;
    if (!node) return;
    if (open && !node.open) node.showModal();
    else if (!open && node.open) node.close();
  }, [open]);
  return <>
    <button type="button" className="text-accent text-[14px] py-2" onClick={() => setOpen(true)}>兑换记录 ›</button>
    <dialog ref={dialog} onCancel={event => { event.preventDefault(); setOpen(false); }} onClose={() => setOpen(false)}
      aria-labelledby="redemption-history-title" className="fixed inset-x-0 top-auto bottom-0 m-0 w-full max-w-none rounded-t-[24px] border-0 bg-surface p-5 text-foreground redemption-history-dialog"
      style={{ paddingBottom: "calc(16px + var(--navigation-bar-height, 0px))", maxHeight: "85vh" }}>
      <div className="mx-auto mb-4 h-1 w-8 rounded-full bg-separator" />
      <header className="flex items-center justify-between gap-3 pb-3">
        <h2 id="redemption-history-title" className="m-0 text-lg font-semibold">兑换记录</h2>
        {history.total !== null && <span className="text-[12px] text-muted">共 {history.total} 条</span>}
      </header>
      <div className="max-h-[52vh] overflow-y-auto overscroll-contain" onScroll={event => {
        const el = event.currentTarget;
        if (!history.error && el.scrollHeight - el.scrollTop - el.clientHeight < 48) void history.load();
      }}>
        <div className="divide-y divide-separator border-y border-separator">
          {history.items.map(item => <div key={item.id} className="flex items-center justify-between gap-3 py-3">
            <div className="min-w-0">
              <div className="text-[14px] font-medium">{item.rewardType === "vip" ? "VIP 时长" : "额外下载次数"}</div>
              <div className="mt-1 break-all text-[12px] text-muted">{item.code}</div>
            </div>
            <div className="shrink-0 text-right">
              <div className="text-[14px] font-semibold text-accent">+{item.rewardAmount} {item.rewardType === "vip" ? "天" : "次"}</div>
              <time className="mt-1 block text-[11px] text-muted">{formatRedemptionTime(item.createdAt)}</time>
            </div>
          </div>)}
        </div>
        <div className="py-4 text-center text-[13px] text-muted" role="status">
          {history.loading ? "正在加载…" : history.guest ? <><p>登录后查看兑换记录</p>{!history.isPreview && <button type="button" className="text-accent" onClick={() => void history.login()}>去登录</button>}</> :
            history.error ? <><p>{history.error}</p><button type="button" className="text-accent" onClick={() => void history.load()}>重试</button></> :
            !history.items.length ? "暂无兑换记录" : history.more ? <button type="button" className="text-accent" onClick={() => void history.load()}>加载更多</button> : "没有更多记录了"}
        </div>
      </div>
      <Button type="button" className="mt-3 h-11 w-full rounded-full" onPress={() => setOpen(false)}>关闭</Button>
    </dialog>
  </>;
}
