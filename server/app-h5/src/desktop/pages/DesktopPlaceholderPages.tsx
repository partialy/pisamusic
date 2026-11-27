import { useLocation, useNavigate } from "react-router-dom";
import { useAdminPreviewContext } from "../../utils/previewBridge";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopShell from "../components/DesktopShell";

export function DesktopGenericPlaceholderPage({
  title,
  description,
}: {
  title: string;
  description: string;
}) {
  const navigate = useNavigate();
  const { search } = useLocation();
  const { isPreview, profile } = useAdminPreviewContext();

  return (
    <DesktopShell title={title} subtitle={description}>
      {isPreview ? (
        <DesktopCard>
          <div className="flex items-center justify-between gap-2 text-[13px]">
            <span className="text-[var(--yixi-text-secondary)]">后台模拟账号</span>
            <span className="font-semibold text-[var(--yixi-text-primary)]">{profile.tierLabel}</span>
          </div>
        </DesktopCard>
      ) : null}

      <DesktopCard title="功能说明">
        <div className="space-y-4">
          <p className="m-0 text-[13.5px] leading-relaxed text-[var(--yixi-text-secondary)]">{description}</p>
          <div className="flex flex-wrap gap-2.5">
            <DesktopPillButton
              variant="secondary"
              size="sm"
              onClick={() => navigate({ pathname: "/quota-rules", search })}
            >
              配额说明
            </DesktopPillButton>
            <DesktopPillButton
              variant="secondary"
              size="sm"
              onClick={() => navigate({ pathname: "/quality", search })}
            >
              音质说明
            </DesktopPillButton>
            <DesktopPillButton
              variant="ghost"
              size="sm"
              onClick={() => navigate({ pathname: "/", search })}
            >
              服务中心首页
            </DesktopPillButton>
          </div>
        </div>
      </DesktopCard>
    </DesktopShell>
  );
}

export function DesktopComingSoonPage({ title }: { title: string }) {
  const navigate = useNavigate();
  const { search } = useLocation();

  return (
    <DesktopShell title={title} subtitle="功能正在规划建设中">
      <DesktopCard>
        <div className="flex min-h-[260px] flex-col items-center justify-center gap-4 text-center">
          <p className="m-0 text-[15px] font-medium text-[var(--yixi-text-secondary)]">正在建设，敬请期待</p>
          <DesktopPillButton
            variant="secondary"
            size="sm"
            onClick={() => navigate({ pathname: "/", search })}
          >
            返回服务中心首页
          </DesktopPillButton>
        </div>
      </DesktopCard>
    </DesktopShell>
  );
}
