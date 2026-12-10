import DesktopRedeemRules from "../components/DesktopRedeemRules";
import { useRedeem } from "../../hooks/useRedeem";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopRedemptionHistoryModal from "../components/DesktopRedemptionHistoryModal";

export default function DesktopRedeemPage() {
  const { code, setCode, rules, rulesLoading, submitting, message, redeem } = useRedeem();
  return (
    <section className="mx-auto w-full max-w-[480px] space-y-6 py-10 text-[var(--yixi-text-secondary)]">
      <form className="flex flex-col items-center gap-3" onSubmit={(event) => { event.preventDefault(); void redeem(); }}>
        <input aria-label="兑换码" placeholder="请输入兑换码" value={code}
          onChange={(event) => setCode(event.target.value)} autoComplete="off" spellCheck={false}
          disabled={submitting}
          className="h-12 w-full rounded-full border border-[var(--yixi-border)] bg-[var(--yixi-surface-control)] px-5 text-center text-[15px] text-[var(--yixi-text-primary)] outline-none focus:border-[var(--yixi-primary)]" />
        <DesktopPillButton variant="primary" size="lg" type="submit" disabled={submitting || !code.trim()} className="w-full">
          {submitting ? "兑换中…" : "立即兑换"}
        </DesktopPillButton>
        {message && <p role="status" className={`m-0 text-center text-[13px] ${message.success ? "text-success" : "text-danger"}`}>{message.text}</p>}
      </form>
      <div className="flex justify-center"><DesktopRedemptionHistoryModal /></div>
      {rulesLoading ? <p className="text-center text-[13px]">正在加载…</p> : rules ? <DesktopRedeemRules html={rules} /> : null}
    </section>
  );
}
