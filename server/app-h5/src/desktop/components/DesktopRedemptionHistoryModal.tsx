import { useEffect, useRef, useState } from "react";
import DesktopPillButton from "./DesktopPillButton";
import { formatRedemptionTime, useRedemptionHistory } from "../../hooks/useRedemptionHistory";

export default function DesktopRedemptionHistoryModal() {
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
    <button type="button" className="py-2 text-[14px] text-[var(--yixi-primary)]" onClick={() => setOpen(true)}>兑换记录 ›</button>
    <dialog ref={dialog} onCancel={event => { event.preventDefault(); setOpen(false); }} onClose={() => setOpen(false)}
      aria-labelledby="desktop-redemption-history-title" className="redemption-history-dialog m-auto w-[480px] max-w-[calc(100vw-32px)] rounded-xl border border-[var(--yixi-border)] bg-[var(--yixi-surface-card)] p-5 text-[var(--yixi-text-primary)]">
      <header className="flex items-center justify-between gap-4 pb-4">
        <h2 id="desktop-redemption-history-title" className="m-0 text-lg font-semibold">兑换记录</h2>
        {history.total !== null && <span className="text-xs text-[var(--yixi-text-secondary)]">共 {history.total} 条</span>}
      </header>
      <div className="max-h-[50vh] overflow-y-auto" onScroll={event => {
        const el = event.currentTarget;
        if (!history.error && el.scrollHeight - el.scrollTop - el.clientHeight < 48) void history.load();
      }}>
        {history.items.map(item => <div key={item.id} className="flex items-center justify-between gap-4 border-b border-[var(--yixi-border)] py-3">
          <div className="min-w-0">
            <div className="text-sm font-medium">{item.rewardType === "vip" ? "VIP 时长" : "额外下载次数"}</div>
            <div className="mt-1 break-all text-xs text-[var(--yixi-text-secondary)]">{item.code}</div>
          </div>
          <div className="shrink-0 text-right">
            <div className="text-sm font-semibold text-[var(--yixi-primary)]">+{item.rewardAmount} {item.rewardType === "vip" ? "天" : "次"}</div>
            <time className="mt-1 block text-xs text-[var(--yixi-text-secondary)]">{formatRedemptionTime(item.createdAt)}</time>
          </div>
        </div>)}
        <div className="py-4 text-center text-[13px] text-[var(--yixi-text-secondary)]" role="status">
          {history.loading ? "正在加载…" : history.guest ? <><p>登录后查看兑换记录</p>{!history.isPreview && <button type="button" className="text-[var(--yixi-primary)]" onClick={() => void history.login()}>去登录</button>}</> :
            history.error ? <><p>{history.error}</p><button type="button" className="text-[var(--yixi-primary)]" onClick={() => void history.load()}>重试</button></> :
            !history.items.length ? "暂无兑换记录" : history.more ? <button type="button" className="text-[var(--yixi-primary)]" onClick={() => void history.load()}>加载更多</button> : "没有更多记录了"}
        </div>
      </div>
      <div className="mt-3 flex justify-end"><DesktopPillButton variant="secondary" onClick={() => setOpen(false)}>关闭</DesktopPillButton></div>
    </dialog>
  </>;
}
