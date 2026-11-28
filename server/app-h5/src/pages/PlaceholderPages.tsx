import { useNavigate } from "react-router-dom";
import { Button, Chip } from "@heroui/react";
import { ChevronRight } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import DesktopPlaceholderPages from "../desktop/pages/DesktopPlaceholderPagesRef";
import DesktopServiceHomePage from "../desktop/pages/DesktopServiceHomePage";
import { useServiceHome } from "../hooks/useServiceHome";
import { useIsPcPlatform } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";

function MobileServiceHomePage() {
  const navigate = useNavigate();
  const { entries, isPreview, previewSim } = useServiceHome();

  return (
    <H5HeaderLayout
      title="PisaMusic 服务中心"
      subtitle="配额说明、音质权限与账户增值服务入口"
    >
      {isPreview ? (
        <div className="flex items-center justify-between gap-2 rounded-2xl bg-surface-secondary px-3.5 py-2.5 text-[12.5px]">
          <span className="text-muted">后台模拟身份</span>
          <div className="flex items-center gap-2">
            <span className="font-medium text-foreground">{previewSim.nickname}</span>
            <Chip size="sm" variant="soft" color={previewSim.isVip ? "success" : previewSim.isLoggedIn ? "accent" : "default"}>
              <Chip.Label>{previewSim.tierLabel}</Chip.Label>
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

export function ServiceHomePage() {
  const isPc = useIsPcPlatform();
  return isPc ? <DesktopServiceHomePage /> : <MobileServiceHomePage />;
}

export function GenericPlaceholderPage({
  title,
  description,
}: {
  title: string;
  description: string;
}) {
  const isPc = useIsPcPlatform();
  const navigate = useNavigate();
  const { isPreview, profile } = useAdminPreviewContext();

  if (isPc) {
    return <DesktopPlaceholderPages.Generic title={title} description={description} />;
  }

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
  const isPc = useIsPcPlatform();
  if (isPc) {
    return <DesktopPlaceholderPages.ComingSoon title={title} />;
  }

  return (
    <H5HeaderLayout title={title} hideLargeHeader>
      <div className="flex min-h-[60dvh] items-center justify-center text-[15px] text-muted">
        正在建设，敬请期待
      </div>
    </H5HeaderLayout>
  );
}
