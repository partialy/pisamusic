import { useRedeemRuleNodes } from "../hooks/useRedeemRuleNodes";

export default function RedeemRules({ html }: { html: string }) {
  const content = useRedeemRuleNodes(html);
  return <div className="h5-redeem-rules break-words text-[13px] leading-relaxed">{content}</div>;
}
