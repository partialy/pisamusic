import { useNavigate } from "react-router-dom";
import { Button, Chip } from "@heroui/react";
import { ChevronRight, Disc3, Gift, ShieldCheck, Sparkles } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { H5_PAGE_MANIFEST } from "./manifest";
import { useAdminPreviewContext } from "../utils/previewBridge";

export function ServiceHomePage() {
  const navigate = useNavigate();
  const { isPreview, profile } = useAdminPreviewContext();
  const entries = H5_PAGE_MANIFEST.filter((item) => item.path !== "/").sort((a, b) => a.sortOrder - b.sortOrder);

  return (
    <H5HeaderLayout
      title="PisaMusic 服务中心"
      subtitle="配额说明、音质权限与账户增值服务入口"
    >
      {isPreview ? (
        <div className="flex items-center justify-between gap-2 rounded-2xl bg-surface-secondary px-3.5 py-2.5 text-[12.5px]">
          <span className="text-muted">后台模拟身份</span>
          <div className="flex items-center gap-2">
            <span className="font-medium text-foreground">{profile.nickname}</span>
            <Chip size="sm" variant="soft" color={profile.isVip ? "success" : profile.isLoggedIn ? "accent" : "default"}>
              <Chip.Label>{profile.tierLabel}</Chip.Label>
            </Chip>
          </div>
        </div>
      ) : null}

      <div className="divide-y divide-separator border-t border-b border-separator">
        {entries.map((item) => (
          <button
            key={item.key}
            type="button"
            onClick={() => navigate(item.path)}
            className="flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-75"
          >
            <div className="min-w-0 flex-1 space-y-0.5">
              <div className="flex items-center gap-2">
                <span className="text-[15px] font-semibold text-foreground">{item.title}</span>
                <Chip
                  size="sm"
                  variant="soft"
                  color={item.status === "ready" ? "accent" : "default"}
                >
                  <Chip.Label>{item.status === "ready" ? "已上线" : "占位"}</Chip.Label>
                </Chip>
              </div>
              <p className="m-0 text-[12.5px] leading-relaxed text-muted">{item.subtitle}</p>
            </div>
            <ChevronRight className="h-4 w-4 shrink-0 text-muted" />
          </button>
        ))}
      </div>
    </H5HeaderLayout>
  );
}

export function BoostQuotaPage() {
  const navigate = useNavigate();
  const { isPreview, profile } = useAdminPreviewContext();

  return (
    <H5HeaderLayout
      title="提升配额与音质"
      subtitle="获取更高下载限额或解锁无损 / Hi-Res 高清音质"
    >
      {isPreview ? (
        <div className="flex items-center justify-between gap-2 rounded-2xl bg-surface-secondary px-3.5 py-3 text-[13px]">
          <span className="text-muted">当前预览状态</span>
          <span className="font-semibold text-foreground">
            {profile.tierLabel} · 额外次数 {profile.extraCredits}
          </span>
        </div>
      ) : null}

      <section className="space-y-3">
        <div className="flex items-center gap-2">
          <Sparkles className="h-4 w-4 text-accent" />
          <h2 className="text-[15px] font-semibold text-foreground">提升方式规划中（占位页面）</h2>
        </div>
        <div className="divide-y divide-separator border-t border-b border-separator text-[13.5px]">
          <div className="flex items-center justify-between gap-3 py-3">
            <div className="flex items-center gap-2 text-foreground">
              <Gift className="h-4 w-4 text-muted" />
              <span>兑换码领取 VIP 或额外次数</span>
            </div>
            <button
              type="button"
              onClick={() => navigate("/redeem")}
              className="text-[13px] font-medium text-accent"
            >
              前往占位页
            </button>
          </div>
          <div className="flex items-center justify-between gap-3 py-3">
            <div className="flex items-center gap-2 text-foreground">
              <ShieldCheck className="h-4 w-4 text-muted" />
              <span>下载配额挡位与扣减说明</span>
            </div>
            <button
              type="button"
              onClick={() => navigate("/quota-rules")}
              className="text-[13px] font-medium text-accent"
            >
              查看规则
            </button>
          </div>
          <div className="flex items-center justify-between gap-3 py-3">
            <div className="flex items-center gap-2 text-foreground">
              <Disc3 className="h-4 w-4 text-muted" />
              <span>音源标签与音质等级说明</span>
            </div>
            <button
              type="button"
              onClick={() => navigate("/quality")}
              className="text-[13px] font-medium text-accent"
            >
              查看说明
            </button>
          </div>
        </div>
      </section>
    </H5HeaderLayout>
  );
}

export function GenericPlaceholderPage({
  title,
  description,
}: {
  title: string;
  description: string;
}) {
  const navigate = useNavigate();
  const { isPreview, profile } = useAdminPreviewContext();

  return (
    <H5HeaderLayout title={title} subtitle={description}>
      {isPreview ? (
        <div className="flex items-center justify-between gap-2 rounded-2xl bg-surface-secondary px-3.5 py-2.5 text-[12.5px]">
          <span className="text-muted">后台模拟账号</span>
          <span className="font-medium text-foreground">{profile.tierLabel}</span>
        </div>
      ) : null}

      <section className="space-y-3">
        <p className="m-0 text-[13.5px] leading-relaxed text-muted">{description}</p>
        <div className="flex flex-wrap gap-2.5 pt-1">
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => navigate("/quota-rules")}>
            配额说明
          </Button>
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => navigate("/quality")}>
            音质说明
          </Button>
          <Button size="sm" variant="ghost" className="rounded-full" onPress={() => navigate("/")}>
            服务中心首页
          </Button>
        </div>
      </section>
    </H5HeaderLayout>
  );
}
