import { useQuotaRulesNotice } from "../hooks/useQuotaRulesNotice";

export default function QuotaRulesNotice() {
  const notice = useQuotaRulesNotice("font-bold text-accent-soft-foreground underline underline-offset-2");

  return (
    <div className="m-0 rounded-2xl bg-accent-soft px-3.5 py-3 text-[13px] leading-relaxed text-foreground">
      {notice}
    </div>
  );
}
