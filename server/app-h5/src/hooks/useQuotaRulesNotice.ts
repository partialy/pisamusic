import type { ReactNode } from "react";

export const DOWNLOAD_QUOTA_NOTICE = "下载一首歌曲即扣除一下载次数。";

export type QuotaRuleFaqItem = {
  id: string;
  question: string;
  answer: string;
};

export const QUOTA_FAQ_ITEMS: QuotaRuleFaqItem[] = [
  {
    id: "refresh",
    question: "周期配额什么时候刷新？",
    answer:
      "所有周期配额均按北京时间（UTC+8）计算：每日限额于每天 00:00 刷新，每周限额于每周一 00:00 刷新，每月限额于每月 1 日 00:00 刷新。",
  },
  {
    id: "guest-login",
    question: "游客设备配额和注册账号配额互通吗？",
    answer:
      "不互通。未登录游客按当前设备独立计次；登录后按 PisaMusic 账号计次，并在手机端与 PC 桌面端之间跨端共享可用配额。",
  },
];

export function useQuotaRulesNotice(_linkClassName: string): ReactNode[] {
  return [DOWNLOAD_QUOTA_NOTICE];
}
