import { useSafeHtmlNodes } from "./useSafeHtmlNodes";
// 保留兑换规则原有标签和 HTTP/HTTPS 外链策略。
export function useRedeemRuleNodes(html:string){return useSafeHtmlNodes(html);}
