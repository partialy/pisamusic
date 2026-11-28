import { useState } from "react";
import { ChevronDown, Clock, Layers, ShieldCheck, Sparkles, UserCheck, UserX } from "lucide-react";
import { QUOTA_FAQ_ITEMS, useQuotaRulesNotice } from "../../hooks/useQuotaRulesNotice";
import DesktopCard from "../components/DesktopCard";
import DesktopShell from "../components/DesktopShell";

export default function DesktopQuotaRulesPage() {
  const notice = useQuotaRulesNotice("font-bold underline underline-offset-2 text-[var(--yixi-primary-soft-fg)]");
  const [openFaqIds, setOpenFaqIds] = useState<Record<string, boolean>>({ deduction: true });

  const toggleFaq = (id: string) => {
    setOpenFaqIds((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  return (
    <DesktopShell title="下载配额说明" subtitle="了解下载次数及永久额外次数规则">
      {/* 动态配置提示横幅 */}
      <div className="yixi-card yixi-soft-accent border px-4 py-3.5 text-[13px] leading-relaxed">
        {notice}
      </div>

      {/* 游客 vs 注册用户双列对比卡片 */}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <DesktopCard
          title="游客"
          description="未登录设备"
          actions={<UserX className="h-5 w-5 text-[var(--yixi-text-tertiary)]" />}
        >
          <div className="divide-y yixi-divider text-[13px]">
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">计次主体</span>
              <span className="font-semibold text-[var(--yixi-text-primary)]">当前设备</span>
            </div>
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">限制维度</span>
              <span className="font-semibold text-[var(--yixi-text-primary)]">日 / 周 / 月 / 累计总上限</span>
            </div>
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">用尽提示</span>
              <span className="font-semibold text-[var(--yixi-primary)]">游客有总限制，登录后总数无限</span>
            </div>
          </div>
        </DesktopCard>

        <DesktopCard
          title="注册用户"
          description="PisaMusic 账号跨端共享"
          actions={<UserCheck className="h-5 w-5 text-[var(--yixi-primary)]" />}
        >
          <div className="divide-y yixi-divider text-[13px]">
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">计次主体</span>
              <span className="font-semibold text-[var(--yixi-text-primary)]">账号</span>
            </div>
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">常规额度</span>
              <span className="font-semibold text-[var(--yixi-text-primary)]">更高的日 / 周 / 月周期限额</span>
            </div>
            <div className="flex items-center justify-between gap-3 py-2.5">
              <span className="text-[var(--yixi-text-secondary)]">用尽限额</span>
              <span className="font-semibold text-[var(--yixi-text-primary)]">周期重置，总数无限</span>
            </div>
          </div>
        </DesktopCard>
      </div>

      {/* 配额计算与拼额度规则 2×2 卡片 */}
      <DesktopCard title="配额计算与拼额度规则" description="具体余量可在「下载配额查询」页面实时查看。">
        <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
          <div className="flex items-start gap-3 rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4">
            <Layers className="mt-0.5 h-4 w-4 shrink-0 text-[var(--yixi-primary)]" />
            <div className="text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
              <span className="font-semibold text-[var(--yixi-text-primary)]">常规优先，额外补足（拼额度）：</span>
              下载时先消耗常规周期额度；某项周期余量不足时，自动使用永久额外次数补齐差额。
            </div>
          </div>

          <div className="flex items-start gap-3 rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4">
            <Sparkles className="mt-0.5 h-4 w-4 shrink-0 text-[var(--yixi-primary)]" />
            <div className="text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
              <span className="font-semibold text-[var(--yixi-text-primary)]">额外次数不过期、不占周期：</span>
              使用额外次数完成下载时，不会增加当日、本周或本月的常规已用计数。
            </div>
          </div>

          <div className="flex items-start gap-3 rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4">
            <Clock className="mt-0.5 h-4 w-4 shrink-0 text-[var(--yixi-primary)]" />
            <div className="text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
              <span className="font-semibold text-[var(--yixi-text-primary)]">北京时间准点重置：</span>
              每日 00:00、每周一 00:00、每月 1 日 00:00 自动刷新周期已用计数。
            </div>
          </div>

          <div className="flex items-start gap-3 rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4">
            <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-[var(--yixi-primary)]" />
            <div className="text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
              <span className="font-semibold text-[var(--yixi-text-primary)]">幂等保护：</span>
              已存在本地的同曲同音质歌曲跳过入队，不消耗任何下载次数。
            </div>
          </div>
        </div>
      </DesktopCard>

      {/* 常见问题手风琴卡 */}
      <DesktopCard title="常见问题">
        <div className="divide-y yixi-divider">
          {QUOTA_FAQ_ITEMS.map((item) => {
            const expanded = Boolean(openFaqIds[item.id]);
            return (
              <div key={item.id} className="py-1">
                <button
                  type="button"
                  aria-expanded={expanded}
                  onClick={() => toggleFaq(item.id)}
                  className="yixi-row-hover flex w-full items-center justify-between gap-3 rounded-[10px] px-2 py-3 text-left transition-colors"
                >
                  <span className="text-[14px] font-semibold text-[var(--yixi-text-primary)]">{item.question}</span>
                  <ChevronDown
                    className={`h-4 w-4 shrink-0 text-[var(--yixi-text-secondary)] transition-transform duration-200 ${
                      expanded ? "rotate-180" : ""
                    }`}
                  />
                </button>
                {expanded ? (
                  <p className="mt-0 mb-3 px-2 text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
                    {item.answer}
                  </p>
                ) : null}
              </div>
            );
          })}
        </div>
      </DesktopCard>
    </DesktopShell>
  );
}
