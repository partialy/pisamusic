import H5HeaderLayout from "../components/H5HeaderLayout";
import UserAvatar from "../components/UserAvatar";
import RedeemRules from "../components/RedeemRules";
import { Button } from "@heroui/react";
import { useRedeem } from "../hooks/useRedeem";
import RedemptionHistorySheet from "../components/RedemptionHistorySheet";

export default function RedeemPage() {
  const { code, setCode, rules, rulesLoading, submitting, message, redeem, avatarUrl, name } = useRedeem();
  return (
    <H5HeaderLayout title="兑换码中心" hideLargeHeader alwaysCompactHeader headerRightOnScroll={<UserAvatar avatarUrl={avatarUrl} name={name} size={28} />}>
      <div className="mx-auto w-full max-w-md space-y-6 pt-10 text-muted">
        <p className="m-0 text-center text-[13px]">输入兑换码以兑换奖励</p>
        <form className="flex flex-col items-center gap-3" onSubmit={(event) => { event.preventDefault(); void redeem(); }}>
          <input aria-label="兑换码" placeholder="请输入兑换码" value={code}
            onChange={(event) => setCode(event.target.value)} autoComplete="off" autoCapitalize="characters"
            spellCheck={false} disabled={submitting}
            className="h-12 w-full rounded-full border border-separator bg-surface-secondary px-5 text-center text-[15px] text-foreground outline-none focus:border-accent" />
          <Button type="submit" isDisabled={submitting || !code.trim()} className="h-11 w-full rounded-full">
            {submitting ? "兑换中…" : "立即兑换"}
          </Button>
          {message && <p role="status" className={`m-0 text-center text-[13px] ${message.success ? "text-success" : "text-danger"}`}>{message.text}</p>}
        </form>
        <div className="flex justify-center"><RedemptionHistorySheet /></div>
        {rulesLoading ? <p className="text-center text-[13px]">正在加载…</p> : rules ? <RedeemRules html={rules} /> : null}
      </div>
    </H5HeaderLayout>
  );
}
