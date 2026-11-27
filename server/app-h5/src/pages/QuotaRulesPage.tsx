import { Accordion, Chip } from "@heroui/react";
import {
  ChevronDown,
  Clock,
  Layers,
  ShieldCheck,
  Sparkles,
  UserCheck,
  UserX,
} from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { isPcPlatform } from "../utils/hostBridge";
import QuotaRulesNotice from "./QuotaRulesNotice";

type RuleSectionItem = {
  id: string;
  question: string;
  answer: string;
};

const QUOTA_FAQ_ITEMS: RuleSectionItem[] = [
  {
    id: "deduction",
    question: "「额外次数」和常规下载次数如何扣减？",
    answer:
      "下载时优先扣减当天/本周/本月/总数的常规配额；若常规余量不足，系统会自动使用永久「额外次数」补齐差额。消耗额外次数不会计入日/周/月/总常规已用统计。",
  },
  {
    id: "dedup",
    question: "重复下载同一首歌、或者下载失败会扣次数吗？",
    answer:
      "同一首歌曲同一音质在本地已下载完成或已存在队列中会自动跳过，不发起扣减；此外网络校验未通过或入队前被取消也不会扣减次数。同一首歌曲切换不同音质下载会正常计入。",
  },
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

export default function QuotaRulesPage() {
  const isPc = isPcPlatform();
  return (
    <H5HeaderLayout title="下载配额说明" subtitle="了解下载次数及额外次数规则">
      <QuotaRulesNotice />

      <section className="space-y-4 pt-4">
        <h2 className="text-[14px] font-semibold text-muted">当前限制情况</h2>

        <div className={isPc ? "grid grid-cols-1 gap-4 md:grid-cols-2" : "space-y-4"}>
          {/* 游客 */}
          <div className={isPc ? "space-y-2.5 rounded-2xl border border-border bg-surface p-4" : "space-y-2.5"}>
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <UserX className="h-4 w-4 shrink-0 text-muted" />
                <span className="text-[16px] font-bold text-foreground">游客</span>
              </div>
              <Chip size="sm" variant="soft" color="default">
                <Chip.Label>未登录设备</Chip.Label>
              </Chip>
            </div>
            <div className="divide-y divide-separator border-t border-b border-separator text-[13.5px]">
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="text-muted">计次主体</span>
                <span className="font-medium text-foreground">设备</span>
              </div>
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="text-muted">限制维度</span>
                <span className="font-medium text-foreground">日 / 周 / 月 / 累计总上限</span>
              </div>
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="shrink-0 text-muted">用尽提示</span>
                <span className="text-right font-medium text-accent">游客有总限制，登录后总数无限</span>
              </div>
            </div>
          </div>

          {/* 注册用户 */}
          <div className={isPc ? "space-y-2.5 rounded-2xl border border-border bg-surface p-4" : "space-y-2.5 pt-1"}>
            <div className="flex items-center gap-2">
              <UserCheck className="h-4 w-4 shrink-0 text-accent" />
              <span className="text-[16px] font-bold text-foreground">注册用户</span>
            </div>
            <div className="divide-y divide-separator border-t border-b border-separator text-[13.5px]">
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="text-muted">计次主体</span>
                <span className="font-medium text-foreground">账号</span>
              </div>
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="text-muted">常规额度</span>
                <span className="font-medium text-foreground">更高的日 / 周 / 月周期限额</span>
              </div>
              <div className="flex items-center justify-between gap-3 py-2.5">
                <span className="text-muted">用尽限额</span>
                <span className="font-medium text-foreground">周期重置，总数无限</span>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 配额计算与拼额度规则（直接平铺行，无边框盒套娃） */}
      <section className="space-y-3">
        <div className="flex items-baseline justify-between gap-2">
          <h2 className="text-[14px] font-semibold text-muted">配额计算与拼额度规则</h2>
          <span className="text-[11px] text-muted">具体余量见配额查询</span>
        </div>

        <div
          className={
            isPc
              ? "grid grid-cols-1 gap-3 md:grid-cols-2"
              : "divide-y divide-separator border-t border-b border-separator"
          }
        >
          <div className={isPc ? "flex items-start gap-3 rounded-2xl border border-border bg-surface p-4" : "flex items-start gap-3 py-3"}>
            <Layers className="mt-0.5 h-4 w-4 shrink-0 text-accent" />
            <div className="text-[13px] leading-relaxed text-muted">
              <span className="font-semibold text-foreground">常规优先，额外补足（拼额度）：</span>
              下载时先消耗常规周期额度；某项周期余量不足时，自动使用永久额外次数补齐差额。
            </div>
          </div>

          <div className={isPc ? "flex items-start gap-3 rounded-2xl border border-border bg-surface p-4" : "flex items-start gap-3 py-3"}>
            <Sparkles className="mt-0.5 h-4 w-4 shrink-0 text-accent" />
            <div className="text-[13px] leading-relaxed text-muted">
              <span className="font-semibold text-foreground">额外次数不过期、不占周期：</span>
              使用额外次数完成下载时，不会增加当日、本周或本月的常规已用计数。
            </div>
          </div>

          <div className={isPc ? "flex items-start gap-3 rounded-2xl border border-border bg-surface p-4" : "flex items-start gap-3 py-3"}>
            <Clock className="mt-0.5 h-4 w-4 shrink-0 text-accent" />
            <div className="text-[13px] leading-relaxed text-muted">
              <span className="font-semibold text-foreground">北京时间准点重置：</span>
              每日 00:00、每周一 00:00、每月 1 日 00:00 自动刷新周期已用计数。
            </div>
          </div>

          <div className={isPc ? "flex items-start gap-3 rounded-2xl border border-border bg-surface p-4" : "flex items-start gap-3 py-3"}>
            <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-accent" />
            <div className="text-[13px] leading-relaxed text-muted">
              <span className="font-semibold text-foreground">幂等保护：</span>
              已存在本地的同曲同音质歌曲跳过入队，不消耗任何下载次数。
            </div>
          </div>
        </div>
      </section>

      {/* 常见问题（扁平无框手风琴） */}
      <section className="space-y-1">
        <h2 className="text-[14px] font-semibold text-muted">常见问题</h2>
        <Accordion className="h5-flat-accordion border-t border-b border-separator">
          {QUOTA_FAQ_ITEMS.map((item) => (
            <Accordion.Item key={item.id} id={item.id}>
              <Accordion.Heading>
                <Accordion.Trigger className="text-[14px] font-medium text-foreground">
                  {item.question}
                  <Accordion.Indicator>
                    <ChevronDown className="h-4 w-4 text-muted" />
                  </Accordion.Indicator>
                </Accordion.Trigger>
              </Accordion.Heading>
              <Accordion.Panel>
                <Accordion.Body className="text-[13px] leading-relaxed text-muted">
                  {item.answer}
                </Accordion.Body>
              </Accordion.Panel>
            </Accordion.Item>
          ))}
        </Accordion>
      </section>
    </H5HeaderLayout>
  );
}
