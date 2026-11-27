import { useNavigate } from "react-router-dom";
import { Button, Chip } from "@heroui/react";
import { ChevronRight } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { H5_PAGE_MANIFEST } from "./manifest";
import { isPcPlatform } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";

export function ServiceHomePage() {
  const navigate = useNavigate();
  const isPc = isPcPlatform();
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

      <div
        className={
          isPc
            ? "grid grid-cols-1 gap-3 md:grid-cols-2"
            : "divide-y divide-separator border-t border-b border-separator"
        }
      >
        {entries.map((item) => (
          <button
            key={item.key}
            type="button"
            onClick={() => navigate(item.path)}
            className={
              isPc
                ? "flex w-full items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3.5 text-left transition-colors hover:bg-surface-hover"
                : "flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-75"
            }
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

export function ComingSoonPage({ title }: { title: string }) {
  return (
    <H5HeaderLayout title={title} hideLargeHeader>
      <div className="flex min-h-[60dvh] items-center justify-center text-[15px] text-muted">
        正在建设，敬请期待
      </div>
    </H5HeaderLayout>
  );
}
